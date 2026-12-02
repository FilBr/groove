package dev.filippo.groove.cast

import dev.filippo.groove.subsonic.redact
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Clock

/**
 * Plays straight on a DLNA renderer through the in-app relay. The renderer holds one song (plus the next, for gapless);
 * the queue stays here. Some renderers (e.g. Yamaha) can't seek in an HTTP stream, so seeking, resuming and starting
 * mid-song load a stream that begins at that point.
 */
internal class DlnaEngine(
    private val control: DlnaControl,
    /** The link the renderer fetches an item from, starting at the given second. */
    private val urlOf: suspend (EngineItem, Int) -> String,
    override val target: CastTarget,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit,
) : CastEngine {
    private var listener: EngineListener? = null
    private var items: List<EngineItem> = emptyList()
    private var state = EngineState()
    private var reportedAt = 0L
    private var repeat = RepeatMode.OFF
    /** Loaded paused: the renderer is only told on play. */
    private var pending: Pair<Int, Long>? = null
    /** Index of the song loaded on the renderer. */
    private var current = -1
    /** Where in the song the renderer's stream starts; its own position counts from there. */
    private var streamStartMs = 0L
    /** Index handed over with SetNextAVTransportURI. */
    private var nextQueued: Int? = null
    private var nextSupported = true
    private var lastPosition = 0L
    private var stoppedPolls = 0
    private var endedAtLast = false
    private var quietUntil = 0L
    private var polls = 0
    private val lock = Mutex()
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    /** A command has gone through, so later errors aren't about reaching the speaker at all. */
    var reached = false
        private set
    private val worker: Job
    private val poller: Job

    init {
        worker = scope.launch {
            for (command in commands) runCatching { lock.withLock { command() } }
                .onSuccess { reached = true }
                .onFailure { onError(redact(it.message) ?: "${target.name} didn't respond") }
        }
        poller = scope.launch {
            while (true) {
                delay(1_000)
                if (now() >= quietUntil) runCatching { lock.withLock { poll() } }
            }
        }
    }

    private fun send(block: suspend () -> Unit) {
        quietUntil = now() + 1_500
        commands.trySend(block)
    }

    private fun report(update: EngineState) {
        state = update
        reportedAt = now()
        listener?.onStateChanged(update)
    }

    private suspend fun poll() {
        if (polls++ % 3 == 0 && control.hasVolume) speakerVolume.reported(runCatching { control.volume() }.getOrNull())
        if (current !in items.indices || pending != null) return
        val transport = control.transportState()
        val p = control.position()
        val next = nextQueued
        if (next != null && next != current && songIdOf(p.trackUri) == items.getOrNull(next)?.id) {
            current = next
            nextQueued = null
            lastPosition = 0
            queueNext()
        }
        if (songIdOf(p.trackUri) == items[current].id) streamStartMs = streamStartOf(p.trackUri)
        val duration = items[current].durationMs.takeIf { it > 0 } ?: p.durationMs?.let { it + streamStartMs } ?: 0
        when (transport) {
            "STOPPED", "NO_MEDIA_PRESENT" -> {
                val ended = state.playing && duration > 0 && lastPosition > duration - 5_000
                if (ended && ++stoppedPolls >= 2) {
                    stoppedPolls = 0
                    val n = nextIndex(current)
                    if (n != null) load(n, 0) else {
                        endedAtLast = true
                        report(EngineState(current, duration, duration, playing = false))
                    }
                } else if (!ended) report(state.copy(index = current, playing = false, buffering = false))
                return
            }
        }
        stoppedPolls = 0
        val playing = transport == "PLAYING" || transport == "TRANSITIONING"
        val reported = p.positionMs?.let { it + streamStartMs } ?: state.positionMs
        lastPosition = reported
        // Some renderers report whole seconds: keep the running position unless it's clearly off.
        val running = state.positionMs + if (state.playing) now() - reportedAt else 0
        val position = if (playing && current == state.index && abs(reported - running) < 1_500) running else reported
        if (now() < quietUntil) return
        report(EngineState(current, position, duration, playing, buffering = transport == "TRANSITIONING"))
    }

    private fun streamStartOf(url: String?) = url?.let { Regex("[?&]t=(\\d+)").find(it) }?.groupValues?.get(1)?.toLongOrNull()?.times(1000) ?: 0

    private fun nextIndex(index: Int): Int? = when {
        repeat == RepeatMode.ONE -> index
        index + 1 in items.indices -> index + 1
        repeat == RepeatMode.ALL && items.isNotEmpty() -> 0
        else -> null
    }

    private suspend fun queueNext() {
        if (!nextSupported || repeat == RepeatMode.ONE) return
        val n = nextIndex(current) ?: return
        runCatching { control.setNext(items[n], urlOf(items[n], 0)) }
            .onSuccess { nextQueued = n }
            .onFailure { nextSupported = false }
    }

    /** Plays [index] from [positionMs]; past the first seconds, from a stream that starts there. */
    private suspend fun load(index: Int, positionMs: Long) {
        val item = items[index]
        val offsetSeconds = if (positionMs > 1_500) (positionMs / 1000).toInt() else 0
        current = index
        nextQueued = null
        endedAtLast = false
        streamStartMs = offsetSeconds * 1000L
        lastPosition = streamStartMs
        val url = urlOf(item, offsetSeconds)
        val shown = if (offsetSeconds > 0) item.copy(suffix = "mp3", durationMs = (item.durationMs - streamStartMs).coerceAtLeast(0)) else item
        control.setUri(shown, url)
        control.play()
        if (offsetSeconds > 0) println("GrooveCast ${target.name} playing from ${offsetSeconds}s")
        report(EngineState(index, streamStartMs, item.durationMs, playing = true, buffering = true))
        queueNext()
        quietUntil = now() + 1_000
    }

    override fun setListener(listener: EngineListener) {
        this.listener = listener
    }

    override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        this.items = items
        current = startIndex
        report(EngineState(startIndex, startPositionMs, items[startIndex].durationMs, playWhenReady, buffering = playWhenReady))
        if (playWhenReady) {
            pending = null
            send { load(startIndex, startPositionMs) }
        } else {
            pending = startIndex to startPositionMs
            send { runCatching { pauseIfPlaying() } }
        }
    }

    override fun adopt(items: List<EngineItem>, index: Int, playing: Boolean) {
        this.items = items
        current = index
        pending = null
        report(EngineState(index, 0, items[index].durationMs, playing))
        send { queueNext() }
    }

    override fun play() {
        // The renderer restarts a paused HTTP stream from 0, so resuming reloads from where it stopped.
        val start = pending ?: if (endedAtLast) current to 0L else current to state.positionMs
        pending = null
        report(state.copy(playing = true))
        send { load(start.first, start.second) }
    }

    override fun pause() {
        report(state.copy(playing = false))
        if (pending != null) return
        send { pauseIfPlaying() }
    }

    /** The Yamaha treats Pause on a paused stream as resume, so only a playing renderer is paused. */
    private suspend fun pauseIfPlaying() {
        if (control.transportState() in setOf("PLAYING", "TRANSITIONING")) control.pause()
    }

    override fun seekTo(positionMs: Long) {
        report(state.copy(positionMs = positionMs))
        pending?.let { pending = it.first to positionMs; return }
        if (!state.playing) { pending = current to positionMs; send { runCatching { pauseIfPlaying() } }; return }
        send { load(current, positionMs) }
    }

    override fun skipTo(index: Int) {
        if (index !in items.indices) return
        pending = null
        report(EngineState(index, 0, items[index].durationMs, playing = true, buffering = true))
        send { load(index, 0) }
    }

    override fun addItems(items: List<EngineItem>) {
        val resume = endedAtLast && current == this.items.lastIndex
        this.items += items
        if (pending != null) return
        send { if (resume) load(current + 1, 0) else if (nextQueued == null) queueNext() }
    }

    override fun replaceQueue(items: List<EngineItem>, index: Int) {
        this.items = items
        current = index
        report(state.copy(index = index))
        if (pending != null) { pending = index to state.positionMs; return }
        send { nextQueued = null; queueNext() }
    }

    override fun setRepeat(mode: Int) {
        repeat = mode
        send { nextQueued = null; queueNext() }
    }

    private val speakerVolume = SpeakerVolume(scope) { percent -> control.setVolume(percent) }
    override val volume = speakerVolume.value

    override fun setVolume(percent: Int) {
        if (control.hasVolume) speakerVolume.set(percent)
    }

    override suspend fun stop(): Long? {
        val stoppedAt = CompletableDeferred<Long?>()
        send {
            try {
                if (pending != null) stoppedAt.complete(pending?.second)
                pauseIfPlaying()
                stoppedAt.complete(control.position().positionMs?.let { it + streamStartMs })
            } finally {
                stoppedAt.complete(null)
            }
        }
        return withTimeoutOrNull(3_000) { stoppedAt.await() }
    }

    override fun release() {
        speakerVolume.close()
        poller.cancel()
        commands.close()
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
