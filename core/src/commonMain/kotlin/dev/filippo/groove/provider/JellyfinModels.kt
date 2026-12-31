package dev.filippo.groove.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val JELLYFIN_CLIENT_NAME = "Groove"
const val JELLYFIN_CLIENT_VERSION = "0.5.0-beta.1"
const val JELLYFIN_DEFAULT_DEVICE = "Groove"
const val JELLYFIN_DEFAULT_DEVICE_ID = "groove-client"
const val JELLYFIN_TICKS_PER_SECOND: Long = 10_000_000L
const val JELLYFIN_TICKS_PER_MS: Long = 10_000L

/** Converts Jellyfin/Emby 100-nanosecond ticks into whole seconds. */
fun ticksToSeconds(ticks: Long?): Int =
    ((ticks ?: 0L) / JELLYFIN_TICKS_PER_SECOND).coerceAtLeast(0L).toInt()

/** Converts Jellyfin/Emby 100-nanosecond ticks into milliseconds. */
fun ticksToMillis(ticks: Long?): Long =
    ((ticks ?: 0L) / JELLYFIN_TICKS_PER_MS).coerceAtLeast(0L)

enum class JellyfinDialect(val headerName: String, val authScheme: String) {
    JELLYFIN("Authorization", "MediaBrowser"),
    EMBY("X-Emby-Authorization", "MediaBrowser");

    fun authHeaderValue(
        client: String = JELLYFIN_CLIENT_NAME,
        device: String = JELLYFIN_DEFAULT_DEVICE,
        deviceId: String = JELLYFIN_DEFAULT_DEVICE_ID,
        version: String = JELLYFIN_CLIENT_VERSION,
        token: String? = null,
    ): String = buildString {
        append(authScheme)
        append(" Client=\"").append(sanitizeHeaderParam(client)).append('"')
        append(", Device=\"").append(sanitizeHeaderParam(device)).append('"')
        append(", DeviceId=\"").append(sanitizeHeaderParam(deviceId)).append('"')
        append(", Version=\"").append(sanitizeHeaderParam(version)).append('"')
        if (!token.isNullOrBlank()) {
            append(", Token=\"").append(sanitizeHeaderParam(token)).append('"')
        }
    }

    fun authHeaders(
        token: String?,
        device: String = JELLYFIN_DEFAULT_DEVICE,
        deviceId: String = JELLYFIN_DEFAULT_DEVICE_ID,
        client: String = JELLYFIN_CLIENT_NAME,
        version: String = JELLYFIN_CLIENT_VERSION,
    ): Map<String, String> = buildMap {
        put(headerName, authHeaderValue(client, device, deviceId, version, token))
        if (this@JellyfinDialect == EMBY && !token.isNullOrBlank()) {
            put("X-Emby-Token", sanitizeHeaderParam(token))
        }
    }

    companion object {
        fun forType(type: ProviderType): JellyfinDialect = when (type) {
            ProviderType.JELLYFIN -> JELLYFIN
            ProviderType.EMBY -> EMBY
            else -> throw IllegalArgumentException("Unsupported Jellyfin/Emby provider type: $type")
        }

        private fun sanitizeHeaderParam(value: String): String =
            value.replace("\"", "").replace("\r", "").replace("\n", "").trim()
    }
}

class JellyfinException(message: String) : Exception(message)

@Serializable
data class JellyfinSystemInfo(
    @SerialName("Id") val id: String? = null,
    @SerialName("ServerName") val serverName: String? = null,
    @SerialName("ProductName") val productName: String? = null,
    @SerialName("Version") val version: String? = null,
)

@Serializable
data class JellyfinAuthRequest(
    @SerialName("Username") val username: String,
    @SerialName("Pw") val pw: String,
)

@Serializable
data class JellyfinUserDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
)

@Serializable
data class JellyfinAuthResponse(
    @SerialName("AccessToken") val accessToken: String,
    @SerialName("User") val user: JellyfinUserDto? = null,
    @SerialName("ServerId") val serverId: String? = null,
)

@Serializable
data class JellyfinItemsResult(
    @SerialName("Items") val items: List<BaseItemDto> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int = 0,
    @SerialName("StartIndex") val startIndex: Int = 0,
)

@Serializable
data class NameGuidPair(
    @SerialName("Name") val name: String = "",
    @SerialName("Id") val id: String = "",
)

