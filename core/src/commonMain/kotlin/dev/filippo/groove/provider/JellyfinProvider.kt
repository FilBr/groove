package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.LyricLine
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class JellyfinProvider(
    private val http: HttpClient,
    override val config: ServerConfig,
    auth: ServerAuth,
    override val baseUrl: String = config.url.trimEnd('/'),
    private val deviceName: String = JELLYFIN_DEFAULT_DEVICE,
    defaultDeviceId: String = JELLYFIN_DEFAULT_DEVICE_ID,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    private val clockIso: () -> String = { Clock.System.now().toString() },
) : MusicProvider {

    val dialect: JellyfinDialect = JellyfinDialect.forType(config.type)

    private val token: String = when (auth) {
        is ServerAuth.AccessToken -> auth.token.trim().takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("AccessToken must not be blank for ${config.type}")
        is ServerAuth.ApiKey -> auth.key.trim().takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("ApiKey must not be blank for ${config.type}")
        else -> throw IllegalArgumentException("Unsupported auth ${auth::class.simpleName} for ${config.type}")
    }

    private val deviceId: String = (auth as? ServerAuth.AccessToken)
        ?.clientId?.takeIf { it.isNotBlank() }
        ?: defaultDeviceId.ifBlank { JELLYFIN_DEFAULT_DEVICE_ID }

    private val userLock = Mutex()
    private var cachedUserId: String? = (auth as? ServerAuth.AccessToken)?.userId?.takeIf { it.isNotBlank() }

    private val syncLock = Mutex()
    private var lastSyncState: Pair<String, LibrarySnapshot>? = null

    override val capabilities: ProviderCapabilities = CAPABILITIES

    override fun authHeaders(): Map<String, String> =
        config.headers + dialect.authHeaders(token = token, device = deviceName, deviceId = deviceId)

    private fun HttpRequestBuilder.applyAuthHeaders() {
        authHeaders().forEach { (k, v) -> header(k, v) }
    }

    private fun buildUrl(vararg segments: String, params: Map<String, String?> = emptyMap()): String = URLBuilder().apply {
        takeFrom(baseUrl)
        appendPathSegments(*segments)
        params.forEach { (k, v) -> if (v != null) parameters.append(k, v) }
    }.buildString()

    private suspend fun checkOk(response: HttpResponse): String {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val snippet = redact(text.trim().take(200))?.takeIf { it.isNotEmpty() }
            val detail = if (snippet != null) " ($snippet)" else ""
            throw JellyfinException("HTTP ${response.status.value} ${response.status.description}$detail")
        }
        return text
    }

    private suspend fun requireUserId(): String {
        cachedUserId?.let { return it }
        return userLock.withLock {
            cachedUserId?.let { return@withLock it }
            val user = resolveUserForToken(http, baseUrl, token, config.username, deviceId, dialect, deviceName, config.headers)
            cachedUserId = user.id
            user.id
        }
    }

    override suspend fun ping() {
        val infoResp = http.get(buildUrl("System", "Info")) { applyAuthHeaders() }
        if (infoResp.status.isSuccess()) return
        if (infoResp.status == HttpStatusCode.Unauthorized) {
            throw JellyfinException("Unauthorized (${infoResp.status.value})")
        }
        // Non-admin Jellyfin/Emby users get 403 on /System/Info; verify auth via user profile instead.
        if (infoResp.status == HttpStatusCode.Forbidden) {
            val uid = cachedUserId
            val probeUrl = if (!uid.isNullOrBlank()) buildUrl("Users", uid) else buildUrl("Users", "Me")
            checkOk(http.get(probeUrl) { applyAuthHeaders() })
            return
        }
        checkOk(infoResp)
    }

    override suspend fun serverVersion(): String? {
        val publicResp = runCatching { http.get(buildUrl("System", "Info", "Public")) { applyAuthHeaders() } }.getOrNull()
        val info = if (publicResp != null && publicResp.status.isSuccess()) {
            runCatching { json.decodeFromString<JellyfinSystemInfo>(publicResp.bodyAsText()) }.getOrNull()
        } else {
            val authResp = http.get(buildUrl("System", "Info")) { applyAuthHeaders() }
            if (authResp.status.isSuccess()) {
                runCatching { json.decodeFromString<JellyfinSystemInfo>(authResp.bodyAsText()) }.getOrNull()
            } else null
        } ?: return null

        val version = info.version?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val product = info.productName?.trim()
            ?.removeSuffix(" Server")
            ?.takeIf { it.isNotEmpty() }
            ?: if (dialect == JellyfinDialect.EMBY) "Emby" else "Jellyfin"
        return "$product $version"
    }

    override suspend fun syncSnapshot(
        cursor: String?,
        onProgress: (SyncProgress) -> Unit,
    ): LibrarySnapshot = coroutineScope {
        val uid = requireUserId()
        val previous = syncLock.withLock { lastSyncState }
        val baseSnapshot = previous?.takeIf { cursor != null && it.first == cursor }?.second
        val minDateLastSaved = if (baseSnapshot != null) cursor else null

        val progressLock = Mutex()
        var fetched = 0
        var total = 0

        suspend fun advanceProgress(deltaFetched: Int, deltaTotal: Int = 0) {
            val (f, t) = progressLock.withLock {
                fetched += deltaFetched
                total += deltaTotal
                fetched to total
            }
            onProgress(SyncProgress(f, t))
        }

        onProgress(SyncProgress(0, 0))

        val artistDtos = fetchPagedItems(uid, "MusicArtist", ARTIST_FIELDS, "SortName", minDateLastSaved, ::advanceProgress)
        val albumDtos = fetchPagedItems(uid, "MusicAlbum", ALBUM_FIELDS, "SortName", minDateLastSaved, ::advanceProgress)
        val songDtos = fetchPagedItems(uid, "Audio", AUDIO_FIELDS, "Album,ParentIndexNumber,IndexNumber", minDateLastSaved, ::advanceProgress)
        val playlistDtos = fetchPagedItems(uid, "Playlist", PLAYLIST_FIELDS, "SortName", minDateLastSaved, ::advanceProgress)

        val gate = Semaphore(concurrency.coerceAtLeast(1))
        val playlistDetails = playlistDtos.map { pl ->
            async {
                gate.withPermit {
                    val items = fetchPlaylistItems(uid, pl.id)
                    advanceProgress(deltaFetched = 1)
                    pl to items
                }
            }
        }.awaitAll()

        val allDtos = buildList {
            addAll(artistDtos)
            addAll(albumDtos)
            addAll(songDtos)
            addAll(playlistDtos)
            playlistDetails.forEach { (_, items) -> addAll(items) }
        }
        val nextCursor = maxDateLastSaved(allDtos) ?: (if (baseSnapshot != null) cursor else null)

        val albumCoverIds = buildSet {
            baseSnapshot?.albums?.forEach { if (!it.coverArt.isNullOrBlank()) add(it.id) }
            albumDtos.forEach { if (it.hasPrimaryImage) add(it.id) }
        }

        val songsById = linkedMapOf<String, Song>()
        baseSnapshot?.songs?.forEach { songsById[it.id] = it }
        songDtos.forEach { dto -> songsById[dto.id] = toSong(dto, albumCoverIds) }
        playlistDetails.forEach { (_, items) ->
            items.filter(::isAudioItem).forEach { dto ->
                if (dto.id !in songsById) songsById[dto.id] = toSong(dto, albumCoverIds)
            }
        }

        val songsByAlbum = songsById.values.filter { !it.albumId.isNullOrBlank() }.groupBy { it.albumId!! }
        val albumsById = linkedMapOf<String, Album>()
        baseSnapshot?.albums?.forEach { albumsById[it.id] = it }
        albumDtos.forEach { dto -> albumsById[dto.id] = toAlbum(dto) }

        val enrichedAlbums = albumsById.values.map { album ->
            val albumSongs = songsByAlbum[album.id].orEmpty()
            album.copy(
                songCount = if (albumSongs.isNotEmpty()) albumSongs.size else album.songCount,
                duration = album.duration ?: albumSongs.takeIf { it.isNotEmpty() }?.sumOf { it.duration },
            )
        }

        val albumCountsByArtist = enrichedAlbums
            .filter { !it.artistId.isNullOrBlank() }
            .groupingBy { it.artistId!! }
            .eachCount()

        val artistsById = linkedMapOf<String, Artist>()
        baseSnapshot?.artists?.forEach { artistsById[it.id] = it }
        artistDtos.forEach { dto -> artistsById[dto.id] = toArtist(dto) }
        val enrichedArtists = artistsById.values.map { artist ->
            val count = albumCountsByArtist[artist.id] ?: 0
            if (artist.albumCount == 0 && count > 0) artist.copy(albumCount = count) else artist
        }

        val playlistsById = linkedMapOf<String, PlaylistSnapshot>()
        baseSnapshot?.playlists?.forEach { playlistsById[it.playlist.id] = it }
        playlistDetails.forEach { (dto, items) ->
            val audioItems = items.filter(::isAudioItem)
            playlistsById[dto.id] = PlaylistSnapshot(
                playlist = Playlist(
                    id = dto.id,
                    name = dto.name,
                    songCount = audioItems.size,
                    coverArt = if (dto.hasPrimaryImage) dto.id else null,
                    owner = config.username.takeIf { it.isNotBlank() },
                ),
                songRemoteIds = audioItems.map { it.id },
            )
        }

        val snapshot = LibrarySnapshot(
            artists = enrichedArtists,
            albums = enrichedAlbums,
            songs = songsById.values.toList(),
            playlists = playlistsById.values.toList(),
            nextCursor = nextCursor,
        )
        syncLock.withLock { lastSyncState = nextCursor?.let { it to snapshot } }
        snapshot
    }

    private suspend fun fetchPagedItems(
        userId: String,
        itemType: String,
        fields: String,
        sortBy: String,
        minDateLastSaved: String?,
        onPage: suspend (deltaFetched: Int, deltaTotal: Int) -> Unit,
    ): List<BaseItemDto> {
        val byId = linkedMapOf<String, BaseItemDto>()
        var startIndex = 0
        var accountedTotal = false
        while (true) {
            val url = buildUrl(
                "Users", userId, "Items",
                params = buildMap {
                    put("Recursive", "true")
                    put("IncludeItemTypes", itemType)
                    put("Fields", fields)
                    put("SortBy", sortBy)
                    put("SortOrder", "Ascending")
                    put("StartIndex", startIndex.toString())
                    put("Limit", pageSize.toString())
                    if (minDateLastSaved != null) put("MinDateLastSaved", minDateLastSaved)
                },
            )
            val body = checkOk(http.get(url) { applyAuthHeaders() })
            val page = json.decodeFromString<JellyfinItemsResult>(body)
            val deltaTotal = if (!accountedTotal) {
                accountedTotal = true
                val baseTotal = if (page.totalRecordCount > 0) page.totalRecordCount else page.items.size
                // Count each playlist's item fetch as an extra progress step.
                if (itemType == "Playlist") baseTotal * 2 else baseTotal
            } else 0
            onPage(page.items.size, deltaTotal)
            if (page.items.isEmpty()) break
            for (item in page.items) byId[item.id] = item
            startIndex += page.items.size
            if (page.totalRecordCount > 0 && startIndex >= page.totalRecordCount) break
            if (page.items.size < pageSize) break
        }
        return byId.values.toList()
    }

    private suspend fun fetchPlaylistItems(userId: String, playlistId: String): List<BaseItemDto> {
        val url = buildUrl(
            "Playlists", playlistId, "Items",
            params = mapOf(
                "UserId" to userId,
                "Fields" to AUDIO_FIELDS,
            ),
        )
        val body = checkOk(http.get(url) { applyAuthHeaders() })
        return json.decodeFromString<JellyfinItemsResult>(body).items
    }

    override fun streamUrl(remoteSongId: String, maxBitRate: Int, format: String?): String = URLBuilder().apply {
        takeFrom(baseUrl)
        appendPathSegments("Audio", remoteSongId, "universal")
        cachedUserId?.takeIf { it.isNotBlank() }?.let { parameters.append("UserId", it) }
        parameters.append("DeviceId", deviceId)
        parameters.append("Container", UNIVERSAL_CONTAINERS)
        parameters.append("TranscodingContainer", format?.trim()?.takeIf { it.isNotEmpty() } ?: "mp3")
        parameters.append("TranscodingProtocol", "http")
        if (maxBitRate > 0) {
            val bps = (maxBitRate.toLong() * 1000L).toString()
            parameters.append("MaxStreamingBitrate", bps)
            parameters.append("AudioBitRate", bps)
        }
    }.buildString()

    override fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String, maxBitRate: Int): String = URLBuilder().apply {
        takeFrom(baseUrl)
        val ext = format.trim().trimStart('.').ifEmpty { "mp3" }
        appendPathSegments("Audio", remoteSongId, "stream.$ext")
        parameters.append("StartTimeTicks", (offsetSeconds.coerceAtLeast(0).toLong() * JELLYFIN_TICKS_PER_SECOND).toString())
        parameters.append("AudioBitRate", (maxBitRate.coerceAtLeast(1).toLong() * 1000L).toString())
        parameters.append("Static", "false")
    }.buildString()

    override fun downloadUrl(remoteSongId: String): String =
        buildUrl("Items", remoteSongId, "Download")

    override fun coverUrl(remoteCoverId: String?, size: Int): String? {
        val id = remoteCoverId?.takeIf { it.isNotBlank() } ?: return null
        return buildUrl(
            "Items", id, "Images", "Primary",
            params = mapOf("maxWidth" to size.toString(), "quality" to "90"),
        )
    }

    override suspend fun lyrics(song: Song): Lyrics? {
        val parsed = CanonicalId.parse(song.id)
        val remoteId = if (parsed != null && parsed.serverId == config.id) parsed.remoteId else song.id
        val response = http.get(buildUrl("Audio", remoteId, "Lyrics")) { applyAuthHeaders() }
        if (response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.NoContent) return null
        val body = checkOk(response)
        if (body.isBlank()) return null
        val dto = runCatching { json.decodeFromString<JellyfinLyricsResponse>(body) }.getOrNull() ?: return null
        if (dto.lyrics.isEmpty()) return null
        val hasTimestamps = dto.lyrics.any { it.start != null }
        val synced = if (dto.metadata?.isSynced != null) dto.metadata.isSynced && hasTimestamps else hasTimestamps
        val lines = if (synced) {
            dto.lyrics.map { LyricLine(start = ticksToMillis(it.start), value = it.text) }
        } else {
            dto.lyrics
                .map { it.text.trim() }
                .dropWhile { it.isEmpty() }
                .dropLastWhile { it.isEmpty() }
                .map { LyricLine(start = 0L, value = it) }
        }
        return if (lines.isEmpty()) null else Lyrics(synced = synced, lines = lines)
    }

    override suspend fun setStarred(remoteId: String, starred: Boolean) {
        val uid = requireUserId()
        val url = buildUrl("Users", uid, "FavoriteItems", remoteId)
        val resp = if (starred) {
            http.post(url) { applyAuthHeaders() }
        } else {
            http.delete(url) { applyAuthHeaders() }
        }
        checkOk(resp)
        syncLock.withLock { lastSyncState = null }
    }

    override suspend fun setRating(remoteId: String, rating: Int) {
        // Jellyfin/Emby have no native 1-5 star rating endpoint; advertised via capabilities.ratings = false.
    }

    override suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long?) {
        if (!submission) {
            val payload = json.encodeToString(JellyfinPlaybackStartInfo(itemId = remoteSongId))
            checkOk(
                http.post(buildUrl("Sessions", "Playing")) {
                    applyAuthHeaders()
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                },
            )
            return
        }
        val stopPayload = json.encodeToString(JellyfinPlaybackStopInfo(itemId = remoteSongId))
        runCatching {
            checkOk(
                http.post(buildUrl("Sessions", "Playing", "Stopped")) {
                    applyAuthHeaders()
                    contentType(ContentType.Application.Json)
                    setBody(stopPayload)
                },
            )
        }
        val uid = requireUserId()
        val datePlayed = timeMs?.let { Instant.fromEpochMilliseconds(it).toString() }
        val playedUrl = buildUrl(
            "Users", uid, "PlayedItems", remoteSongId,
            params = mapOf("datePlayed" to datePlayed),
        )
        checkOk(http.post(playedUrl) { applyAuthHeaders() })
        syncLock.withLock { lastSyncState = null }
    }

    override suspend fun similarSongs(remoteSongId: String, count: Int): List<Song> {
        val uid = requireUserId()
        val url = buildUrl(
            "Items", remoteSongId, "Similar",
            params = mapOf(
                "UserId" to uid,
                "Limit" to count.toString(),
                "Fields" to AUDIO_FIELDS,
            ),
        )
        val body = checkOk(http.get(url) { applyAuthHeaders() })
        return json.decodeFromString<JellyfinItemsResult>(body).items.map { toSong(it) }
    }

    override suspend fun artistInfo(remoteArtistId: String): ArtistInfo {
        val uid = requireUserId()
        val itemBody = checkOk(
            http.get(
                buildUrl(
                    "Users", uid, "Items", remoteArtistId,
                    params = mapOf("Fields" to "Overview,ProviderIds"),
                ),
            ) { applyAuthHeaders() },
        )
        val artistItem = json.decodeFromString<BaseItemDto>(itemBody)
        val similar = runCatching {
            val simBody = checkOk(
                http.get(
                    buildUrl(
                        "Artists", remoteArtistId, "Similar",
                        params = mapOf(
                            "UserId" to uid,
                            "Limit" to "12",
                            "Fields" to ARTIST_FIELDS,
                        ),
                    ),
                ) { applyAuthHeaders() },
            )
            json.decodeFromString<JellyfinItemsResult>(simBody).items.map(::toArtist)
        }.getOrDefault(emptyList())

        return ArtistInfo(
            biography = artistItem.overview?.takeIf { it.isNotBlank() },
            musicBrainzId = artistItem.musicBrainzArtistId,
            largeImageUrl = if (artistItem.hasPrimaryImage) coverUrl(artistItem.id, 600) else null,
            similarArtist = similar,
        )
    }

    override suspend fun topSongs(artistName: String, count: Int): List<Song> {
        val uid = requireUserId()
        val lookupBody = runCatching {
            checkOk(
                http.get(
                    buildUrl(
                        "Users", uid, "Items",
                        params = mapOf(
                            "SearchTerm" to artistName,
                            "Recursive" to "true",
                            "IncludeItemTypes" to "MusicArtist",
                            "Limit" to "5",
                        ),
                    ),
                ) { applyAuthHeaders() },
            )
        }.getOrNull()
        val matchedArtistId = lookupBody?.let { body ->
            val items = runCatching { json.decodeFromString<JellyfinItemsResult>(body).items }.getOrDefault(emptyList())
            items.firstOrNull { it.name.equals(artistName, ignoreCase = true) }?.id ?: items.firstOrNull()?.id
        }
        val params = buildMap {
            if (!matchedArtistId.isNullOrBlank()) {
                put("ArtistIds", matchedArtistId)
            } else {
                put("Artists", artistName)
            }
            put("Recursive", "true")
            put("IncludeItemTypes", "Audio")
            put("SortBy", "PlayCount")
            put("SortOrder", "Descending")
            put("Limit", count.toString())
            put("Fields", AUDIO_FIELDS)
        }
        val body = checkOk(http.get(buildUrl("Users", uid, "Items", params = params)) { applyAuthHeaders() })
        return json.decodeFromString<JellyfinItemsResult>(body).items.map { toSong(it) }
    }

    override suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String {
        val uid = requireUserId()
        val payload = json.encodeToString(
            JellyfinCreatePlaylistRequest(name = name, ids = songRemoteIds, userId = uid),
        )
        val body = checkOk(
            http.post(buildUrl("Playlists")) {
                applyAuthHeaders()
                contentType(ContentType.Application.Json)
                setBody(payload)
            },
        )
        return json.decodeFromString<JellyfinCreatePlaylistResponse>(body).id
    }

    override suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>) {
        if (songRemoteIds.isEmpty()) return
        val uid = requireUserId()
        val url = buildUrl(
            "Playlists", remotePlaylistId, "Items",
            params = mapOf("ids" to songRemoteIds.joinToString(","), "userId" to uid),
        )
        checkOk(http.post(url) { applyAuthHeaders() })
    }

    override suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>) {
        if (indices.isEmpty()) return
        val uid = requireUserId()
        val items = fetchPlaylistItems(uid, remotePlaylistId)
        val entryIds = indices.mapNotNull { idx ->
            items.getOrNull(idx)?.let { it.playlistItemId?.takeIf { id -> id.isNotBlank() } ?: it.id }
        }.distinct()
        if (entryIds.isEmpty()) return
        val url = buildUrl(
            "Playlists", remotePlaylistId, "Items",
            params = mapOf("entryIds" to entryIds.joinToString(",")),
        )
        checkOk(http.delete(url) { applyAuthHeaders() })
    }

    override suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>) {
        val uid = requireUserId()
        val current = fetchPlaylistItems(uid, remotePlaylistId)
        val existingEntries = current.map { it.playlistItemId?.takeIf { id -> id.isNotBlank() } ?: it.id }
        if (existingEntries.isNotEmpty()) {
            val delUrl = buildUrl(
                "Playlists", remotePlaylistId, "Items",
                params = mapOf("entryIds" to existingEntries.joinToString(",")),
            )
            checkOk(http.delete(delUrl) { applyAuthHeaders() })
        }
        if (songRemoteIds.isNotEmpty()) addToPlaylist(remotePlaylistId, songRemoteIds)
    }

    override suspend fun deletePlaylist(remotePlaylistId: String) {
        checkOk(http.delete(buildUrl("Items", remotePlaylistId)) { applyAuthHeaders() })
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 500
        const val DEFAULT_CONCURRENCY = 6
        const val UNIVERSAL_CONTAINERS = "opus,mp3,aac,m4a,flac,webma,webm,wav,ogg"

        private const val ARTIST_FIELDS = "ProviderIds,DateLastSaved"
        private const val ALBUM_FIELDS = "ProviderIds,Genres,DateCreated,DateLastSaved,MediaSources"
        private const val AUDIO_FIELDS = "ProviderIds,Genres,MediaSources,DateCreated,DateLastSaved"
        private const val PLAYLIST_FIELDS = "DateCreated,DateLastSaved"

        internal val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        val CAPABILITIES = ProviderCapabilities(
            ratings = false,
            favourites = true,
            playlistWrite = true,
            lyrics = true,
            similarSongs = true,
            serverPlayQueue = false,
            transcodeOffset = true,
            scrobble = true,
            apiKeyAuth = true,
            localUrl = true,
            sidecar = true,
        )

        /** Signs in via /Users/AuthenticateByName and returns a persistent AccessToken. */
        @Throws(Exception::class)
        suspend fun authenticateByName(
            http: HttpClient,
            baseUrl: String,
            username: String,
            password: String,
            deviceId: String = JELLYFIN_DEFAULT_DEVICE_ID,
            dialect: JellyfinDialect = JellyfinDialect.JELLYFIN,
            deviceName: String = JELLYFIN_DEFAULT_DEVICE,
            headers: Map<String, String> = emptyMap(),
        ): ServerAuth.AccessToken {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val url = URLBuilder().apply {
                takeFrom(cleanBase)
                appendPathSegments("Users", "AuthenticateByName")
            }.buildString()
            val authHeaders = headers + dialect.authHeaders(token = null, device = deviceName, deviceId = deviceId)
            val response = http.post(url) {
                authHeaders.forEach { (k, v) -> header(k, v) }
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(JellyfinAuthRequest(username = username, pw = password)))
            }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                val snippet = redact(text.trim().take(200))?.takeIf { it.isNotEmpty() }
                val detail = if (snippet != null) " ($snippet)" else ""
                throw JellyfinException("Authentication failed: HTTP ${response.status.value}$detail")
            }
            val parsed = json.decodeFromString<JellyfinAuthResponse>(text)
            if (parsed.accessToken.isBlank()) throw JellyfinException("Server returned empty access token")
            return ServerAuth.AccessToken(
                token = parsed.accessToken,
                userId = parsed.user?.id.orEmpty(),
                clientId = deviceId,
            )
        }

        /** Validates an API key via /Users/Me (falling back to /Users) and returns AccessToken + resolved username. */
        @Throws(Exception::class)
        suspend fun authenticateApiKey(
            http: HttpClient,
            baseUrl: String,
            apiKey: String,
            username: String = "",
            deviceId: String = JELLYFIN_DEFAULT_DEVICE_ID,
            dialect: JellyfinDialect = JellyfinDialect.JELLYFIN,
            deviceName: String = JELLYFIN_DEFAULT_DEVICE,
            headers: Map<String, String> = emptyMap(),
        ): Pair<ServerAuth.AccessToken, String> {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) throw IllegalArgumentException("API key must not be blank")
            val user = resolveUserForToken(http, baseUrl.trim().trimEnd('/'), cleanKey, username, deviceId, dialect, deviceName, headers)
            return ServerAuth.AccessToken(
                token = cleanKey,
                userId = user.id,
                clientId = deviceId,
            ) to user.name.ifBlank { username }
        }

        internal suspend fun resolveUserForToken(
            http: HttpClient,
            cleanBase: String,
            token: String,
            preferredUsername: String,
            deviceId: String,
            dialect: JellyfinDialect,
            deviceName: String,
            headers: Map<String, String>,
        ): JellyfinUserDto {
            val reqHeaders = headers + dialect.authHeaders(token = token, device = deviceName, deviceId = deviceId)
            val meUrl = URLBuilder().apply {
                takeFrom(cleanBase)
                appendPathSegments("Users", "Me")
            }.buildString()
            val meResp = http.get(meUrl) { reqHeaders.forEach { (k, v) -> header(k, v) } }
            if (meResp.status.isSuccess()) {
                val meBody = meResp.bodyAsText()
                val user = runCatching { json.decodeFromString<JellyfinUserDto>(meBody) }.getOrNull()
                if (user != null && user.id.isNotBlank()) return user
            }
            if (meResp.status == HttpStatusCode.Unauthorized) {
                throw JellyfinException("Invalid API key or token (HTTP 401)")
            }
            // Admin dashboard API keys are not bound to a session user, so fall back to /Users.
            val usersUrl = URLBuilder().apply {
                takeFrom(cleanBase)
                appendPathSegments("Users")
            }.buildString()
            val usersResp = http.get(usersUrl) { reqHeaders.forEach { (k, v) -> header(k, v) } }
            val usersBody = usersResp.bodyAsText()
            if (!usersResp.status.isSuccess()) {
                throw JellyfinException("Could not resolve user: HTTP ${usersResp.status.value}")
            }
            val users = json.decodeFromString<List<JellyfinUserDto>>(usersBody)
            val trimmed = preferredUsername.trim()
            val matched = if (trimmed.isNotEmpty()) {
                users.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
            } else null
            return matched ?: users.firstOrNull() ?: throw JellyfinException("No users found on server")
        }

        internal fun toArtist(dto: BaseItemDto): Artist = Artist(
            id = dto.id,
            name = dto.name,
            albumCount = dto.albumCount ?: dto.childCount ?: 0,
            coverArt = if (dto.hasPrimaryImage) dto.id else null,
            musicBrainzId = dto.musicBrainzArtistId,
        )

        internal fun toAlbum(dto: BaseItemDto): Album {
            val artistName = dto.albumArtist?.takeIf { it.isNotBlank() }
                ?: dto.albumArtists.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                ?: dto.artistItems.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                ?: dto.artists.firstOrNull()?.takeIf { it.isNotBlank() }
            val artistId = dto.albumArtists.firstOrNull()?.id?.takeIf { it.isNotBlank() }
                ?: dto.artistItems.firstOrNull()?.id?.takeIf { it.isNotBlank() }
            return Album(
                id = dto.id,
                name = dto.name,
                artist = artistName,
                artistId = artistId,
                coverArt = if (dto.hasPrimaryImage) dto.id else null,
                songCount = dto.childCount ?: 0,
                year = dto.productionYear,
                duration = dto.runTimeTicks?.let(::ticksToSeconds),
                playCount = dto.userData?.playCount?.takeIf { it > 0 }?.toLong(),
                genre = dto.genres.firstOrNull()?.takeIf { it.isNotBlank() },
                played = dto.userData?.lastPlayedDate?.takeIf { it.isNotBlank() },
                musicBrainzId = dto.musicBrainzAlbumId,
                userRating = ratingToStars(dto.userData?.rating),
            )
        }

        internal fun toSong(dto: BaseItemDto, albumCoverIds: Set<String> = emptySet()): Song {
            val artistRefs = when {
                dto.artistItems.isNotEmpty() -> dto.artistItems
                    .filter { it.name.isNotBlank() }
                    .map { ArtistRef(id = it.id, name = it.name) }
                dto.artists.isNotEmpty() -> dto.artists
                    .filter { it.isNotBlank() }
                    .map { ArtistRef(id = "", name = it) }
                else -> emptyList()
            }
            val artistDisplay = dto.artists.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(", ")
                ?: artistRefs.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name }
                ?: dto.albumArtist?.takeIf { it.isNotBlank() }
            val primaryArtistId = dto.artistItems.firstOrNull()?.id?.takeIf { it.isNotBlank() }
                ?: dto.albumArtists.firstOrNull()?.id?.takeIf { it.isNotBlank() }
            val mediaSource = dto.mediaSources.firstOrNull()
            val audioStream = mediaSource?.mediaStreams?.firstOrNull { it.type.equals("Audio", ignoreCase = true) }
            val rawBitrate = mediaSource?.bitrate ?: audioStream?.bitRate
            val bitRateKbps = rawBitrate?.takeIf { it > 0 }?.let { if (it > 10_000) it / 1000 else it }
            val albumId = dto.albumId?.takeIf { it.isNotBlank() }
            val coverArt = when {
                dto.hasPrimaryImage -> dto.id
                !dto.albumPrimaryImageTag.isNullOrBlank() && albumId != null -> albumId
                albumId != null && albumId in albumCoverIds -> albumId
                else -> null
            }
            val starred = if (dto.userData?.isFavorite == true) {
                dto.userData.lastPlayedDate?.takeIf { it.isNotBlank() } ?: "1970-01-01T00:00:00Z"
            } else null

            return Song(
                id = dto.id,
                title = dto.name,
                artist = artistDisplay,
                album = dto.album?.takeIf { it.isNotBlank() },
                albumId = albumId,
                coverArt = coverArt,
                duration = ticksToSeconds(dto.runTimeTicks),
                track = dto.indexNumber,
                discNumber = dto.parentIndexNumber,
                suffix = mediaSource?.container?.substringBefore(',')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
                bitRate = bitRateKbps,
                artistId = primaryArtistId,
                year = dto.productionYear,
                genre = dto.genres.firstOrNull()?.takeIf { it.isNotBlank() },
                playCount = dto.userData?.playCount?.takeIf { it > 0 },
                userRating = ratingToStars(dto.userData?.rating),
                starred = starred,
                played = dto.userData?.lastPlayedDate?.takeIf { it.isNotBlank() },
                samplingRate = audioStream?.sampleRate,
                bitDepth = audioStream?.bitDepth,
                size = mediaSource?.size,
                artists = artistRefs,
                displayAlbumArtist = dto.albumArtist?.takeIf { it.isNotBlank() },
                musicBrainzId = dto.musicBrainzTrackId,
            )
        }

        private fun isAudioItem(dto: BaseItemDto): Boolean =
            dto.type == null || dto.type.equals("Audio", ignoreCase = true)

        private fun ratingToStars(rating: Double?): Int? {
            val value = rating?.takeIf { it > 0.0 } ?: return null
            val scaled = if (value > 5.0) value / 2.0 else value
            return scaled.roundToInt().coerceIn(1, 5)
        }

        private fun maxDateLastSaved(items: List<BaseItemDto>): String? =
            items.mapNotNull { it.dateLastSaved?.takeIf { ts -> ts.isNotBlank() } }.maxOrNull()

        fun factory(
            http: HttpClient,
            deviceName: String = JELLYFIN_DEFAULT_DEVICE,
            deviceId: String = JELLYFIN_DEFAULT_DEVICE_ID,
        ): ProviderFactory = ProviderFactory { config, auth ->
            JellyfinProvider(http, config, auth, deviceName = deviceName, defaultDeviceId = deviceId)
        }
    }
}
