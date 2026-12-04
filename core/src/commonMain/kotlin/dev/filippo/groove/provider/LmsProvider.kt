package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.roundToInt

class LmsProvider(
    private val http: HttpClient,
    override val config: ServerConfig,
    private val auth: ServerAuth,
    override val baseUrl: String = config.url.trimEnd('/'),
) : MusicProvider {
    private val json = Json { ignoreUnknownKeys = true }

    override val capabilities: ProviderCapabilities = CAPABILITIES

    @OptIn(ExperimentalEncodingApi::class)
    override fun authHeaders(): Map<String, String> = buildMap {
        putAll(config.headers)
        when (val a = auth) {
            is ServerAuth.Basic -> {
                val user = a.username.ifEmpty { config.username }
                val encoded = Base64.encode("$user:${a.password}".encodeToByteArray())
                put(HttpHeaders.Authorization, "Basic $encoded")
            }
            is ServerAuth.AccessToken -> put(HttpHeaders.Authorization, "Bearer ${a.token}")
            ServerAuth.None, is ServerAuth.ApiKey, is ServerAuth.SubsonicToken -> Unit
        }
    }

    override suspend fun ping() {
        jsonRpc(listOf("serverstatus", 0, 0))
    }

    override suspend fun serverVersion(): String? {
        val result = jsonRpc(listOf("serverstatus", 0, 0))
        val version = result.str("version")?.takeIf { it.isNotBlank() } ?: return null
        return "Lyrion $version"
    }

    override suspend fun syncSnapshot(
        cursor: String?,
        onProgress: (SyncProgress) -> Unit,
    ): LibrarySnapshot {
        onProgress(SyncProgress(0, 4))

        val artistsRes = jsonRpc(listOf("artists", 0, ARTIST_LIMIT, "tags:s"))
        val rawArtists = artistsRes.loop("artists_loop")
        onProgress(SyncProgress(1, 4))

        val albumsRes = jsonRpc(listOf("albums", 0, ALBUM_LIMIT, "tags:aljyST"))
        val rawAlbums = albumsRes.loop("albums_loop")
        onProgress(SyncProgress(2, 4))

        val titlesRes = jsonRpc(listOf("titles", 0, TITLE_LIMIT, "tags:aAcCdDefgijklmorsStuvxy"))
        val rawTitles = titlesRes.loop("titles_loop")
        onProgress(SyncProgress(3, 4))

        val playlistsRes = jsonRpc(listOf("playlists", 0, PLAYLIST_LIMIT))
        val rawPlaylists = playlistsRes.loop("playlists_loop")

        val totalSteps = 4 + rawPlaylists.size
        onProgress(SyncProgress(4, totalSteps))

        val albumCoverById = mutableMapOf<String, String>()
        val albumArtistCount = mutableMapOf<String, Int>()
        val albumById = linkedMapOf<String, Album>()

        for (obj in rawAlbums) {
            val id = obj.str("id") ?: continue
            val name = obj.str("album") ?: obj.str("title") ?: continue
            val artistName = obj.str("artist")
            val artistId = obj.str("artist_id")
            val coverId = obj.str("artwork_track_id") ?: obj.str("coverid")
            val year = obj.int("year")?.takeIf { it > 0 }
            if (coverId != null) albumCoverById[id] = coverId
            if (artistId != null) albumArtistCount[artistId] = (albumArtistCount[artistId] ?: 0) + 1
            albumById[id] = Album(
                id = id,
                name = name,
                artist = artistName,
                artistId = artistId,
                coverArt = coverId,
                year = year,
                genre = obj.str("genre"),
                musicBrainzId = obj.str("musicbrainz_id"),
            )
        }

        val songCountByAlbum = mutableMapOf<String, Int>()
        val durationByAlbum = mutableMapOf<String, Int>()
        val coverFallbackByAlbum = mutableMapOf<String, String>()
        val genreFallbackByAlbum = mutableMapOf<String, String>()
        val artistCoverFallback = mutableMapOf<String, String>()

        val songs = rawTitles.mapNotNull { obj ->
            val id = obj.str("id") ?: return@mapNotNull null
            val title = obj.str("title") ?: return@mapNotNull null
            val artistName = obj.str("artist") ?: obj.str("trackartist") ?: obj.str("albumartist")
            val artistId = obj.str("artist_id")
            val albumName = obj.str("album")
            val albumId = obj.str("album_id")
            val coverId = obj.str("artwork_track_id")
                ?: obj.str("coverid")
                ?: albumId?.let { albumCoverById[it] }
            val duration = obj.double("duration")?.roundToInt()?.coerceAtLeast(0) ?: 0
            val track = obj.int("tracknum")?.takeIf { it > 0 }
            val disc = obj.int("disc")?.takeIf { it > 0 }
            val year = obj.int("year")?.takeIf { it > 0 }
            val genre = obj.str("genres")?.substringBefore(',')?.trim()?.ifEmpty { null }
                ?: obj.str("genre")
            val suffix = normalizeLmsType(obj.str("type"))
            val bitRate = parseLmsBitrate(obj.str("bitrate"))
            val samplingRate = obj.int("samplerate")?.takeIf { it > 0 }
            val bitDepth = obj.int("samplesize")?.takeIf { it > 0 }
            val size = obj.long("filesize")?.takeIf { it > 0L }
            val bpm = obj.int("bpm")?.takeIf { it > 0 }
            val albumArtist = obj.str("albumartist")
            val mbid = obj.str("musicbrainz_id")

            if (albumId != null) {
                songCountByAlbum[albumId] = (songCountByAlbum[albumId] ?: 0) + 1
                durationByAlbum[albumId] = (durationByAlbum[albumId] ?: 0) + duration
                if (coverId != null && albumId !in coverFallbackByAlbum) coverFallbackByAlbum[albumId] = coverId
                if (genre != null && albumId !in genreFallbackByAlbum) genreFallbackByAlbum[albumId] = genre
            }
            if (artistId != null && coverId != null && artistId !in artistCoverFallback) {
                artistCoverFallback[artistId] = coverId
            }

            Song(
                id = id,
                title = title,
                artist = artistName,
                album = albumName,
                albumId = albumId,
                coverArt = coverId,
                duration = duration,
                track = track,
                discNumber = disc,
                suffix = suffix,
                bitRate = bitRate,
                artistId = artistId,
                year = year,
                genre = genre,
                samplingRate = samplingRate,
                bitDepth = bitDepth,
                size = size,
                bpm = bpm,
                artists = if (artistId != null && artistName != null) listOf(ArtistRef(artistId, artistName)) else emptyList(),
                displayAlbumArtist = albumArtist?.takeIf { it != artistName },
                musicBrainzId = mbid,
            )
        }

        val albums = albumById.values.map { album ->
            val count = songCountByAlbum[album.id] ?: album.songCount
            val dur = durationByAlbum[album.id]?.takeIf { it > 0 } ?: album.duration
            album.copy(
                coverArt = album.coverArt ?: coverFallbackByAlbum[album.id],
                songCount = count,
                duration = dur,
                genre = album.genre ?: genreFallbackByAlbum[album.id],
            )
        }

        val artists = rawArtists.mapNotNull { obj ->
            val id = obj.str("id") ?: return@mapNotNull null
            val name = obj.str("artist") ?: return@mapNotNull null
            Artist(
                id = id,
                name = name,
                albumCount = albumArtistCount[id] ?: 0,
                coverArt = artistCoverFallback[id],
                musicBrainzId = obj.str("musicbrainz_id"),
            )
        }

        val playlists = mutableListOf<PlaylistSnapshot>()
        for ((idx, obj) in rawPlaylists.withIndex()) {
            val id = obj.str("id") ?: continue
            val name = obj.str("playlist") ?: continue
            val tracksRes = jsonRpc(listOf("playlists", "tracks", 0, PLAYLIST_LIMIT, "playlist_id:$id", "tags:aAdl"))
            val trackLoop = tracksRes.loop("playlisttracks_loop")
            val trackIds = trackLoop.mapNotNull { it.str("id") }
            val firstCover = trackLoop.firstNotNullOfOrNull { it.str("artwork_track_id") ?: it.str("coverid") }
            playlists += PlaylistSnapshot(
                playlist = Playlist(
                    id = id,
                    name = name,
                    songCount = trackIds.size,
                    coverArt = firstCover,
                ),
                songRemoteIds = trackIds,
            )
            onProgress(SyncProgress(4 + idx + 1, totalSteps))
        }

        return LibrarySnapshot(
            artists = artists,
            albums = albums,
            songs = songs,
            playlists = playlists,
            nextCursor = null,
        )
    }

    override fun streamUrl(remoteSongId: String, maxBitRate: Int, format: String?): String {
        val id = remoteSongId.encodeURLPathPart()
        if (maxBitRate > 0 && !format.isNullOrBlank()) {
            return "$baseUrl/music/$id/download.${format.encodeURLPathPart()}?bitrate=$maxBitRate"
        }
        return "$baseUrl/music/$id/download"
    }

    override fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String, maxBitRate: Int): String? = null

    override fun downloadUrl(remoteSongId: String): String =
        "$baseUrl/music/${remoteSongId.encodeURLPathPart()}/download"

    override fun coverUrl(remoteCoverId: String?, size: Int): String? {
        val id = remoteCoverId?.takeIf { it.isNotBlank() } ?: return null
        return "$baseUrl/music/${id.encodeURLPathPart()}/cover_${size}x${size}_o.jpg"
    }

    override suspend fun lyrics(song: Song): Lyrics? = null
    override suspend fun setStarred(remoteId: String, starred: Boolean) = Unit
    override suspend fun setRating(remoteId: String, rating: Int) = Unit
    override suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long?) = Unit
    override suspend fun similarSongs(remoteSongId: String, count: Int): List<Song> = emptyList()
    override suspend fun artistInfo(remoteArtistId: String): ArtistInfo = ArtistInfo()
    override suspend fun topSongs(artistName: String, count: Int): List<Song> = emptyList()

    override suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String {
        val created = jsonRpc(listOf("playlists", "new", "name:$name"))
        val playlistId = created.str("playlist_id")
            ?: jsonRpc(listOf("playlists", 0, PLAYLIST_LIMIT))
                .loop("playlists_loop")
                .firstOrNull { it.str("playlist") == name }
                ?.str("id")
            ?: error("Lyrion did not return a playlist ID for '$name'")
        if (songRemoteIds.isNotEmpty()) {
            addToPlaylist(playlistId, songRemoteIds)
        }
        return playlistId
    }

    override suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>) {
        for (songId in songRemoteIds) {
            jsonRpc(listOf("playlists", "edit", "cmd:add", "playlist_id:$remotePlaylistId", "track_id:$songId"))
        }
    }

    override suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>) {
        for (index in indices.distinct().sortedDescending()) {
            jsonRpc(listOf("playlists", "edit", "cmd:delete", "playlist_id:$remotePlaylistId", "index:$index"))
        }
    }

    override suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>) {
        val current = jsonRpc(listOf("playlists", "tracks", 0, PLAYLIST_LIMIT, "playlist_id:$remotePlaylistId", "tags:a"))
            .loop("playlisttracks_loop")
        for (idx in current.indices.reversed()) {
            jsonRpc(listOf("playlists", "edit", "cmd:delete", "playlist_id:$remotePlaylistId", "index:$idx"))
        }
        addToPlaylist(remotePlaylistId, songRemoteIds)
    }

    override suspend fun deletePlaylist(remotePlaylistId: String) {
        jsonRpc(listOf("playlists", "delete", "playlist_id:$remotePlaylistId"))
    }

    private suspend fun jsonRpc(command: List<Any>, playerId: String = ""): JsonObject {
        val body = buildJsonObject {
            put("id", 1)
            put("method", "slim.request")
            put("params", buildJsonArray {
                add(JsonPrimitive(playerId))
                add(buildJsonArray {
                    for (arg in command) {
                        when (arg) {
                            is Number -> add(JsonPrimitive(arg))
                            is Boolean -> add(JsonPrimitive(arg))
                            else -> add(JsonPrimitive(arg.toString()))
                        }
                    }
                })
            })
        }
        val response = http.post("$baseUrl/jsonrpc.js") {
            contentType(ContentType.Application.Json)
            authHeaders().forEach { (k, v) -> header(k, v) }
            setBody(body.toString())
        }
        if (!response.status.isSuccess()) {
            error("Lyrion HTTP ${response.status.value}")
        }
        val text = response.bodyAsText()
        val root = json.parseToJsonElement(text).jsonObject
        val err = root["error"]
        if (err != null && err.toString() != "null") {
            error("Lyrion RPC error: $err")
        }
        return root["result"]?.jsonObject ?: error("Missing result in Lyrion RPC response")
    }

    private fun JsonObject.loop(key: String): List<JsonObject> {
        val arr = this[key] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it as? JsonObject }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(key: String): Int? =
        str(key)?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.roundToInt() }

    private fun JsonObject.long(key: String): Long? =
        str(key)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

    private fun JsonObject.double(key: String): Double? = str(key)?.toDoubleOrNull()

    companion object {
        private const val ARTIST_LIMIT = 10_000
        private const val ALBUM_LIMIT = 10_000
        private const val TITLE_LIMIT = 50_000
        private const val PLAYLIST_LIMIT = 5_000

        private val BITRATE_RE = Regex("""(\d+)""")

        val CAPABILITIES = ProviderCapabilities(
            ratings = false,
            favourites = false,
            playlistWrite = true,
            lyrics = false,
            similarSongs = false,
            transcodeOffset = false,
            scrobble = false,
            localUrl = true,
            sidecar = false,
        )

        internal fun normalizeLmsType(raw: String?): String? = when (raw?.lowercase()) {
            "flc" -> "flac"
            "ops" -> "opus"
            "alc" -> "alac"
            "wma" -> "wma"
            null, "" -> null
            else -> raw.lowercase()
        }

        internal fun parseLmsBitrate(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            val num = BITRATE_RE.find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            return if (num > 10_000) num / 1000 else num
        }

        fun factory(http: HttpClient): ProviderFactory =
            ProviderFactory { config, auth -> LmsProvider(http, config, auth) }
    }
}
