package dev.filippo.groove.continuity

import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.util.encodeBase64
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.TimeSource

@Serializable
internal data class SidecarWire(
    val t: String,
    val from: String? = null,
    val kind: String? = null,
    val name: String? = null,
    val body: String? = null,
    val user: String? = null,
    val peers: List<String>? = null,
)

/** One candidate sidecar endpoint + the headers needed to probe `/health` and authenticate `/ws`. */
internal data class SidecarTarget(
    val baseUrl: String,
    val probeHeaders: Map<String, String> = emptyMap(),
    val authHeaders: Map<String, String> = emptyMap(),
)

/** Builds candidate sidecar base URLs: optional explicit hub URL, reverse-proxy `<server>/groove`, and private-host `:8090`. */
internal fun sidecarCandidateBases(
    serverUrl: String,
    localUrl: String = "",
    explicitHubUrl: String = "",
): List<String> = buildList {
    explicitHubUrl.trim().trimEnd('/').takeIf { it.isNotBlank() }?.let(::add)
    val urls = listOf(serverUrl, localUrl).map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }.distinct()
    for (u in urls) add("$u/groove")
    for (u in urls) {
        val parsed = runCatching { Url(u) }.getOrNull() ?: continue
        if (parsed.specifiedPort != 0 && parsed.specifiedPort != 80 && parsed.specifiedPort != 443 && isPrivateSidecarHost(parsed.host)) {
            add("${parsed.protocol.name}://${parsed.host}:8090")
        }
    }
}.distinct()

/** True for RFC1918 LAN IPs, Tailscale CGNAT (100.64.0.0/10), loopback, and `.local` hostnames. */
internal fun isPrivateSidecarHost(host: String): Boolean {
    val h = host.trim().lowercase().removeSurrounding("[", "]")
    if (h == "localhost" || h == "::1" || h.endsWith(".local")) return true
    val parts = h.split('.')
    if (parts.size != 4) return false
    val nums = parts.map { it.toIntOrNull() ?: return false }
    if (nums.any { it !in 0..255 }) return false
    val (a, b) = nums[0] to nums[1]
    return a == 10 ||
        a == 127 ||
        (a == 192 && b == 168) ||
        (a == 172 && b in 16..31) ||
        (a == 100 && b in 64..127)
}

/** Builds sidecar auth headers for a configured music server across all supported providers. */
internal fun sidecarAuthHeaders(config: ServerConfig, auth: ServerAuth): Map<String, String> = buildMap {
    when (config.type) {
        ProviderType.OPENSUBSONIC -> {
            put("X-Groove-Provider", "opensubsonic")
            when (auth) {
                is ServerAuth.ApiKey -> put("X-Groove-Key", auth.key)
                is ServerAuth.SubsonicToken -> {
                    put("X-Groove-User", config.username)
                    put("X-Groove-Token", auth.token)
                    put("X-Groove-Salt", auth.salt)
                }
                else -> Unit
            }
        }
        ProviderType.JELLYFIN, ProviderType.EMBY -> {
            put("X-Groove-Provider", if (config.type == ProviderType.EMBY) "emby" else "jellyfin")
            val tok = when (auth) {
                is ServerAuth.AccessToken -> auth.token
                is ServerAuth.ApiKey -> auth.key
                else -> ""
            }.trim()
            if (tok.isNotEmpty()) {
                put("X-Emby-Token", tok)
                put("X-Groove-Access-Token", tok)
            }
        }
        ProviderType.PLEX -> {
            put("X-Groove-Provider", "plex")
            val tok = (auth as? ServerAuth.AccessToken)?.token?.trim().orEmpty()
            if (tok.isNotEmpty()) {
                put("X-Plex-Token", tok)
                put("X-Groove-Access-Token", tok)
            }
        }
        ProviderType.WEBDAV -> {
            put("X-Groove-Provider", "webdav")
            when (auth) {
                is ServerAuth.Basic -> {
                    put("X-Groove-Authorization", "Basic " + "${auth.username}:${auth.password}".encodeBase64())
                    if (auth.username.isNotBlank()) put("X-Groove-User", auth.username)
                }
                is ServerAuth.AccessToken -> {
                    put("X-Groove-Authorization", "Bearer ${auth.token}")
                    if (config.username.isNotBlank()) put("X-Groove-User", config.username)
                }
                else -> Unit
            }
        }
        ProviderType.LMS -> {
            put("X-Groove-Provider", "lms")
            when (auth) {
                is ServerAuth.Basic -> {
                    put("X-Groove-Authorization", "Basic " + "${auth.username}:${auth.password}".encodeBase64())
                    if (auth.username.isNotBlank()) put("X-Groove-User", auth.username)
                }
                is ServerAuth.AccessToken -> {
                    put("X-Groove-Authorization", "Bearer ${auth.token}")
                    if (config.username.isNotBlank()) put("X-Groove-User", config.username)
                }
                else -> {
                    put("X-Groove-User", config.username.ifBlank { "lms" })
                }
            }
        }
        ProviderType.LOCAL -> Unit
    }
}

internal fun sidecarTargetsForCredentials(c: Credentials?, localUrl: String = "", explicitHubUrl: String = ""): List<SidecarTarget> {
    if (c == null) return emptyList()
    val auth = buildMap {
        put("X-Groove-Provider", "opensubsonic")
        if (c.usesApiKey) {
            put("X-Groove-Key", c.apiKey)
        } else {
            put("X-Groove-User", c.username)
            put("X-Groove-Token", c.token)
            put("X-Groove-Salt", c.salt)
        }
    }
    return sidecarCandidateBases(c.serverUrl, localUrl, explicitHubUrl).map { base ->
        SidecarTarget(baseUrl = base, probeHeaders = c.headers, authHeaders = auth)
    }
}

