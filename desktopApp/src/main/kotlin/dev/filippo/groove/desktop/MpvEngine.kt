package dev.filippo.groove.desktop

import com.sun.jna.Pointer
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.Crossfade
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Plays the queue through libmpv. When crossfade is off, mpv's playlist holds the current and next track
 * for gapless playback; when crossfade is enabled, a second deck mixes the transition with an equal-power curve.
 */
class MpvEngine(private val options: Map<String, String> = emptyMap()) : AudioEngine {
    private val mpv = Mpv.load()
    // mpv 0.38 (client API 2.3) inserted an index argument before loadfile options; Ubuntu 24.04 ships 0.37 (API 2.2).
    private val loadfileTakesIndex: Boolean = mpv.mpv_client_api_version().toLong() >= API_LOADFILE_INDEX
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "mpv").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + thread.asCoroutineDispatcher())
    private val deckIds = AtomicInteger(0)

    private inner class Deck(val id: Int, val handle: Pointer) {
        @Volatile var alive = true
        val events: Thread = Thread({ eventLoop(this) }, "mpv-events-$id").apply { isDaemon = true; start() }

        fun destroy() {
            if (!alive) return
            alive = false
            runCatching {
                mpv.mpv_command(handle, arrayOf("quit", null))
                events.join(1_500)
                mpv.mpv_terminate_destroy(handle)
            }
        }
    }

    @Volatile private var running = true
    private var baseVolume = 1f
    private var replayGainMode = "no"
    private var audioDevice = "auto"
    private var audioExclusive = false
    private var crossfadeMs = 0L
    private lateinit var activeDeck: Deck
    private var outgoingDeck: Deck? = null
    private var fadeJob: Job? = null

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

    private val _state = MutableStateFlow(EngineState())
    override fun setListener(listener: EngineListener) {
        scope.launch { _state.collect { listener.onStateChanged(it) } }
    }

    private fun createDeck(initialVolume: Float): Deck {
        val handle = mpv.mpv_create() ?: error("mpv_create failed")
        mapOf(
            "video" to "no", "audio-display" to "no", "idle" to "yes", "keep-open" to "no",
            "terminal" to "no", "config" to "no", "load-scripts" to "no", "ytdl" to "no",
            "input-default-bindings" to "no", "media-controls" to "no",
            "gapless-audio" to "weak", "prefetch-playlist" to "yes", "cache" to "yes",
            "audio-client-name" to "Groove",
            "volume" to (initialVolume.coerceIn(0f, 1f) * 100f).toString(),
            "replaygain" to replayGainMode,
            "audio-device" to audioDevice,
            "audio-exclusive" to if (audioExclusive) "yes" else "no",
        ).plus(options).forEach { (k, v) -> mpv.mpv_set_option_string(handle, k, v) }
        check(mpv.mpv_initialize(handle) >= 0) { "mpv_initialize failed" }
        mpv.mpv_observe_property(handle, 1, "pause", Mpv.FORMAT_FLAG)
        mpv.mpv_observe_property(handle, 2, "paused-for-cache", Mpv.FORMAT_FLAG)
        return Deck(deckIds.incrementAndGet(), handle)
    }

    init {
        activeDeck = createDeck(initialVolume = baseVolume)
        scope.launch {
            while (true) {
                delay(if (crossfadeMs > 0L && !paused && loaded && !ended) 200 else 500)
                if (_state.value.index >= 0 && loaded && !ended) {
                    val position = property("time-pos")?.toDoubleOrNull()
                    val duration = property("duration")?.toDoubleOrNull()
                    val posMs = position?.let { p -> (p * 1000).toLong().coerceAtLeast(0) } ?: _state.value.positionMs
                    val durMs = duration?.takeIf { d -> d > 0 }?.let { d -> (d * 1000).toLong() } ?: _state.value.durationMs
                    _state.update { it.copy(positionMs = posMs, durationMs = durMs) }
                    checkCrossfadeTrigger(posMs, durMs)
                }
            }
        }
    }

    private fun eventLoop(deck: Deck) {
        while (running && deck.alive) {
            val event = mpv.mpv_wait_event(deck.handle, -1.0) ?: continue
            val id = event.getInt(0)
            val data = event.getPointer(16)
            when (id) {
                Mpv.EVENT_SHUTDOWN -> return
                Mpv.EVENT_START_FILE -> if (data != null) {
                    val entry = data.getLong(0)
                    scope.launch { if (deck === activeDeck) started(entry) }
                }
                Mpv.EVENT_FILE_LOADED -> scope.launch {
                    if (deck === activeDeck) {
                        loaded = true
                        publish()
                    }
                }
                Mpv.EVENT_END_FILE -> if (data != null) {
                    val reason = data.getInt(0)
                    val entry = data.getLong(8)
                    scope.launch { if (deck === activeDeck) finished(entry, reason) }
                }
                Mpv.EVENT_PROPERTY_CHANGE -> if (data != null) {
                    val name = data.getPointer(0)?.getString(0) ?: continue
                    val value = data.getInt(8) == Mpv.FORMAT_FLAG && data.getPointer(16)?.getInt(0) == 1
                    scope.launch {
                        if (deck !== activeDeck) return@launch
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
        scope.launch {
            baseVolume = level.coerceIn(0f, 1f)
            if (outgoingDeck == null) {
                mpv.mpv_set_property_string(activeDeck.handle, "volume", (baseVolume * 100f).toString())
            }
        }
    }

    /** ReplayGain mode: "no", "track", or "album". */
    fun setReplayGain(mode: String) {
        scope.launch {
            replayGainMode = mode
            mpv.mpv_set_property_string(activeDeck.handle, "replaygain", mode)
        }
    }

    /** Selects an mpv audio output device (e.g. "auto", "wasapi/...", "pipewire/..."). */
    fun setAudioDevice(deviceId: String) {
        val clean = deviceId.trim().ifEmpty { "auto" }
        scope.launch {
            audioDevice = clean
            mpv.mpv_set_property_string(activeDeck.handle, "audio-device", clean)
        }
    }

    /** Enables or disables WASAPI/ALSA exclusive audio output mode. */
    fun setAudioExclusive(enabled: Boolean) {
        scope.launch {
            audioExclusive = enabled
            mpv.mpv_set_property_string(activeDeck.handle, "audio-exclusive", if (enabled) "yes" else "no")
        }
    }

    /** Returns available mpv audio output devices, always starting with System default ("auto"). */
    fun listAudioDevices(): List<dev.filippo.groove.player.AudioOutputDevice> {
        val raw = runCatching {
            thread.submit<String?> { property("audio-device-list") }.get(1, TimeUnit.SECONDS)
        }.getOrNull()
        return parseAudioDevicesJson(raw)
    }

    override fun setCrossfadeMs(durationMs: Long) {
        scope.launch {
            val prev = crossfadeMs
            crossfadeMs = durationMs.coerceAtLeast(0L)
            if (crossfadeMs == 0L) cancelCrossfade()
            if ((prev == 0L) != (crossfadeMs == 0L)) queueNext()
        }
    }

    private fun checkCrossfadeTrigger(posMs: Long, durMs: Long) {
        if (crossfadeMs <= 0L || outgoingDeck != null || paused || ended) return
        val idx = _state.value.index
        if (!Crossfade.shouldTrigger(posMs, durMs, crossfadeMs, idx, items.size, repeat)) return
        val nextIdx = Crossfade.nextIndex(idx, items.size, repeat)
        val effective = Crossfade.effectiveMs(crossfadeMs, durMs)
        if (nextIdx >= 0 && effective > 0L) {
            startCrossfade(nextIdx, minOf(effective, (durMs - posMs).coerceAtLeast(500L)))
        }
    }

    private fun startCrossfade(nextIdx: Int, durationMs: Long) {
        cancelCrossfade()
        val prev = activeDeck
        val next = createDeck(initialVolume = 0f)
        outgoingDeck = prev
        activeDeck = next
        start(nextIdx, 0, play = true, keepFade = true)
        val fadeLen = durationMs.coerceAtLeast(500L)
        fadeJob = scope.launch {
            val triggeredAt = System.nanoTime()
            while (!loaded && (System.nanoTime() - triggeredAt) / 1_000_000L < 1_200L) {
                delay(30)
            }
            val startedAt = System.nanoTime()
            while (outgoingDeck === prev) {
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
                val progress = (elapsedMs.toFloat() / fadeLen).coerceIn(0f, 1f)
                if (progress >= 1f) break
                mpv.mpv_set_property_string(prev.handle, "volume", (baseVolume * Crossfade.outgoingGain(progress) * 100f).toString())
                mpv.mpv_set_property_string(activeDeck.handle, "volume", (baseVolume * Crossfade.incomingGain(progress) * 100f).toString())
                delay(33)
            }
            cancelCrossfade()
        }
    }

    private fun cancelCrossfade() {
        fadeJob?.cancel()
        fadeJob = null
        outgoingDeck?.let { out ->
            outgoingDeck = null
            // Terminate off the command loop so the outgoing event thread can wind down without stalling audio commands.
            Thread({ out.destroy() }, "mpv-cleanup-${out.id}").apply { isDaemon = true; start() }
        }
        mpv.mpv_set_property_string(activeDeck.handle, "volume", (baseVolume * 100f).toString())
    }

    private fun command(vararg args: String) = mpv.mpv_command(activeDeck.handle, arrayOf(*args, null))

    private fun property(name: String): String? {
        val p = mpv.mpv_get_property_string(activeDeck.handle, name) ?: return null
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

    private fun start(index: Int, positionMs: Long, play: Boolean, keepFade: Boolean = false) {
        if (!keepFade) cancelCrossfade()
        val item = items.getOrNull(index) ?: return
        _state.value = EngineState(index = index, positionMs = positionMs, durationMs = item.durationMs, playing = false, buffering = true)
        loaded = false
        ended = false
        nextEntry = -1
        nextUrl = null
        nextHeaders = emptyMap()
        mpv.mpv_set_property_string(activeDeck.handle, "pause", if (play) "no" else "yes")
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
        // When crossfade is enabled, defer transitions to the dual-deck crossfader instead of mpv gapless append.
        if (crossfadeMs > 0L && repeat != RepeatMode.ONE) {
            if (nextEntry >= 0) remove(nextEntry)
            nextEntry = -1
            nextIndex = wanted
            nextUrl = url
            nextHeaders = headers
            return
        }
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
                else -> { mpv.mpv_set_property_string(activeDeck.handle, "pause", "no"); paused = false; publish() }
            }
        }
    }

    override fun pause() {
        scope.launch {
            cancelCrossfade()
            mpv.mpv_set_property_string(activeDeck.handle, "pause", "yes")
            paused = true
            publish()
        }
    }

    override fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        scope.launch {
            cancelCrossfade()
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
        fadeJob?.cancel()
        scope.cancel()
        thread.shutdown()
        thread.awaitTermination(2, TimeUnit.SECONDS)
        outgoingDeck?.destroy()
        outgoingDeck = null
        activeDeck.destroy()
    }

    internal companion object {
        const val API_LOADFILE_INDEX = (2L shl 16) or 3L

        fun loadfileArgs(url: String, mode: String, options: String, takesIndex: Boolean): Array<String> = when {
            options.isEmpty() -> arrayOf("loadfile", url, mode)
            takesIndex -> arrayOf("loadfile", url, mode, "-1", options)
            else -> arrayOf("loadfile", url, mode, options)
        }

        fun parseAudioDevicesJson(raw: String?): List<dev.filippo.groove.player.AudioOutputDevice> {
            val fallback = listOf(dev.filippo.groove.player.AudioOutputDevice("auto", "System default"))
            if (raw.isNullOrBlank()) return fallback
            val deduped = linkedMapOf<String, dev.filippo.groove.player.AudioOutputDevice>()
            deduped["auto"] = dev.filippo.groove.player.AudioOutputDevice("auto", "System default")
            val objects = mutableListOf<String>()
            var depth = 0
            var start = -1
            var inStr = false
            var escaped = false
            for (i in raw.indices) {
                val c = raw[i]
                if (inStr) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> {
                            if (depth == 0) start = i
                            depth++
                        }
                        '}' -> {
                            depth--
                            if (depth == 0 && start >= 0) {
                                objects += raw.substring(start, i + 1)
                                start = -1
                            }
                        }
                    }
                }
            }
            fun field(obj: String, key: String): String? {
                val m = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(obj) ?: return null
                return m.groupValues[1]
                    .replace("""\"""", "\"")
                    .replace("""\\""", "\\")
                    .replace("""\/""", "/")
            }
            for (obj in objects) {
                val id = field(obj, "name")?.takeIf { it.isNotBlank() } ?: continue
                val desc = field(obj, "description").orEmpty().trim()
                val label = if (id == "auto") "System default" else desc.ifEmpty { id }
                deduped[id] = dev.filippo.groove.player.AudioOutputDevice(id, label)
            }
            return deduped.values.toList()
        }
    }
}
