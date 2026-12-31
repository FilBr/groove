package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLQueryComponent
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class PlexException(message: String) : Exception(message)

data class PlexPin(val id: Long, val code: String, val authUrl: String)

data class PlexConnection(val uri: String, val local: Boolean, val relay: Boolean)

data class PlexResource(
    val name: String,
    val clientIdentifier: String,
    val accessToken: String,
    val connections: List<PlexConnection>,
)

@Serializable
private data class PlexPinResponse(
    val id: Long,
    val code: String,
    val authToken: String? = null,
)

@Serializable
private data class PlexConnectionDto(
    val uri: String = "",
    val local: Boolean = false,
    val relay: Boolean = false,
)

@Serializable
private data class PlexResourceDto(
    val name: String = "",
    val clientIdentifier: String = "",
    val accessToken: String? = null,
    val provides: String = "",
    val connections: List<PlexConnectionDto> = emptyList(),
)

@Serializable
private data class PlexUserResponse(
    val username: String? = null,
    val title: String? = null,
    val email: String? = null,
)

internal fun plexStandardHeaders(clientIdentifier: String, token: String? = null): Map<String, String> = buildMap {
    put(HttpHeaders.Accept, "application/json")
    put("X-Plex-Product", PLEX_PRODUCT)
    put("X-Plex-Version", PLEX_VERSION)
    put("X-Plex-Client-Identifier", clientIdentifier)
    if (!token.isNullOrBlank()) put("X-Plex-Token", token)
}

internal const val PLEX_PRODUCT = "Groove"
internal const val PLEX_VERSION = "0.5.0-beta.2"
private const val PLEX_TV_BASE = "https://plex.tv"

/** Handles plex.tv OAuth PIN sign-in, account lookup, and server resource discovery. */
class PlexAccountClient(
    private val http: HttpClient,
    private val clientIdentifier: String,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Throws(Exception::class)
    suspend fun createPin(): PlexPin {
        val response = http.post("$PLEX_TV_BASE/api/v2/pins?strong=true") { applyHeaders() }
        val body = requireOkBody(response, "create Plex PIN")
        val pin = json.decodeFromString<PlexPinResponse>(body)
        val authUrl = "https://app.plex.tv/auth#?" +
            "clientID=${clientIdentifier.encodeURLQueryComponent()}" +
            "&code=${pin.code.encodeURLQueryComponent()}" +
            "&context[device][product]=$PLEX_PRODUCT"
        return PlexPin(id = pin.id, code = pin.code, authUrl = authUrl)
    }

    @Throws(Exception::class)
    suspend fun pollPin(pinId: Long, code: String): String? {
        val url = "$PLEX_TV_BASE/api/v2/pins/$pinId?code=${code.encodeURLQueryComponent()}"
        val response = http.get(url) { applyHeaders() }
        val body = requireOkBody(response, "poll Plex PIN")
        return json.decodeFromString<PlexPinResponse>(body).authToken?.takeIf { it.isNotBlank() }
    }

    @Throws(Exception::class)
    suspend fun resources(token: String): List<PlexResource> {
        val response = http.get("$PLEX_TV_BASE/api/v2/resources?includeHttps=1&includeRelay=1") {
            applyHeaders(token)
        }
        val body = requireOkBody(response, "list Plex servers")
        val all = json.decodeFromString<List<PlexResourceDto>>(body)
        return all.filter { dto ->
            dto.provides.split(',').any { it.trim().equals("server", ignoreCase = true) }
        }.map { dto ->
            PlexResource(
                name = dto.name.ifBlank { dto.clientIdentifier },
                clientIdentifier = dto.clientIdentifier,
                accessToken = dto.accessToken?.takeIf { it.isNotBlank() } ?: token,
                connections = dto.connections.mapNotNull { c ->
                    val uri = c.uri.trim().trimEnd('/')
                    if (uri.isEmpty()) null else PlexConnection(uri = uri, local = c.local, relay = c.relay)
                },
            )
        }
    }

    fun pickUrls(connections: List<PlexConnection>): Pair<String, String> = companionPickUrls(connections)

    @Throws(Exception::class)
    suspend fun username(token: String): String {
        val response = http.get("$PLEX_TV_BASE/api/v2/user") { applyHeaders(token) }
        val body = requireOkBody(response, "load Plex user")
        val user = json.decodeFromString<PlexUserResponse>(body)
        return user.username?.takeIf { it.isNotBlank() }
            ?: user.title?.takeIf { it.isNotBlank() }
            ?: user.email.orEmpty()
    }

    private fun HttpRequestBuilder.applyHeaders(token: String? = null) {
        plexStandardHeaders(clientIdentifier, token).forEach { (k, v) -> header(k, v) }
    }

    private suspend fun requireOkBody(response: HttpResponse, action: String): String {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val detail = redact(text.trim().take(160)).orEmpty()
            val suffix = if (detail.isNotEmpty()) ": $detail" else ""
            throw PlexException("Plex failed to $action (HTTP ${response.status.value})$suffix")
        }
        return text
    }

    companion object {
        fun companionPickUrls(connections: List<PlexConnection>): Pair<String, String> {
            val clean = connections.mapNotNull { c ->
                val uri = c.uri.trim().trimEnd('/')
                if (uri.isEmpty()) null else c.copy(uri = uri)
            }
            if (clean.isEmpty()) return "" to ""
            val remote = clean.firstOrNull { !it.local && !it.relay && it.uri.startsWith("https://", ignoreCase = true) }
                ?: clean.firstOrNull { !it.local && !it.relay }
                ?: clean.firstOrNull { !it.local && it.relay && it.uri.startsWith("https://", ignoreCase = true) }
                ?: clean.firstOrNull { !it.local && it.relay }
            val local = clean.firstOrNull { it.local && !it.relay && it.uri.startsWith("https://", ignoreCase = true) }
                ?: clean.firstOrNull { it.local && !it.relay }
                ?: clean.firstOrNull { it.local }
            val primaryUrl = remote?.uri ?: local?.uri ?: clean.first().uri
            val localUrl = local?.uri?.takeIf { it != primaryUrl }.orEmpty()
            return primaryUrl to localUrl
        }
    }
}
