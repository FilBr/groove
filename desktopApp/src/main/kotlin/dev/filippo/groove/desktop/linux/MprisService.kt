package dev.filippo.groove.desktop.linux

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/** Picks the effective MPRIS2 volume (0..1) across remote Continuity devices, cast speakers, and local playback. */
internal fun resolveMprisVolume(
    isRemote: Boolean,
    remoteVolume: Int?,
    isCasting: Boolean,
    castVolume: Int?,
    localVolume: Float,
): Float = when {
    isRemote -> (remoteVolume ?: 0).coerceIn(0, 100) / 100f
    isCasting -> (castVolume ?: 0).coerceIn(0, 100) / 100f
    else -> localVolume.coerceIn(0f, 1f)
}

enum class MprisPlaybackStatus(val dbusValue: String) {
    PLAYING("Playing"),
    PAUSED("Paused"),
    STOPPED("Stopped"),
}

enum class MprisLoopStatus(val dbusValue: String, val repeatMode: Int) {
    NONE("None", RepeatMode.OFF),
    TRACK("Track", RepeatMode.ONE),
    PLAYLIST("Playlist", RepeatMode.ALL),
    ;

    companion object {
        fun fromRepeatMode(mode: Int): MprisLoopStatus = when (mode) {
            RepeatMode.ONE -> TRACK
            RepeatMode.ALL -> PLAYLIST
            else -> NONE
        }

        fun fromDbus(value: String): MprisLoopStatus? = entries.firstOrNull { it.dbusValue == value }
    }
}

data class MprisMetadata(
    val trackId: String,
    val title: String,
    val artists: List<String>,
    val album: String?,
    val lengthUs: Long,
    val artUrl: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
) {
    fun toDbusMap(): Map<String, Variant<*>> = buildMap {
        put("mpris:trackid", Variant(DBusPath(trackId)))
        put("xesam:title", Variant(title))
        if (artists.isNotEmpty()) put("xesam:artist", Variant(artists, "as"))
        if (!album.isNullOrBlank()) put("xesam:album", Variant(album))
        if (lengthUs > 0L) put("mpris:length", Variant(lengthUs))
        if (!artUrl.isNullOrBlank()) put("mpris:artUrl", Variant(artUrl))
        if (trackNumber != null) put("xesam:trackNumber", Variant(trackNumber))
        if (discNumber != null) put("xesam:discNumber", Variant(discNumber))
    }
}

