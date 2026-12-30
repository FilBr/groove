package dev.filippo.groove.continuity

import dev.filippo.groove.subsonic.Song
import kotlinx.serialization.Serializable
import kotlin.time.TimeSource

@Serializable
data class SessionState(
    val deviceId: String,
    val queue: List<Song>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    /** Speaker the device is casting to, if any. */
    val speaker: String? = null,
    /** Output volume (0–100) of the active device (or its cast speaker), or null when unavailable. */
    val volume: Int? = null,
)

@Serializable
data class DeviceInfo(val id: String, val name: String, val platform: String)

@Serializable
data class RemoteCommand(
    val action: String,
    val value: Long? = null,
    val queue: List<Song>? = null,
    /** Destination index for "move". */
    val to: Long? = null,
)

/** Another device's session as last heard, at [receivedAt]. */
data class RemoteSession(val state: SessionState, val receivedAt: TimeSource.Monotonic.ValueTimeMark) {
    fun positionNow(): Long {
        val pos = if (state.playing) state.positionMs + receivedAt.elapsedNow().inWholeMilliseconds else state.positionMs
        val duration = (state.queue.getOrNull(state.index)?.duration ?: 0) * 1000L
        return if (duration > 0) pos.coerceAtMost(duration) else pos
    }
}
