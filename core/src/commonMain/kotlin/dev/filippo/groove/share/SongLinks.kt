package dev.filippo.groove.share

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Links to a song or album: [songLink] is its song.link page when Deezer knows it; Spotify and YouTube Music are searches. */
data class SongLinks(
    val title: String,
    val artist: String,
    val spotify: String,
    val youtubeMusic: String,
    val songLink: String?,
) {
    /** The best single link to share: song.link if found, else Spotify. */
    val best: String get() = songLink ?: spotify
}

/** Identifies a song on Deezer (by ISRC, else by name) to link its song.link page, which lists every service. */
internal class SongLinkResolver(private val http: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = mutableMapOf<String, SongLinks>()
    private val lock = Mutex()

    fun searchLinks(title: String, artist: String): SongLinks {
        val q = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        return SongLinks(
            title, artist,
            spotify = "https://open.spotify.com/search/${q.encodeURLPathPart()}",
            youtubeMusic = "https://music.youtube.com/search?q=${q.encodeURLParameter()}",
            songLink = null,
        )
    }

    suspend fun song(title: String, artist: String, isrc: String?): SongLinks =
        resolve("t|$title|$artist|$isrc", title, artist) { deezerTrack(title, artist, isrc)?.let { "https://song.link/d/$it" } }

    suspend fun album(title: String, artist: String): SongLinks =
        resolve("a|$title|$artist", title, artist) { deezerAlbum(title, artist)?.let { "https://album.link/d/$it" } }

    private suspend fun resolve(key: String, title: String, artist: String, page: suspend () -> String?): SongLinks {
        lock.withLock { cache[key] }?.let { return it }
        val url = runCatching { page() }.getOrNull() ?: return searchLinks(title, artist)
        val links = searchLinks(title, artist).copy(songLink = url)
        lock.withLock { cache[key] = links }
        return links
    }

    private suspend fun getJson(url: String, vararg params: Pair<String, String>): JsonObject? {
        val response = http.get(url) { params.forEach { (k, v) -> parameter(k, v) } }
        if (!response.status.isSuccess()) return null
        return json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private fun JsonObject.id(): String? = get("id")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "0" }

    private suspend fun deezerTrack(title: String, artist: String, isrc: String?): String? {
        if (!isrc.isNullOrBlank()) getJson("https://api.deezer.com/track/isrc:${isrc.encodeURLPathPart()}")?.id()?.let { return it }
        return firstId("https://api.deezer.com/search", "artist:\"${artist.quoteless()}\" track:\"${title.quoteless()}\"")
            ?: firstId("https://api.deezer.com/search", "$artist $title")
    }

    private suspend fun deezerAlbum(title: String, artist: String): String? =
        firstId("https://api.deezer.com/search/album", "artist:\"${artist.quoteless()}\" album:\"${title.quoteless()}\"")
            ?: firstId("https://api.deezer.com/search/album", "$artist $title")

    private suspend fun firstId(url: String, q: String): String? =
        getJson(url, "q" to q, "limit" to "1")?.get("data")?.jsonArray?.firstOrNull()?.jsonObject?.id()

    private fun String.quoteless() = replace("\"", "")
}
