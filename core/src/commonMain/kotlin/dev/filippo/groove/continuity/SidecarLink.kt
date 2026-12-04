package dev.filippo.groove.continuity

import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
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
)

/**
 * Connection to the optional Groove sidecar at `<server>/groove/`, which relays Continuity between this user's devices
 * wherever they are and keeps their search history. Found on its own; without it nothing changes.
 */
internal class SidecarLink(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val credentials: () -> Credentials?,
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
            val c = credentials() ?: return
            val base = c.serverUrl.trimEnd('/') + "/groove"
            if (!available(base, c)) {
                // Most servers have no sidecar: check again now and then, or when the app comes back to the front.
                withTimeoutOrNull(PROBE_EVERY_MS) { wanted.first { !it }; wanted.first { it } }
                continue
            }
            val started = TimeSource.Monotonic.markNow()
            try {
                session(base, c)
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

    private suspend fun available(base: String, c: Credentials): Boolean = runCatching {
        val reply = http.get("$base/health") { c.headers.forEach { (k, v) -> header(k, v) } }
        reply.status.isSuccess() && reply.bodyAsText().trim() == HEALTH
    }.getOrDefault(false)

    private suspend fun session(base: String, c: Credentials) {
        val url = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws"
        http.webSocket(url, request = {
            c.headers.forEach { (k, v) -> header(k, v) }
            // Headers, not the URL, so the credentials stay out of proxy logs.
            if (c.usesApiKey) {
                header("X-Groove-Key", c.apiKey)
            } else {
                header("X-Groove-User", c.username)
                header("X-Groove-Token", c.token)
                header("X-Groove-Salt", c.salt)
            }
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
                            onReady?.invoke()
                            _ready.tryEmit(Unit)
                        }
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
