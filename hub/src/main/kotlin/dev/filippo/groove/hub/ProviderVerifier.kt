package dev.filippo.groove.hub

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/** Verifies Jellyfin/Emby access tokens via `/Users/Me`; never trusts client-supplied usernames. */
class JellyfinVerifier(
    private val http: HttpClient,
    private val baseUrl: String,
    private val allowedProviders: Set<String> = setOf("jellyfin", "emby"),
    private val clock: () -> Long = System::currentTimeMillis,
) : Verifier {
    private val cache = HashMap<String, Pair<String, Long>>()
    private val lock = Mutex()

    override suspend fun username(auth: Auth): String? {
        val token = auth.accessToken?.takeIf { it.isNotBlank() } ?: return null
        val provider = auth.provider?.lowercase()
        if (provider != null && provider !in allowedProviders) return null
        val key = sha256("${allowedProviders.sorted().joinToString(",")}\u0000$baseUrl\u0000$token")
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

/** Verifies WebDAV Basic/Bearer credentials against the configured WebDAV root URL. */
class WebDavVerifier(
    private val http: HttpClient,
    private val baseUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
) : Verifier {
    private val cache = HashMap<String, Pair<String, Long>>()
    private val lock = Mutex()

    override suspend fun username(auth: Auth): String? {
        if (auth.provider?.lowercase() != "webdav") return null
        val headerValue = auth.authorization?.takeIf { it.isNotBlank() }
            ?: auth.accessToken?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
            ?: return null
        val verifiedUser = extractBasicUsername(headerValue)
            ?: auth.username?.takeIf { it.isNotBlank() }
            ?: "webdav"
        val key = sha256("webdav\u0000$baseUrl\u0000$headerValue\u0000$verifiedUser")
        lock.withLock { cache[key]?.takeIf { it.second > clock() }?.let { return it.first } }
        if (!probe(headerValue)) return null
        lock.withLock {
            cache.entries.removeAll { it.value.second <= clock() }
            cache[key] = verifiedUser to clock() + CACHE_MS
        }
        return verifiedUser
    }

    private suspend fun probe(authHeader: String): Boolean = runCatching {
        val url = baseUrl.trimEnd('/') + "/"
        val head = http.head(url) { header(HttpHeaders.Authorization, authHeader) }
        if (head.status.isSuccess()) return true
        if (head.status.value == 401 || head.status.value == 403) return false
        val prop = http.request(url) {
            method = HttpMethod("PROPFIND")
            header(HttpHeaders.Authorization, authHeader)
            header("Depth", "0")
        }
        prop.status.isSuccess() || prop.status.value == 207
    }.getOrDefault(false)

    private companion object {
        const val CACHE_MS = 5 * 60_000L
    }
}

/** Verifies LMS (Lyrion Music Server) credentials/reachability via `/jsonrpc.js`. */
class LmsVerifier(
    private val http: HttpClient,
    private val baseUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
) : Verifier {
    private val cache = HashMap<String, Pair<String, Long>>()
    private val lock = Mutex()

    override suspend fun username(auth: Auth): String? {
        if (auth.provider?.lowercase() != "lms") return null
        val headerValue = auth.authorization?.takeIf { it.isNotBlank() }
            ?: auth.accessToken?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        val verifiedUser = headerValue?.let(::extractBasicUsername)
            ?: auth.username?.takeIf { it.isNotBlank() }
            ?: "lms"
        val key = sha256("lms\u0000$baseUrl\u0000${headerValue.orEmpty()}\u0000$verifiedUser")
        lock.withLock { cache[key]?.takeIf { it.second > clock() }?.let { return it.first } }
        if (!probe(headerValue)) return null
        lock.withLock {
            cache.entries.removeAll { it.value.second <= clock() }
            cache[key] = verifiedUser to clock() + CACHE_MS
        }
        return verifiedUser
    }

    private suspend fun probe(authHeader: String?): Boolean = runCatching {
        val response = http.post("${baseUrl.trimEnd('/')}/jsonrpc.js") {
            contentType(ContentType.Application.Json)
            if (authHeader != null) header(HttpHeaders.Authorization, authHeader)
            setBody("""{"id":1,"method":"slim.request","params":["",["serverstatus",0,0]]}""")
        }
        response.status.isSuccess() && "\"result\"" in response.bodyAsText()
    }.getOrDefault(false)

    private companion object {
        const val CACHE_MS = 5 * 60_000L
    }
}

private fun extractBasicUsername(authHeader: String): String? {
    if (!authHeader.startsWith("Basic ", ignoreCase = true)) return null
    return runCatching {
        val decoded = Base64.getDecoder().decode(authHeader.substring(6).trim()).decodeToString()
        val sep = decoded.indexOf(':')
        if (sep > 0) decoded.substring(0, sep).takeIf { it.isNotBlank() } else null
    }.getOrNull()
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
                val emby = env("GROOVE_EMBY_URL")?.takeIf { it.isNotBlank() }
                if (jellyfin != null) {
                    add(JellyfinVerifier(http, jellyfin, allowedProviders = if (emby != null) setOf("jellyfin") else setOf("jellyfin", "emby")))
                }
                if (emby != null) {
                    add(JellyfinVerifier(http, emby, allowedProviders = setOf("emby")))
                }

                val plexUrl = env("GROOVE_PLEX_URL")?.takeIf { it.isNotBlank() }
                val plexEnabled = env("GROOVE_PLEX_ENABLED")?.trim()?.lowercase() in setOf("1", "true", "yes")
                if (plexUrl != null || plexEnabled) {
                    add(PlexVerifier(http, plexUrl ?: PlexVerifier.DEFAULT_USER_ENDPOINT))
                }

                val webdav = env("GROOVE_WEBDAV_URL")?.takeIf { it.isNotBlank() }
                if (webdav != null) add(WebDavVerifier(http, webdav))

                val lms = env("GROOVE_LMS_URL")?.takeIf { it.isNotBlank() }
                if (lms != null) add(LmsVerifier(http, lms))
            }
            if (list.isEmpty()) error("Set at least one of NAVIDROME_URL, GROOVE_JELLYFIN_URL, GROOVE_EMBY_URL, GROOVE_PLEX_ENABLED, GROOVE_WEBDAV_URL, or GROOVE_LMS_URL")
            return if (list.size == 1) list.first() else CompositeVerifier(list)
        }
    }
}
