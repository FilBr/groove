package dev.filippo.groove.share

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.isSuccess
import io.ktor.util.encodeBase64
import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class IntegrationException(message: String) : Exception(message)

private val json = Json { ignoreUnknownKeys = true }

private suspend fun HttpResponse.jsonOrThrow(service: String): JsonObject {
    val text = bodyAsText()
    val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
    if (status.isSuccess() && body != null) return body
    val error = body?.get("error")
    val reason = runCatching { error?.jsonObject?.get("message")?.jsonPrimitive?.content }.getOrNull()
        ?: runCatching { body?.get("error_description")?.jsonPrimitive?.content ?: error?.jsonPrimitive?.content }.getOrNull()
    throw IntegrationException("$service: ${reason ?: "HTTP ${status.value}"}")
}

private fun JsonObject.str(key: String): String? = runCatching { get(key)?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }

private fun String.quoteless() = replace("\"", "")

/** Spotify Web API with an app's client credentials: finds the open.spotify.com page of a song or album. */
internal class SpotifyApi(private val http: HttpClient, private val clientId: String, private val clientSecret: String) {
    private var token: String? = null
    private var expires = 0L
    private val lock = Mutex()

    private suspend fun token(): String = lock.withLock {
        token?.takeIf { Clock.System.now().toEpochMilliseconds() < expires }?.let { return it }
        val body = http.submitForm("https://accounts.spotify.com/api/token", Parameters.build { append("grant_type", "client_credentials") }) {
            header(HttpHeaders.Authorization, "Basic " + "$clientId:$clientSecret".encodeBase64())
        }.jsonOrThrow("Spotify")
        val value = body.str("access_token") ?: throw IntegrationException("Spotify: no access token")
        val seconds = body.str("expires_in")?.toLongOrNull() ?: 3600
        token = value
        expires = Clock.System.now().toEpochMilliseconds() + (seconds - 60) * 1000
        value
    }

    private suspend fun search(q: String, type: String): JsonObject? {
        val body = http.get("https://api.spotify.com/v1/search") {
            header(HttpHeaders.Authorization, "Bearer ${token()}")
            parameter("q", q)
            parameter("type", type)
            parameter("limit", "1")
        }.jsonOrThrow("Spotify")
        return body["${type}s"]?.jsonObject?.get("items")?.jsonArray?.firstOrNull()?.jsonObject
    }

    private fun JsonObject.page(): String? = get("external_urls")?.jsonObject?.str("spotify")

    suspend fun track(title: String, artist: String, isrc: String?): String? {
        if (!isrc.isNullOrBlank()) search("isrc:$isrc", "track")?.page()?.let { return it }
        return search("track:\"${title.quoteless()}\" artist:\"${artist.quoteless()}\"", "track")?.page()
            ?: search("$artist $title", "track")?.page()
    }

    suspend fun album(title: String, artist: String): String? =
        search("album:\"${title.quoteless()}\" artist:\"${artist.quoteless()}\"", "album")?.page()
            ?: search("$artist $title", "album")?.page()

    /** Gets a token and runs one search, so a wrong id, secret or a lapsed Premium shows up here. */
    suspend fun check() {
        search("isrc:GBAYE0601498", "track")
    }
}

/** YouTube Data API with an API key: finds the music.youtube.com page of a song or album. */
internal class YouTubeApi(private val http: HttpClient, private val key: String) {
    private suspend fun search(q: String, type: String): List<JsonObject> {
        val body = http.get("https://www.googleapis.com/youtube/v3/search") {
            parameter("part", "snippet")
            parameter("q", q)
            parameter("type", type)
            if (type == "video") parameter("videoCategoryId", "10")
            parameter("maxResults", "5")
            parameter("key", key)
        }.jsonOrThrow("YouTube")
        return body["items"]?.jsonArray?.map { it.jsonObject }.orEmpty()
    }

    private fun JsonObject.id(field: String): String? = get("id")?.jsonObject?.str(field)
    private fun JsonObject.channel(): String = get("snippet")?.jsonObject?.str("channelTitle").orEmpty()

    /** Prefers the artist's auto-generated "Artist - Topic" upload, the plain audio YouTube Music plays. */
    suspend fun track(title: String, artist: String): String? {
        val items = search("$artist $title", "video")
        val pick = items.firstOrNull { it.channel().endsWith(" - Topic") } ?: items.firstOrNull()
        return pick?.id("videoId")?.let { "https://music.youtube.com/watch?v=$it" }
    }

    /** YouTube Music albums are playlists whose id starts with OLAK5uy_. */
    suspend fun album(title: String, artist: String): String? =
        search("$artist $title", "playlist").mapNotNull { it.id("playlistId") }.firstOrNull { it.startsWith("OLAK5uy_") }
            ?.let { "https://music.youtube.com/playlist?list=$it" }

    /** Uses the general 10,000-unit pool, not the 100-searches-a-day allowance. */
    suspend fun check() {
        http.get("https://www.googleapis.com/youtube/v3/videos") {
            parameter("part", "id")
            parameter("id", "dQw4w9WgXcQ")
            parameter("key", key)
        }.jsonOrThrow("YouTube")
    }
}

/** Remembers looked-up links for the session, so repeat shares don't spend API quota. */
internal class LinkCache {
    private val map = mutableMapOf<String, String?>()
    private val lock = Mutex()

    suspend fun get(key: String, find: suspend () -> String?): String? {
        lock.withLock { if (key in map) return map[key] }
        val found = find()
        lock.withLock { map[key] = found; if (map.size > 500) map.remove(map.keys.first()) }
        return found
    }

    suspend fun clear() = lock.withLock { map.clear() }
}
