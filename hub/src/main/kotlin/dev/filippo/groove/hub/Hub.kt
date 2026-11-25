package dev.filippo.groove.hub

import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.security.MessageDigest

/** Relays playback state between devices; session state is kept as opaque JSON. */
class Hub(
    private val token: String,
    private val handoffTimeoutMs: Long = 2000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Device(val id: String, val name: String, val platform: String, val outbox: Channel<String>)

    private val log = LoggerFactory.getLogger(Hub::class.java)
    private val mutex = Mutex()
    private val devices = LinkedHashMap<String, Device>()
    private var activeDeviceId: String? = null
    private var session: JsonObject? = null
    private var sessionReceivedAt = 0L
    private val pendingReleases = HashMap<String, CompletableDeferred<JsonObject>>()

    suspend fun handle(ws: DefaultWebSocketSession) {
        val hello = (ws.incoming.receiveCatching().getOrNull() as? Frame.Text)?.let { parse(it.readText()) }
        if (hello?.str("type") != "hello" || !tokenMatches(hello.str("token"))) {
            ws.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "bad hello"))
            return
        }
        val device = Device(
            id = hello.str("deviceId") ?: return ws.close(),
            name = hello.str("name") ?: "Unknown",
            platform = hello.str("platform") ?: "unknown",
            outbox = Channel(Channel.UNLIMITED),
        )
        mutex.withLock {
            devices.remove(device.id)?.outbox?.close()
            devices[device.id] = device
            device.outbox.trySend(sessionMessage())
            broadcastDevices()
        }
        log.info("connected {} ({})", device.name, device.id)

        try {
            coroutineScope {
                val writer = launch { for (text in device.outbox) ws.outgoing.send(Frame.Text(text)) }
                for (frame in ws.incoming) {
                    val msg = (frame as? Frame.Text)?.let { parse(it.readText()) } ?: continue
                    when (msg.str("type")) {
                        "state" -> msg["state"]?.let { onState(device, it.jsonObject) }
                        "command" -> onCommand(msg)
                        // Handoffs wait for the old device, so they run beside the read loop.
                        "transfer" -> msg.str("to")?.let { to -> launch { transfer(device, to) } }
                    }
                }
                writer.cancel()
            }
        } finally {
            onDisconnect(device)
        }
    }

    private suspend fun onState(from: Device, state: JsonObject) = mutex.withLock {
        pendingReleases.remove(from.id)?.let { it.complete(state); return@withLock }
        val playing = state["playing"]?.jsonPrimitive?.booleanOrNull == true
        val claimed = from.id != activeDeviceId
        if (claimed) {
            if (!playing) return@withLock
            activeDeviceId?.let { devices[it]?.send(obj("release") { put("handoff", false) }) }
            activeDeviceId = from.id
        }
        session = state
        sessionReceivedAt = clock()
        broadcast(sessionMessage(), except = from.id)
        if (claimed) broadcastDevices()
    }

    private suspend fun onCommand(msg: JsonObject) = mutex.withLock {
        val target = devices[msg.str("target") ?: return@withLock] ?: return@withLock
        target.send(buildJsonObject {
            put("type", "exec")
            put("command", msg["command"] ?: JsonNull)
        })
    }

    private suspend fun transfer(requester: Device, to: String) {
        val (current, deferred) = mutex.withLock {
            if (to !in devices) {
                requester.send(error("That device is offline"))
                return
            }
            val current = activeDeviceId
            if (current == to) {
                devices[to]?.send(exec("play"))
                return
            }
            val online = current?.let { devices[it] }
            if (online == null) return@withLock current to null
            val deferred = CompletableDeferred<JsonObject>()
            pendingReleases[online.id] = deferred
            online.send(obj("release") { put("handoff", true) })
            current to deferred
        }

        val released = deferred?.let { withTimeoutOrNull(handoffTimeoutMs) { it.await() } }

        mutex.withLock {
            current?.let { pendingReleases.remove(it) }
            val state = released ?: session?.let(::extrapolate)
            if (state == null) {
                requester.send(error("Nothing is playing"))
                return
            }
            val target = devices[to] ?: run {
                requester.send(error("That device went offline"))
                return
            }
            val handedOver = JsonObject(state + mapOf("deviceId" to JsonPrimitive(to), "playing" to JsonPrimitive(true)))
            session = handedOver
            sessionReceivedAt = clock()
            activeDeviceId = to
            target.send(buildJsonObject {
                put("type", "takeover")
                put("state", handedOver)
            })
            broadcast(sessionMessage(), except = to)
            broadcastDevices()
        }
    }

    private suspend fun onDisconnect(device: Device) = mutex.withLock {
        if (devices[device.id] !== device) return@withLock
        devices.remove(device.id)
        device.outbox.close()
        if (activeDeviceId == device.id) {
            session = session?.let { JsonObject(extrapolate(it) + ("playing" to JsonPrimitive(false))) }
            sessionReceivedAt = clock()
            broadcast(sessionMessage())
        }
        broadcastDevices()
        log.info("disconnected {} ({})", device.name, device.id)
    }

    private fun extrapolate(state: JsonObject): JsonObject {
        val playing = state["playing"]?.jsonPrimitive?.booleanOrNull == true
        if (!playing) return state
        val position = state["positionMs"]?.jsonPrimitive?.longOrNull ?: 0
        return JsonObject(state + ("positionMs" to JsonPrimitive(position + clock() - sessionReceivedAt)))
    }

    private fun sessionMessage(): String = buildJsonObject {
        put("type", "session")
        put("state", session?.let(::extrapolate) ?: JsonNull)
    }.toString()

    private fun broadcastDevices() {
        val msg = buildJsonObject {
            put("type", "devices")
            put("activeDeviceId", activeDeviceId)
            put("devices", buildJsonArray {
                devices.values.forEach { d ->
                    add(buildJsonObject {
                        put("id", d.id)
                        put("name", d.name)
                        put("platform", d.platform)
                    })
                }
            })
        }.toString()
        broadcast(msg)
    }

    private fun broadcast(text: String, except: String? = null) {
        devices.values.filter { it.id != except }.forEach { it.outbox.trySend(text) }
    }

    private fun Device.send(msg: JsonObject) {
        outbox.trySend(msg.toString())
    }

    private fun tokenMatches(given: String?): Boolean =
        given != null && MessageDigest.isEqual(given.toByteArray(), token.toByteArray())

    private fun parse(text: String): JsonObject? =
        runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun obj(type: String, body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject { put("type", type); body() }

    private fun exec(action: String) = buildJsonObject {
        put("type", "exec")
        put("command", buildJsonObject { put("action", action) })
    }

    private fun error(message: String) = obj("error") { put("message", message) }
}