@Serializable
data class JellyfinUserData(
    @SerialName("IsFavorite") val isFavorite: Boolean = false,
    @SerialName("PlayCount") val playCount: Int = 0,
    @SerialName("LastPlayedDate") val lastPlayedDate: String? = null,
    @SerialName("Rating") val rating: Double? = null,
)

@Serializable
data class JellyfinMediaStream(
    @SerialName("Type") val type: String? = null,
    @SerialName("SampleRate") val sampleRate: Int? = null,
    @SerialName("BitDepth") val bitDepth: Int? = null,
    @SerialName("BitRate") val bitRate: Int? = null,
)

@Serializable
data class JellyfinMediaSource(
    @SerialName("Id") val id: String? = null,
    @SerialName("Bitrate") val bitrate: Int? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("Size") val size: Long? = null,
    @SerialName("MediaStreams") val mediaStreams: List<JellyfinMediaStream> = emptyList(),
)

@Serializable
data class BaseItemDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("AlbumArtist") val albumArtist: String? = null,
    @SerialName("AlbumArtists") val albumArtists: List<NameGuidPair> = emptyList(),
    @SerialName("Artists") val artists: List<String> = emptyList(),
    @SerialName("ArtistItems") val artistItems: List<NameGuidPair> = emptyList(),
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumId") val albumId: String? = null,
    @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("CommunityRating") val communityRating: Double? = null,
    @SerialName("ChildCount") val childCount: Int? = null,
    @SerialName("AlbumCount") val albumCount: Int? = null,
    @SerialName("PlaylistItemId") val playlistItemId: String? = null,
    @SerialName("DateLastSaved") val dateLastSaved: String? = null,
    @SerialName("DateCreated") val dateCreated: String? = null,
    @SerialName("UserData") val userData: JellyfinUserData? = null,
    @SerialName("ProviderIds") val providerIds: Map<String, String?> = emptyMap(),
    @SerialName("MediaSources") val mediaSources: List<JellyfinMediaSource> = emptyList(),
    @SerialName("ImageTags") val imageTags: Map<String, String?> = emptyMap(),
) {
    fun providerId(key: String): String? =
        providerIds[key]?.takeIf { it.isNotBlank() }
            ?: providerIds.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.takeIf { it.isNotBlank() }

    val musicBrainzAlbumId: String? get() = providerId("MusicBrainzAlbum")
    val musicBrainzArtistId: String? get() = providerId("MusicBrainzArtist")
    val musicBrainzTrackId: String? get() = providerId("MusicBrainzTrack") ?: providerId("MusicBrainzRecording")
    val hasPrimaryImage: Boolean get() = !imageTags["Primary"].isNullOrBlank()
}

@Serializable
data class JellyfinLyricsMetadata(
    @SerialName("IsSynced") val isSynced: Boolean? = null,
)

@Serializable
data class JellyfinLyricLine(
    @SerialName("Text") val text: String = "",
    @SerialName("Start") val start: Long? = null,
)

@Serializable
data class JellyfinLyricsResponse(
    @SerialName("Metadata") val metadata: JellyfinLyricsMetadata? = null,
    @SerialName("Lyrics") val lyrics: List<JellyfinLyricLine> = emptyList(),
)

@Serializable
data class JellyfinPlaybackStartInfo(
    @SerialName("ItemId") val itemId: String,
    @SerialName("MediaSourceId") val mediaSourceId: String = itemId,
    @SerialName("PlayMethod") val playMethod: String = "DirectStream",
    @SerialName("PositionTicks") val positionTicks: Long = 0L,
    @SerialName("IsPaused") val isPaused: Boolean = false,
)

@Serializable
data class JellyfinPlaybackStopInfo(
    @SerialName("ItemId") val itemId: String,
    @SerialName("MediaSourceId") val mediaSourceId: String = itemId,
    @SerialName("PositionTicks") val positionTicks: Long = 0L,
)

@Serializable
data class JellyfinCreatePlaylistRequest(
    @SerialName("Name") val name: String,
    @SerialName("Ids") val ids: List<String> = emptyList(),
    @SerialName("UserId") val userId: String,
    @SerialName("MediaType") val mediaType: String = "Audio",
)

@Serializable
data class JellyfinCreatePlaylistResponse(
    @SerialName("Id") val id: String,
)