/**
 * Connection to the optional Groove sidecar (at `<server>/groove/` behind a reverse proxy or `<local-ip>:8090` on a
 * local-IP setup), relaying Continuity between this user's devices across any provider and keeping search history.
 */
internal class SidecarLink(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val targets: () -> List<SidecarTarget>,
    private val deviceId: String,
    /** Whether to stay connected (app in front, or playing). */
    private val wanted: StateFlow<Boolean>,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val queue = Channel<String>(64, BufferOverflow.DROP_OLDEST)
    private var job: Job? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _ready = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Connected and caught up with what the sidecar had stored. */
    val ready: SharedFlow<Unit> = _ready.asSharedFlow()

    /** A message from another of this user's devices: sender id, kind, body. */
    var onMessage: ((String, String, String) -> Unit)? = null

    /** Fired when a peer's WebSocket connection to the sidecar drops (quit, shutdown, or timeout). */
    var onPeerGone: ((String) -> Unit)? = null

    /** Fired on sidecar catch-up with the set of currently connected peer device IDs. */
    var onReadyPeers: ((Set<String>) -> Unit)? = null

    /** Caught up: a good moment to send this device's copy of the shared documents. */
    var onReady: (() -> Unit)? = null

    /** A shared document: name, body. */
    var onDoc: ((String, String) -> Unit)? = null

    fun start() {
        if (job == null) job = scope.launch { run() }
    }

    fun stop() {
        job?.cancel()
        job = null
        _connected.value = false
    }

    fun send(kind: String, body: String) = enqueue(SidecarWire("msg", kind = kind, body = body))

    fun sendDoc(name: String, body: String) = enqueue(SidecarWire("doc", name = name, body = body))

    private fun enqueue(wire: SidecarWire) {
        if (_connected.value) queue.trySend(json.encodeToString(SidecarWire.serializer(), wire))
    }

    private suspend fun run() {
        var backoff = MIN_BACKOFF_MS
        while (true) {
            wanted.first { it }
            val candidates = targets()
            if (candidates.isEmpty()) return
            val target = candidates.firstOrNull { available(it) }
            if (target == null) {
                // Most servers have no sidecar: check again now and then, or when the app comes back to the front.
                withTimeoutOrNull(PROBE_EVERY_MS) { wanted.first { !it }; wanted.first { it } }
                continue
            }
            val started = TimeSource.Monotonic.markNow()
            try {
                session(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("Groove sidecar: ${redact(e.message)}")
            } finally {
                _connected.value = false
            }
            if (started.elapsedNow().inWholeMilliseconds > STABLE_MS) backoff = MIN_BACKOFF_MS
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private suspend fun available(target: SidecarTarget): Boolean = runCatching {
        withTimeoutOrNull(3_000) {
            val reply = http.get("${target.baseUrl}/health") { target.probeHeaders.forEach { (k, v) -> header(k, v) } }
            reply.status.isSuccess() && reply.bodyAsText().trim() == HEALTH
        } ?: false
    }.getOrDefault(false)

    private suspend fun session(target: SidecarTarget) {
        val url = target.baseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws"
        http.webSocket(url, request = {
            target.probeHeaders.forEach { (k, v) -> header(k, v) }
            // Headers, not the URL, so the credentials stay out of proxy logs.
            target.authHeaders.forEach { (k, v) -> header(k, v) }
            header("X-Groove-Device", deviceId)
        }) {
            while (queue.tryReceive().isSuccess) Unit
            val writer = launch { for (text in queue) outgoing.send(Frame.Text(text)) }
            val leave = launch {
                wanted.first { !it }
                // Stays a little after the app goes to the back, so quick switches don't reconnect.
                delay(LINGER_MS)
                if (!wanted.value) this@webSocket.cancel()
            }
            try {
                for (frame in incoming) {
                    val text = (frame as? Frame.Text)?.readText() ?: continue
                    val wire = runCatching { json.decodeFromString(SidecarWire.serializer(), text) }.getOrNull() ?: continue
                    when (wire.t) {
                        "ok" -> _connected.value = true
                        "ready" -> {
                            wire.peers?.let { onReadyPeers?.invoke(it.toSet()) }
                            onReady?.invoke()
                            _ready.tryEmit(Unit)
                        }
                        "gone" -> if (wire.from != null) onPeerGone?.invoke(wire.from)
                        "msg" -> if (wire.from != null && wire.kind != null && wire.body != null) onMessage?.invoke(wire.from, wire.kind, wire.body)
                        "doc" -> if (wire.name != null && wire.body != null) onDoc?.invoke(wire.name, wire.body)
                        "err" -> println("Groove sidecar: ${wire.body}")
                    }
                }
            } finally {
                writer.cancel()
                leave.cancel()
            }
        }
    }

    private companion object {
        const val HEALTH = "groove-sidecar"
        const val PROBE_EVERY_MS = 10 * 60_000L
        const val MIN_BACKOFF_MS = 3_000L
        const val MAX_BACKOFF_MS = 60_000L
        const val STABLE_MS = 30_000L
        const val LINGER_MS = 60_000L
    }
}