/** Pure snapshot of MPRIS2 Player state derived from [NowPlaying], volume, and cached cover art URI. */
data class MprisSnapshot(
    val playbackStatus: MprisPlaybackStatus,
    val loopStatus: MprisLoopStatus,
    val shuffle: Boolean,
    val volume: Double,
    val positionUs: Long,
    val metadata: MprisMetadata?,
    val canGoNext: Boolean,
    val canGoPrevious: Boolean,
    val canPlay: Boolean,
    val canPause: Boolean,
    val canSeek: Boolean,
) {
    fun toPlayerProperties(): Map<String, Variant<*>> = mapOf(
        "PlaybackStatus" to Variant(playbackStatus.dbusValue),
        "LoopStatus" to Variant(loopStatus.dbusValue),
        "Rate" to Variant(1.0),
        "Shuffle" to Variant(shuffle),
        "Metadata" to Variant(metadata?.toDbusMap().orEmpty(), "a{sv}"),
        "Volume" to Variant(volume),
        "Position" to Variant(positionUs),
        "MinimumRate" to Variant(1.0),
        "MaximumRate" to Variant(1.0),
        "CanGoNext" to Variant(canGoNext),
        "CanGoPrevious" to Variant(canGoPrevious),
        "CanPlay" to Variant(canPlay),
        "CanPause" to Variant(canPause),
        "CanSeek" to Variant(canSeek),
        "CanControl" to Variant(true),
    )

    /** Returns only MPRIS2 properties that changed compared to [previous] (excluding Position per spec). */
    fun diffProperties(previous: MprisSnapshot?): Map<String, Variant<*>> {
        if (previous == null) return toPlayerProperties().minus("Position")
        return buildMap {
            if (playbackStatus != previous.playbackStatus) put("PlaybackStatus", Variant(playbackStatus.dbusValue))
            if (loopStatus != previous.loopStatus) put("LoopStatus", Variant(loopStatus.dbusValue))
            if (shuffle != previous.shuffle) put("Shuffle", Variant(shuffle))
            if (metadata != previous.metadata) put("Metadata", Variant(metadata?.toDbusMap().orEmpty(), "a{sv}"))
            if (volume != previous.volume) put("Volume", Variant(volume))
            if (canGoNext != previous.canGoNext) put("CanGoNext", Variant(canGoNext))
            if (canGoPrevious != previous.canGoPrevious) put("CanGoPrevious", Variant(canGoPrevious))
            if (canPlay != previous.canPlay) put("CanPlay", Variant(canPlay))
            if (canPause != previous.canPause) put("CanPause", Variant(canPause))
            if (canSeek != previous.canSeek) put("CanSeek", Variant(canSeek))
        }
    }

    companion object {
        const val NO_TRACK_PATH = "/org/mpris/MediaPlayer2/TrackList/NoTrack"

        fun trackPath(songId: String): String {
            val safe = buildString(songId.length) {
                for (ch in songId) {
                    if (ch.isLetterOrDigit() || ch == '_') append(ch)
                    else append("_${ch.code.toString(16)}_")
                }
            }.ifEmpty { "track" }
            return "/dev/filippo/groove/track/$safe"
        }

        fun from(
            now: NowPlaying,
            volume: Float,
            artUrl: String? = null,
            activeDeviceName: String? = now.remoteDeviceName,
        ): MprisSnapshot {
            val clampedVolume = volume.coerceIn(0f, 1f).toDouble()
            val song = now.current ?: return MprisSnapshot(
                playbackStatus = MprisPlaybackStatus.STOPPED,
                loopStatus = MprisLoopStatus.fromRepeatMode(now.repeat),
                shuffle = now.shuffle,
                volume = clampedVolume,
                positionUs = 0L,
                metadata = null,
                canGoNext = false,
                canGoPrevious = false,
                canPlay = false,
                canPause = false,
                canSeek = false,
            )
            val durationMs = if (now.durationMs > 0L) now.durationMs else song.duration * 1000L
            val baseArtists = song.artists.map { it.name }.filter { it.isNotBlank() }
                .ifEmpty { listOfNotNull(song.artist?.takeIf { it.isNotBlank() }) }
            val artists = if (!activeDeviceName.isNullOrBlank()) {
                val artistLine = baseArtists.joinToString(", ").ifEmpty { null }
                listOf(listOfNotNull(artistLine, "On $activeDeviceName").joinToString(" · "))
            } else {
                baseArtists
            }
            val metadata = MprisMetadata(
                trackId = trackPath(song.id),
                title = song.title,
                artists = artists,
                album = song.album?.takeIf { it.isNotBlank() },
                lengthUs = durationMs.coerceAtLeast(0L) * 1000L,
                artUrl = artUrl,
                trackNumber = song.track?.takeIf { it > 0 },
                discNumber = song.discNumber?.takeIf { it > 0 },
            )
            val canGoNext = now.index + 1 < now.queue.size || now.repeat != RepeatMode.OFF
            return MprisSnapshot(
                playbackStatus = if (now.playing) MprisPlaybackStatus.PLAYING else MprisPlaybackStatus.PAUSED,
                loopStatus = MprisLoopStatus.fromRepeatMode(now.repeat),
                shuffle = now.shuffle,
                volume = clampedVolume,
                positionUs = now.positionMs.coerceAtLeast(0L) * 1000L,
                metadata = metadata,
                canGoNext = canGoNext,
                canGoPrevious = true,
                canPlay = true,
                canPause = true,
                canSeek = durationMs > 0L,
            )
        }
    }
}

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisRoot : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(offset: Long)
    fun SetPosition(trackId: DBusPath, position: Long)
    fun OpenUri(uri: String)

    class Seeked(path: String, val position: Long) : DBusSignal(path, position)
}

