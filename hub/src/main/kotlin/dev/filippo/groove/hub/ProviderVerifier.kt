package dev.filippo.groove.hub

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Verifies Jellyfin/Emby access tokens via `/Users/Me`; never trusts client-supplied usernames. */
class JellyfinVerifier(
    private val http: HttpClient,
    private val baseUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
) : Verifier {
    private val cache = HashMap<String, Pair<String, Long>>()
    private val lock = Mutex()

    override suspend fun username(auth: Auth): String? {
        val token = auth.accessToken?.takeIf { it.isNotBlank() } ?: return null
        val provider = auth.provider?.lowercase()
        if (provider != null && provider != "jellyfin" && provider != "emby") return null
        val key = sha256("jellyfin\u0000$token")
        lock.withLock { cache[key]?.takeIf { it.second > clock() }?.let { return it.first } }
        val user = fetchUser(token) ?: return null
        lock.withLock {
            cache.entries.removeAll { it.value.second <= clock() }
            cache[key] = user to clock() + CACHE_MS
        }
        return user
    }

    private suspend fun fetchUser(token: String): String? = runCatching {
        val safeToken = token.replace("\"", "")
        val response = http.get("${baseUrl.trimEnd('/')}/Users/Me") {
            header(HttpHeaders.Authorization, "MediaBrowser Token=\"$safeToken\"")
            header("X-Emby-Token", token)
            header(HttpHeaders.Accept, "application/json")
        }
        if (!response.status.isSuccess()) return null
        val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        root["Name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private companion object {
        const val CACHE_MS = 5 * 60_000L
    }
}

/** Verifies Plex tokens against plex.tv; never trusts client-supplied usernames. */
class PlexVerifier(
    private val http: HttpClient,
    private val userEndpoint: String = DEFAULT_USER_ENDPOINT,
    private val clock: () -> Long = System::currentTimeMillis,
) : Verifier {
    private val cache = HashMap<String, Pair<String, Long>>()
    private val lock = Mutex()

    override suspend fun username(auth: Auth): String? {
        val token = auth.accessToken?.takeIf { it.isNotBlank() } ?: return null
        val provider = auth.provider?.lowercase()
        if (provider != null && provider != "plex") return null
        val key = sha256("plex\u0000$token")
        lock.withLock { cache[key]?.takeIf { it.second > clock() }?.let { return it.first } }
        val user = fetchUser(token) ?: return null
        lock.withLock {
            cache.entries.removeAll { it.value.second <= clock() }
            cache[key] = user to clock() + CACHE_MS
        }
        return user
    }

    private suspend fun fetchUser(token: String): String? = runCatching {
        val response = http.get(userEndpoint) {
            header("X-Plex-Token", token)
            header(HttpHeaders.Accept, "application/json")
        }
        if (!response.status.isSuccess()) return null
        val root = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        root["username"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: root["email"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    }.getOrNull()

    companion object {
        const val DEFAULT_USER_ENDPOINT = "https://plex.tv/api/v2/user"
        private const val CACHE_MS = 5 * 60_000L
    }
}

/** Tries each configured provider verifier in order and returns the first verified username. */
class CompositeVerifier(private val verifiers: List<Verifier>) : Verifier {
    override suspend fun username(auth: Auth): String? {
        for (verifier in verifiers) {
            verifier.username(auth)?.let { return it }
        }
        return null
    }

    companion object {
        fun fromEnv(http: HttpClient, env: (String) -> String? = System::getenv): Verifier {
            val list = buildList<Verifier> {
                val navidrome = env("NAVIDROME_URL")?.takeIf { it.isNotBlank() }
                    ?: env("GROOVE_SUBSONIC_URL")?.takeIf { it.isNotBlank() }
                if (navidrome != null) add(NavidromeVerifier(http, navidrome))

                val jellyfin = env("GROOVE_JELLYFIN_URL")?.takeIf { it.isNotBlank() }
                if (jellyfin != null) add(JellyfinVerifier(http, jellyfin))

                val plexUrl = env("GROOVE_PLEX_URL")?.takeIf { it.isNotBlank() }
                val plexEnabled = env("GROOVE_PLEX_ENABLED")?.trim()?.lowercase() in setOf("1", "true", "yes")
                if (plexUrl != null || plexEnabled) {
                    add(PlexVerifier(http, plexUrl ?: PlexVerifier.DEFAULT_USER_ENDPOINT))
                }
            }
            if (list.isEmpty()) error("Set at least one of NAVIDROME_URL, GROOVE_JELLYFIN_URL, or GROOVE_PLEX_ENABLED")
            return if (list.size == 1) list.first() else CompositeVerifier(list)
        }
    }
}
