package dev.filippo.groove.continuity

import kotlinx.coroutines.flow.StateFlow

/** Shared playback session across this user's devices: who is playing, what, and remote control. */
interface Continuity {
    val deviceId: String
    val connected: StateFlow<Boolean>
    val lastError: StateFlow<String?>
    val devices: StateFlow<List<DeviceInfo>>
    val activeDeviceId: StateFlow<String?>
    val remote: StateFlow<RemoteSession?>

    fun start()
    fun stop()

    /** Moves playback to [target], which may be this device. */
    fun transferTo(target: String)

    fun command(target: String, command: RemoteCommand)
}