/** Exposes Groove on the Linux session D-Bus as `org.mpris.MediaPlayer2.groove`. */
class MprisService private constructor(
    private val connection: DBusConnection,
    private val core: GrooveCore,
    private val coverCacheDir: File,
    private val getVolume: () -> Float,
    private val onSetVolume: (Float) -> Unit,
    private val onRaise: () -> Unit,
    private val onQuit: () -> Unit,
) : AutoCloseable {
    private val pendingCovers = ConcurrentHashMap.newKeySet<String>()
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
    private var watchJob: Job? = null
    private var volumeJob: Job? = null
    @Volatile private var snapshot: MprisSnapshot = currentSnapshot()
    @Volatile private var lastPosMs: Long = 0L
    @Volatile private var lastPosAtMs: Long = System.currentTimeMillis()

    private val exported = object : MprisRoot, MprisPlayer, Properties {
        override fun getObjectPath(): String = OBJECT_PATH

        override fun Raise() = onRaise()

        override fun Quit() = onQuit()

        override fun Next() = dispatch { core.next() }

        override fun Previous() = dispatch { core.previous() }

        override fun Pause() = dispatch {
            val now = core.nowPlaying.value
            if (now.remote == null) core.player.pause() else if (now.playing) core.toggle()
        }

        override fun PlayPause() = dispatch { core.toggle() }

        override fun Stop() = dispatch {
            val now = core.nowPlaying.value
            if (now.playing) core.toggle()
            if (now.current != null) core.seekTo(0L)
        }

        override fun Play() = dispatch {
            val now = core.nowPlaying.value
            if (now.remote == null) core.player.play() else if (!now.playing) core.toggle()
        }

        override fun Seek(offset: Long) = dispatch {
            val now = core.nowPlaying.value
            if (now.current == null) return@dispatch
            val durationMs = if (now.durationMs > 0L) now.durationMs else (now.current?.duration ?: 0) * 1000L
            val currentMs = livePositionMs(now)
            val targetMs = (currentMs + offset / 1000L).let { pos ->
                if (durationMs > 0L) pos.coerceIn(0L, durationMs) else pos.coerceAtLeast(0L)
            }
            core.seekTo(targetMs)
            emitSeeked(targetMs * 1000L)
        }

        override fun SetPosition(trackId: DBusPath, position: Long) = dispatch {
            val currentTrack = snapshot.metadata?.trackId ?: return@dispatch
            if (trackId.path != currentTrack) return@dispatch
            val now = core.nowPlaying.value
            val durationMs = if (now.durationMs > 0L) now.durationMs else (now.current?.duration ?: 0) * 1000L
            val targetMs = (position / 1000L).let { pos ->
                if (durationMs > 0L) pos.coerceIn(0L, durationMs) else pos.coerceAtLeast(0L)
            }
            core.seekTo(targetMs)
            emitSeeked(targetMs * 1000L)
        }

        override fun OpenUri(uri: String) = Unit

        @Suppress("UNCHECKED_CAST")
        override fun <A> Get(interfaceName: String, propertyName: String): A {
            val all = GetAll(interfaceName)
            val value = all[propertyName] ?: throw IllegalArgumentException("Unknown property $interfaceName.$propertyName")
            return value as A
        }

        override fun <A> Set(interfaceName: String, propertyName: String, value: A) {
            if (interfaceName != PLAYER_IFACE) return
            val raw = if (value is Variant<*>) value.value else value
            when (propertyName) {
                "LoopStatus" -> {
                    val mode = (raw as? String)?.let(MprisLoopStatus::fromDbus) ?: return
                    dispatch { core.setRepeat(mode.repeatMode) }
                }
                "Shuffle" -> {
                    val on = raw as? Boolean ?: return
                    dispatch { core.setShuffle(on) }
                }
                "Volume" -> {
                    val level = (raw as? Number)?.toFloat()?.coerceIn(0f, 1f) ?: return
                    dispatch {
                        val pct = (level * 100f).roundToInt().coerceIn(0, 100)
                        when {
                            core.nowPlaying.value.remote != null -> if (core.remoteVolume.value != null) core.setRemoteVolume(pct)
                            core.cast.active.value != null -> if (core.cast.volume.value != null) core.cast.setVolume(pct)
                            else -> onSetVolume(level)
                        }
                    }
                }
            }
        }

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = when (interfaceName) {
            ROOT_IFACE -> rootProperties()
            PLAYER_IFACE -> snapshot.copy(positionUs = livePositionMs(core.nowPlaying.value) * 1000L).toPlayerProperties()
            else -> emptyMap()
        }
    }

    init {
        connection.exportObject(OBJECT_PATH, exported)
        connection.requestBusName(BUS_NAME)
        watchJob = core.scope.launch {
            core.nowPlaying.collect { now ->
                onStateChanged(now)
            }
        }
        volumeJob = core.scope.launch {
            combine(core.cast.active, core.cast.volume, core.remoteVolume) { target, castVol, remoteVol ->
                Triple(target?.id, castVol, remoteVol)
            }.collect {
                publishSnapshot(core.nowPlaying.value)
            }
        }
    }

    fun updateVolume() {
        publishSnapshot(core.nowPlaying.value)
    }

    private fun onStateChanged(now: NowPlaying) {
        val prevTrackId = snapshot.metadata?.trackId
        val nextTrackId = now.current?.id?.let(MprisSnapshot::trackPath)
        val nowMs = System.currentTimeMillis()
        val expectedMs = if (snapshot.playbackStatus == MprisPlaybackStatus.PLAYING) lastPosMs + (nowMs - lastPosAtMs) else lastPosMs
        val jumped = prevTrackId == nextTrackId && nextTrackId != null && abs(now.positionMs - expectedMs) > 1_500L
        lastPosMs = now.positionMs
        lastPosAtMs = nowMs
        publishSnapshot(now)
        if (jumped) emitSeeked(now.positionMs.coerceAtLeast(0L) * 1000L)
        now.current?.let { song -> song.coverArt?.let { ensureCoverCached(it, core.serverIdOf(song.id)) } }
    }

    private fun publishSnapshot(now: NowPlaying) {
        val next = buildSnapshot(now)
        val changed = next.diffProperties(snapshot)
        snapshot = next
        if (changed.isNotEmpty()) {
            runCatching {
                connection.sendMessage(Properties.PropertiesChanged(OBJECT_PATH, PLAYER_IFACE, changed, emptyList()))
            }
        }
    }

    private fun emitSeeked(positionUs: Long) {
        runCatching { connection.sendMessage(MprisPlayer.Seeked(OBJECT_PATH, positionUs)) }
    }

    private fun currentSnapshot(): MprisSnapshot = buildSnapshot(core.nowPlaying.value)

    private fun buildSnapshot(now: NowPlaying): MprisSnapshot {
        val device = core.cast.active.value?.name ?: now.remoteDeviceName
        val artUrl = now.current?.let { song -> song.coverArt?.let { cachedCoverUri(it, core.serverIdOf(song.id)) } }
        val volume = resolveMprisVolume(
            isRemote = now.remote != null,
            remoteVolume = core.remoteVolume.value,
            isCasting = core.cast.active.value != null,
            castVolume = core.cast.volume.value,
            localVolume = getVolume(),
        )
        return MprisSnapshot.from(now, volume, artUrl, device)
    }

    private fun livePositionMs(now: NowPlaying): Long =
        (now.remote?.positionNow() ?: core.player.positionNow()).coerceAtLeast(0L)

    private fun cachedCoverUri(coverArt: String, serverId: String?): String? {
        core.downloads.coverPath(coverArt, serverId)?.let { path ->
            val file = File(path)
            if (file.isFile) return file.toURI().toString()
        }
        val cached = coverFile(core.coverCacheKey(coverArt, serverId))
        return if (cached.isFile) cached.toURI().toString() else null
    }

    private fun ensureCoverCached(coverArt: String, serverId: String?) {
        if (cachedCoverUri(coverArt, serverId) != null) return
        val cacheKey = core.coverCacheKey(coverArt, serverId)
        if (!pendingCovers.add(cacheKey)) return
        val url = core.coverUrl(coverArt, 600, serverId) ?: run { pendingCovers.remove(cacheKey); return }
        val headers = core.coverAuthHeaders(coverArt, serverId)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                coverCacheDir.mkdirs()
                val target = coverFile(cacheKey)
                val part = File(coverCacheDir, "${target.name}.part")
                val reqBuilder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                val response = http.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofByteArray())
                val contentType = response.headers().firstValue("Content-Type").orElse("")
                if (response.statusCode() in 200..299 && contentType.startsWith("image")) {
                    part.writeBytes(response.body())
                    part.renameTo(target)
                }
                if (target.isFile && core.nowPlaying.value.current?.coverArt == coverArt) {
                    core.scope.launch { publishSnapshot(core.nowPlaying.value) }
                }
            } catch (_: Throwable) {
                // Best-effort cover art caching; MPRIS still works without artUrl.
            } finally {
                pendingCovers.remove(cacheKey)
            }
        }
    }

    private fun coverFile(coverArt: String): File {
        val safe = coverArt.map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")
        return File(coverCacheDir, "$safe.img")
    }

    private fun dispatch(block: () -> Unit) {
        core.scope.launch { runCatching(block) }
    }

    private fun rootProperties(): Map<String, Variant<*>> = mapOf(
        "CanQuit" to Variant(true),
        "CanRaise" to Variant(true),
        "HasTrackList" to Variant(false),
        "Identity" to Variant("Groove"),
        "DesktopEntry" to Variant("dev.filippo.groove"),
        "SupportedUriSchemes" to Variant(emptyList<String>(), "as"),
        "SupportedMimeTypes" to Variant(emptyList<String>(), "as"),
    )

    override fun close() {
        watchJob?.cancel()
        volumeJob?.cancel()
        runCatching { connection.releaseBusName(BUS_NAME) }
        runCatching { connection.unExportObject(OBJECT_PATH) }
        runCatching { connection.disconnect() }
    }

    companion object {
        const val BUS_NAME = "org.mpris.MediaPlayer2.groove"
        const val OBJECT_PATH = "/org/mpris/MediaPlayer2"
        const val ROOT_IFACE = "org.mpris.MediaPlayer2"
        const val PLAYER_IFACE = "org.mpris.MediaPlayer2.Player"

        fun start(
            core: GrooveCore,
            coverCacheDir: File,
            getVolume: () -> Float,
            onSetVolume: (Float) -> Unit,
            onRaise: () -> Unit,
            onQuit: () -> Unit,
        ): MprisService? = runCatching {
            val conn = DBusConnectionBuilder.forSessionBus().withShared(false).build()
            try {
                MprisService(conn, core, coverCacheDir, getVolume, onSetVolume, onRaise, onQuit)
            } catch (e: Throwable) {
                runCatching { conn.disconnect() }
                throw e
            }
        }.getOrNull()
    }
}
