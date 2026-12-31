package dev.filippo.groove.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

enum class SleepTimerMode {
    OFF,
    DURATION,
    END_OF_TRACK,
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingMs: Long = 0L,
    val totalMs: Long = 0L,
    val fadeOut: Boolean = true,
) {
    val active: Boolean get() = mode != SleepTimerMode.OFF

    val shortLabel: String
        get() = when (mode) {
            SleepTimerMode.OFF -> ""
            SleepTimerMode.END_OF_TRACK -> "Track"
            SleepTimerMode.DURATION -> formatCountdown(remainingMs)
        }

    val label: String
        get() = when (mode) {
            SleepTimerMode.OFF -> "Off"
            SleepTimerMode.END_OF_TRACK -> "End of track"
            SleepTimerMode.DURATION -> formatCountdown(remainingMs)
        }

    companion object {
        fun formatCountdown(ms: Long): String {
            val totalSec = ((ms + 999L) / 1000L).coerceAtLeast(0L)
            val hours = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            val mm = mins.toString().padStart(2, '0')
            val ss = secs.toString().padStart(2, '0')
            return if (hours > 0) "$hours:$mm:$ss" else "$mins:$ss"
        }
    }
}

/** Coordinates sleep-timer countdowns, end-of-track pauses, and optional local fade-out. */
class SleepTimer(
    private val scope: CoroutineScope,
    private val trackKey: StateFlow<String?>,
    private val onPause: () -> Unit,
    private val localVolume: () -> Int? = { null },
    private val setLocalVolume: ((Int) -> Unit)? = null,
    private val fadeWindowMs: Long = DEFAULT_FADE_MS,
) {
    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var job: Job? = null
    private var preFadeVolume: Int? = null
    private var endMark: TimeSource.Monotonic.ValueTimeMark? = null

    fun startMinutes(minutes: Int, fadeOut: Boolean = true) {
        if (minutes <= 0) {
            cancel()
            return
        }
        startDuration(minutes * 60_000L, fadeOut)
    }

    fun startDuration(durationMs: Long, fadeOut: Boolean = true) {
        if (durationMs <= 0L) {
            cancel()
            return
        }
        restoreVolumeIfFaded()
        job?.cancel()
        val now = TimeSource.Monotonic.markNow()
        val end = now + durationMs.milliseconds
        endMark = end
        _state.value = SleepTimerState(SleepTimerMode.DURATION, remainingMs = durationMs, totalMs = durationMs, fadeOut = fadeOut)
        job = scope.launch {
            while (true) {
                val target = endMark ?: break
                val rem = (-target.elapsedNow()).inWholeMilliseconds.coerceAtLeast(0L)
                _state.value = _state.value.copy(remainingMs = rem)
                if (rem <= 0L) {
                    finishAndPause()
                    break
                }
                if (fadeOut && fadeWindowMs > 0L && rem <= fadeWindowMs) {
                    applyFade(rem)
                    delay(minOf(100L, rem))
                } else {
                    val untilFade = if (fadeOut && fadeWindowMs > 0L) (rem - fadeWindowMs).coerceAtLeast(1L) else rem
                    delay(minOf(500L, untilFade))
                }
            }
        }
    }

    fun extendMinutes(minutes: Int) {
        if (minutes <= 0) return
        val cur = _state.value
        if (cur.mode != SleepTimerMode.DURATION) {
            startMinutes(minutes, cur.fadeOut)
            return
        }
        restoreVolumeIfFaded()
        val addMs = minutes * 60_000L
        val currentRem = endMark?.let { (-it.elapsedNow()).inWholeMilliseconds.coerceAtLeast(0L) } ?: cur.remainingMs
        val nextRem = currentRem + addMs
        endMark = TimeSource.Monotonic.markNow() + nextRem.milliseconds
        _state.value = cur.copy(remainingMs = nextRem, totalMs = cur.totalMs + addMs)
    }

    fun startEndOfTrack() {
        restoreVolumeIfFaded()
        job?.cancel()
        endMark = null
        val initialKey = trackKey.value
        if (initialKey == null) {
            _state.value = SleepTimerState()
            return
        }
        _state.value = SleepTimerState(mode = SleepTimerMode.END_OF_TRACK, remainingMs = 0L, totalMs = 0L, fadeOut = false)
        job = scope.launch {
            trackKey.collect { key ->
                if (key != initialKey) {
                    finishAndPause()
                    job?.cancel()
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        endMark = null
        restoreVolumeIfFaded()
        _state.value = SleepTimerState()
    }

    private fun applyFade(remainingMs: Long) {
        val setter = setLocalVolume ?: return
        val base = preFadeVolume ?: localVolume()?.also { preFadeVolume = it } ?: return
        val fraction = (remainingMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
        setter((base * fraction).toInt().coerceIn(0, 100))
    }

    private fun finishAndPause() {
        onPause()
        restoreVolumeIfFaded()
        endMark = null
        job = null
        _state.value = SleepTimerState()
    }

    private fun restoreVolumeIfFaded() {
        val saved = preFadeVolume ?: return
        preFadeVolume = null
        setLocalVolume?.invoke(saved)
    }

    companion object {
        val PRESETS_MINUTES = listOf(15, 30, 45, 60)
        const val DEFAULT_FADE_MS = 5_000L
    }
}
