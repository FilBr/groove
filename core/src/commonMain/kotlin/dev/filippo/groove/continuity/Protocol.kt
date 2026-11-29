package dev.filippo.groove.continuity

import dev.filippo.groove.subsonic.Song
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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

@Serializable
sealed interface Message {
    @Serializable @SerialName("hello")
    data class Hello(val deviceId: String, val name: String, val platform: String, val token: String) : Message

    @Serializable @SerialName("state")
    data class State(val state: SessionState) : Message

    @Serializable @SerialName("command")
    data class Command(val target: String, val command: RemoteCommand) : Message

    @Serializable @SerialName("transfer")
    data class Transfer(val to: String) : Message

    @Serializable @SerialName("devices")
    data class Devices(val devices: List<DeviceInfo>, val activeDeviceId: String? = null) : Message

    @Serializable @SerialName("session")
    data class Session(val state: SessionState? = null) : Message

    @Serializable @SerialName("exec")
    data class Exec(val command: RemoteCommand) : Message

    @Serializable @SerialName("takeover")
    data class Takeover(val state: SessionState) : Message

    @Serializable @SerialName("release")
    data class Release(val handoff: Boolean = false) : Message

    @Serializable @SerialName("error")
    data class Error(val message: String) : Message
}

internal val protocolJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}
