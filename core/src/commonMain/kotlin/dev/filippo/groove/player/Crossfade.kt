package dev.filippo.groove.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Equal-power crossfade math and trigger rules shared across all playback engines. */
object Crossfade {
    const val MAX_SECONDS: Int = 12
    const val MIN_TRACK_DURATION_MS: Long = 6_000L
    const val MIN_EFFECTIVE_MS: Long = 500L
    const val MIN_ELAPSED_MS: Long = 1_000L

    /** Caps crossfade to a third of the track so short interludes never overlap into silence. */
    fun effectiveMs(requestedMs: Long, durationMs: Long): Long {
        if (requestedMs <= 0L || durationMs < MIN_TRACK_DURATION_MS) return 0L
        val capped = minOf(requestedMs, durationMs / 3L)
        return if (capped >= MIN_EFFECTIVE_MS) capped else 0L
    }

    /** Equal-power fade-out gain (1 -> 0) over normalized progress [0, 1]. */
    fun outgoingGain(progress: Float): Float =
        cos(progress.coerceIn(0f, 1f) * (PI / 2.0)).toFloat().coerceIn(0f, 1f)

    /** Equal-power fade-in gain (0 -> 1) over normalized progress [0, 1]. */
    fun incomingGain(progress: Float): Float =
        sin(progress.coerceIn(0f, 1f) * (PI / 2.0)).toFloat().coerceIn(0f, 1f)

    /** Next queue index eligible for crossfade, or -1 if playback should not crossfade. */
    fun nextIndex(currentIndex: Int, itemCount: Int, repeatMode: Int): Int {
        if (currentIndex < 0 || itemCount <= 0 || repeatMode == RepeatMode.ONE) return -1
        return when {
            currentIndex + 1 < itemCount -> currentIndex + 1
            repeatMode == RepeatMode.ALL && itemCount > 1 -> 0
            else -> -1
        }
    }

    /** True once the active track enters its crossfade window with a valid next track. */
    fun shouldTrigger(
        positionMs: Long,
        durationMs: Long,
        requestedMs: Long,
        currentIndex: Int,
        itemCount: Int,
        repeatMode: Int,
    ): Boolean {
        if (nextIndex(currentIndex, itemCount, repeatMode) < 0) return false
        val fadeMs = effectiveMs(requestedMs, durationMs)
        if (fadeMs <= 0L || positionMs < MIN_ELAPSED_MS) return false
        return durationMs - positionMs <= fadeMs
    }
}
