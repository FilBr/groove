package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ProviderType {
    OPENSUBSONIC,
    JELLYFIN,
    EMBY,
    PLEX,
    LOCAL,
    WEBDAV,
    LMS,
}

/** Globally unique identifier scoping a provider's remote item ID to its server ID. */
@Serializable
data class CanonicalId(
    val serverId: String,
    val remoteId: String,
) {
    init {
        require(serverId.isNotEmpty()) { "serverId must not be empty" }
        require(remoteId.isNotEmpty()) { "remoteId must not be empty" }
    }

    fun encode(): String = "${escape(serverId)}:${escape(remoteId)}"

    companion object {
        fun parse(raw: String): CanonicalId? {
            val sep = raw.indexOf(':')
            if (sep <= 0 || sep == raw.lastIndex || raw.indexOf(':', sep + 1) != -1) return null
            val server = unescape(raw.substring(0, sep))?.takeIf { it.isNotEmpty() } ?: return null
            val remote = unescape(raw.substring(sep + 1))?.takeIf { it.isNotEmpty() } ?: return null
            return CanonicalId(server, remote)
        }

        private fun escape(value: String): String = buildString(value.length) {
            for (c in value) {
                when (c) {
                    '%' -> append("%25")
                    ':' -> append("%3A")
                    else -> append(c)
                }
            }
        }

        private fun unescape(value: String): String? = buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '%') {
                    if (i + 2 >= value.length) return null
                    val hex = value.substring(i + 1, i + 3)
                    when {
                        hex.equals("25", ignoreCase = true) -> append('%')
                        hex.equals("3A", ignoreCase = true) -> append(':')
                        else -> return null
                    }
                    i += 3
                } else {
                    append(c)
                    i++
                }
            }
        }
    }
}

data class ProviderCapabilities(
    val ratings: Boolean = false,
    val favourites: Boolean = false,
    val playlistWrite: Boolean = false,
    val lyrics: Boolean = false,
    val similarSongs: Boolean = false,
    val serverPlayQueue: Boolean = false,
    val transcodeOffset: Boolean = false,
    val scrobble: Boolean = false,
    val apiKeyAuth: Boolean = false,
    val localUrl: Boolean = false,
    val sidecar: Boolean = false,
)

@Serializable
data class ServerConfig(
    val id: String,
    val name: String,
    val type: ProviderType,
    val url: String,
    val localUrl: String = "",
    val enabled: Boolean = true,
    val username: String = "",
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
sealed interface ServerAuth {
    @Serializable
    @SerialName("subsonicToken")
    data class SubsonicToken(val token: String, val salt: String) : ServerAuth

    @Serializable
    @SerialName("apiKey")
    data class ApiKey(val key: String) : ServerAuth

    @Serializable
    @SerialName("accessToken")
    data class AccessToken(val token: String, val userId: String = "", val clientId: String = "") : ServerAuth

    @Serializable
    @SerialName("basic")
    data class Basic(val username: String, val password: String) : ServerAuth

    @Serializable
    @SerialName("none")
    data object None : ServerAuth
}

data class SyncProgress(val fetched: Int, val total: Int = 0)

data class PlaylistSnapshot(
    val playlist: Playlist,
    val songRemoteIds: List<String>,
)

data class LibrarySnapshot(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val songs: List<Song> = emptyList(),
    val playlists: List<PlaylistSnapshot> = emptyList(),
    val nextCursor: String? = null,
)
