package dev.filippo.groove.provider

import dev.filippo.groove.library.createLibraryLock
import dev.filippo.groove.library.withLock
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import io.ktor.http.parseQueryString
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

class PlexProvider(
    private val http: HttpClient,
    override val config: ServerConfig,
    auth: ServerAuth,
    override val baseUrl: String = config.url.trimEnd('/'),
    defaultClientId: String = DEFAULT_CLIENT_ID,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
) : MusicProvider {
    private val accessToken: String
    private val clientId: String

    init {
        val tokenAuth = auth as? ServerAuth.AccessToken
            ?: throw IllegalArgumentException("Unsupported auth ${auth::class.simpleName} for Plex")
        require(tokenAuth.token.isNotBlank()) { "Plex access token must not be blank" }
        accessToken = tokenAuth.token.trim()
        clientId = tokenAuth.clientId.trim().ifEmpty { defaultClientId }
    }

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val lock = createLibraryLock()
    private val partKeyBySongId = hashMapOf<String, String>()
    private val artistLookupByName = hashMapOf<String, Pair<String, String>>()
    private var cachedMachineIdentifier: String? = null

    override val capabilities: ProviderCapabilities = CAPABILITIES

    override fun authHeaders(): Map<String, String> = config.headers + plexStandardHeaders(clientId, accessToken)

    override suspend fun ping() {
        val container = getContainer("/")
        cacheMachineIdentifier(container.machineIdentifier)
    }

    override suspend fun serverVersion(): String? {
        val root = getContainer("/")
        cacheMachineIdentifier(root.machineIdentifier)
        val version = root.version?.trim()?.takeIf { it.isNotEmpty() }
            ?: runCatching { getContainer("/identity") }.getOrNull()?.also {
                cacheMachineIdentifier(it.machineIdentifier)
            }?.version?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        return "Plex $version"
    }

    override suspend fun syncSnapshot(
        cursor: String?,
        onProgress: (SyncProgress) -> Unit,
    ): LibrarySnapshot {
        val sections = musicSections()
        val playlistsMeta = getContainer("/playlists", mapOf("playlistType" to "audio")).metadata
        val totalSteps = (sections.size * 3) + playlistsMeta.size
        var completedSteps = 0
        onProgress(SyncProgress(0, totalSteps))

        val artistsById = linkedMapOf<String, Artist>()
        val albumsById = linkedMapOf<String, Album>()
        val songsById = linkedMapOf<String, Song>()
        val albumCountByArtist = hashMapOf<String, Int>()
        val freshPartKeys = hashMapOf<String, String>()
        val freshArtistLookup = hashMapOf<String, Pair<String, String>>()

        for (section in sections) {
            val artistItems = fetchAllPages("/library/sections/${section.key.encodeURLPathPart()}/all", mapOf("type" to 8))
            for (item in artistItems) {
                if (item.ratingKey.isBlank()) continue
                val artist = item.toArtist()
                if (artist.id !in artistsById) artistsById[artist.id] = artist
                val norm = artist.name.trim().lowercase()
                if (norm.isNotEmpty() && norm !in freshArtistLookup) {
                    freshArtistLookup[norm] = artist.id to section.key
                }
            }
            onProgress(SyncProgress(++completedSteps, totalSteps))

            val albumItems = fetchAllPages("/library/sections/${section.key.encodeURLPathPart()}/all", mapOf("type" to 9))
            for (item in albumItems) {
                if (item.ratingKey.isBlank()) continue
                val album = item.toAlbum()
                if (album.id !in albumsById) {
                    albumsById[album.id] = album
                    album.artistId?.let { aid -> albumCountByArtist[aid] = (albumCountByArtist[aid] ?: 0) + 1 }
                }
            }
            onProgress(SyncProgress(++completedSteps, totalSteps))

            val trackItems = fetchAllPages("/library/sections/${section.key.encodeURLPathPart()}/all", mapOf("type" to 10))
            for (item in trackItems) {
                if (item.ratingKey.isBlank()) continue
                item.primaryPartKey()?.let { freshPartKeys[item.ratingKey] = it }
                if (item.ratingKey !in songsById) songsById[item.ratingKey] = item.toSong()
            }
            onProgress(SyncProgress(++completedSteps, totalSteps))
        }

        val playlistSnapshots = mutableListOf<PlaylistSnapshot>()
        for (plMeta in playlistsMeta) {
            if (plMeta.ratingKey.isBlank()) continue
            val items = fetchAllPages("/playlists/${plMeta.ratingKey.encodeURLPathPart()}/items")
            val songRemoteIds = mutableListOf<String>()
            for (trackMeta in items) {
                if (trackMeta.ratingKey.isBlank()) continue
                trackMeta.primaryPartKey()?.let { freshPartKeys[trackMeta.ratingKey] = it }
                if (trackMeta.ratingKey !in songsById) songsById[trackMeta.ratingKey] = trackMeta.toSong()
                songRemoteIds += trackMeta.ratingKey
            }
            val playlist = plMeta.toPlaylist().copy(songCount = songRemoteIds.size)
            playlistSnapshots += PlaylistSnapshot(playlist = playlist, songRemoteIds = songRemoteIds)
            onProgress(SyncProgress(++completedSteps, totalSteps))
        }

        lock.withLock {
            partKeyBySongId.putAll(freshPartKeys)
            artistLookupByName.putAll(freshArtistLookup)
        }

        val enrichedArtists = artistsById.values.map { artist ->
            val counted = albumCountByArtist[artist.id]
            if (artist.albumCount == 0 && counted != null) artist.copy(albumCount = counted) else artist
        }

        return LibrarySnapshot(
            artists = enrichedArtists,
            albums = albumsById.values.toList(),
            songs = songsById.values.toList(),
            playlists = playlistSnapshots,
            nextCursor = null,
        )
    }

    override fun streamUrl(remoteSongId: String, maxBitRate: Int, format: String?): String {
        val partKey = lock.withLock { partKeyBySongId[remoteSongId] }
        if (maxBitRate <= 0 && partKey != null) {
            return buildUrl(partKey, includeTokenQuery = true)
        }
        val ext = format?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "mp3"
        return buildUrl(
            path = "/music/:/transcode/universal/start.$ext",
            params = buildMap {
                put("path", "/library/metadata/$remoteSongId")
                if (maxBitRate > 0) put("maxAudioBitrate", maxBitRate)
                put("X-Plex-Client-Identifier", clientId)
            },
            includeTokenQuery = true,
        )
    }

    override fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String, maxBitRate: Int): String {
        val ext = format.trim().lowercase().ifEmpty { "mp3" }
        return buildUrl(
            path = "/music/:/transcode/universal/start.$ext",
            params = buildMap {
                put("path", "/library/metadata/$remoteSongId")
                put("offset", offsetSeconds.coerceAtLeast(0))
                if (maxBitRate > 0) put("maxAudioBitrate", maxBitRate)
                put("X-Plex-Client-Identifier", clientId)
            },
            includeTokenQuery = true,
        )
    }

    override fun downloadUrl(remoteSongId: String): String {
        val partKey = lock.withLock { partKeyBySongId[remoteSongId] }
        if (partKey != null) {
            return buildUrl(partKey, params = mapOf("download" to 1), includeTokenQuery = true)
        }
        return buildUrl(
            path = "/music/:/transcode/universal/start.mp3",
            params = mapOf(
                "path" to "/library/metadata/$remoteSongId",
                "download" to 1,
                "X-Plex-Client-Identifier" to clientId,
            ),
            includeTokenQuery = true,
        )
    }

    override fun coverUrl(remoteCoverId: String?, size: Int): String? {
        val raw = remoteCoverId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = if (raw.startsWith("/") || "://" in raw) raw else "/$raw"
        return buildUrl(
            path = "/photo/:/transcode",
            params = mapOf(
                "width" to size,
                "height" to size,
                "minSize" to 1,
                "upscale" to 1,
                "url" to normalized,
            ),
            includeTokenQuery = true,
        )
    }

    override suspend fun lyrics(song: Song): Lyrics? {
        val parsed = CanonicalId.parse(song.id)
        val remoteId = if (parsed != null && parsed.serverId == config.id) parsed.remoteId else song.id
        val meta = getContainer("/library/metadata/${remoteId.encodeURLPathPart()}").metadata.firstOrNull() ?: return null
        meta.primaryPartKey()?.let { key -> lock.withLock { partKeyBySongId[remoteId] = key } }
        val streamKey = meta.lyricStreamKey() ?: return null
        val text = getText(streamKey)
        return parseLyricsText(text)
    }

    override suspend fun setStarred(remoteId: String, starred: Boolean) {
        val rating = if (starred) 10 else -1
        putEmpty("/:/rate", mapOf("key" to remoteId, "identifier" to PLEX_LIBRARY_IDENTIFIER, "rating" to rating))
    }

    override suspend fun setRating(remoteId: String, rating: Int) {
        val plexRating = starsToPlexRating(rating)
        putEmpty("/:/rate", mapOf("key" to remoteId, "identifier" to PLEX_LIBRARY_IDENTIFIER, "rating" to plexRating))
    }

    override suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long?) {
        val state = if (submission) "stopped" else "playing"
        getText(
            "/:/timeline",
            mapOf(
                "ratingKey" to remoteSongId,
                "key" to "/library/metadata/$remoteSongId",
                "state" to state,
                "time" to (timeMs ?: 0L),
            ),
        )
        if (submission) {
            getText("/:/scrobble", mapOf("key" to remoteSongId, "identifier" to PLEX_LIBRARY_IDENTIFIER))
        }
    }

    override suspend fun similarSongs(remoteSongId: String, count: Int): List<Song> {
        val container = try {
            getContainer("/library/metadata/${remoteSongId.encodeURLPathPart()}/nearest", mapOf("limit" to count))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        }
        return container.metadata.map { meta ->
            meta.primaryPartKey()?.let { key -> lock.withLock { partKeyBySongId[meta.ratingKey] = key } }
            meta.toSong()
        }
    }

    override suspend fun artistInfo(remoteArtistId: String): ArtistInfo {
        val meta = getContainer("/library/metadata/${remoteArtistId.encodeURLPathPart()}").metadata.firstOrNull()
            ?: return ArtistInfo()
        return ArtistInfo(
            biography = meta.summary?.takeIf { it.isNotBlank() },
            musicBrainzId = extractMusicBrainzId(meta.guids, meta.guid),
            largeImageUrl = meta.thumb?.let { coverUrl(it, 600) },
            similarArtist = meta.similar.mapIndexedNotNull { idx, tag ->
                val name = tag.tag.trim()
                if (name.isEmpty()) null else Artist(id = tag.id?.toString() ?: "similar-$idx", name = name)
            },
        )
    }

    override suspend fun topSongs(artistName: String, count: Int): List<Song> {
        val query = artistName.trim()
        if (query.isEmpty() || count <= 0) return emptyList()

        val cached = lock.withLock { artistLookupByName[query.lowercase()] }
        var artistId = cached?.first
        var sectionKey = cached?.second

        if (artistId == null) {
            for (section in musicSections()) {
                val matches = getContainer(
                    "/library/sections/${section.key.encodeURLPathPart()}/all",
                    mapOf("type" to 8, "title" to query),
                ).metadata
                val match = matches.firstOrNull { it.title.equals(query, ignoreCase = true) } ?: matches.firstOrNull()
                if (match != null && match.ratingKey.isNotBlank()) {
                    artistId = match.ratingKey
                    sectionKey = section.key
                    lock.withLock { artistLookupByName[query.lowercase()] = artistId to section.key }
                    break
                }
            }
        }

        val resolvedId = artistId ?: return emptyList()
        val popular = try {
            getContainer(
                "/library/metadata/${resolvedId.encodeURLPathPart()}/popularLeaves",
                mapOf("X-Plex-Container-Start" to 0, "X-Plex-Container-Size" to count),
            ).metadata
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val tracks = if (popular.isNotEmpty() || sectionKey == null) {
            popular
        } else {
            getContainer(
                "/library/sections/${sectionKey.encodeURLPathPart()}/all",
                mapOf(
                    "type" to 10,
                    "artist.id" to resolvedId,
                    "sort" to "viewCount:desc",
                    "X-Plex-Container-Start" to 0,
                    "X-Plex-Container-Size" to count,
                ),
            ).metadata
        }
        return tracks.take(count).map { meta ->
            meta.primaryPartKey()?.let { key -> lock.withLock { partKeyBySongId[meta.ratingKey] = key } }
            meta.toSong()
        }
    }

    override suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String {
        val machineId = ensureMachineIdentifier()
        val params = buildMap<String, Any?> {
            put("type", "audio")
            put("title", name)
            put("smart", 0)
            if (songRemoteIds.isNotEmpty()) put("uri", playlistUri(machineId, songRemoteIds))
        }
        val response = http.post(buildUrl("/playlists", params)) { applyHeaders() }
        val body = requireOkBody(response, "create playlist")
        val created = json.decodeFromString<PlexEnvelope>(body).container.metadata.firstOrNull()
        return created?.ratingKey?.takeIf { it.isNotBlank() }
            ?: throw PlexException("Plex did not return a playlist ID")
    }

    override suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>) {
        if (songRemoteIds.isEmpty()) return
        val machineId = ensureMachineIdentifier()
        val uri = playlistUri(machineId, songRemoteIds)
        putEmpty("/playlists/${remotePlaylistId.encodeURLPathPart()}/items", mapOf("uri" to uri))
    }

    override suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>) {
        if (indices.isEmpty()) return
        val items = fetchAllPages("/playlists/${remotePlaylistId.encodeURLPathPart()}/items")
        val targets = indices.distinct().filter { it in items.indices }.sortedDescending()
        for (idx in targets) {
            val item = items[idx]
            val itemId = item.playlistItemID?.toString() ?: item.ratingKey
            if (itemId.isBlank()) continue
            deleteEmpty("/playlists/${remotePlaylistId.encodeURLPathPart()}/items/${itemId.encodeURLPathPart()}")
        }
    }

    override suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>) {
        deleteEmpty("/playlists/${remotePlaylistId.encodeURLPathPart()}/items")
        if (songRemoteIds.isNotEmpty()) {
            addToPlaylist(remotePlaylistId, songRemoteIds)
        }
    }

    override suspend fun deletePlaylist(remotePlaylistId: String) {
        deleteEmpty("/playlists/${remotePlaylistId.encodeURLPathPart()}")
    }

    private suspend fun musicSections(): List<PlexSection> =
        getContainer("/library/sections").directory.filter { it.type == "artist" && it.key.isNotBlank() }

    private suspend fun fetchAllPages(path: String, extraParams: Map<String, Any?> = emptyMap()): List<PlexMetadata> {
        val result = mutableListOf<PlexMetadata>()
        var offset = 0
        while (true) {
            val params = buildMap<String, Any?> {
                putAll(extraParams)
                put("X-Plex-Container-Start", offset)
                put("X-Plex-Container-Size", pageSize)
            }
            val container = getContainer(path, params)
            val page = container.metadata
            if (page.isEmpty()) break
            result += page
            offset += page.size
            val total = container.totalSize
            if (total != null) {
                if (offset >= total) break
            } else if (page.size < pageSize || container.offset == null) {
                // Without totalSize or offset metadata, this container is unpaginated.
                break
            }
        }
        return result
    }

    private suspend fun ensureMachineIdentifier(): String {
        lock.withLock { cachedMachineIdentifier }?.let { return it }
        val root = getContainer("/")
        val id = root.machineIdentifier?.takeIf { it.isNotBlank() }
            ?: getContainer("/identity").machineIdentifier?.takeIf { it.isNotBlank() }
            ?: throw PlexException("Plex server did not report machineIdentifier")
        cacheMachineIdentifier(id)
        return id
    }

    private fun cacheMachineIdentifier(id: String?) {
        val clean = id?.trim()?.takeIf { it.isNotEmpty() } ?: return
        lock.withLock { cachedMachineIdentifier = clean }
    }

    private fun playlistUri(machineId: String, songRemoteIds: List<String>): String =
        "server://$machineId/$PLEX_LIBRARY_IDENTIFIER/library/metadata/${songRemoteIds.joinToString(",")}"

    private suspend fun getContainer(path: String, params: Map<String, Any?> = emptyMap()): PlexMediaContainer {
        val body = getText(path, params)
        return json.decodeFromString<PlexEnvelope>(body).container
    }

    private suspend fun getText(path: String, params: Map<String, Any?> = emptyMap()): String {
        val response = http.get(buildUrl(path, params)) { applyHeaders() }
        return requireOkBody(response, "GET $path")
    }

    private suspend fun putEmpty(path: String, params: Map<String, Any?> = emptyMap()) {
        val response = http.put(buildUrl(path, params)) { applyHeaders() }
        requireOkBody(response, "PUT $path")
    }

    private suspend fun deleteEmpty(path: String, params: Map<String, Any?> = emptyMap()) {
        val response = http.delete(buildUrl(path, params)) { applyHeaders() }
        requireOkBody(response, "DELETE $path")
    }

    private fun HttpRequestBuilder.applyHeaders() {
        authHeaders().forEach { (k, v) -> header(k, v) }
    }

    private suspend fun requireOkBody(response: HttpResponse, action: String): String {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val detail = redact(text.trim().take(160)).orEmpty()
            val suffix = if (detail.isNotEmpty()) ": $detail" else ""
            throw PlexException("Plex error on $action (HTTP ${response.status.value})$suffix")
        }
        return text
    }

    private fun buildUrl(
        path: String,
        params: Map<String, Any?> = emptyMap(),
        includeTokenQuery: Boolean = false,
    ): String {
        val pathOnly = path.substringBefore('?')
        val rawQuery = path.substringAfter('?', "")
        return URLBuilder(baseUrl).apply {
            val prefix = encodedPath.trimEnd('/')
            val suffix = pathOnly.trimStart('/')
            // Preserve Plex's literal colon path segments such as /photo/:/transcode and /:/rate.
            encodedPath = if (suffix.isEmpty()) prefix.ifEmpty { "/" } else "$prefix/$suffix"
            if (rawQuery.isNotEmpty()) {
                parseQueryString(rawQuery).forEach { k, values ->
                    values.forEach { parameters.append(k, it) }
                }
            }
            params.forEach { (k, v) ->
                if (v != null) parameters.append(k, v.toString())
            }
            if (includeTokenQuery && parameters["X-Plex-Token"] == null) {
                parameters.append("X-Plex-Token", accessToken)
            }
        }.buildString()
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 500
        const val DEFAULT_CLIENT_ID = "groove-music"
        private const val PLEX_LIBRARY_IDENTIFIER = "com.plexapp.plugins.library"

        val CAPABILITIES = ProviderCapabilities(
            ratings = true,
            favourites = true,
            playlistWrite = true,
            lyrics = true,
            similarSongs = true,
            serverPlayQueue = false,
            transcodeOffset = true,
            scrobble = true,
            apiKeyAuth = false,
            localUrl = true,
            sidecar = false,
        )

        fun factory(http: HttpClient, defaultClientId: String = DEFAULT_CLIENT_ID): ProviderFactory =
            ProviderFactory { config, auth ->
                PlexProvider(http = http, config = config, auth = auth, defaultClientId = defaultClientId)
            }
    }
}
