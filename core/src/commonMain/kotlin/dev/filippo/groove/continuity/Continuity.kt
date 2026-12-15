package dev.filippo.groove.continuity

import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.TimeSource

/** Shared playback session across this user's devices: who is playing, what, and remote control. */
interface Continuity {
    val deviceId: String
    val connected: StateFlow<Boolean>
    val lastError: StateFlow<String?>
    val devices: StateFlow<List<DeviceInfo>>
    val activeDeviceId: StateFlow<String?>
    val remote: StateFlow<RemoteSession?>

    /** A session on a device this one can't control directly, offered as "Continue here". */
    val elsewhere: StateFlow<Elsewhere?> get() = NOWHERE

    fun start()
    fun stop()

    /** Moves playback to [target], which may be this device. */
    fun transferTo(target: String)

    /** Pulls the active remote session to this device and suspends until the fresh queue is loaded locally. */
    suspend fun pullNow() { transferTo(deviceId) }

    fun command(target: String, command: RemoteCommand)

    /** Picks up [elsewhere] on this device; the other one pauses when it notices. */
    fun continueHere() {}
}

private val NOWHERE: StateFlow<Elsewhere?> = MutableStateFlow(null)

/**
 * Found through the server play queue: [song] at [positionMs] when last seen, [playing] if it was saved moments ago.
 * [app]: the other app's name when it isn't Groove.
 */
data class Elsewhere(
    val song: Song,
    val positionMs: Long,
    val playing: Boolean,
    val app: String?,
    val seenAt: TimeSource.Monotonic.ValueTimeMark,
) {
    fun positionNow(): Long {
        val pos = if (playing) positionMs + seenAt.elapsedNow().inWholeMilliseconds else positionMs
        val duration = song.duration * 1000L
        return if (duration > 0) pos.coerceAtMost(duration) else pos
    }
}
