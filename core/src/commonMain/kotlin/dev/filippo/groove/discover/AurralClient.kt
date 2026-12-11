package dev.filippo.groove.discover

import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.platform.md5Hex
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock

private data class AurralTrackMeta(
    val track: RemoteTrack,
    val trackMbid: String?,
    val releaseMbid: String?,
    val artistMbid: String?,
)

private data class CachedAurralAlbum(
    val detail: RemoteAlbumDetail,
    val artistMbid: String?,
    val releaseMbid: String?,
    val tracks: List<AurralTrackMeta>,
)

internal data class AurralSearchTrackMeta(
    val artistMbid: String?,
    val albumMbid: String?,
    val trackMbid: String?,
    val releaseYear: String?,
)

/**
 * Aurral client using API-key authentication (`X-Api-Key`), MusicBrainz catalog routes,
 * single-track & album acquisition endpoints, and Aurral's Discover shelves.
 */
class AurralClient(
    private val http: HttpClient,
    val settings: AurralSettings,
    private val cache: ResponseCache? = null,
) : AcquireClient {
    override val backend: AcquireBackend = AcquireBackend.AURRAL
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    internal val base = settings.url.trim().trimEnd('/')
    override val baseUrl: String get() = base

    private val albums = mutableMapOf<String, CachedAurralAlbum>()
    private val discographies = mutableMapOf<String, List<RemoteAlbum>>()
    private val searches = mutableMapOf<String, RemoteSearch>()
    private val artistIds = mutableMapOf<String, RemoteArtist?>()
    internal val artistMbidsByAlbum = mutableMapOf<String, String>()
    internal val searchTracksMeta = mutableMapOf<String, AurralSearchTrackMeta>()
    internal val addLock = Mutex()

    override val discovery: AurralDiscovery = AurralDiscovery(this)

    private fun HttpRequestBuilder.auth() {
        header("X-Api-Key", settings.apiKey.trim())
        header("Accept", "application/json")
    }

    private suspend fun read(response: HttpResponse): JsonElement {
        val text = response.bodyAsText()
        val body = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val obj = body as? JsonObject
        if (!response.status.isSuccess()) {
            val error = obj?.get("error")
            val message = obj?.str("message")
                ?: (error as? JsonObject)?.str("message")
                ?: (error as? JsonPrimitive)?.contentOrNull
            throw AurralException(
                when (response.status.value) {
                    401 -> "Aurral rejected the API key"
                    403 -> message ?: "This API key doesn't have permission for that"
                    else -> message ?: "Aurral answered HTTP ${response.status.value}"
                },
            )
        }
        return body ?: throw AurralException(
            if (text.trimStart().startsWith("<")) "Aurral isn't reachable right now"
            else "Aurral sent an unreadable answer",
        )
    }

    internal suspend fun getJson(path: String, params: Map<String, String> = emptyMap()): JsonElement =
        read(http.get(base + path) { auth(); params.forEach { (k, v) -> parameter(k, v) } })

    /** Answers served from the saved copy because Aurral couldn't be reached. */
    internal var fallbacks = 0

    internal suspend fun getJsonSaved(
        path: String,
        params: Map<String, String> = emptyMap(),
        savedOnly: Boolean = false,
    ): JsonElement {
        val cacheSuffix = if (params.isEmpty()) "" else "?" + params.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
        val key = md5Hex("aurral|$path$cacheSuffix")
        fun saved() = cache?.read(key)?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
        if (savedOnly) return saved() ?: throw AurralException("Nothing saved yet")
        return try {
            getJson(path, params).also { body -> runCatching { cache?.write(key, body.toString()) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            saved()?.also { fallbacks++ } ?: throw e
        }
    }

    internal suspend fun postJson(path: String, body: JsonObject): JsonElement = read(
        http.post(base + path) {
            auth()
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        },
    )

    internal fun resolveUrl(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("/")) base + it else it
    }

    @Throws(Exception::class)
    override suspend fun check(): String {
        val health = getJson("/api/health") as? JsonObject
        // /api/discover/status enforces requireAuth so invalid API keys always fail with 401.
        getJson("/api/discover/status")
        return health?.str("appVersion") ?: health?.str("version").orEmpty()
    }

    @Throws(Exception::class)
    override suspend fun search(query: String): RemoteSearch {
        val trimmed = query.trim()
        val key = trimmed.lowercase()
        searches[key]?.let { return it }
        val data = getJson("/api/search/unified", mapOf("q" to trimmed, "limit" to "15")) as JsonObject
        val artists = data.list("artists").mapNotNull { it.toAurralArtist() }
        val albumsList = data.list("albums").mapNotNull { it.toAurralSearchAlbum() }
        val tracks = data.list("tracks").mapNotNull { it.toAurralSearchTrack() }
        val result = RemoteSearch(artists, albumsList, tracks)
        searches[key] = result
        return result
    }

    @Throws(Exception::class)
    override suspend fun findArtist(name: String): RemoteArtist? {
        val key = Names.normalize(name)
        if (artistIds.containsKey(key)) return artistIds[key]
        val found = search(name).artists.firstOrNull { Names.normalize(it.name) == key }
        artistIds[key] = found
        return found
    }

    @Throws(Exception::class)
    override suspend fun discography(artistId: String, artistName: String): List<RemoteAlbum> {
        discographies[artistId]?.let { return it }
        val data = getJson(
            "/api/artists/${artistId.encodeURLPathPart()}",
            mapOf("artistName" to artistName, "mode" to "discography"),
        ) as JsonObject
        val resolvedArtistId = data.str("id") ?: artistId
        val out = data.list("release-groups").mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            val title = o.str("title") ?: return@mapNotNull null
            val credit = firstCredit(o)
            val creditArtistId = credit.second ?: resolvedArtistId
            if (creditArtistId.isNotBlank()) artistMbidsByAlbum[id] = creditArtistId
            RemoteAlbum(
                id = id,
                title = title,
                artist = credit.first ?: artistName,
                imageUrl = resolveUrl(o.str("coverUrl")),
                releaseDate = o.str("first-release-date").orEmpty(),
                albumType = normalizeAlbumType(o.str("primary-type"), o.stringList("secondary-types")),
                trackCount = o.int("trackCount") ?: 0,
                source = "musicbrainz",
            )
        }.distinctBy { it.id }.sortedByDescending { it.releaseDate }
        discographies[artistId] = out
        return out
    }

    @Throws(Exception::class)
    override suspend fun album(album: RemoteAlbum): RemoteAlbumDetail =
        loadAlbum(album.id, album.title, album.artist, album).detail

    @Throws(Exception::class)
    override suspend fun albumById(id: String, title: String, artist: String): RemoteAlbumDetail =
        loadAlbum(id, title, artist, null).detail

    private suspend fun loadAlbum(
        id: String,
        title: String,
        artist: String,
        known: RemoteAlbum?,
    ): CachedAurralAlbum {
        albums[id]?.let { cached ->
            if (known == null) return cached
            val merged = cached.detail.album.copy(
                albumType = known.albumType.ifEmpty { cached.detail.album.albumType },
                imageUrl = cached.detail.album.imageUrl ?: known.imageUrl,
                releaseDate = cached.detail.album.releaseDate.ifEmpty { known.releaseDate },
            )
            return cached.copy(detail = cached.detail.copy(album = merged))
        }
        val encoded = id.encodeURLPathPart()
        val (rg, rawTracksElement) = coroutineScope {
            val rgJob = async { runCatching { getJson("/api/artists/release-group/$encoded") as? JsonObject }.getOrNull() }
            val tracksJob = async { runCatching { getJson("/api/artists/release-group/$encoded/tracks") }.getOrNull() }
            rgJob.await() to tracksJob.await()
        }
        val rawTracks = extractTrackEntries(rawTracksElement).ifEmpty { extractTrackEntries(rg) }
        val credit = rg?.let { firstCredit(it) }
        val artistMbid = credit?.second ?: artistMbidsByAlbum[id]
        if (!artistMbid.isNullOrBlank()) artistMbidsByAlbum[id] = artistMbid
        val resolvedTitle = rg?.str("title") ?: known?.title ?: title
        val resolvedArtist = credit?.first ?: known?.artist?.ifBlank { null } ?: artist
        val resolvedCover = resolveUrl(rg?.str("coverUrl")) ?: known?.imageUrl
        val resolvedDate = rg?.str("first-release-date") ?: known?.releaseDate.orEmpty()
        val resolvedType = if (rg != null) {
            normalizeAlbumType(rg.str("primary-type"), rg.stringList("secondary-types"))
        } else {
            known?.albumType.orEmpty().ifEmpty { "album" }
        }
        val baseAlbum = RemoteAlbum(
            id = id,
            title = resolvedTitle,
            artist = resolvedArtist,
            imageUrl = resolvedCover,
            releaseDate = resolvedDate,
            albumType = resolvedType,
            trackCount = known?.trackCount ?: 0,
            source = "musicbrainz",
        )
        val trackMetas = rawTracks.mapIndexedNotNull { idx, (discHint, o) ->
            val rec = o["recording"] as? JsonObject
            val trackTitle = o.str("title") ?: o.str("trackName") ?: o.str("name") ?: rec?.str("title") ?: return@mapIndexedNotNull null
            val number = o.int("trackNumber") ?: o.int("position") ?: o.str("number")?.toIntOrNull() ?: (idx + 1)
            val disc = o.int("discNumber") ?: o.int("disc") ?: discHint
            val trackMbid = o.str("mbid") ?: o.str("recordingMbid") ?: o.str("recordingId") ?: rec?.str("id") ?: o.str("id")
            val trackId = o.str("id") ?: trackMbid ?: "$id:$disc:$number"
            val credits = o.list("credits").mapNotNull { (it as? JsonObject)?.str("name") }.filter { it.isNotBlank() }
                .ifEmpty { listOfNotNull(firstCredit(o).first ?: rec?.let { firstCredit(it).first }) }
            val duration = (o["length"] as? JsonPrimitive)?.longOrNull
                ?: (o["durationMs"] as? JsonPrimitive)?.longOrNull
                ?: (rec?.get("length") as? JsonPrimitive)?.longOrNull
                ?: 0L
            val releaseMbid = o.str("releaseMbid")?.takeIf { UUID_RE.matches(it) }
            AurralTrackMeta(
                track = RemoteTrack(
                    id = trackId,
                    title = trackTitle,
                    artists = credits.ifEmpty { listOf(resolvedArtist) },
                    albumId = id,
                    albumTitle = resolvedTitle,
                    imageUrl = resolvedCover,
                    durationMs = duration,
                    number = number,
                    disc = disc,
                ),
                trackMbid = trackMbid,
                releaseMbid = releaseMbid,
                artistMbid = artistMbid,
            )
        }
        val finalAlbum = baseAlbum.copy(trackCount = maxOf(baseAlbum.trackCount, trackMetas.size))
        val releaseMbid = trackMetas.firstNotNullOfOrNull { it.releaseMbid }
            ?: (rg?.list("releases")?.firstOrNull() as? JsonObject)?.str("id")?.takeIf { UUID_RE.matches(it) }
        val cached = CachedAurralAlbum(
            detail = RemoteAlbumDetail(finalAlbum, trackMetas.map { it.track }),
            artistMbid = artistMbid,
            releaseMbid = releaseMbid,
            tracks = trackMetas,
        )
        albums[id] = cached
        return cached
    }

    /**
     * Full album when [trackIds] is empty -> `/api/library/albums/request`.
     * Specific track(s) when [trackIds] is non-empty -> `/api/library/downloads/track` per track
     * so single-track grabs never download the whole album.
     */
    @Throws(Exception::class)
    override suspend fun request(album: RemoteAlbum, trackIds: List<String>): Int = addLock.withLock {
        if (trackIds.isEmpty()) {
            requestFullAlbum(album)
        } else {
            requestSelectedTracks(album, trackIds.toSet())
        }
    }

    /** Directly downloads a single track without requesting its full album. */
    @Throws(Exception::class)
    override suspend fun requestTrack(track: RemoteTrack): Int = addLock.withLock {
        val searchMeta = searchTracksMeta[track.id]
        val cachedAlbum = track.albumId.takeIf { it.isNotBlank() }?.let { albums[it] }
        val albumTrackMeta = cachedAlbum?.tracks?.firstOrNull { it.track.id == track.id }
        val artistMbid = searchMeta?.artistMbid
            ?: albumTrackMeta?.artistMbid
            ?: cachedAlbum?.artistMbid
            ?: track.albumId.takeIf { it.isNotBlank() }?.let { artistMbidsByAlbum[it] }
        val albumMbid = searchMeta?.albumMbid ?: track.albumId.takeIf { it.isNotBlank() }
        val trackMbid = searchMeta?.trackMbid ?: albumTrackMeta?.trackMbid ?: track.id.takeIf { UUID_RE.matches(it) }
        val releaseMbid = albumTrackMeta?.releaseMbid ?: cachedAlbum?.releaseMbid
        val releaseYear = searchMeta?.releaseYear ?: cachedAlbum?.detail?.album?.year?.takeIf { it.isNotBlank() }
        val allTitles = cachedAlbum?.detail?.tracks?.map { it.title }
        submitTrackDownload(
            artistName = track.artists.firstOrNull()?.takeIf { it.isNotBlank() } ?: track.artist,
            trackName = track.title,
            albumName = track.albumTitle.takeIf { it.isNotBlank() },
            artistMbid = artistMbid,
            albumMbid = albumMbid,
            releaseMbid = releaseMbid,
            trackMbid = trackMbid,
            releaseYear = releaseYear,
            durationMs = track.durationMs.takeIf { it > 0 },
            trackNumber = track.number.takeIf { it > 0 },
            discNumber = track.disc.takeIf { it > 0 },
            albumTrackCount = allTitles?.size?.takeIf { it > 0 },
            albumTrackTitles = allTitles,
        )
    }

    @Throws(Exception::class)
    override suspend fun requestAlbums(albums: List<RemoteAlbum>): Int = addLock.withLock {
        var added = 0
        var failure: Exception? = null
        for (album in albums) {
            try {
                added += requestFullAlbum(album)
            } catch (e: Exception) {
                failure = e
            }
        }
        if (added == 0 && failure != null) throw failure
        added
    }

    internal suspend fun requestDiscoverTrack(
        track: DiscoverTrack,
        artistMbid: String?,
        albumMbid: String?,
        trackMbid: String?,
    ): Int = addLock.withLock {
        submitTrackDownload(
            artistName = track.artist,
            trackName = track.title,
            albumName = track.album.takeIf { it.isNotBlank() },
            artistMbid = artistMbid,
            albumMbid = albumMbid ?: track.albumId?.takeIf { it.isNotBlank() },
            releaseMbid = null,
            trackMbid = trackMbid ?: track.id.takeIf { UUID_RE.matches(it) },
            releaseYear = null,
            durationMs = track.durationMs.takeIf { it > 0 },
            trackNumber = null,
            discNumber = null,
            albumTrackCount = null,
            albumTrackTitles = null,
        )
    }

    private suspend fun requestFullAlbum(album: RemoteAlbum): Int {
        var artistMbid = artistMbidsByAlbum[album.id]
        var releaseMbid = albums[album.id]?.releaseMbid
        if (artistMbid.isNullOrBlank()) {
            val loaded = runCatching { loadAlbum(album.id, album.title, album.artist, album) }.getOrNull()
            artistMbid = loaded?.artistMbid
            releaseMbid = releaseMbid ?: loaded?.releaseMbid
        }
        if (artistMbid.isNullOrBlank() && album.artist.isNotBlank()) {
            artistMbid = runCatching { findArtist(album.artist)?.id }.getOrNull()
        }
        if (artistMbid.isNullOrBlank()) {
            val loaded = loadAlbum(album.id, album.title, album.artist, album)
            return requestSelectedTracks(loaded.detail.album, loaded.detail.tracks.map { it.id }.toSet())
        }
        val body = buildJsonObject {
            put("albumMbid", album.id)
            put("albumName", album.title)
            put("artistMbid", artistMbid)
            put("artistName", album.artist)
            releaseMbid?.takeIf { UUID_RE.matches(it) }?.let { put("releaseMbid", it) }
        }
        val result = postJson("/api/library/albums/request", body) as? JsonObject
        val jobCount = result?.list("jobIds")?.size ?: 0
        if (jobCount > 0) return jobCount
        return if (result?.get("queued")?.bool() == true) maxOf(album.trackCount, 1) else 0
    }

    private suspend fun requestSelectedTracks(album: RemoteAlbum, only: Set<String>): Int {
        val loaded = loadAlbum(album.id, album.title, album.artist, album)
        val allTitles = loaded.detail.tracks.map { it.title }
        val selected = loaded.tracks.filter { it.track.id in only }
        var added = 0
        var failure: Exception? = null
        for (meta in selected) {
            try {
                added += submitTrackDownload(
                    artistName = meta.track.artists.firstOrNull()?.takeIf { it.isNotBlank() } ?: album.artist,
                    trackName = meta.track.title,
                    albumName = loaded.detail.album.title,
                    artistMbid = meta.artistMbid ?: loaded.artistMbid,
                    albumMbid = loaded.detail.album.id,
                    releaseMbid = meta.releaseMbid ?: loaded.releaseMbid,
                    trackMbid = meta.trackMbid,
                    releaseYear = loaded.detail.album.year.takeIf { it.isNotBlank() },
                    durationMs = meta.track.durationMs.takeIf { it > 0 },
                    trackNumber = meta.track.number.takeIf { it > 0 },
                    discNumber = meta.track.disc.takeIf { it > 0 },
                    albumTrackCount = allTitles.size.takeIf { it > 0 },
                    albumTrackTitles = allTitles,
                )
            } catch (e: Exception) {
                failure = e
            }
        }
        if (added == 0 && failure != null && selected.size == 1) throw failure
        return added
    }

    private suspend fun submitTrackDownload(
        artistName: String,
        trackName: String,
        albumName: String?,
        artistMbid: String?,
        albumMbid: String?,
        releaseMbid: String?,
        trackMbid: String?,
        releaseYear: String?,
        durationMs: Long?,
        trackNumber: Int?,
        discNumber: Int?,
        albumTrackCount: Int?,
        albumTrackTitles: List<String>?,
    ): Int {
        val body = buildJsonObject {
            put("artistName", artistName)
            put("trackName", trackName)
            albumName?.takeIf { it.isNotBlank() }?.let { put("albumName", it) }
            artistMbid?.takeIf { it.isNotBlank() }?.let { put("artistMbid", it) }
            albumMbid?.takeIf { it.isNotBlank() }?.let { put("albumMbid", it) }
            releaseMbid?.takeIf { UUID_RE.matches(it) }?.let { put("releaseMbid", it) }
            trackMbid?.takeIf { it.isNotBlank() }?.let { put("trackMbid", it) }
            releaseYear?.takeIf { it.isNotBlank() }?.let { put("releaseYear", it) }
            durationMs?.takeIf { it > 0 }?.let { put("durationMs", it) }
            trackNumber?.takeIf { it > 0 }?.let { put("trackNumber", it) }
            discNumber?.takeIf { it > 0 }?.let { put("discNumber", it) }
            albumTrackCount?.takeIf { it > 0 }?.let { put("albumTrackCount", it) }
            albumTrackTitles?.takeIf { it.isNotEmpty() }?.let { titles ->
                put("albumTrackTitles", buildJsonArray { titles.forEach { add(JsonPrimitive(it)) } })
            }
        }
        val result = postJson("/api/library/downloads/track", body) as? JsonObject
        if (result?.get("alreadyOwned")?.bool() == true) return 0
        if (result?.get("reused")?.bool() == true) return 0
        return 1
    }

    @Throws(Exception::class)
    override suspend fun state(): SoulSyncState {
        val items = fetchRequestItems()
        return parseState(items)
    }

    @Throws(Exception::class)
    override suspend fun wishlist(): List<WishlistEntry> = parseState(fetchRequestItems()).wishlist

    @Throws(Exception::class)
    override suspend fun downloads(): List<DownloadEntry> = parseState(fetchRequestItems()).downloads

    private suspend fun fetchRequestItems(): List<JsonObject> {
        val raw = getJson("/api/requests")
        return (raw as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    }

    private fun parseState(items: List<JsonObject>): SoulSyncState {
        val wishes = mutableListOf<WishlistEntry>()
        val downloads = mutableListOf<DownloadEntry>()
        for (item in items) {
            val status = item.str("status")?.lowercase() ?: continue
            if (status == "cancelled" || status == "canceled") continue
            val kind = item.str("kind")
            val jobId = item.str("jobId")
            val trackName = item.str("trackName")
            val artistName = item.str("artistName")
            val albumName = item.str("albumName")
            val albumMbid = item.str("albumMbid")
            val inQueue = item["inQueue"]?.bool() == true || status in ACTIVE_STATUSES
            val isTrackEntry = kind == "track_download" || !jobId.isNullOrBlank() || !trackName.isNullOrBlank()
            if (!isTrackEntry) continue

            val statusLabel = item.str("statusLabel")?.lowercase().orEmpty()
            val mappedStatus = when {
                statusLabel.contains("cancel") -> continue
                status == "completed" -> "completed"
                status == "failed" -> "failed"
                statusLabel.contains("import") || statusLabel.contains("tag") -> "importing"
                statusLabel.contains("download") || status == "processing" -> "downloading"
                status == "pending" || status == "blocked" -> "queued"
                else -> status
            }
            val entryId = jobId ?: item.str("id").orEmpty()
            val detail = item.str("subtitle")?.takeIf { status == "failed" || status == "blocked" }

            downloads += DownloadEntry(
                id = entryId,
                status = mappedStatus,
                trackName = trackName,
                artistName = artistName,
                albumName = albumName,
                progress = if (mappedStatus == "completed") 100.0 else 0.0,
                error = detail,
                albumId = albumMbid,
            )

            if (inQueue && !jobId.isNullOrBlank()) {
                wishes += WishlistEntry(
                    wishlistId = jobId,
                    trackId = jobId,
                    albumId = albumMbid,
                    trackName = trackName.orEmpty(),
                    artistName = artistName.orEmpty(),
                    albumName = albumName,
                    failureReason = detail,
                )
            }
        }
        return SoulSyncState(wishes, downloads)
    }

    @Throws(Exception::class)
    override suspend fun removeTrack(wishlistId: String) {
        postJson("/api/playlists/jobs/${wishlistId.encodeURLPathPart()}/cancel", JsonObject(emptyMap()))
    }

    @Throws(Exception::class)
    override suspend fun removeAlbum(album: RemoteAlbum) {
        val items = fetchRequestItems()
        val jobIds = linkedSetOf<String>()
        for (item in items) {
            val status = item.str("status")?.lowercase()
            val active = item["inQueue"]?.bool() == true || status in ACTIVE_STATUSES
            if (!active) continue
            val matches = item.str("albumMbid") == album.id ||
                (Names.same(item.str("albumName"), album.title) && Names.sameArtist(item.str("artistName"), album.artist))
            if (!matches) continue
            item.str("jobId")?.let { jobIds += it }
            val grab = item["albumGrab"] as? JsonObject
            grab?.list("memberJobIds")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.forEach { jobIds += it }
        }
        var failure: Exception? = null
        var cancelled = 0
        for (jobId in jobIds) {
            try {
                removeTrack(jobId)
                cancelled++
            } catch (e: Exception) {
                failure = e
            }
        }
        if (cancelled == 0 && failure != null) throw failure
    }

    private fun JsonElement.toAurralArtist(): RemoteArtist? {
        val o = this as? JsonObject ?: return null
        val id = o.str("id") ?: return null
        val name = o.str("name") ?: return null
        return RemoteArtist(id, name, resolveUrl(o.str("image")), "musicbrainz")
    }

    private fun extractTrackEntries(element: JsonElement?): List<Pair<Int, JsonObject>> {
        if (element == null) return emptyList()
        if (element is JsonArray) return element.mapNotNull { (it as? JsonObject)?.let { o -> 1 to o } }
        val obj = element as? JsonObject ?: return emptyList()
        val direct = obj.list("tracks").ifEmpty { obj.list("items") }.ifEmpty { obj.list("recordings") }.ifEmpty { obj.list("data") }
        if (direct.isNotEmpty()) return direct.mapNotNull { (it as? JsonObject)?.let { o -> 1 to o } }
        val media = obj.list("media").ifEmpty { obj.list("discs") }
        if (media.isNotEmpty()) {
            return buildList {
                media.forEachIndexed { idx, m ->
                    val mo = m as? JsonObject ?: return@forEachIndexed
                    val disc = mo.int("position") ?: mo.int("discNumber") ?: (idx + 1)
                    mo.list("tracks").mapNotNull { it as? JsonObject }.forEach { add(disc to it) }
                }
            }
        }
        return emptyList()
    }

    private fun JsonElement.toAurralSearchAlbum(): RemoteAlbum? {
        val o = this as? JsonObject ?: return null
        val id = o.str("id") ?: return null
        val title = o.str("title") ?: return null
        val credit = firstCredit(o)
        val artistMbid = o.str("artistMbid") ?: credit.second
        if (!artistMbid.isNullOrBlank()) artistMbidsByAlbum[id] = artistMbid
        return RemoteAlbum(
            id = id,
            title = title,
            artist = o.str("artistName") ?: o.str("artist") ?: credit.first.orEmpty(),
            imageUrl = resolveUrl(o.str("coverUrl")),
            releaseDate = o.str("releaseDate") ?: o.str("first-release-date").orEmpty(),
            albumType = normalizeAlbumType(
                o.str("primaryType") ?: o.str("primary-type"),
                o.stringList("secondaryTypes").ifEmpty { o.stringList("secondary-types") },
            ),
            trackCount = o.int("trackCount") ?: 0,
            source = "musicbrainz",
        )
    }

    private fun JsonElement.toAurralSearchTrack(): RemoteTrack? {
        val o = this as? JsonObject ?: return null
        val id = o.str("id") ?: o.str("trackMbid") ?: return null
        val title = o.str("title") ?: return null
        val artist = o.str("artistName").orEmpty()
        val albumMbid = o.str("albumMbid")
        val artistMbid = o.str("artistMbid")
        if (!albumMbid.isNullOrBlank() && !artistMbid.isNullOrBlank()) {
            artistMbidsByAlbum[albumMbid] = artistMbid
        }
        searchTracksMeta[id] = AurralSearchTrackMeta(
            artistMbid = artistMbid,
            albumMbid = albumMbid,
            trackMbid = o.str("trackMbid") ?: id,
            releaseYear = o.str("releaseYear"),
        )
        return RemoteTrack(
            id = id,
            title = title,
            artists = listOfNotNull(artist.takeIf { it.isNotBlank() }),
            albumId = albumMbid.orEmpty(),
            albumTitle = o.str("albumTitle").orEmpty(),
            imageUrl = resolveUrl(o.str("coverUrl")),
            durationMs = (o["durationMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
            number = 0,
            disc = 1,
        )
    }

    internal companion object {
        val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        private val ACTIVE_STATUSES = setOf("pending", "processing", "blocked")

        fun normalizeAlbumType(primary: String?, secondary: List<String>): String {
            val secLower = secondary.map { it.lowercase() }
            if ("compilation" in secLower) return "compilation"
            return when (primary?.lowercase()) {
                "ep" -> "ep"
                "single" -> "single"
                "compilation" -> "compilation"
                else -> "album"
            }
        }

        fun firstCredit(o: JsonObject): Pair<String?, String?> {
            val first = o.list("artist-credit").firstOrNull() as? JsonObject ?: return null to null
            val artist = first["artist"] as? JsonObject
            val name = first.str("name") ?: artist?.str("name")
            val id = artist?.str("id")
            return name to id
        }
    }
}

private data class DiscoverTrackMeta(
    val artistMbid: String?,
    val albumMbid: String?,
    val trackMbid: String?,
)

/** Aurral's Discover shelves: Made for you mixes, New releases, Artists for you and editorial playlists. */
class AurralDiscovery internal constructor(private val client: AurralClient) : DiscoveryClient {
    private val trackMeta = mutableMapOf<String, DiscoverTrackMeta>()
    private var page: DiscoverPage? = null
    private var pageAt = 0L

    override val cachedPage: DiscoverPage? get() = page

    @Throws(Exception::class)
    override suspend fun page(refresh: Boolean): DiscoverPage {
        val now = Clock.System.now().toEpochMilliseconds()
        page?.takeIf { !refresh && now - pageAt < 600_000 }?.let { return it }
        val before = client.fallbacks
        val built = build(saved = false)
        page = built
        pageAt = if (client.fallbacks > before) 0 else now
        return built
    }

    override suspend fun loadSaved() {
        if (page != null) return
        runCatching { build(saved = true) }.getOrNull()?.let { if (page == null) page = it }
    }

    private suspend fun build(saved: Boolean): DiscoverPage {
        var failure: Exception? = null
        suspend fun <T> safe(block: suspend () -> T): T? = try {
            block()
        } catch (e: Exception) {
            failure = failure ?: e
            null
        }
        val built = coroutineScope {
            val home = async { safe { loadHome(saved) } }
            val madeForYou = async { safe { loadMadeForYou(saved) } }
            val playlists = async { safe { loadEditorial(saved) } }
            val h = home.await()
            val m = madeForYou.await()
            DiscoverPage(
                made = m?.first.orEmpty(),
                fresh = m?.second.orEmpty(),
                picks = emptyList(),
                listenBrainz = emptyList(),
                releases = h?.first.orEmpty(),
                artists = h?.second.orEmpty().take(30),
                played = emptyList(),
                groups = emptyList(),
                season = null,
                editorial = playlists.await().orEmpty(),
            )
        }
        failure?.let { if (built.isEmpty) throw it }
        return built
    }

    private suspend fun loadHome(saved: Boolean): Pair<List<RemoteAlbum>, List<DiscoverArtist>> {
        val data = client.getJsonSaved("/api/discover/home", savedOnly = saved) as JsonObject
        val releases = data.list("recentReleases").mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.str("releaseGroupMbid") ?: o.str("id") ?: return@mapNotNull null
            val title = o.str("title") ?: o.str("albumName") ?: return@mapNotNull null
            val artistMbid = o.str("artistMbid")
            if (!artistMbid.isNullOrBlank()) client.artistMbidsByAlbum[id] = artistMbid
            RemoteAlbum(
                id = id,
                title = title,
                artist = o.str("artistName").orEmpty(),
                imageUrl = client.resolveUrl(o.str("coverUrl")),
                releaseDate = o.str("releaseDate").orEmpty(),
                albumType = AurralClient.normalizeAlbumType(o.str("albumType"), o.stringList("secondaryTypes")),
                trackCount = o.int("trackCount") ?: 0,
                source = "musicbrainz",
            )
        }
        val discover = data["discover"] as? JsonObject
        val artists = discover?.list("recommendations").orEmpty().mapNotNull { element ->
            val a = element as? JsonObject ?: return@mapNotNull null
            val id = a.str("id") ?: a.str("navigateTo") ?: return@mapNotNull null
            val name = a.str("name") ?: return@mapNotNull null
            DiscoverArtist(
                id = id,
                name = name,
                imageUrl = client.resolveUrl(a.str("image")),
                reason = artistReason(a),
                source = "musicbrainz",
            )
        }
        return releases to artists
    }

    private suspend fun loadMadeForYou(saved: Boolean): Pair<List<DiscoverMix>, List<DiscoverMix>> {
        val data = client.getJsonSaved("/api/discover/playlists/made-for-you", savedOnly = saved) as JsonObject
        val mixes = data.list("mixes").mapNotNull { (it as? JsonObject)?.toBrowseMix("made", owned = true) }
        val discovery = data.list("discovery").mapNotNull { (it as? JsonObject)?.toBrowseMix("fresh", owned = false) }
        return mixes to discovery
    }

    private fun JsonObject.toBrowseMix(section: String, owned: Boolean): DiscoverMix? {
        val id = str("id") ?: return null
        val provider = str("provider") ?: if (owned) "mix" else "discovery"
        val name = str("name") ?: return null
        val cover = client.resolveUrl(str("artworkUrl"))
        return DiscoverMix(
            key = "$provider:$id",
            name = name,
            blurb = str("description").orEmpty(),
            section = section,
            owned = owned,
            trackCount = int("trackCount") ?: 0,
            covers = listOfNotNull(cover),
            generated = false,
        )
    }

    private suspend fun loadEditorial(saved: Boolean): List<DiscoverPlaylist> {
        val data = client.getJsonSaved("/api/discover/playlists", mapOf("scope" to "featured"), savedOnly = saved) as JsonObject
        val items = mutableListOf<DiscoverPlaylist>()
        val seen = mutableSetOf<String>()
        fun addCard(o: JsonObject) {
            val id = o.str("id") ?: return
            val provider = o.str("provider") ?: "deezer"
            val key = "$provider:$id"
            if (!seen.add(key)) return
            val title = o.str("name") ?: return
            items += DiscoverPlaylist(
                id = key,
                title = title,
                creator = o.str("curator").orEmpty(),
                imageUrl = client.resolveUrl(o.str("artworkUrl")),
                trackCount = o.int("trackCount") ?: 0,
            )
        }
        data.list("forYou").filterIsInstance<JsonObject>().forEach(::addCard)
        data.list("categories").filterIsInstance<JsonObject>().forEach { cat ->
            cat.list("playlists").filterIsInstance<JsonObject>().forEach(::addCard)
        }
        return items
    }

    @Throws(Exception::class)
    override suspend fun mix(key: String): DiscoverMixDetail {
        val (provider, id) = splitProviderKey(key, defaultProvider = "mix")
        val data = client.getJsonSaved("/api/discover/playlists/${provider.encodeURLPathPart()}/${id.encodeURLPathPart()}") as JsonObject
        val tracks = parseBrowseTracks(key, data.list("tracks"))
        val cover = client.resolveUrl(data.str("artworkUrl"))
        val mix = DiscoverMix(
            key = key,
            name = data.str("name") ?: id,
            blurb = data.str("description").orEmpty(),
            section = if (provider == "discovery") "fresh" else "made",
            owned = provider == "mix",
            trackCount = tracks.size,
            covers = listOfNotNull(cover),
            generated = false,
        )
        return DiscoverMixDetail(mix, tracks)
    }

    @Throws(Exception::class)
    override suspend fun playlist(playlist: DiscoverPlaylist): DiscoverPlaylistDetail {
        val (provider, id) = splitProviderKey(playlist.id, defaultProvider = "deezer")
        val data = client.getJsonSaved("/api/discover/playlists/${provider.encodeURLPathPart()}/${id.encodeURLPathPart()}") as JsonObject
        val tracks = parseBrowseTracks(playlist.id, data.list("tracks"))
        val cover = client.resolveUrl(data.str("artworkUrl")) ?: playlist.imageUrl
        return DiscoverPlaylistDetail(
            playlist = playlist.copy(
                title = data.str("name") ?: playlist.title,
                creator = data.str("curator") ?: playlist.creator,
                imageUrl = cover,
                trackCount = tracks.size,
            ),
            description = data.str("description").orEmpty(),
            tracks = tracks,
        )
    }

    private fun parseBrowseTracks(parentKey: String, raw: List<JsonElement>): List<DiscoverTrack> =
        raw.mapIndexedNotNull { index, element ->
            val o = element as? JsonObject ?: return@mapIndexedNotNull null
            val title = o.str("trackName") ?: o.str("title") ?: return@mapIndexedNotNull null
            val artist = o.str("artistName") ?: o.str("artist").orEmpty()
            val album = o.str("albumName") ?: o.str("album").orEmpty()
            val ownedObj = o["owned"] as? JsonObject
            val owned = ownedObj != null
            val trackMbid = o.str("trackMbid") ?: ownedObj?.str("mbid")
            val albumMbid = o.str("albumMbid") ?: ownedObj?.str("albumReleaseGroupMbid") ?: ownedObj?.str("albumMbid")
            val artistMbid = o.str("artistMbid") ?: ownedObj?.str("artistMbid")
            val id = trackMbid ?: "$parentKey#$index"
            trackMeta[id] = DiscoverTrackMeta(artistMbid, albumMbid, trackMbid)
            val image = client.resolveUrl(o.str("artworkUrl") ?: ownedObj?.str("albumCoverUrl") ?: ownedObj?.str("trackArtworkUrl"))
            DiscoverTrack(
                id = id,
                title = title,
                artist = artist,
                album = album,
                imageUrl = image,
                coverArt = null,
                durationMs = (o["durationMs"] as? JsonPrimitive)?.longOrNull
                    ?: (ownedObj?.get("durationMs") as? JsonPrimitive)?.longOrNull ?: 0L,
                owned = owned,
                wanted = false,
                mixKey = null,
                position = index,
                albumId = albumMbid,
            )
        }

    @Throws(Exception::class)
    override suspend fun request(tracks: List<DiscoverTrack>): Int {
        var added = 0
        var failure: Exception? = null
        for (track in tracks) {
            val meta = trackMeta[track.id]
            try {
                added += client.requestDiscoverTrack(
                    track = track,
                    artistMbid = meta?.artistMbid,
                    albumMbid = meta?.albumMbid,
                    trackMbid = meta?.trackMbid,
                )
            } catch (e: Exception) {
                failure = e
            }
        }
        if (added == 0 && failure != null) throw failure
        return added
    }

    override fun url(path: String): String = if (path.startsWith("/")) client.base + path else path

    override fun imageHeaders(url: String): Map<String, String> =
        if (url.startsWith(client.base + "/")) mapOf("X-Api-Key" to client.settings.apiKey.trim()) else emptyMap()

    override fun coverArtOf(url: String): String? = null

    override fun imageKey(url: String): String =
        if (url.startsWith(client.base + "/")) "aurral:" + url.removePrefix(client.base) else url

    private fun artistReason(a: JsonObject): String {
        val seeds = buildList {
            a.list("supportingSeeds").forEach { s ->
                (s as? JsonObject)?.str("artistName")?.let(::add)
            }
            a.stringList("sourceArtists").forEach(::add)
            a.str("sourceArtist")?.let(::add)
        }.distinct()
        if (seeds.isNotEmpty()) {
            return when (seeds.size) {
                1 -> "Because you have ${seeds[0]}"
                2 -> "Because you have ${seeds[0]} and ${seeds[1]}"
                else -> "Because you have ${seeds[0]}, ${seeds[1]} and more"
            }
        }
        val tags = a.stringList("matchedTags").ifEmpty { a.stringList("tags") }.take(2)
        if (tags.isNotEmpty()) return "Because you like ${tags.joinToString(" and ")}"
        return "Recommended for you"
    }

    private fun splitProviderKey(key: String, defaultProvider: String): Pair<String, String> {
        val idx = key.indexOf(':')
        return if (idx > 0 && idx < key.lastIndex) key.substring(0, idx) to key.substring(idx + 1)
        else defaultProvider to key
    }
}

private fun JsonObject.stringList(key: String): List<String> =
    list(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
