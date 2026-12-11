package dev.filippo.groove.discover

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
import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.platform.md5Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** [url] is the public address; [localUrl] is used instead on the home Wi-Fi when it answers. */
data class SoulSyncSettings(val url: String, val apiKey: String, val localUrl: String = "") {
    val configured: Boolean get() = url.isNotBlank() && apiKey.isNotBlank()
}

class SoulSyncException(message: String) : Exception(message)

/** An artist from SoulSync's metadata source (Spotify, Deezer, iTunes…). */
data class RemoteArtist(val id: String, val name: String, val imageUrl: String?, val source: String)

/** An album from SoulSync's metadata source. */
data class RemoteAlbum(
    val id: String,
    val title: String,
    val artist: String,
    val imageUrl: String?,
    val releaseDate: String,
    /** "album", "ep", "single" or "compilation". */
    val albumType: String,
    val trackCount: Int,
    val source: String,
) {
    val year: String get() = releaseDate.take(4)
    val typeLabel: String get() = when (albumType.lowercase()) {
        "ep" -> "EP"
        "single" -> "Single"
        "compilation" -> "Compilation"
        else -> "Album"
    }
}

data class RemoteTrack(
    val id: String,
    val title: String,
    val artists: List<String>,
    val albumId: String,
    val albumTitle: String,
    val imageUrl: String?,
    val durationMs: Long,
    val number: Int,
    val disc: Int,
) {
    val artist: String get() = artists.joinToString(", ")
}

data class RemoteAlbumDetail(val album: RemoteAlbum, val tracks: List<RemoteTrack>)

data class RemoteSearch(val artists: List<RemoteArtist>, val albums: List<RemoteAlbum>, val tracks: List<RemoteTrack>)

/** A wishlist row: SoulSync's wishlist doubles as its download queue. */
data class WishlistEntry(
    /** Full wishlist id ("trackId::albumId"), used for removal. */
    val wishlistId: String,
    val trackId: String,
    val albumId: String?,
    val trackName: String,
    val artistName: String,
    val albumName: String?,
    val failureReason: String?,
)

data class DownloadEntry(
    val id: String,
    val status: String?,
    val trackName: String?,
    val artistName: String?,
    val albumName: String?,
    val progress: Double,
    val error: String?,
    val albumId: String? = null,
)

/**
 * SoulSync client. Search, discography and wishlist calls use the same endpoints as SoulSync's web app,
 * which accept an admin API key; downloads come from the documented v1 API.
 */
class SoulSyncClient(private val http: HttpClient, val settings: SoulSyncSettings, private val cache: ResponseCache? = null) : AcquireClient {
    override val backend: AcquireBackend = AcquireBackend.SOULSYNC
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    internal val base = settings.url.trim().trimEnd('/')
    override val baseUrl: String get() = base
    private val albums = mutableMapOf<String, JsonObject>()
    private val discographies = mutableMapOf<String, List<RemoteAlbum>>()
    private val searches = mutableMapOf<String, RemoteSearch>()
    private val artistIds = mutableMapOf<String, RemoteArtist?>()
    internal val addLock = Mutex()

    /** SoulSync's Discover page sections. */
    override val discovery = SoulSyncDiscovery(this)

    private fun HttpRequestBuilder.auth() {
        header("Authorization", "Bearer ${settings.apiKey.trim()}")
        header("Accept", "application/json")
    }

    private suspend fun read(response: HttpResponse): JsonElement {
        val text = response.bodyAsText()
        val body = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val obj = body as? JsonObject
        if (!response.status.isSuccess() || obj?.get("success")?.bool() == false) {
            val error = obj?.get("error")
            val message = obj?.str("message") ?: (error as? JsonObject)?.str("message") ?: (error as? JsonPrimitive)?.contentOrNull
            throw SoulSyncException(
                when (response.status.value) {
                    401 -> "SoulSync rejected the API key"
                    403 -> message ?: "This API key can't do that. Use an admin key"
                    else -> message ?: "SoulSync answered HTTP ${response.status.value}"
                },
            )
        }
        // A web page instead of JSON: usually a login or error page in front of SoulSync.
        return body ?: throw SoulSyncException(if (text.trimStart().startsWith("<")) "SoulSync isn't reachable right now" else "SoulSync sent an unreadable answer")
    }

