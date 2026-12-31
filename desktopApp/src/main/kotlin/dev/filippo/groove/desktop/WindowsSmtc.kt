package dev.filippo.groove.desktop

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import javax.swing.SwingUtilities

internal data class SmtcSnapshot(
    val status: Int,
    val canNext: Boolean,
    val canPrev: Boolean,
    val title: String,
    val artist: String,
    val album: String,
    val coverArt: String?,
    val serverId: String?,
    val durationMs: Long,
) {
    companion object {
        const val STATUS_CLOSED = 0
        const val STATUS_STOPPED = 1
        const val STATUS_PLAYING = 2
        const val STATUS_PAUSED = 3

        fun from(now: NowPlaying, serverId: String?): SmtcSnapshot {
            val song = now.current
            val status = when {
                song == null -> STATUS_STOPPED
                now.playing -> STATUS_PLAYING
                else -> STATUS_PAUSED
            }
            val canNext = song != null && (now.index + 1 < now.queue.size || now.repeat != RepeatMode.OFF)
            val canPrev = song != null && (now.index > 0 || now.positionMs > 3_000 || now.repeat == RepeatMode.ALL)
            return SmtcSnapshot(
                status = status,
                canNext = canNext,
                canPrev = canPrev,
                title = song?.title.orEmpty(),
                artist = song?.artist.orEmpty(),
                album = song?.album.orEmpty(),
                coverArt = song?.coverArt,
                serverId = serverId,
                durationMs = now.durationMs.coerceAtLeast(0L),
            )
        }
    }
}

/** Publishes playback state and handles hardware media keys via Windows SMTC (groove-smtc.dll). */
class WindowsSmtc private constructor(
    private val core: GrooveCore,
    private val lib: SmtcLib,
    private val handle: Pointer,
    private val callback: SmtcButtonCallback,
    private val coverCacheDir: File,
) : AutoCloseable {

    interface SmtcButtonCallback : Callback {
        fun invoke(button: Int)
    }

    interface SmtcLib : Library {
        fun smtc_create(callback: SmtcButtonCallback): Pointer?
        fun smtc_set_status(handle: Pointer, status: Int, canNext: Int, canPrev: Int)
        fun smtc_set_metadata(handle: Pointer, title: WString, artist: WString, album: WString, coverPath: WString)
        fun smtc_set_timeline(handle: Pointer, positionMs: Long, durationMs: Long)
        fun smtc_destroy(handle: Pointer)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastSnapshot: SmtcSnapshot? = null
    private var lastTimelineMs = -1L

    init {
        scope.launch {
            core.nowPlaying.collect { now ->
                val snap = SmtcSnapshot.from(now, now.current?.id?.let { core.serverIdOf(it) })
                val prev = lastSnapshot
                if (prev == null || prev.status != snap.status || prev.canNext != snap.canNext || prev.canPrev != snap.canPrev) {
                    runCatching {
                        lib.smtc_set_status(handle, snap.status, if (snap.canNext) 1 else 0, if (snap.canPrev) 1 else 0)
                    }
                }
                if (prev == null || prev.title != snap.title || prev.artist != snap.artist || prev.album != snap.album || prev.coverArt != snap.coverArt || prev.serverId != snap.serverId) {
                    val coverPath = resolveCoverPath(snap.coverArt, snap.serverId).orEmpty()
                    runCatching {
                        lib.smtc_set_metadata(handle, WString(snap.title), WString(snap.artist), WString(snap.album), WString(coverPath))
                    }
                }
                if (snap.durationMs > 0 && (prev?.title != snap.title || kotlin.math.abs(now.positionMs - lastTimelineMs) >= 2_000L)) {
                    lastTimelineMs = now.positionMs
                    runCatching { lib.smtc_set_timeline(handle, now.positionMs, snap.durationMs) }
                }
                lastSnapshot = snap
            }
        }
    }

    private fun resolveCoverPath(coverArt: String?, serverId: String?): String? {
        if (coverArt.isNullOrBlank()) return null
        val url = core.coverUrl(coverArt, size = 400, serverId = serverId) ?: return null
        if (url.startsWith("file://")) return runCatching { File(URI(url)).takeIf { it.isFile }?.absolutePath }.getOrNull()
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        val file = File(coverCacheDir, "smtc-$digest.jpg")
        if (file.isFile && file.length() > 0) return file.absolutePath
        return runCatching {
            coverCacheDir.mkdirs()
            val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                core.authHeadersFor(coverArt).forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                if (conn.responseCode in 200..299) {
                    val tmp = File(coverCacheDir, "smtc-$digest.tmp")
                    conn.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                    if (tmp.length() > 0) {
                        tmp.renameTo(file)
                        file.absolutePath
                    } else {
                        tmp.delete()
                        null
                    }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    override fun close() {
        scope.cancel()
        runCatching { lib.smtc_destroy(handle) }
    }

    companion object {
        internal const val BTN_PLAY = 0
        internal const val BTN_PAUSE = 1
        internal const val BTN_NEXT = 2
        internal const val BTN_PREVIOUS = 3
        internal const val BTN_STOP = 4

        internal fun dispatchButton(button: Int, core: GrooveCore) {
            val now = core.nowPlaying.value
            when (button) {
                BTN_PLAY -> if (!now.playing) core.toggle()
                BTN_PAUSE -> if (now.playing) core.pause()
                BTN_NEXT -> core.next()
                BTN_PREVIOUS -> core.previous()
                BTN_STOP -> if (now.playing) core.pause()
            }
        }

        fun start(core: GrooveCore, coverCacheDir: File): WindowsSmtc? = runCatching {
            val lib = loadLibrary() ?: return null
            val cb = object : SmtcButtonCallback {
                override fun invoke(button: Int) {
                    SwingUtilities.invokeLater { runCatching { dispatchButton(button, core) } }
                }
            }
            val handle = lib.smtc_create(cb) ?: return null
            WindowsSmtc(core, lib, handle, cb, coverCacheDir)
        }.getOrNull()

        private fun loadLibrary(): SmtcLib? {
            val resDir = System.getProperty("compose.application.resources.dir")
            val candidates = listOfNotNull(
                resDir?.let { File(it, "groove-smtc.dll").takeIf(File::isFile)?.absolutePath },
                File("desktopApp/build/mpv/windows/groove-smtc.dll").takeIf(File::isFile)?.absolutePath,
                "groove-smtc",
            )
            for (name in candidates) {
                val loaded = runCatching { Native.load(name, SmtcLib::class.java) }.getOrNull()
                if (loaded != null) return loaded
            }
            return null
        }
    }
}
