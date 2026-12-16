package dev.filippo.groove.desktop

import com.sun.jna.Pointer
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Plays the queue through libmpv. mpv's own playlist only ever holds the current song and the next one,
 * so it can prefetch and play gaplessly; the queue itself stays here. All commands run on one thread.
 */
class MpvEngine(options: Map<String, String> = emptyMap()) : AudioEngine {
    private val mpv = Mpv.load()
    // mpv 0.38 (client API 2.3) inserted an index argument before loadfile options; Ubuntu 24.04 ships 0.37 (API 2.2).
    private val loadfileTakesIndex: Boolean = mpv.mpv_client_api_version().toLong() >= API_LOADFILE_INDEX
    private val handle: Pointer = mpv.mpv_create() ?: error("mpv_create failed")
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "mpv").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + thread.asCoroutineDispatcher())

    private var items: List<EngineItem> = emptyList()
    private var repeat = RepeatMode.OFF
    private var currentEntry = -1L
    private var nextEntry = -1L
    private var nextIndex = -1
    private var nextUrl: String? = null
    private var nextHeaders: Map<String, String> = emptyMap()
    private var loaded = false
    private var ended = false
    private var paused = true
    private var waiting = false
    @Volatile private var running = true
    private val events: Thread

    private val _state = MutableStateFlow(EngineState())
    override fun setListener(listener: EngineListener) {
        scope.launch { _state.collect { listener.onStateChanged(it) } }
    }

    init {
        mapOf(
            "video" to "no", "audio-display" to "no", "idle" to "yes", "keep-open" to "no",
            "terminal" to "no", "config" to "no", "load-scripts" to "no", "ytdl" to "no",
            "input-default-bindings" to "no", "media-controls" to "no",
            "gapless-audio" to "weak", "prefetch-playlist" to "yes", "cache" to "yes",
            "audio-client-name" to "Groove",
        ).plus(options).forEach { (k, v) -> mpv.mpv_set_option_string(handle, k, v) }
        check(mpv.mpv_initialize(handle) >= 0) { "mpv_initialize failed" }
        mpv.mpv_observe_property(handle, 1, "pause", Mpv.FORMAT_FLAG)
        mpv.mpv_observe_property(handle, 2, "paused-for-cache", Mpv.FORMAT_FLAG)
        events = Thread(::eventLoop, "mpv-events").apply { isDaemon = true; start() }
        scope.launch {
            while (true) {
                delay(500)
                if (_state.value.index >= 0 && loaded && !ended) {
                    val position = property("time-pos")?.toDoubleOrNull()
                    val duration = property("duration")?.toDoubleOrNull()
                    _state.update {
                        it.copy(
                            positionMs = position?.let { p -> (p * 1000).toLong().coerceAtLeast(0) } ?: it.positionMs,
                            durationMs = duration?.takeIf { d -> d > 0 }?.let { d -> (d * 1000).toLong() } ?: it.durationMs,
                        )
                    }
                }
            }
        }
    }

    private fun eventLoop() {
        while (running) {
            val event = mpv.mpv_wait_event(handle, -1.0) ?: continue
            val id = event.getInt(0)
            val data = event.getPointer(16)
            when (id) {
                Mpv.EVENT_SHUTDOWN -> return
                Mpv.EVENT_START_FILE -> if (data != null) {
                    val entry = data.getLong(0)
                    scope.launch { started(entry) }
                }
                Mpv.EVENT_FILE_LOADED -> scope.launch { loaded = true; publish() }
                Mpv.EVENT_END_FILE -> if (data != null) {
                    val reason = data.getInt(0)
                    val entry = data.getLong(8)
                    scope.launch { finished(entry, reason) }
                }
                Mpv.EVENT_PROPERTY_CHANGE -> if (data != null) {
                    val name = data.getPointer(0)?.getString(0) ?: continue
                    val value = data.getInt(8) == Mpv.FORMAT_FLAG && data.getPointer(16)?.getInt(0) == 1
                    scope.launch {
                        when (name) {
                            "pause" -> paused = value
                            "paused-for-cache" -> waiting = value
                        }
                        publish()
                    }
                }
            }
        }
    }

    private fun publish() {
        _state.update { it.copy(playing = !paused && !ended && it.index >= 0, buffering = !ended && (!loaded || waiting)) }
    }

    /** Output volume, 0..1. */
    fun setVolume(level: Float) {
        scope.launch { mpv.mpv_set_property_string(handle, "volume", (level.coerceIn(0f, 1f) * 100).toString()) }
    }

    /** ReplayGain mode: "no", "track", or "album". */
    fun setReplayGain(mode: String) {
        scope.launch { mpv.mpv_set_property_string(handle, "replaygain", mode) }
    }

    private fun command(vararg args: String) = mpv.mpv_command(handle, arrayOf(*args, null))

    private fun property(name: String): String? {
        val p = mpv.mpv_get_property_string(handle, name) ?: return null
        return try { p.getString(0) } finally { mpv.mpv_free(p) }
    }

    private fun entries(): List<Long> {
        val count = property("playlist/count")?.toIntOrNull() ?: 0
        return (0 until count).mapNotNull { property("playlist/$it/id")?.toLongOrNull() }
    }

    private fun remove(entry: Long) {
        val i = entries().indexOf(entry)
        if (i >= 0) command("playlist-remove", "$i")
    }

    private fun mpvQuote(value: String): String = "%${value.encodeToByteArray().size}%$value"

    private fun escapeListItem(value: String): String = value.replace("\\", "\\\\").replace(",", "\\,")

    private fun loadOptions(item: EngineItem, positionMs: Long = 0): String = buildList {
        if (positionMs > 0) add("start=${positionMs / 1000.0}")
        if (item.headers.isNotEmpty()) {
            val fields = item.headers.entries.joinToString(",") { (k, v) -> escapeListItem("$k: $v") }
            add("http-header-fields=${mpvQuote(fields)}")
        }
    }.joinToString(",")

    private fun loadFile(url: String, mode: String, options: String) =
        command(*loadfileArgs(url, mode, options, loadfileTakesIndex))

    private fun start(index: Int, positionMs: Long, play: Boolean) {
        val item = items.getOrNull(index) ?: return
        _state.value = EngineState(index = index, positionMs = positionMs, durationMs = item.durationMs, playing = false, buffering = true)
        loaded = false
        ended = false
        nextEntry = -1
        nextUrl = null
        nextHeaders = emptyMap()
        mpv.mpv_set_property_string(handle, "pause", if (play) "no" else "yes")
        paused = !play
        loadFile(item.url, "replace", loadOptions(item, positionMs))
        currentEntry = entries().lastOrNull() ?: -1
        queueNext()
        publish()
    }

    /** Puts the song after the current one into mpv's playlist so it's prefetched and joined without a gap. */
    private fun queueNext() {
        val index = _state.value.index
        if (index < 0 || ended) return
        val wanted = when {
            repeat == RepeatMode.ONE -> index
            index + 1 < items.size -> index + 1
            repeat == RepeatMode.ALL && items.isNotEmpty() -> 0
            else -> -1
        }
        val next = items.getOrNull(wanted)
        val url = next?.url
        val headers = next?.headers.orEmpty()
        val currentHeaders = items.getOrNull(index)?.headers.orEmpty()
        if (nextEntry >= 0 && url == nextUrl && headers == nextHeaders && wanted == nextIndex) return
        if (nextEntry >= 0) remove(nextEntry)
        nextEntry = -1
        nextIndex = wanted
        nextUrl = url
        nextHeaders = headers
        // mpv prefetches appended entries with the active file's headers; defer cross-header switches until EOF.
        if (next == null || url == null || headers != currentHeaders) return
        loadFile(url, "append", loadOptions(next))
        nextEntry = entries().lastOrNull()?.takeIf { it != currentEntry } ?: -1
    }

    private fun started(entry: Long) {
        if (entry != nextEntry || nextIndex < 0) return
        val item = items.getOrNull(nextIndex)
        currentEntry = entry
        nextEntry = -1
        nextUrl = null
        nextHeaders = emptyMap()
        loaded = false
        _state.update { it.copy(index = nextIndex, positionMs = 0, durationMs = item?.durationMs ?: 0) }
        entries().filter { it != currentEntry }.forEach(::remove)
        queueNext()
        publish()
    }

    private fun finished(entry: Long, reason: Int) {
        if (entry != currentEntry || nextEntry >= 0) return
        if (reason != Mpv.END_EOF && reason != Mpv.END_ERROR) return
        if (nextIndex >= 0 && nextIndex in items.indices) {
            start(nextIndex, 0, play = !paused)
            return
        }
        ended = true
        _state.update { it.copy(positionMs = it.durationMs) }
        publish()
    }

    override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        scope.launch {
            this@MpvEngine.items = items
            start(startIndex, startPositionMs, playWhenReady)
        }
    }

    override fun play() {
        scope.launch {
            val s = _state.value
            when {
                s.index < 0 -> Unit
                ended -> start(s.index, if (s.positionMs >= s.durationMs) 0 else s.positionMs, play = true)
                else -> { mpv.mpv_set_property_string(handle, "pause", "no"); paused = false; publish() }
            }
        }
    }

    override fun pause() {
        scope.launch { mpv.mpv_set_property_string(handle, "pause", "yes"); paused = true; publish() }
    }

    override fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        scope.launch {
            val s = _state.value
            when {
                s.index < 0 -> Unit
                ended || !loaded -> start(s.index, target, play = !paused && !ended)
                else -> command("seek", "${target / 1000.0}", "absolute")
            }
            _state.update { it.copy(positionMs = target) }
        }
    }

    override fun skipTo(index: Int) { scope.launch { start(index, 0, play = true) } }

    override fun addItems(items: List<EngineItem>) {
        scope.launch {
            val s = _state.value
            this@MpvEngine.items = this@MpvEngine.items + items
            if (ended && s.index + 1 < this@MpvEngine.items.size) start(s.index + 1, 0, play = true) else queueNext()
        }
    }

    override fun replaceQueue(items: List<EngineItem>, index: Int) {
        scope.launch {
            this@MpvEngine.items = items
            _state.update { it.copy(index = index) }
            queueNext()
        }
    }

    override fun setRepeat(mode: Int) { scope.launch { repeat = mode; queueNext() } }

    fun release() {
        running = false
        scope.cancel()
        thread.shutdown()
        thread.awaitTermination(2, TimeUnit.SECONDS)
        runCatching {
            command("quit")
            events.join(2_000)
            mpv.mpv_terminate_destroy(handle)
        }
    }

    internal companion object {
        const val API_LOADFILE_INDEX = (2L shl 16) or 3L

        fun loadfileArgs(url: String, mode: String, options: String, takesIndex: Boolean): Array<String> = when {
            options.isEmpty() -> arrayOf("loadfile", url, mode)
            takesIndex -> arrayOf("loadfile", url, mode, "-1", options)
            else -> arrayOf("loadfile", url, mode, options)
        }
    }
}
