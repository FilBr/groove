package dev.filippo.groove.discover

import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock

/** A song SoulSync recommends; [owned] ones are in the library, the rest can be requested. */
data class DiscoverTrack(
    /** The metadata-source track id, or "mixKey#position" for songs in a SoulSync mix. */
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val imageUrl: String?,
    /** Navidrome cover id when SoulSync points at a library cover. */
    val coverArt: String?,
    val durationMs: Long,
    val owned: Boolean,
    val wanted: Boolean,
    val mixKey: String?,
    val position: Int,
    val albumId: String?,
) {
    fun asRemote(): RemoteTrack = RemoteTrack(id, title, listOf(artist), albumId.orEmpty(), album, imageUrl, durationMs, position, 1)
}

/** A playlist SoulSync made for this profile (Daily Mix, Hidden Gems, Weekly Jams…). */
data class DiscoverMix(
    val key: String,
    val name: String,
    val blurb: String,
    val section: String,
    val owned: Boolean,
    /** -1 when SoulSync builds it on opening (Flow). */
    val trackCount: Int,
    val covers: List<String>,
    /** Built fresh each time it's opened (Flow), so it has no covers of its own. */
    val generated: Boolean = trackCount < 0,
)

data class DiscoverMixSection(val id: String, val label: String, val mixes: List<DiscoverMix>)

data class DiscoverMixDetail(val mix: DiscoverMix, val tracks: List<DiscoverTrack>)

data class DiscoverArtist(val id: String, val name: String, val imageUrl: String?, val reason: String, val source: String) {
    fun asRemote(): RemoteArtist = RemoteArtist(id, name, imageUrl, source)
}

/** "Because you listen to …": a few songs tied to one artist. */
data class DiscoverGroup(val artist: String, val reason: String, val imageUrl: String?, val coverArt: String?, val tracks: List<DiscoverTrack>)

/** An editorial playlist from the metadata source. */
data class DiscoverPlaylist(val id: String, val title: String, val creator: String, val imageUrl: String?, val trackCount: Int)

data class DiscoverPlaylistDetail(val playlist: DiscoverPlaylist, val description: String, val tracks: List<DiscoverTrack>)

data class DiscoverSeason(val name: String, val description: String, val icon: String, val albums: List<RemoteAlbum>)

class DiscoverPage(
    val made: List<DiscoverMix>,
    val fresh: List<DiscoverMix>,
    val picks: List<DiscoverMix>,
    val listenBrainz: List<DiscoverMix>,
    val releases: List<RemoteAlbum>,
    val artists: List<DiscoverArtist>,
    val played: List<DiscoverArtist>,
    val groups: List<DiscoverGroup>,
    val season: DiscoverSeason?,
    val editorial: List<DiscoverPlaylist>,
) {
    val isEmpty: Boolean get() = made.isEmpty() && fresh.isEmpty() && picks.isEmpty() && listenBrainz.isEmpty() &&
        releases.isEmpty() && artists.isEmpty() && played.isEmpty() && groups.isEmpty() && season == null && editorial.isEmpty()
}

