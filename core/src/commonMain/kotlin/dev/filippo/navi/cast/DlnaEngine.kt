package dev.filippo.navi.cast

import dev.filippo.navi.player.EngineItem
import dev.filippo.navi.player.EngineListener
import dev.filippo.navi.player.EngineState
import dev.filippo.navi.player.RepeatMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Clock

/**
 * Plays straight on a DLNA renderer, which streams from Navidrome's plain-http local address. The renderer holds one
 * song (plus the next one, for gapless); the queue stays here.
 */
internal class DlnaEngine(
    private val control: DlnaControl,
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
    private val worker: Job
    private val poller: Job

    init {
        worker = scope.launch {
            for (command in commands) runCatching { lock.withLock { command() } }.onFailure { onError(it.message ?: "${target.name} didn't respond") }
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
        if (next != null && songIdOf(p.trackUri) == items.getOrNull(next)?.id && next != current) {
            current = next
            nextQueued = null
            lastPosition = 0
            queueNext()
        }
        val duration = p.durationMs?.takeIf { it > 0 } ?: items[current].durationMs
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
        val reported = p.positionMs ?: state.positionMs
        lastPosition = reported
        // Some renderers report whole seconds: keep the running position unless it's clearly off.
        val running = state.positionMs + if (state.playing) now() - reportedAt else 0
        val position = if (playing && current == state.index && abs(reported - running) < 1_500) running else reported
        if (now() < quietUntil) return
        report(EngineState(current, position, duration, playing, buffering = transport == "TRANSITIONING"))
    }

    private fun nextIndex(index: Int): Int? = when {
        repeat == RepeatMode.ONE -> index
        index + 1 in items.indices -> index + 1
        repeat == RepeatMode.ALL && items.isNotEmpty() -> 0
        else -> null
    }

    private suspend fun queueNext() {
        if (!nextSupported || repeat == RepeatMode.ONE) return
        val n = nextIndex(current) ?: return
        runCatching { control.setNext(items[n]) }
            .onSuccess { nextQueued = n }
            .onFailure { nextSupported = false }
    }

    /** Starts [index] at [positionMs]. Seeks before Play where the renderer allows it, otherwise mutes until the seek lands. */
    private suspend fun load(index: Int, positionMs: Long) {
        current = index
        nextQueued = null
        endedAtLast = false
        lastPosition = positionMs
        control.setUri(items[index])
        val seekedFirst = positionMs > 1_500 && runCatching { control.seek(positionMs) }.isSuccess
        if (positionMs <= 1_500 || seekedFirst) {
            control.play()
            if (seekedFirst && !landed(positionMs)) {
                println("NaviCast ${target.name} ignored the seek before play; seeking again")
                control.seek(positionMs)
            }
        } else {
            val mute = control.hasVolume && runCatching { !control.muted() }.getOrDefault(false)
            if (mute) runCatching { control.setMute(true) }
            try {
                control.play()
                waitFor { control.transportState() == "PLAYING" }
                control.seek(positionMs)
                if (mute) landed(positionMs)
            } finally {
                if (mute) withContext(NonCancellable) { runCatching { control.setMute(false) } }
            }
            println("NaviCast ${target.name} started at ${positionMs}ms after play, muted=$mute")
        }
        queueNext()
        quietUntil = now() + 1_000
    }

    /** Some renderers restart the song instead of resuming or seeking; puts it back at [positionMs] if so. */
    private suspend fun ensureAt(positionMs: Long, what: String) {
        if (positionMs < 3_000) return
        waitFor { control.transportState() == "PLAYING" }
        delay(500)
        val at = control.position().positionMs ?: return
        if (abs(at - positionMs) < 3_000) return
        println("NaviCast ${target.name} $what landed at ${at}ms instead of ${positionMs}ms; seeking again")
        control.seek(positionMs)
        landed(positionMs)
    }

    private suspend fun landed(positionMs: Long): Boolean =
        waitFor { (control.position().positionMs ?: 0) >= positionMs - 1_500 }

    private suspend fun waitFor(timeoutMs: Long = 4_000, check: suspend () -> Boolean): Boolean =
        withTimeoutOrNull(timeoutMs) {
            while (!runCatching { check() }.getOrDefault(false)) delay(200)
            true
        } == true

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
            send { runCatching { control.pause() } }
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
        val start = pending ?: if (endedAtLast) current to 0L else null
        pending = null
        report(state.copy(playing = true))
        val resumeAt = state.positionMs
        send {
            if (start != null) load(start.first, start.second)
            else {
                runCatching { control.play() }.onFailure { load(current, resumeAt); return@send }
                ensureAt(resumeAt, "resume")
            }
        }
    }

    override fun pause() {
        report(state.copy(playing = false))
        if (pending != null) return
        send { control.pause() }
    }

    override fun seekTo(positionMs: Long) {
        report(state.copy(positionMs = positionMs))
        pending?.let { pending = it.first to positionMs; return }
        send {
            control.seek(positionMs)
            ensureAt(positionMs, "seek")
        }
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
                control.pause()
                stoppedAt.complete(control.position().positionMs)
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
