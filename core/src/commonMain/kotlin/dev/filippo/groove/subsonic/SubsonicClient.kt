package dev.filippo.groove.subsonic

import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.player.SavedQueue
import dev.filippo.groove.platform.md5Hex
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.ParametersBuilder
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val signedParams = Regex("""([?&](?:t|s|p|apiKey|api_key|X-Emby-Token|X-Plex-Token)=|(?:^|[?&\s])X-Plex-Token=)[^&\s\])]+""", RegexOption.IGNORE_CASE)
private val authHeaderSecrets = Regex("""(\b(?:X-Emby-Token\s*[:=]\s*|X-Plex-Token\s*[:=]\s*|Token\s*=\s*"?))[^&",\s\])]+""", RegexOption.IGNORE_CASE)

/** Error text with any Subsonic, Jellyfin, Emby, or Plex token, salt, password or API key masked. */
fun redact(text: String?): String? = text
    ?.replace(signedParams, "$1…")
    ?.replace(authHeaderSecrets, "$1…")

/** Saved login: an API key (OpenSubsonic), or md5(password + salt) so the password itself is never stored. */
data class Credentials(
    val serverUrl: String,
    val username: String,
    val token: String,
    val salt: String,
    val headers: Map<String, String> = emptyMap(),
    val apiKey: String = "",
) {
    val usesApiKey: Boolean get() = apiKey.isNotEmpty()

    companion object {
        /** Navidrome's API keys start with this; anything else typed in the password field is a password. */
        const val API_KEY_PREFIX = "nds_"

        fun fromApiKey(serverUrl: String, username: String, apiKey: String, headers: Map<String, String> = emptyMap()) =
            Credentials(serverUrl.trimEnd('/'), username, "", "", headers, apiKey.trim())

        fun fromPassword(serverUrl: String, username: String, password: String, headers: Map<String, String> = emptyMap()): Credentials {
            val salt = (1..12).map { "abcdefghijklmnopqrstuvwxyz0123456789"[Random.nextInt(36)] }.joinToString("")
            return Credentials(serverUrl.trimEnd('/'), username, md5Hex(password + salt), salt, headers)
        }
    }
}