/** SoulSync's Discover page: its mixes, recommendations and new releases, through the routes its web app uses. */
class SoulSyncDiscovery internal constructor(private val client: SoulSyncClient) : DiscoveryClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val raw = mutableMapOf<String, JsonObject>()
    private val generatedKeys = mutableSetOf<String>()
    private var page: DiscoverPage? = null
    private var pageAt = 0L

    /** The last loaded page, if any, without asking SoulSync. */
    override val cachedPage: DiscoverPage? get() = page

    /** All sections, kept for ten minutes unless [refresh]. Sections that fail are left out; the saved copy stands in while SoulSync can't be reached. */
    @Throws(Exception::class)
    override suspend fun page(refresh: Boolean): DiscoverPage {
        val now = Clock.System.now().toEpochMilliseconds()
        page?.takeIf { !refresh && now - pageAt < 600_000 }?.let { return it }
        val before = client.fallbacks
        val built = build(saved = false)
        page = built
        // Saved copies are tried again on the next visit.
        pageAt = if (client.fallbacks > before) 0 else now
        return built
    }

    /** Loads the last saved page from disk, so the first visit shows it at once. */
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
            val mixes = async { safe { mixes(saved) } }
            val releases = async { safe { albums("/api/discover/recent-releases", saved) } }
            val artists = async { safe { artists("/api/discover/similar-artists", saved) } }
            val played = async { safe { artists("/api/discover/listening-recommendations", saved) } }
            val groups = async { safe { groups(saved) } }
            val season = async { safe { season(saved) } }
            val editorial = async { safe { editorial(saved) } }
            val sections = mixes.await().orEmpty().associateBy { it.id }
            DiscoverPage(
                made = sections["made"]?.mixes.orEmpty(),
                fresh = sections["fresh"]?.mixes.orEmpty(),
                picks = sections["picks"]?.mixes.orEmpty(),
                listenBrainz = sections["listenbrainz"]?.mixes.orEmpty(),
                releases = releases.await().orEmpty(),
                artists = artists.await().orEmpty().take(30),
                played = played.await().orEmpty().take(30),
                groups = groups.await().orEmpty(),
                season = season.await(),
                editorial = editorial.await().orEmpty(),
            )
        }
        failure?.let { if (built.isEmpty) throw it }
        return built
    }

    private suspend fun mixes(saved: Boolean): List<DiscoverMixSection> {
        val data = client.getJsonSaved("/api/player/discover-playlists", saved) as JsonObject
        return data.list("sections").mapNotNull { element ->
            val s = element as? JsonObject ?: return@mapNotNull null
            DiscoverMixSection(s.str("id").orEmpty(), s.str("label").orEmpty(), s.list("playlists").mapNotNull { (it as? JsonObject)?.toMix() })
        }
    }

    private fun JsonObject.toMix(): DiscoverMix? = DiscoverMix(
        key = str("key") ?: return null,
        name = str("name") ?: return null,
        blurb = str("blurb").orEmpty(),
        section = str("section").orEmpty(),
        owned = this["owned"]?.bool() == true,
        trackCount = int("track_count") ?: -1,
        covers = list("cover_tiles").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.map { url(it) },
    ).also { if (it.generated) generatedKeys += it.key }

    /** A mix's songs; owned ones say so, missing ones can be requested by position. */
    @Throws(Exception::class)
    override suspend fun mix(key: String): DiscoverMixDetail {
        val data = client.getJsonSaved("/api/player/discover-playlists/${key.encodeURLPathPart()}") as JsonObject
        val p = data["playlist"] as? JsonObject ?: throw SoulSyncException("SoulSync has no such mix")
        val mix = p.toMix() ?: throw SoulSyncException("SoulSync has no such mix")
        val tracks = p.list("songs").mapNotNull { element ->
            val s = element as? JsonObject ?: return@mapNotNull null
            if (s.str("unplayable") == "explicit") return@mapNotNull null
            val position = s.int("position") ?: return@mapNotNull null
            val image = s.str("image_url")
            DiscoverTrack(
                id = "$key#$position",
                title = s.str("title").orEmpty(),
                artist = s.str("artist").orEmpty(),
                album = s.str("album").orEmpty(),
                imageUrl = image?.let(::url),
                coverArt = image?.let(::coverArt),
                durationMs = (s["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0,
                owned = s.str("track_id") != null,
                wanted = s["wanted"]?.bool() == true,
                mixKey = key,
                position = position,
                albumId = null,
            )
        }
        return DiscoverMixDetail(mix.copy(trackCount = tracks.size, generated = mix.generated || key in generatedKeys), tracks)
    }

    private suspend fun albums(path: String, saved: Boolean): List<RemoteAlbum> {
        val data = client.getJsonSaved(path, saved) as JsonObject
        val source = data.str("source").orEmpty()
        return data.list("albums").mapNotNull { (it as? JsonObject)?.toDiscoverAlbum(source) }
    }

    private fun JsonObject.toDiscoverAlbum(fallback: String): RemoteAlbum? {
        val source = str("source") ?: fallback
        val id = str("album_${source}_id") ?: str("entity_id") ?: str("album_spotify_id") ?: str("spotify_album_id")
            ?: str("album_deezer_id") ?: str("album_itunes_id") ?: return null
        return RemoteAlbum(
            id = id,
            title = str("album_name") ?: str("name") ?: return null,
            artist = str("artist_name").orEmpty(),
            imageUrl = (str("album_cover_url") ?: str("image_url"))?.let(::url),
            releaseDate = str("release_date").orEmpty(),
            albumType = (str("album_type") ?: "album").lowercase(),
            trackCount = int("total_tracks") ?: 0,
            source = source,
        )
    }

    private suspend fun artists(path: String, saved: Boolean): List<DiscoverArtist> {
        val data = client.getJsonSaved(path, saved) as JsonObject
        val source = data.str("source").orEmpty()
        return data.list("artists").mapNotNull { element ->
            val a = element as? JsonObject ?: return@mapNotNull null
            val src = a.str("source") ?: source
            DiscoverArtist(
                id = a.str("artist_id") ?: a.str("${src}_artist_id") ?: return@mapNotNull null,
                name = a.str("artist_name") ?: return@mapNotNull null,
                imageUrl = a.str("image_url")?.let(::url),
                reason = reason(a["explanation"] as? JsonObject),
                source = src,
            )
        }
    }

    private suspend fun groups(saved: Boolean): List<DiscoverGroup> {
        val data = client.getJsonSaved("/api/discover/because-you-listen-to", saved) as JsonObject
        return data.list("sections").mapNotNull { element ->
            val s = element as? JsonObject ?: return@mapNotNull null
            val tracks = s.list("tracks").mapNotNull { (it as? JsonObject)?.let(::track) }
            if (tracks.isEmpty()) return@mapNotNull null
            val image = s.str("artist_image")
            DiscoverGroup(
                artist = s.str("artist_name") ?: return@mapNotNull null,
                reason = (s["reason"] as? JsonObject)?.str("label") ?: reason(s["explanation"] as? JsonObject),
                imageUrl = image?.let(::url),
                coverArt = image?.let(::coverArt),
                tracks = tracks,
            )
        }
    }

    private suspend fun season(saved: Boolean): DiscoverSeason? {
        val data = client.getJsonSaved("/api/discover/seasonal/current", saved) as JsonObject
        val albums = data.list("albums").mapNotNull { (it as? JsonObject)?.toDiscoverAlbum(data.str("source").orEmpty()) }
        if (albums.isEmpty()) return null
        return DiscoverSeason(data.str("name") ?: return null, data.str("description").orEmpty(), data.str("icon").orEmpty(), albums)
    }

    private suspend fun editorial(saved: Boolean): List<DiscoverPlaylist> {
        val data = client.getJsonSaved("/api/discover/deezer/editorial", saved) as JsonObject
        return data.list("playlists").mapNotNull { element ->
            val p = element as? JsonObject ?: return@mapNotNull null
            DiscoverPlaylist(
                id = p.str("id") ?: return@mapNotNull null,
                title = p.str("title") ?: return@mapNotNull null,
                creator = p.str("creator").orEmpty(),
                imageUrl = p.str("image_url")?.let(::url),
                trackCount = p.int("track_count") ?: 0,
            )
        }
    }

    /** An editorial playlist's songs. SoulSync looks up each album, so this can take a while. */
    @Throws(Exception::class)
    override suspend fun playlist(playlist: DiscoverPlaylist): DiscoverPlaylistDetail {
        val data = client.getJsonSaved("/api/deezer/playlist/${playlist.id.encodeURLPathPart()}") as JsonObject
        val tracks = data.list("tracks").mapNotNull { element ->
            (element as? JsonObject)?.let { track(JsonObject(it + ("source" to JsonPrimitive("deezer")))) }
        }
        return DiscoverPlaylistDetail(
            playlist.copy(imageUrl = data.str("image_url") ?: playlist.imageUrl, trackCount = tracks.size),
            data.str("description").orEmpty(),
            tracks,
        )
    }

    /** Parses any of SoulSync's discovery song rows and remembers it so it can be wishlisted later. */
    private fun track(t: JsonObject): DiscoverTrack? {
        val td = when (val d = t["track_data_json"]) {
            is JsonObject -> d
            is JsonPrimitive -> d.contentOrNull?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            else -> null
        } ?: t
        val source = (t.str("source") ?: td.str("_source") ?: td.str("source")).orEmpty().lowercase()
        val id = t.str("${source}_track_id") ?: t.str("track_id") ?: td.str("id") ?: t.str("id")
            ?: t.str("spotify_track_id") ?: t.str("deezer_track_id") ?: return null
        val album = td["album"]
        val albumName = (album as? JsonObject)?.str("name") ?: (album as? JsonPrimitive)?.contentOrNull
            ?: td.str("album_name") ?: t.str("album_name") ?: t.str("album")
        val artist = (td["artists"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonObject)?.str("name") ?: (it as? JsonPrimitive)?.contentOrNull }
            ?: td.str("artist_name") ?: t.str("artist_name") ?: t.str("artist")
        val image = ((album as? JsonObject)?.list("images")?.firstOrNull() as? JsonObject)?.str("url")
            ?: t.str("album_cover_url") ?: t.str("image_url")
        raw[id] = t
        return DiscoverTrack(
            id = id,
            title = td.str("name") ?: td.str("track_name") ?: t.str("track_name") ?: t.str("name") ?: return null,
            artist = artist.orEmpty(),
            album = albumName.orEmpty(),
            imageUrl = image?.let(::url),
            coverArt = image?.let(::coverArt),
            durationMs = (td["duration_ms"] as? JsonPrimitive)?.longOrNull ?: (t["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0,
            owned = t["owned"]?.bool() == true || t.str("library_track_id") != null,
            wanted = false,
            mixKey = null,
            position = 0,
            albumId = (album as? JsonObject)?.str("id"),
        )
    }

    /** Wishlists missing songs: mix songs through SoulSync's own "get missing", others like its download dialog. */
    @Throws(Exception::class)
    override suspend fun request(tracks: List<DiscoverTrack>): Int = client.addLock.withLock {
        var added = 0
        var failure: Exception? = null
        tracks.filter { it.mixKey != null }.groupBy { it.mixKey!! }.forEach { (key, songs) ->
            try {
                val result = client.postJson(
                    "/api/player/discover-playlists/${key.encodeURLPathPart()}/get",
                    buildJsonObject { put("positions", buildJsonArray { songs.forEach { add(JsonPrimitive(it.position)) } }) },
                ) as? JsonObject
                added += result?.int("added") ?: 0
                // SoulSync skips mix songs it has no source id for; those are found through search instead.
                if ((result?.int("skipped") ?: 0) > 0) {
                    val wished = runCatching { client.wishlist() }.getOrDefault(emptyList())
                    songs.filter { s -> wished.none { Names.sameTrack(it.trackName, it.artistName, s.title, s.artist) } }.forEach { s ->
                        try {
                            added += viaSearch(s)
                        } catch (e: Exception) {
                            failure = e
                        }
                    }
                }
            } catch (e: Exception) {
                failure = e
            }
        }
        for (track in tracks.filter { it.mixKey == null }) {
            try {
                val result = client.postJson("/api/add-album-to-wishlist", wishPayload(track)) as? JsonObject
                if (result?.get("skipped")?.bool() != true) added++
            } catch (e: Exception) {
                failure = e
            }
        }
        if (added == 0) failure?.let { throw it }
        client.process()
        added
    }

    private suspend fun viaSearch(track: DiscoverTrack): Int {
        val title = track.title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").trim().ifEmpty { track.title }
        val found = client.search("$title ${track.artist}").tracks
            .filter { Names.sameTrack(it.title, it.artist, track.title, track.artist) && it.albumId.isNotEmpty() }
        val match = found.firstOrNull { Names.same(it.albumTitle, track.album) } ?: found.firstOrNull()
            ?: throw SoulSyncException("SoulSync couldn't find “${track.title}” to request")
        val album = client.albumById(match.albumId, match.albumTitle, match.artist).album
        return client.add(album, setOf(match.id))
    }

    private fun wishPayload(track: DiscoverTrack): JsonObject {
        val t = raw[track.id]
        val td = (t?.get("track_data_json") as? JsonObject)
            ?: (t?.get("track_data_json") as? JsonPrimitive)?.contentOrNull?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val images = buildJsonArray { track.imageUrl?.let { add(buildJsonObject { put("url", it) }) } }
        val fallbackAlbum = buildJsonObject { put("name", track.album); put("images", images); track.albumId?.let { put("id", it) } }
        val album = (td?.get("album") as? JsonObject)?.let { a -> if (a.str("name") == null) JsonObject(a + ("name" to JsonPrimitive(track.album))) else a }
            ?: fallbackAlbum
        val artists = (td?.get("artists") as? JsonArray)?.mapNotNull {
            (it as? JsonObject) ?: (it as? JsonPrimitive)?.contentOrNull?.let { n -> buildJsonObject { put("name", n) } }
        }?.ifEmpty { null } ?: listOf(buildJsonObject { put("name", track.artist) })
        val base = td ?: buildJsonObject { put("name", track.title); put("duration_ms", track.durationMs) }
        val full = JsonObject(base + mapOf("id" to JsonPrimitive(track.id), "artists" to JsonArray(artists), "album" to album))
        return buildJsonObject {
            put("track", full)
            put("artist", artists.first())
            put("album", album)
            put("source_type", "playlist")
            put("source_context", buildJsonObject { put("source_page", "discover") })
        }
    }

    /** Absolute URL for SoulSync-relative images. */
    override fun url(path: String): String = if (path.startsWith("/")) client.base + path else path

    /** Headers needed to load [url]: SoulSync's own images need the key. */
    override fun imageHeaders(url: String): Map<String, String> =
        if (url.startsWith(client.base + "/")) mapOf("Authorization" to "Bearer ${client.settings.apiKey.trim()}") else emptyMap()

    /** Navidrome cover id for an image SoulSync serves from the library, so it loads without SoulSync. */
    override fun coverArtOf(url: String): String? = coverArt(url)

    /** Cache key for an image that's the same at home and away, where SoulSync's address differs. */
    override fun imageKey(url: String): String = if (url.startsWith(client.base + "/")) "soulsync:" + url.removePrefix(client.base) else url

    private fun coverArt(path: String): String? = path.substringAfter("/api/navidrome/cover/", "").substringBefore("?").ifEmpty { null }

    private fun reason(explanation: JsonObject?): String {
        val kind = explanation?.str("kind")
        val seeds = explanation?.list("seeds").orEmpty().mapNotNull {
            (it as? JsonObject)?.str("name") ?: (it as? JsonPrimitive)?.contentOrNull
        }.filter { it.isNotBlank() }
        val lead = LEAD[kind] ?: return ""
        return when (seeds.size) {
            0 -> NO_SEEDS[kind].orEmpty()
            1 -> "$lead ${seeds[0]}"
            2 -> "$lead ${seeds[0]} and ${seeds[1]}"
            else -> "$lead ${seeds[0]}, ${seeds[1]} and more"
        }
    }

    private companion object {
        val LEAD = mapOf(
            "similar_to" to "Because you have", "listened" to "Because you listen to", "genre" to "Because you like",
            "new_release" to "New from", "trending" to "Trending from", "picked" to "Because you picked",
        )
        val NO_SEEDS = mapOf(
            "similar_to" to "Similar to your library", "listened" to "From artists you play often", "genre" to "From your genres",
            "new_release" to "A new release", "trending" to "Trending now", "picked" to "From artists you picked",
        )
    }
}
