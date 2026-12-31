package dev.filippo.groove.hub

import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.File
import java.security.MessageDigest

/** One frame between an app and the sidecar. */
@Serializable
internal data class Wire(
    val t: String,
    val from: String? = null,
    val kind: String? = null,
    val name: String? = null,
    val body: String? = null,
    val user: String? = null,
    val peers: List<String>? = null,
)

/** Shared documents kept per user, e.g. search history. */
interface DocStore {
    fun read(user: String, name: String): String?
    fun write(user: String, name: String, body: String)
}

class FileDocStore(private val dir: File) : DocStore {
    private fun file(user: String, name: String) = File(File(dir, sha256(user)), "$name.json")

    override fun read(user: String, name: String): String? = file(user, name).takeIf { it.isFile }?.readText()

    override fun write(user: String, name: String, body: String) {
        val target = file(user, name)
        target.parentFile.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(body)
        temp.renameTo(target)
    }
}

class MemoryDocStore : DocStore {
    private val map = mutableMapOf<String, String>()
    override fun read(user: String, name: String) = synchronized(map) { map["$user/$name"] }
    override fun write(user: String, name: String, body: String) = synchronized(map) { map["$user/$name"] = body }
}

/**
 * Relays Continuity messages between one Navidrome user's devices and keeps their shared documents.
 * Connections arrive already verified (see [NavidromeVerifier]); each user only ever reaches their own devices.
 */
class Sidecar(private val docs: DocStore, private val maxDevicesPerUser: Int = 16) {
    private class Conn(val device: String, val outbox: Channel<String>)

    private class Room {
        val conns = LinkedHashMap<String, Conn>()
        /** Each device's latest message per kind, so a device that connects sees the others straight away. */
        val latest = HashMap<Pair<String, String>, String>()
    }

    private val log = LoggerFactory.getLogger(Sidecar::class.java)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val lock = Mutex()
    private val rooms = HashMap<String, Room>()

    suspend fun handle(ws: DefaultWebSocketSession, username: String, device: String) {
        val user = username.lowercase()
        val conn = Conn(device, Channel(OUTBOX_SIZE, BufferOverflow.DROP_OLDEST))
        val accepted = lock.withLock {
            val room = rooms.getOrPut(user) { Room() }
            room.conns.remove(device)?.outbox?.close()
            if (room.conns.size >= maxDevicesPerUser) return@withLock false
            room.conns[device] = conn
            conn.send(Wire("ok", user = user))
            DOC_NAMES.forEach { name ->
                docs.read(user, name)?.takeIf(SEALED_DOC::matches)?.let { conn.send(Wire("doc", name = name, body = it)) }
            }
            room.latest.filterKeys { it.first != device }.values.forEach { conn.outbox.trySend(it) }
            conn.send(Wire("ready", peers = room.conns.keys.filter { it != device }))
            true
        }
        if (!accepted) {
            ws.outgoing.send(Frame.Text(encode(Wire("err", body = "Too many devices"))))
            return
        }
        log.info("connected {} devices for one user", lock.withLock { rooms[user]?.conns?.size })
        try {
            coroutineScope {
                val writer = launch { for (text in conn.outbox) ws.outgoing.send(Frame.Text(text)) }
                for (frame in ws.incoming) {
                    val text = (frame as? Frame.Text)?.readText() ?: continue
                    if (text.length > MAX_MESSAGE) continue
                    val wire = runCatching { json.decodeFromString(Wire.serializer(), text) }.getOrNull() ?: continue
                    when (wire.t) {
                        "msg" -> relay(user, conn, wire)
                        "doc" -> saveDoc(user, conn, wire)
                    }
                }
                writer.cancel()
            }
        } finally {
            lock.withLock {
                val room = rooms[user] ?: return@withLock
                if (room.conns[device] === conn) {
                    room.conns.remove(device)
                    room.latest.keys.removeAll { it.first == device }
                    val gone = encode(Wire("gone", from = device))
                    room.conns.values.forEach { it.outbox.trySend(gone) }
                }
                conn.outbox.close()
                if (room.conns.isEmpty()) rooms.remove(user)
            }
        }
    }

    private suspend fun relay(user: String, from: Conn, wire: Wire) {
        val kind = wire.kind?.takeIf { it in MESSAGE_KINDS } ?: return
        val text = encode(Wire("msg", from = from.device, kind = kind, body = wire.body ?: return))
        lock.withLock {
            val room = rooms[user] ?: return
            room.latest[from.device to kind] = text
            room.conns.values.forEach { if (it !== from) it.outbox.trySend(text) }
        }
    }

    private suspend fun saveDoc(user: String, from: Conn, wire: Wire) {
        val name = wire.name?.takeIf { it in DOC_NAMES } ?: return
        val body = wire.body?.takeIf(SEALED_DOC::matches) ?: return
        lock.withLock {
            runCatching { docs.write(user, name, body) }.onFailure { log.warn("couldn't save {}: {}", name, it.message) }
            val text = encode(Wire("doc", name = name, body = body))
            rooms[user]?.conns?.values?.forEach { if (it !== from) it.outbox.trySend(text) }
        }
    }

    private fun Conn.send(wire: Wire) {
        outbox.trySend(encode(wire))
    }

    private fun encode(wire: Wire) = json.encodeToString(Wire.serializer(), wire)

    private companion object {
        val MESSAGE_KINDS = setOf("continuity")
        val DOC_NAMES = listOf("searchHistory")
        /** Stored documents must arrive encrypted end-to-end by paired devices; plaintext is refused. */
        val SEALED_DOC = Regex("^e2e1:[0-9a-f]{16}:[A-Za-z0-9+/=]+$")
        const val MAX_MESSAGE = 512 * 1024
        const val OUTBOX_SIZE = 256
    }
}

internal fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