@OptIn(ExperimentalTime::class)
class SubsonicClient(
    private val http: HttpClient,
    val credentials: Credentials,
    private val cache: ResponseCache? = null,
    /** Where requests go; differs from the saved server URL when a local address is in use. */
    val baseUrl: String = credentials.serverUrl,
    private val status: ServerStatus? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun url(endpoint: String, params: Map<String, Any?> = emptyMap()): String = URLBuilder().apply {
        takeFrom(baseUrl)
        appendPathSegments("rest", endpoint)
        appendAuth(parameters)
        appendParams(parameters, params)
    }.buildString()

    private fun appendAuth(target: ParametersBuilder) {
        if (credentials.usesApiKey) {
            target.append("apiKey", credentials.apiKey)
        } else {
            target.append("u", credentials.username)
            target.append("t", credentials.token)
            target.append("s", credentials.salt)
        }
        target.append("v", "1.16.1")
        target.append("c", "groove")
        target.append("f", "json")
    }

    private fun bareUrl(endpoint: String): String = URLBuilder().apply {
        takeFrom(baseUrl)
        appendPathSegments("rest", endpoint)
    }.buildString()

    /** Off once the server turns down a form post; calls then carry everything in the URL. */
    private var formPost = true

    private fun appendParams(target: ParametersBuilder, params: Map<String, Any?>) = params.forEach { (k, v) ->
        when (v) {
            null -> {}
            is List<*> -> v.forEach { target.append(k, it.toString()) }
            else -> target.append(k, v.toString())
        }
    }

    fun streamUrl(songId: String, maxBitRate: Int = 0, format: String? = null): String = url(
        "stream",
        buildMap {
            put("id", songId)
            if (maxBitRate > 0) {
                put("maxBitRate", maxBitRate)
                format?.let { put("format", it) }
            }
        },
    )

    /** The original file, never transcoded, for offline copies. */
    fun downloadUrl(songId: String): String = url("stream", mapOf("id" to songId, "format" to "raw"))

    /** A stream starting [offsetSeconds] in; servers only apply the offset when transcoding (OpenSubsonic transcodeOffset). */
    fun streamUrlFrom(songId: String, offsetSeconds: Int, format: String = "mp3", maxBitRate: Int = 320): String =
        url("stream", mapOf("id" to songId, "format" to format, "maxBitRate" to maxBitRate, "timeOffset" to offsetSeconds))

    fun coverUrl(coverArt: String?, size: Int = 300): String? =
        coverArt?.let { url("getCoverArt", mapOf("id" to it, "size" to size)) }

    private fun cacheKey(endpoint: String, params: Map<String, Any?>): String =
        md5Hex("${credentials.serverUrl}|${credentials.username}|$endpoint|" + params.entries.sortedBy { it.key }.joinToString("&"))

    // Calls go as form posts (OpenSubsonic formPost), keeping credentials out of URLs and proxy logs, and fitting long queues.
    private suspend fun call(endpoint: String, params: Map<String, Any?> = emptyMap(), cached: Boolean = false, post: Boolean = false): Response {
        if (status?.offlineOnly?.value == true) throw OfflineException()
        val text: String
        val response: Response
        try {
            text = if (formPost || post) {
                val reply = http.submitForm(bareUrl(endpoint), Parameters.build { appendAuth(this); appendParams(this, params) }) {
                    credentials.headers.forEach { (k, v) -> header(k, v) }
                }
                if (reply.status.value == 405 && !post) {
                    formPost = false
                    http.get(url(endpoint, params)) { credentials.headers.forEach { (k, v) -> header(k, v) } }.bodyAsText()
                } else {
                    reply.bodyAsText()
                }
            } else {
                http.get(url(endpoint, params)) {
                    credentials.headers.forEach { (k, v) -> header(k, v) }
                }.bodyAsText()
            }
            // A proxy's login page instead of JSON counts as unreachable too.
            response = json.decodeFromString<Envelope>(text).response
        } catch (e: Exception) {
            if (e !is CancellationException) status?.onFailure?.invoke()
            throw e
        }
        status?.reached(true)
        if (response.status != "ok") throw SubsonicException(response.error?.message ?: "Server returned an error")
        if (cached) runCatching { cache?.write(cacheKey(endpoint, params), text) }
        return response
    }

    /** Last stored response for a cached call, or null when nothing has been saved yet. */
    private fun peek(endpoint: String, params: Map<String, Any?> = emptyMap()): Response? = runCatching {
        cache?.read(cacheKey(endpoint, params))?.let { json.decodeFromString<Envelope>(it).response }
    }.getOrNull()?.takeIf { it.status == "ok" }

    fun cachedAlbumList(type: String, size: Int = 30, offset: Int = 0): List<Album>? =
        peek("getAlbumList2", mapOf("type" to type, "size" to size, "offset" to offset))?.albumList2?.album

    fun cachedAlbum(id: String): AlbumDetail? = peek("getAlbum", mapOf("id" to id))?.album

    fun cachedArtists(): List<Artist>? = peek("getArtists")?.artists?.index?.flatMap { it.artist }

    fun cachedArtist(id: String): ArtistDetail? = peek("getArtist", mapOf("id" to id))?.artist

    fun cachedPlaylists(): List<Playlist>? = peek("getPlaylists")?.playlists?.playlist?.filterNot { it.isHidden }

    fun cachedPlaylist(id: String): PlaylistDetail? = peek("getPlaylist", mapOf("id" to id))?.playlist

    @Throws(Exception::class)
    suspend fun ping() { call("ping") }

    /** Server name and version from an OpenSubsonic ping, e.g. "Navidrome 0.65.0"; null when not reported. */
    suspend fun serverVersion(): String? {
        val r = call("ping")
        val version = r.serverVersion?.substringBefore(" (")?.takeIf { it.isNotBlank() } ?: return null
        val name = r.type?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
        return listOfNotNull(name, version).joinToString(" ")
    }

    /** The user an API key belongs to. */
    @Throws(Exception::class)
    suspend fun tokenUsername(): String =
        call("tokenInfo").tokenInfo?.username ?: throw SubsonicException("The server didn't say whose key this is")

    /** Asks the server to look for new files; needs an admin user. */
    @Throws(Exception::class)
    suspend fun startScan() { call("startScan") }

    @Throws(Exception::class)
    suspend fun albumList(type: String, size: Int = 30, offset: Int = 0): List<Album> =
        call("getAlbumList2", mapOf("type" to type, "size" to size, "offset" to offset), cached = true).albumList2?.album.orEmpty()

    @Throws(Exception::class)
    suspend fun album(id: String): AlbumDetail =
        call("getAlbum", mapOf("id" to id), cached = true).album ?: throw SubsonicException("Album not found")

    @Throws(Exception::class)
    suspend fun artists(): List<Artist> =
        call("getArtists", cached = true).artists?.index.orEmpty().flatMap { it.artist }

    @Throws(Exception::class)
    suspend fun artist(id: String): ArtistDetail =
        call("getArtist", mapOf("id" to id), cached = true).artist ?: throw SubsonicException("Artist not found")

    @Throws(Exception::class)
    suspend fun search(query: String): SearchResult =
        call("search3", mapOf("query" to query, "artistCount" to 10, "albumCount" to 20, "songCount" to 50))
            .searchResult3 ?: SearchResult()

    /** Other artists' albums with tracks crediting [artistId] (features, guest spots), newest first. */
    @Throws(Exception::class)
    suspend fun appearsOn(artistId: String, artistName: String, owned: Set<String>): List<Album> =
        call("search3", mapOf("query" to artistName, "artistCount" to 0, "albumCount" to 0, "songCount" to 500), cached = true)
            .searchResult3?.song.orEmpty()
            .filter { s ->
                s.albumId != null && s.albumId !in owned &&
                    (s.artistId == artistId || s.artists.any { it.id == artistId || it.name.equals(artistName, ignoreCase = true) })
            }
            .groupBy { it.albumId!! }
            .map { (id, songs) ->
                val first = songs.first()
                Album(id, first.album.orEmpty(), artist = first.displayAlbumArtist ?: first.artist, coverArt = first.coverArt, songCount = songs.size, year = first.year)
            }
            .sortedByDescending { it.year ?: 0 }

    @Throws(Exception::class)
    suspend fun playlists(): List<Playlist> = call("getPlaylists", cached = true).playlists?.playlist.orEmpty().filterNot { it.isHidden }

    /** Every playlist including Continuity mailboxes, never cached. */
    internal suspend fun allPlaylists(): List<Playlist> = call("getPlaylists").playlists?.playlist.orEmpty()

    /** Creates an empty playlist and returns its id. */
    internal suspend fun createPlaylist(name: String): String =
        call("createPlaylist", mapOf("name" to name)).playlist?.id
            ?: allPlaylists().lastOrNull { it.name == name }?.id
            ?: throw SubsonicException("Playlist was not created")

    internal suspend fun updatePlaylist(id: String, name: String? = null, comment: String? = null) {
        call("updatePlaylist", mapOf("playlistId" to id, "name" to name, "comment" to comment, "public" to false), post = true)
    }

    @Throws(Exception::class)
    suspend fun addToPlaylist(playlistId: String, songIds: List<String>) {
        call("updatePlaylist", mapOf("playlistId" to playlistId, "songIdToAdd" to songIds), post = true)
    }

    /** Removes the entries at [indices] (positions in the playlist, not song ids). */
    @Throws(Exception::class)
    suspend fun removeFromPlaylist(playlistId: String, indices: List<Int>) {
        call("updatePlaylist", mapOf("playlistId" to playlistId, "songIndexToRemove" to indices), post = true)
    }

    /** Replaces a playlist's entries with [songIds] in that order (createPlaylist with playlistId overwrites). */
    @Throws(Exception::class)
    suspend fun setPlaylistSongs(playlistId: String, songIds: List<String>) {
        call("createPlaylist", mapOf("playlistId" to playlistId, "songId" to songIds), post = true)
    }

    /** Creates a playlist holding [songIds] and returns its id. */
    @Throws(Exception::class)
    suspend fun makePlaylist(name: String, songIds: List<String>): String {
        val id = createPlaylist(name)
        if (songIds.isNotEmpty()) addToPlaylist(id, songIds)
        return id
    }

    internal suspend fun deletePlaylist(id: String) {
        call("deletePlaylist", mapOf("id" to id))
    }

    @Throws(Exception::class)
    suspend fun playlist(id: String): PlaylistDetail =
        call("getPlaylist", mapOf("id" to id), cached = true).playlist ?: throw SubsonicException("Playlist not found")

    @Throws(Exception::class)
    suspend fun randomSongs(size: Int = 50): List<Song> =
        call("getRandomSongs", mapOf("size" to size)).randomSongs?.song.orEmpty()

    @Throws(Exception::class)
    suspend fun starredSongs(): List<Song> =
        call("getStarred2", cached = true).starred2?.song.orEmpty()

    @Throws(Exception::class)
    suspend fun genres(): List<Triple<String, Int, Int>> =
        call("getGenres", cached = true).genres?.genre.orEmpty()
            .filter { it.value.isNotBlank() }
            .map { Triple(it.value.trim(), it.songCount, it.albumCount) }

    @Throws(Exception::class)
    suspend fun songsByGenre(genre: String, count: Int = 200, offset: Int = 0): List<Song> =
        call("getSongsByGenre", mapOf("genre" to genre, "count" to count, "offset" to offset), cached = true).songsByGenre?.song.orEmpty()

    /** OpenSubsonic structured lyrics (synced preferred), falling back to the legacy plain-text endpoint. */
    @Throws(Exception::class)
    suspend fun lyrics(song: Song): Lyrics? {
        val structured = try {
            call("getLyricsBySongId", mapOf("id" to song.id), cached = true).lyricsList?.structuredLyrics.orEmpty()
        } catch (e: SubsonicException) {
            emptyList()
        }
        bestLyrics(structured)?.let { return it }
        val artist = song.artist ?: return null
        val text = try {
            call("getLyrics", mapOf("artist" to artist, "title" to song.title), cached = true).lyrics?.value
        } catch (e: SubsonicException) {
            null
        }
        return plainLyrics(text)
    }

    /** Lyrics from an earlier [lyrics] call, without asking the server; null if not saved or there are none. */
    fun cachedLyrics(song: Song): Lyrics? {
        peek("getLyricsBySongId", mapOf("id" to song.id))?.lyricsList?.structuredLyrics?.let { bestLyrics(it) }?.let { return it }
        val artist = song.artist ?: return null
        return plainLyrics(peek("getLyrics", mapOf("artist" to artist, "title" to song.title))?.lyrics?.value)
    }

    private fun bestLyrics(structured: List<StructuredLyrics>): Lyrics? {
        val best = structured.firstOrNull { it.synced && it.line.isNotEmpty() } ?: structured.firstOrNull { it.line.isNotEmpty() } ?: return null
        return Lyrics(best.synced, best.line.map { it.copy(start = maxOf(0, it.start - best.offset)) })
    }

    private fun plainLyrics(text: String?): Lyrics? {
        val lines = text?.lines()?.map { it.trim() }?.dropWhile { it.isEmpty() }?.dropLastWhile { it.isEmpty() }
        return if (lines.isNullOrEmpty()) null else Lyrics(false, lines.map { LyricLine(0, it) })
    }

    /** Queue saved on the server by any client, with the time it was saved. */
    internal suspend fun playQueue(): SavedQueue? {
        val q = call("getPlayQueue").playQueue ?: return null
        if (q.entry.isEmpty()) return null
        val changed = q.changed?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() } ?: 0
        return SavedQueue(q.entry, q.entry.indexOfFirst { it.id == q.current }.coerceAtLeast(0), q.position, changed, q.changedBy)
    }

    /** Biography, links and similar artists (AudioMuse-AI answers these when installed). */
    @Throws(Exception::class)
    suspend fun artistInfo(id: String): ArtistInfo =
        call("getArtistInfo2", mapOf("id" to id, "count" to 12), cached = true).artistInfo2 ?: ArtistInfo()

    fun cachedArtistInfo(id: String): ArtistInfo? = peek("getArtistInfo2", mapOf("id" to id, "count" to 12))?.artistInfo2

    @Throws(Exception::class)
    suspend fun topSongs(artist: String, count: Int = 10): List<Song> =
        call("getTopSongs", mapOf("artist" to artist, "count" to count)).topSongs?.song.orEmpty()

    /** A queue of songs similar to this artist's. */
    @Throws(Exception::class)
    suspend fun artistRadio(artistId: String, count: Int = 50): List<Song> = similarArtistSongs(artistId, count)

    /** Songs similar to [id]; with AudioMuse-AI installed, Navidrome answers from its sonic analysis. */
    internal suspend fun song(id: String): Song? = call("getSong", mapOf("id" to id)).song

    internal suspend fun similarSongs(id: String, count: Int): List<Song> =
        call("getSimilarSongs", mapOf("id" to id, "count" to count)).similarSongs?.song.orEmpty()

    internal suspend fun similarArtistSongs(artistId: String, count: Int): List<Song> =
        call("getSimilarSongs2", mapOf("id" to artistId, "count" to count)).similarSongs2?.song.orEmpty()

    internal suspend fun savePlayQueue(ids: List<String>, current: String, positionMs: Long) {
        call("savePlayQueue", mapOf("id" to ids, "current" to current, "position" to positionMs), post = true)
    }

    /** 1–5 stars, or 0 to clear the rating. */
    @Throws(Exception::class)
    suspend fun setRating(id: String, rating: Int) {
        call("setRating", mapOf("id" to id, "rating" to rating))
    }

    @Throws(Exception::class)
    suspend fun setStarred(id: String, starred: Boolean) {
        call(if (starred) "star" else "unstar", mapOf("id" to id))
    }

    @Throws(Exception::class)
    suspend fun scrobble(songId: String, submission: Boolean, timeMs: Long? = null) {
        call("scrobble", buildMap { put("id", songId); put("submission", submission); timeMs?.let { put("time", it) } })
    }
}