    internal suspend fun getJson(path: String, params: Map<String, String> = emptyMap()) =
        read(http.get(base + path) { auth(); params.forEach { (k, v) -> parameter(k, v) } })

    /** Answers served from the saved copy because SoulSync couldn't be reached. */
    internal var fallbacks = 0

    /** [getJson], saving each answer so the last one is used while SoulSync can't be reached; [savedOnly] skips the network. */
    internal suspend fun getJsonSaved(path: String, savedOnly: Boolean = false): JsonElement {
        val key = md5Hex("soulsync|$path")
        fun saved() = cache?.read(key)?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
        if (savedOnly) return saved() ?: throw SoulSyncException("Nothing saved yet")
        return try {
            getJson(path).also { body -> runCatching { cache?.write(key, body.toString()) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            saved()?.also { fallbacks++ } ?: throw e
        }
    }

    internal suspend fun postJson(path: String, body: JsonObject) = read(
        http.post(base + path) {
            auth()
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        },
    )

    /** Checks the URL and key; returns the server version when it reports one. */
    @Throws(Exception::class)
    override suspend fun check(): String {
        val status = getJson("/api/v1/system/status") as? JsonObject
        getJson("/api/wishlist/count")
        return (status?.get("data") as? JsonObject)?.str("version").orEmpty()
    }

    @Throws(Exception::class)
    override suspend fun search(query: String): RemoteSearch {
        val key = query.trim().lowercase()
        searches[key]?.let { return it }
        val data = postJson("/api/enhanced-search", buildJsonObject { put("query", query.trim()) }) as JsonObject
        val source = data.str("metadata_source") ?: data.str("primary_source").orEmpty()
        val result = RemoteSearch(
            artists = data.list("spotify_artists").mapNotNull { it.toArtist(source) },
            albums = data.list("spotify_albums").mapNotNull { it.toAlbum(source, null) },
            tracks = data.list("spotify_tracks").mapNotNull { it.toSearchTrack() },
        )
        searches[key] = result
        return result
    }

    /** The metadata-source artist for a library artist name, if SoulSync finds a close match. */
    @Throws(Exception::class)
    override suspend fun findArtist(name: String): RemoteArtist? {
        val key = Names.normalize(name)
        if (artistIds.containsKey(key)) return artistIds[key]
        val found = search(name).artists.firstOrNull { Names.normalize(it.name) == key }
        artistIds[key] = found
        return found
    }

    /** Albums, EPs and singles, newest first. */
    @Throws(Exception::class)
    override suspend fun discography(artistId: String, artistName: String): List<RemoteAlbum> {
        discographies[artistId]?.let { return it }
        val data = getJson("/api/artist/${artistId.encodeURLPathPart()}/discography", mapOf("artist_name" to artistName)) as JsonObject
        val source = data.str("source").orEmpty()
        val out = listOf("albums" to "album", "eps" to "ep", "singles" to "single").flatMap { (field, type) ->
            data.list(field).mapNotNull { it.toAlbum(source, artistName, type) }
        }.distinctBy { it.id }.sortedByDescending { it.releaseDate }
        discographies[artistId] = out
        return out
    }

    /** The tracklist, cached so adding to the wishlist sends SoulSync back its own album data. */
    @Throws(Exception::class)
    override suspend fun album(album: RemoteAlbum): RemoteAlbumDetail = parseAlbum(rawAlbum(album.id, album.title, album.artist), album)

    @Throws(Exception::class)
    override suspend fun albumById(id: String, title: String, artist: String): RemoteAlbumDetail =
        parseAlbum(rawAlbum(id, title, artist), null)

    private suspend fun rawAlbum(id: String, title: String, artist: String): JsonObject {
        albums[id]?.let { return it }
        val data = getJson("/api/album/${id.encodeURLPathPart()}/tracks", mapOf("name" to title, "artist" to artist)) as JsonObject
        albums[id] = data
        return data
    }

    private fun parseAlbum(data: JsonObject, known: RemoteAlbum?): RemoteAlbumDetail {
        val raw = data["album"] as? JsonObject ?: throw SoulSyncException("SoulSync has no tracklist for this album")
        val source = data.str("source").orEmpty()
        val album = raw.toAlbum(source, known?.artist)?.let { parsed ->
            if (known == null) parsed else parsed.copy(
                albumType = known.albumType.ifEmpty { parsed.albumType },
                imageUrl = parsed.imageUrl ?: known.imageUrl,
                releaseDate = parsed.releaseDate.ifEmpty { known.releaseDate },
            )
        } ?: known ?: throw SoulSyncException("SoulSync has no tracklist for this album")
        val tracks = data.list("tracks").mapNotNull { (it as? JsonObject)?.toAlbumTrack(album) }
        return RemoteAlbumDetail(album.copy(trackCount = maxOf(album.trackCount, tracks.size)), tracks)
    }

    /** Wishlists the given tracks of an album (all of them when [trackIds] is empty) and starts processing. */
    @Throws(Exception::class)
    override suspend fun request(album: RemoteAlbum, trackIds: List<String>): Int = addLock.withLock {
        val added = add(album, trackIds.toSet())
        process()
        added
    }

    /** Wishlists a single track by looking up its album first. */
    @Throws(Exception::class)
    override suspend fun requestTrack(track: RemoteTrack): Int {
        val detail = albumById(track.albumId, track.albumTitle, track.artist)
        return request(detail.album, listOf(track.id))
    }

    /** Wishlists every track of several albums, then starts processing once. */
    @Throws(Exception::class)
    override suspend fun requestAlbums(albums: List<RemoteAlbum>): Int = addLock.withLock {
        var added = 0
        var failure: Exception? = null
        for (album in albums) {
            try {
                added += add(album, emptySet())
            } catch (e: Exception) {
                failure = e
            }
        }
        if (added == 0 && failure != null) throw failure
        process()
        added
    }

    internal suspend fun add(album: RemoteAlbum, only: Set<String>): Int {
        val data = rawAlbum(album.id, album.title, album.artist)
        val rawAlbum = data["album"] as? JsonObject ?: throw SoulSyncException("SoulSync has no tracklist for ${album.title}")
        val artist = (rawAlbum["artists"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: buildJsonObject { put("name", album.artist); put("id", rawAlbum.str("artist_id")) }
        val tracks = data.list("tracks").filterIsInstance<JsonObject>().filter { only.isEmpty() || it.str("id") in only }
        var added = 0
        var failure: Exception? = null
        for (track in tracks) {
            try {
                val result = postJson(
                    "/api/add-album-to-wishlist",
                    buildJsonObject {
                        put("track", track)
                        put("artist", artist)
                        put("album", rawAlbum)
                        put("source_type", "album")
                    },
                ) as? JsonObject
                if (result?.get("skipped")?.bool() != true) added++
            } catch (e: Exception) {
                failure = e
            }
        }
        if (added == 0 && failure != null && tracks.size == 1) throw failure
        return added
    }

    internal suspend fun process() {
        runCatching { postJson("/api/wishlist/process", JsonObject(emptyMap())) }
    }

    @Throws(Exception::class)
    override suspend fun wishlist(): List<WishlistEntry> {
        val data = getJson("/api/wishlist/tracks") as JsonObject
        return data.list("tracks").mapNotNull { element ->
            val t = element as? JsonObject ?: return@mapNotNull null
            val id = t.str("spotify_track_id") ?: t.str("track_id") ?: t.str("id") ?: return@mapNotNull null
            val album = t["album"] as? JsonObject
            val info = t["source_info"] as? JsonObject
            WishlistEntry(
                wishlistId = id,
                trackId = id.substringBefore("::"),
                albumId = album?.str("id") ?: info?.str("album_id") ?: id.substringAfter("::", "").ifEmpty { null },
                trackName = t.str("track_name") ?: t.str("name").orEmpty(),
                artistName = t.str("artist_name").orEmpty(),
                albumName = t.str("album_name") ?: album?.str("name"),
                failureReason = t.str("failure_reason"),
            )
        }
    }

    @Throws(Exception::class)
    override suspend fun downloads(): List<DownloadEntry> {
        val data = (getJson("/api/v1/downloads", mapOf("limit" to "500")) as JsonObject)["data"] as? JsonObject
        return data?.list("downloads").orEmpty().mapNotNull { element ->
            val d = element as? JsonObject ?: return@mapNotNull null
            DownloadEntry(
                id = d.str("id").orEmpty(),
                status = d.str("status"),
                trackName = d.str("track_name"),
                artistName = d.str("artist_name"),
                albumName = d.str("album_name"),
                progress = (d["progress"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                error = d.str("error"),
            )
        }
    }

    @Throws(Exception::class)
    override suspend fun removeTrack(wishlistId: String) {
        postJson("/api/wishlist/remove-track", buildJsonObject { put("spotify_track_id", wishlistId) })
    }

    @Throws(Exception::class)
    override suspend fun removeAlbum(album: RemoteAlbum) {
        postJson(
            "/api/wishlist/remove-album",
            buildJsonObject { put("album_id", album.id); put("album_name", album.title); put("artist_name", album.artist) },
        )
    }
}

internal fun JsonElement.bool(): Boolean? = (this as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

internal fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.longOrNull?.toInt()

internal fun JsonObject.names(key: String): List<String> = list(key).mapNotNull {
    when (it) {
        is JsonPrimitive -> it.contentOrNull
        is JsonObject -> it.str("name")
        else -> null
    }
}.filter { it.isNotBlank() && it != "Unknown Artist" }

private fun JsonObject.image(): String? = str("image_url")
    ?: (list("images").firstOrNull() as? JsonObject)?.str("url")

private fun JsonElement.toArtist(source: String): RemoteArtist? {
    val o = this as? JsonObject ?: return null
    val id = o.str("id") ?: return null
    return RemoteArtist(id, o.str("name") ?: return null, o.image(), o.str("source") ?: source)
}

private fun JsonElement.toAlbum(source: String, artist: String?, type: String? = null): RemoteAlbum? {
    val o = this as? JsonObject ?: return null
    val id = o.str("id") ?: return null
    val named = o.str("artist") ?: o.str("artist_name") ?: o.names("artists").joinToString(", ").ifEmpty { null }
    return RemoteAlbum(
        id = id,
        title = o.str("name") ?: o.str("title") ?: return null,
        artist = named ?: artist.orEmpty(),
        imageUrl = o.image(),
        releaseDate = o.str("release_date") ?: o.str("year").orEmpty(),
        albumType = (o.str("album_type") ?: type ?: "album").lowercase(),
        trackCount = o.int("total_tracks") ?: o.int("track_count") ?: 0,
        source = o.str("source") ?: o.str("_source") ?: source,
    )
}

private fun JsonElement.toSearchTrack(): RemoteTrack? {
    val o = this as? JsonObject ?: return null
    return RemoteTrack(
        id = o.str("id") ?: return null,
        title = o.str("name") ?: return null,
        artists = o.names("artists").ifEmpty { listOfNotNull(o.str("artist")) },
        albumId = o.str("album_id").orEmpty(),
        albumTitle = o.str("album").orEmpty(),
        imageUrl = o.image(),
        durationMs = (o["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0,
        number = 0,
        disc = 1,
    )
}

private fun JsonObject.toAlbumTrack(album: RemoteAlbum) = str("id")?.let { id ->
    RemoteTrack(
        id = id,
        title = str("name").orEmpty(),
        artists = names("artists").ifEmpty { listOf(album.artist) },
        albumId = album.id,
        albumTitle = album.title,
        imageUrl = album.imageUrl,
        durationMs = (this["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0,
        number = int("track_number") ?: 0,
        disc = int("disc_number") ?: 1,
    )
}

/** How far along a requested track is. */
enum class AcquireState { MISSING, WISHLISTED, SEARCHING, DOWNLOADING, IMPORTING, DOWNLOADED, FAILED }

data class TrackAcquire(val state: AcquireState, val progress: Int, val detail: String?, val wishlistId: String?)

data class AlbumAcquire(val wishlisted: Int, val active: Int, val downloaded: Int, val progress: Int) {
    val isEmpty: Boolean get() = wishlisted == 0 && active == 0 && downloaded == 0
}

/** A snapshot of SoulSync's wishlist and downloads, matched against remote items by id, then by name. */
class SoulSyncState(val wishlist: List<WishlistEntry>, val downloads: List<DownloadEntry>) {
    private val wishById = wishlist.associateBy { it.trackId }

    fun track(track: RemoteTrack): TrackAcquire {
        val download = downloads.filter { Names.sameTrack(it.trackName, it.artistName, track.title, track.artist) }
            .maxByOrNull { rank(it.status) }
        val wish = wishById[track.id] ?: wishlist.firstOrNull {
            Names.sameTrack(it.trackName, it.artistName, track.title, track.artist) &&
                (it.albumName == null || track.albumTitle.isEmpty() || Names.same(it.albumName, track.albumTitle))
        }
        val id = wish?.wishlistId
        return when (val kind = kind(download?.status)) {
            AcquireState.DOWNLOADING -> TrackAcquire(kind, download!!.progress.toInt().coerceIn(0, 100), null, id)
            AcquireState.IMPORTING, AcquireState.SEARCHING -> TrackAcquire(kind, 0, null, id)
            AcquireState.DOWNLOADED -> TrackAcquire(kind, 100, null, null)
            else -> when {
                wish != null -> TrackAcquire(AcquireState.WISHLISTED, 0, wish.failureReason, id)
                download != null -> TrackAcquire(AcquireState.FAILED, 0, download.error, null)
                else -> TrackAcquire(AcquireState.MISSING, 0, null, null)
            }
        }
    }

    fun album(album: RemoteAlbum): AlbumAcquire {
        val wishes = wishlist.filter {
            it.albumId == album.id || (Names.same(it.albumName, album.title) && Names.sameArtist(it.artistName, album.artist))
        }
        val related = downloads.filter {
            it.albumId == album.id || (Names.same(it.albumName, album.title) && Names.sameArtist(it.artistName, album.artist))
        }
        val active = related.filter { kind(it.status) in ACTIVE }
        val progress = if (active.isEmpty()) 0 else active.sumOf { it.progress.toInt().coerceIn(0, 100) } / active.size
        return AlbumAcquire(wishes.size, active.size, related.count { kind(it.status) == AcquireState.DOWNLOADED }, progress)
    }

    /** Ids of finished downloads, so callers can notice new arrivals. */
    val completedIds: Set<String> get() = downloads.filter { kind(it.status) == AcquireState.DOWNLOADED }.map { it.id }.toSet()

    /** Whether any download is moving, so callers can poll faster. */
    val busy: Boolean get() = downloads.any { kind(it.status) in ACTIVE }

    private fun rank(status: String?) = when (kind(status)) {
        AcquireState.DOWNLOADING -> 5
        AcquireState.IMPORTING -> 4
        AcquireState.SEARCHING -> 3
        AcquireState.DOWNLOADED -> 2
        AcquireState.FAILED -> 1
        else -> 0
    }

    private companion object {
        val ACTIVE = setOf(AcquireState.DOWNLOADING, AcquireState.IMPORTING, AcquireState.SEARCHING)

        fun kind(status: String?): AcquireState? = when (status?.lowercase()) {
            null, "cancelled", "canceled" -> null
            "downloading", "transferring", "in_progress", "running" -> AcquireState.DOWNLOADING
            "post_processing", "postprocessing", "processing", "importing", "tagging" -> AcquireState.IMPORTING
            "pending", "queued", "searching", "found", "discovering", "discovered", "blocked" -> AcquireState.SEARCHING
            "completed", "complete", "finished", "done" -> AcquireState.DOWNLOADED
            else -> AcquireState.FAILED
        }
    }
}
