package dev.filippo.groove.hub

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Credentials an app presents: Subsonic API key or token/salt, provider access token (Jellyfin/Emby/Plex), or HTTP auth (WebDAV/LMS). */
data class Auth(
    val username: String? = null,
    val token: String? = null,
    val salt: String? = null,
    val apiKey: String? = null,
    val provider: String? = null,
    val accessToken: String? = null,
    val authorization: String? = null,
) {
    val complete get() = apiKey != null || (username != null && token != null && salt != null)
    val hasAccessToken get() = !accessToken.isNullOrBlank()
}

fun interface Verifier {
    /** The Navidrome user these credentials belong to, or null if Navidrome turns them down. */
    suspend fun username(auth: Auth): String?
}

/** Asks Navidrome who the credentials belong to; never trusts a username sent by the app. */
class NavidromeVerifier(
    private val http: HttpClient,
    private val baseUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
) : Verifier {
    private val cache = HashMap<String, Pair<String, Long>>()
    private val lock = Mutex()

    override suspend fun username(auth: Auth): String? {
        if (!auth.complete) return null
        val key = sha256(listOf(auth.username, auth.token, auth.salt, auth.apiKey).joinToString("\u0000"))
        lock.withLock { cache[key]?.takeIf { it.second > clock() }?.let { return it.first } }
        val user = ask("tokenInfo", auth) { it["tokenInfo"]?.jsonObject?.get("username") }
            ?: auth.username?.let { name -> ask("getUser", auth, "username" to name) { it["user"]?.jsonObject?.get("username") } }
            ?: return null
        lock.withLock {
            cache.entries.removeAll { it.value.second <= clock() }
            cache[key] = user to clock() + CACHE_MS
        }
        return user
    }

    private suspend fun ask(
        endpoint: String,
        auth: Auth,
        vararg extra: Pair<String, String>,
        pick: (kotlinx.serialization.json.JsonObject) -> kotlinx.serialization.json.JsonElement?,
    ): String? = runCatching {
        // A form post keeps the credentials out of URLs and access logs.
        val reply = http.submitForm(
            "${baseUrl.trimEnd('/')}/rest/$endpoint",
            Parameters.build {
                if (auth.apiKey != null) {
                    append("apiKey", auth.apiKey)
                } else {
                    append("u", auth.username!!)
                    append("t", auth.token!!)
                    append("s", auth.salt!!)
                }
                append("v", "1.16.1")
                append("c", "groove-sidecar")
                append("f", "json")
                extra.forEach { (k, v) -> append(k, v) }
            },
        ).bodyAsText()
        val root = Json.parseToJsonElement(reply).jsonObject["subsonic-response"]?.jsonObject ?: return null
        if (root["status"]?.jsonPrimitive?.content != "ok") return null
        pick(root)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private companion object {
        const val CACHE_MS = 5 * 60_000L
    }
}
