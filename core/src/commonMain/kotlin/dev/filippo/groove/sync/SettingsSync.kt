package dev.filippo.groove.sync

import dev.filippo.groove.cast.lanAddresses
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.provider.ServerManager
import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.BoundDatagramSocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.core.buildPacket
import io.ktor.utils.io.core.writeText
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeStringUtf8
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readString
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Settings shared by paired devices; appearance and layout stay per device. */
internal val SYNCED_KEYS = listOf(
    "localServer", "homeWifi",
    "soulsyncUrl", "soulsyncKey", "soulsyncLocalUrl",
    "aurralUrl", "aurralKey", "aurralLocalUrl",
    "acquireBackend",
    "haUrl", "haToken", "haLocalUrl",
    "spotifyClientId", "spotifyClientSecret", "youtubeApiKey",
    "castHidden", "castLeavingHome", "castRememberVolume",
    "skippedVariants", "variantDisplay", "showMissing", "lrclibFallback",
)

/** The Navidrome sign-in, handed over once when a new device is set up, never synced afterwards. */
internal val LOGIN_KEYS = listOf("server", "username", "token", "salt", "apiKey", "headers")

@Serializable
internal data class Entry(val v: String? = null, val t: Long = 0)

/** Stamps synced settings with the time they changed, so devices can keep the newest. */
internal class SyncedStore(private val inner: KeyValueStore) : KeyValueStore {
    private val serverJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    var onChange: (() -> Unit)? = null

    override fun read(key: String): String? = inner.read(key)

    override fun write(key: String, value: String?) {
        val changed = when {
            key in SYNCED_KEYS -> inner.read(key) != value
            key == ServerManager.SERVERS_KEY -> nonLocalJson(inner.read(key)) != nonLocalJson(value)
            else -> {
                val serverId = serverIdOfSecretKey(key)
                serverId != null && inner.read(key) != value && serverId !in localServerIds()
            }
        }
        inner.write(key, value)
        if (changed) {
            inner.write("sync.t.$key", Clock.System.now().toEpochMilliseconds().toString())
            onChange?.invoke()
        }
    }

    fun entries(): Map<String, Entry> = buildMap {
        for (key in SYNCED_KEYS) {
            put(key, Entry(inner.read(key), timestamp(key)))
        }
        val nonLocal = parseServers(inner.read(ServerManager.SERVERS_KEY)).filter { it.type != ProviderType.LOCAL }
            .map { it.copy(headers = emptyMap()) }
        val serversVal = nonLocal.takeIf { it.isNotEmpty() }?.let { serverJson.encodeToString(it) }
        val serversTs = timestamp(ServerManager.SERVERS_KEY)
        if (serversVal != null || serversTs > 0L) {
            put(ServerManager.SERVERS_KEY, Entry(serversVal, serversTs))
        }
        for (server in nonLocal) {
            for (key in listOf(ServerManager.authKey(server.id), ServerManager.headersKey(server.id))) {
                val value = inner.read(key)
                val ts = timestamp(key)
                if (value != null || ts > 0L) put(key, Entry(value, ts))
            }
        }
    }

    /** Keeps the newer side of each setting; on a tie a value beats nothing, and [preferRemote] breaks the rest. Returns the keys whose value changed. */
    fun merge(remote: Map<String, Entry>, preferRemote: Boolean = false): Set<String> {
        val changed = mutableSetOf<String>()
        for (key in SYNCED_KEYS) {
            val theirs = remote[key] ?: continue
            val mine = Entry(inner.read(key), timestamp(key))
            if (!shouldTake(mine, theirs, preferRemote)) continue
            if (theirs.v != mine.v) {
                inner.write(key, theirs.v)
                changed += key
            }
            inner.write("sync.t.$key", theirs.t.toString())
        }
        remote[ServerManager.SERVERS_KEY]?.let { remoteServersEntry ->
            val currentAll = parseServers(inner.read(ServerManager.SERVERS_KEY))
            val localOnly = currentAll.filter { it.type == ProviderType.LOCAL }
            val currentNonLocal = currentAll.filter { it.type != ProviderType.LOCAL }.map { it.copy(headers = emptyMap()) }
            val mine = Entry(currentNonLocal.takeIf { it.isNotEmpty() }?.let { serverJson.encodeToString(it) }, timestamp(ServerManager.SERVERS_KEY))
            val remoteNonLocal = parseServers(remoteServersEntry.v).filter { it.type != ProviderType.LOCAL }.map { it.copy(headers = emptyMap()) }
            val theirs = Entry(remoteNonLocal.takeIf { it.isNotEmpty() }?.let { serverJson.encodeToString(it) }, remoteServersEntry.t)
            if (shouldTake(mine, theirs, preferRemote)) {
                if (theirs.v != mine.v) {
                    val removedIds = currentNonLocal.map { it.id }.toSet() - remoteNonLocal.map { it.id }.toSet()
                    for (id in removedIds) {
                        inner.write(ServerManager.authKey(id), null)
                        inner.write(ServerManager.headersKey(id), null)
                    }
                    val merged = remoteNonLocal + localOnly
                    inner.write(ServerManager.SERVERS_KEY, merged.takeIf { it.isNotEmpty() }?.let { serverJson.encodeToString(it) })
                    changed += ServerManager.SERVERS_KEY
                }
                inner.write("sync.t.${ServerManager.SERVERS_KEY}", theirs.t.toString())
            }
        }
        val afterAll = parseServers(inner.read(ServerManager.SERVERS_KEY))
        val localIds = afterAll.filter { it.type == ProviderType.LOCAL }.map { it.id }.toSet()
        val allowedRemoteIds = afterAll.filter { it.type != ProviderType.LOCAL }.map { it.id }.toSet()
        for ((key, theirs) in remote) {
            val serverId = serverIdOfSecretKey(key) ?: continue
            if (serverId in localIds) continue
            if (serverId !in allowedRemoteIds && theirs.v != null) continue
            val mine = Entry(inner.read(key), timestamp(key))
            if (!shouldTake(mine, theirs, preferRemote)) continue
            if (theirs.v != mine.v) {
                inner.write(key, theirs.v)
                changed += key
            }
            inner.write("sync.t.$key", theirs.t.toString())
        }
        return changed
    }

    private fun timestamp(key: String): Long = inner.read("sync.t.$key")?.toLongOrNull() ?: 0L

    private fun shouldTake(mine: Entry, theirs: Entry, preferRemote: Boolean): Boolean =
        theirs.t > mine.t || (theirs.t == mine.t && theirs.v != null && (mine.v == null || (preferRemote && theirs.v != mine.v)))

    private fun parseServers(raw: String?): List<ServerConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { serverJson.decodeFromString<List<ServerConfig>>(raw) }.getOrDefault(emptyList())
    }

    private fun nonLocalJson(raw: String?): String? =
        parseServers(raw).filter { it.type != ProviderType.LOCAL }.map { it.copy(headers = emptyMap()) }
            .takeIf { it.isNotEmpty() }?.let { serverJson.encodeToString(it) }

    private fun localServerIds(): Set<String> =
        parseServers(inner.read(ServerManager.SERVERS_KEY)).filter { it.type == ProviderType.LOCAL }.map { it.id }.toSet()

    private fun serverIdOfSecretKey(key: String): String? {
        if (!key.startsWith("server.")) return null
        val rest = key.removePrefix("server.")
        val id = when {
            rest.endsWith(".auth") -> rest.removeSuffix(".auth")
            rest.endsWith(".headers") -> rest.removeSuffix(".headers")
            else -> return null
        }
        return id.takeIf { it.isNotEmpty() }
    }
}

/** A device this one has synced settings with. */
data class SyncPeer(val id: String, val name: String, val lastSyncMs: Long)

/** Parsed payload of a pairing QR code or manual 6-digit code. */
data class PairingQr(val code: String, val host: String? = null, val port: Int? = null) {
    fun encode(): String {
        val params = buildList {
            add("code=$code")
            if (!host.isNullOrBlank()) add("host=${host.trim()}")
            if (port != null && port in 1..65535) add("port=$port")
        }
        return "$SCHEME?${params.joinToString("&")}"
    }

    companion object {
        const val SCHEME = "groove-pair://v1"

        fun parse(raw: String): PairingQr? {
            val trimmed = raw.trim()
            if (trimmed.startsWith("$SCHEME?", ignoreCase = true)) {
                val query = trimmed.substring(SCHEME.length + 1)
                val params = query.split('&').mapNotNull { part ->
                    val eq = part.indexOf('=')
                    if (eq <= 0) null else part.substring(0, eq).lowercase() to part.substring(eq + 1)
                }.toMap()
                val code = params["code"]?.filter { it.isDigit() }?.takeIf { it.length == 6 } ?: return null
                val host = params["host"]?.trim()?.takeIf { it.isNotEmpty() }
                val port = params["port"]?.toIntOrNull()?.takeIf { it in 1..65535 }
                return PairingQr(code, host, port)
            }
            val digits = trimmed.filter { it.isDigit() }
            return if (digits.length == 6 && trimmed.all { it.isDigit() || it.isWhitespace() || it == '-' }) {
                PairingQr(digits)
            } else {
                null
            }
        }
    }
}

/**
 * [paired]: part of a sync group. [code]: the rotating OTP setup code shown while adding a device.
 * [message]: the outcome of the last setup attempt, for the screen showing the code.
 */
data class SyncState(
    val paired: Boolean,
    val peers: List<SyncPeer>,
    val code: String?,
    val message: String?,
    val codeExpiresMs: Long = 0,
    val qrPayload: String? = null,
)

@Serializable
private data class Wire(
    val t: String = "",
    val pub: String? = null,
    val box: String? = null,
    val d: String? = null,
    val n: String? = null,
    val g: String? = null,
    val p: Int? = null,
    val err: String? = null,
    /** On a hello: settings changed, sync right away. */
    val s: Boolean? = null,
)

@Serializable
private data class Snapshot(val d: String, val n: String, val entries: Map<String, Entry>, val docs: Map<String, String> = emptyMap())

@Serializable
private data class Setup(val group: String, val d: String, val n: String, val entries: Map<String, Entry>, val login: Map<String, String> = emptyMap(), val docs: Map<String, String> = emptyMap())

@Serializable
private data class StoredPeer(val id: String, val name: String, val last: Long)

/**
 * Keeps credentials and shared settings in step between this user's devices on the home network.
 * A new device joins with a 6-digit code shown on one already set up; afterwards devices that see each
 * other on the LAN swap changes, newest wins. Everything on the wire is encrypted; nothing leaves the LAN.
 */
class SettingsSync internal constructor(
    private val store: SyncedStore,
    private val deviceId: String,
    private val deviceName: () -> String,
    private val scope: CoroutineScope,
    private val foreground: () -> Boolean,
    private val port: Int = PORT,
    private val codeWindowMs: Long = OTP_WINDOW_MS,
    private val graceWindowMs: Long = OTP_GRACE_MS,
    private val applied: (Set<String>) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private val _state = MutableStateFlow(SyncState(store.read(GROUP) != null, readPeers(), null, null))
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val lock = Mutex()
    private var selector: SelectorManager? = null
    private var udp: BoundDatagramSocket? = null
    private var tcp: ServerSocket? = null
    private val tcpPort get() = (tcp?.localAddress as? InetSocketAddress)?.port ?: port
    @Volatile private var hosting: Hosting? = null
    private var pairingSession = 0L
    private var rotationJob: Job? = null
    private var pushJob: Job? = null
    private val syncing = mutableSetOf<String>()

    private class Hosting(
        val session: Long,
        val code: String,
        val expires: Long,
        val previousCode: String? = null,
        val previousExpires: Long = 0L,
    )

    private val addresses = mutableMapOf<String, Pair<String, Int>>()
    private val lastSynced = mutableMapOf<String, Long>()

    /** A message from a paired device: sender id, kind, body. Called off the main thread. */
    internal var onMessage: ((String, String, String) -> Unit)? = null

    /** A paired device showed up at a new address. */
    internal var onPeerFound: ((String) -> Unit)? = null

    /** Paired devices currently known on the network. */
    internal suspend fun reachablePeers(): Set<String> = lock.withLock { addresses.keys.toSet() }

    /** Tells paired devices on the network this one is here, without a full settings exchange. */
    internal fun announce() {
        if (_state.value.paired) scope.launch { hello(full = false) }
    }

    /** Sends an encrypted message to every paired device known on the network; unreachable ones are forgotten until they say hello again. */
    internal suspend fun sendToPeers(kind: String, body: String) {
        val group = store.read(GROUP)?.unb64() ?: return
        val targets = lock.withLock { addresses.toMap() }
        if (targets.isEmpty()) return
        ensureSockets()
        val wire = Wire("msg", g = Crypto.groupId(group), d = deviceId, p = tcpPort, box = Crypto.seal(group, "$kind\n$body".encodeToByteArray()).b64())
        coroutineScope {
            targets.forEach { (id, address) ->
                launch {
                    val ok = runCatching {
                        withTimeout(4_000) { talk(address.first, address.second) { input, output -> output.send(wire); input.receive(3_000) } }
                    }.isSuccess
                    if (!ok) lock.withLock { if (addresses[id] == address) addresses.remove(id) }
                }
            }
        }
    }

    private suspend fun learn(id: String?, host: String, port: Int?) {
        if (id == null || id == deviceId) return
        val address = host to (port ?: this.port)
        val fresh = lock.withLock { (addresses.put(id, address) != address) }
        if (fresh) onPeerFound?.invoke(id)
    }

    private suspend fun answerMessage(first: Wire, from: String, output: ByteWriteChannel) {
        val group = store.read(GROUP)?.unb64() ?: return
        if (first.g != Crypto.groupId(group) || first.d == null) return
        val text = Crypto.open(group, first.box!!.unb64()).decodeToString()
        output.send(Wire("ok"))
        learn(first.d, from, first.p)
        val cut = text.indexOf('\n').takeIf { it > 0 } ?: return
        onMessage?.invoke(first.d, text.substring(0, cut), text.substring(cut + 1))
    }

    private class Doc(val export: () -> String, val import: (String) -> Unit)
    private val docs = mutableMapOf<String, Doc>()

    /** Shares a document that merges itself (e.g. the search history) alongside the settings; call [changed] when it changes here. */
    internal fun share(name: String, export: () -> String, import: (String) -> Unit) {
        docs[name] = Doc(export, import)
    }

    /** Encrypts a document with the sync group's key so the sidecar cannot read it, or null when unpaired. */
    internal suspend fun sealForGroup(plain: String): String? {
        val group = store.read(GROUP)?.unb64() ?: return null
        return "e2e1:${Crypto.groupId(group)}:${Crypto.seal(group, plain.encodeToByteArray()).b64()}"
    }

    /** Opens a document sealed by [sealForGroup], or null when unpaired or from another group. */
    internal suspend fun openFromGroup(sealed: String): String? {
        val group = store.read(GROUP)?.unb64() ?: return null
        val parts = sealed.split(':', limit = 3)
        if (parts.size != 3 || parts[0] != "e2e1" || parts[1] != Crypto.groupId(group)) return null
        return runCatching { Crypto.open(group, parts[2].unb64()).decodeToString() }.getOrNull()
    }

    private fun exportDocs() = docs.mapValues { it.value.export() }

    private fun importDocs(theirs: Map<String, String>) {
        theirs.forEach { (name, text) -> docs[name]?.let { runCatching { it.import(text) } } }
    }

    init {
        store.onChange = { changed() }
        scope.coroutineContext[Job]?.invokeOnCompletion { closeSockets() }
        scope.launch {
            delay(2_000)
            while (true) {
                if (_state.value.paired && foreground()) hello(full = true)
                delay(HELLO_EVERY_MS)
            }
        }
    }

    /** Shows a rotating OTP setup code and QR code until paired or stopped. */
    fun startPairing() {
        val session = ++pairingSession
        rotationJob?.cancel()
        val next = Hosting(session, newCode(), now() + codeWindowMs)
        hosting = next
        _state.value = _state.value.copy(
            code = next.code,
            codeExpiresMs = next.expires,
            qrPayload = qrPayloadFor(next.code),
            message = null,
        )
        rotationJob = startRotationLoop(session)
        scope.launch { ensureSockets() }
    }

    private fun startRotationLoop(session: Long): Job = scope.launch {
        while (true) {
            val current = hosting ?: break
            if (current.session != session) break
            val waitMs = current.expires - now()
            if (waitMs > 0) {
                delay(waitMs)
                continue
            }
            val nowMs = now()
            val latest = hosting ?: break
            if (latest.session != session) break
            if (latest.expires > nowMs) continue
            val rotated = Hosting(
                session = session,
                code = freshCode(latest.code),
                expires = nowMs + codeWindowMs,
                previousCode = latest.code,
                previousExpires = nowMs + graceWindowMs,
            )
            hosting = rotated
            _state.value = _state.value.copy(
                code = rotated.code,
                codeExpiresMs = rotated.expires,
                qrPayload = qrPayloadFor(rotated.code),
            )
        }
    }

    fun stopPairing() {
        hosting = null
        rotationJob?.cancel()
        rotationJob = null
        _state.value = _state.value.copy(code = null, codeExpiresMs = 0, qrPayload = null)
    }

    /** Stops syncing on this device; others keep their copies. */
    fun leave() {
        hosting = null
        rotationJob?.cancel()
        rotationJob = null
        store.write(GROUP, null)
        store.write(PEERS, null)
        scope.launch { lock.withLock { addresses.clear(); lastSynced.clear() } }
        _state.value = SyncState(false, emptyList(), null, null)
        closeSockets()
    }

    /** Looks for paired devices on the network right away. */
    fun syncNow() {
        if (_state.value.paired) scope.launch { hello(full = true) }
    }

    internal fun changed() {
        if (!_state.value.paired) return
        pushJob?.cancel()
        pushJob = scope.launch { delay(2_000); hello(full = true) }
    }

    /** Joins using a 6-digit code or scanned pairing QR URI; returns the sign-in it handed over, if any. */
    internal suspend fun join(code: String): Map<String, String> = withContext(Dispatchers.Default) { joinOffMain(code) }

    private suspend fun joinOffMain(raw: String): Map<String, String> {
        val parsed = PairingQr.parse(raw)
            ?: throw IllegalArgumentException("Enter the $CODE_LENGTH-digit code")
        var last: Throwable? = null
        if (parsed.host != null && parsed.port != null) {
            val direct = runCatching { pairWith(parsed.host, parsed.port, parsed.code) }
            direct.getOrNull()?.let { return it }
            last = direct.exceptionOrNull()
            if (last is WrongCode) throw last
        }
        val hosts = findHosts()
        if (hosts.isEmpty()) error("No device showing a code was found. Both devices need to be on the same network.")
        for ((host, port) in hosts) {
            val result = runCatching { pairWith(host, port, parsed.code) }
            result.getOrNull()?.let { return it }
            last = result.exceptionOrNull()
            if (last is WrongCode) break
        }
        throw last ?: IllegalStateException("Couldn't reach the other device")
    }

    private class WrongCode : Exception("Wrong code. The other device now shows a new one.")

    private suspend fun pairWith(host: String, port: Int, code: String): Map<String, String> = talk(host, port) { input, output ->
        val keys = Crypto.keyPair()
        val mine = Crypto.publicBytes(keys)
        ensureSockets()
        output.send(Wire("pair", pub = mine.b64(), d = deviceId, n = deviceName(), p = tcpPort))
        val reply = input.receive(10_000)
        reply.err?.let { error(it) }
        val theirs = reply.pub?.unb64() ?: error("The other device didn't answer")
        val key = Crypto.pairKey(keys, theirs, code, theirs, mine)
        output.send(Wire("proof", box = Crypto.seal(key, PROOF).b64()))
        val answer = input.receive(30_000)
        if (answer.err == "code") throw WrongCode()
        answer.err?.let { error(it) }
        val setup = json.decodeFromString(Setup.serializer(), Crypto.open(key, answer.box!!.unb64()).decodeToString())
        store.write(GROUP, setup.group)
        val changed = store.merge(setup.entries, preferRemote = true)
        importDocs(setup.docs)
        remember(setup.d, setup.n)
        _state.value = _state.value.copy(paired = true)
        ensureSockets()
        learn(setup.d, host, port)
        applied(changed)
        setup.login
    }

    private suspend fun verifyProof(
        keys: ECDH.KeyPair,
        theirs: ByteArray,
        code: String,
        mine: ByteArray,
        proofBox: ByteArray?,
    ): ByteArray? {
        if (proofBox == null) return null
        val key = Crypto.pairKey(keys, theirs, code, mine, theirs)
        return key.takeIf { runCatching { Crypto.open(it, proofBox).contentEquals(PROOF) }.getOrDefault(false) }
    }

    private suspend fun hostPair(first: Wire, from: String?, input: ByteReadChannel, output: ByteWriteChannel) {
        val initial = hosting ?: return output.send(Wire(err = "Pairing is no longer active"))
        val theirs = first.pub?.unb64() ?: return
        val keys = Crypto.keyPair()
        val mine = Crypto.publicBytes(keys)
        output.send(Wire(pub = mine.b64()))
        val proof = input.receive(30_000)
        val proofBox = proof.box?.unb64()
        val current = hosting?.takeIf { it.session == initial.session }
            ?: return output.send(Wire(err = "Pairing is no longer active"))
        var matchedKey = verifyProof(keys, theirs, current.code, mine, proofBox)
        if (matchedKey == null && current.previousCode != null && now() <= current.previousExpires) {
            matchedKey = verifyProof(keys, theirs, current.previousCode, mine, proofBox)
        }
        if (matchedKey == null) {
            val latest = hosting?.takeIf { it.session == initial.session }
            if (latest != null && latest.code != current.code) {
                matchedKey = verifyProof(keys, theirs, latest.code, mine, proofBox)
            }
        }
        if (matchedKey == null) {
            // One guess per code; rotate immediately and clear any grace-period code.
            val latest = hosting
            if (latest != null && latest.session == initial.session) {
                val rotated = Hosting(latest.session, freshCode(latest.code), now() + codeWindowMs)
                hosting = rotated
                _state.value = _state.value.copy(
                    code = rotated.code,
                    codeExpiresMs = rotated.expires,
                    qrPayload = qrPayloadFor(rotated.code),
                    message = "Wrong code entered. Use the new one.",
                )
            }
            return output.send(Wire(err = "code"))
        }
        val group = store.read(GROUP) ?: Crypto.random(32).b64().also { store.write(GROUP, it) }
        val login = LOGIN_KEYS.mapNotNull { k -> store.read(k)?.let { k to it } }.toMap()
        val setup = Setup(group, deviceId, deviceName(), store.entries(), login, exportDocs())
        output.send(Wire(box = Crypto.seal(matchedKey, json.encodeToString(Setup.serializer(), setup).encodeToByteArray()).b64()))
        val name = first.n ?: "Device"
        remember(first.d ?: return, name)
        if (from != null) learn(first.d, from, first.p)
        hosting = null
        rotationJob?.cancel()
        rotationJob = null
        _state.value = _state.value.copy(paired = true, code = null, codeExpiresMs = 0, qrPayload = null, message = "$name is set up")
    }

    private suspend fun syncWith(host: String, port: Int) {
        val group = store.read(GROUP)?.unb64() ?: return
        if (!lock.withLock { syncing.add(host) }) return
        lock.withLock { lastSynced[host] = now() }
        try {
            talk(host, port) { input, output ->
                output.send(Wire("sync", g = Crypto.groupId(group), d = deviceId, p = tcpPort, box = sealSnapshot(group)))
                val reply = input.receive(10_000)
                val theirs = json.decodeFromString(Snapshot.serializer(), Crypto.open(group, reply.box!!.unb64()).decodeToString())
                adopt(theirs)
                learn(theirs.d, host, port)
            }
        } catch (e: Exception) {
            println("GrooveSync with $host failed: ${e.message}")
        } finally {
            lock.withLock { syncing.remove(host) }
        }
    }

    private suspend fun answerSync(first: Wire, from: String?, output: ByteWriteChannel) {
        val group = store.read(GROUP)?.unb64() ?: return
        if (first.g != Crypto.groupId(group)) return
        val theirs = json.decodeFromString(Snapshot.serializer(), Crypto.open(group, first.box!!.unb64()).decodeToString())
        adopt(theirs)
        output.send(Wire(box = sealSnapshot(group)))
        if (from != null && first.p != null) learn(theirs.d, from, first.p)
    }

    private suspend fun sealSnapshot(group: ByteArray): String =
        Crypto.seal(group, json.encodeToString(Snapshot.serializer(), Snapshot(deviceId, deviceName(), store.entries(), exportDocs())).encodeToByteArray()).b64()

    private fun adopt(theirs: Snapshot) {
        val changed = store.merge(theirs.entries)
        importDocs(theirs.docs)
        remember(theirs.d, theirs.n)
        if (changed.isNotEmpty()) applied(changed)
    }

    /** [full]: peers also swap settings (they do anyway every couple of minutes). */
    private suspend fun hello(full: Boolean) {
        val group = store.read(GROUP)?.unb64() ?: return
        ensureSockets()
        val message = Wire("hello", g = Crypto.groupId(group), d = deviceId, p = tcpPort, s = full.takeIf { it })
        if (udp != null) return broadcast(message)
        // Another app holds the port: say hello from a spare one; peers answer over TCP anyway.
        val sel = SelectorManager()
        runCatching {
            val socket = aSocket(sel).udp().bind(InetSocketAddress("0.0.0.0", 0)) { broadcast = true }
            broadcast(message, socket)
            socket.close()
        }
        sel.close()
    }

    private suspend fun broadcast(message: Wire, socket: BoundDatagramSocket? = udp) {
        val sock = socket ?: return
        val text = json.encodeToString(Wire.serializer(), message)
        for (address in broadcastAddresses()) {
            runCatching { sock.send(Datagram(buildPacket { writeText(text) }, InetSocketAddress(address, port))) }
        }
    }

    private fun broadcastAddresses(): List<String> {
        val subnets = runCatching { lanAddresses() }.getOrDefault(emptyList())
            .filter { it.prefix in 8..30 }
            .map { (it.address or (-1 ushr it.prefix)).dotted() }
            .distinct()
        // Sending to 255.255.255.255 on macOS with a VPN default route poisons the UDP socket's receive channel.
        return subnets.ifEmpty { listOf("255.255.255.255") }
    }

    /** Asks the network for devices showing a setup code. */
    private suspend fun findHosts(): List<Pair<String, Int>> {
        val sel = SelectorManager()
        val socket = aSocket(sel).udp().bind(InetSocketAddress("0.0.0.0", 0)) { broadcast = true }
        try {
            val found = mutableListOf<Pair<String, Int>>()
            withTimeoutOrNull(3_000) {
                launch {
                    repeat(3) {
                        broadcast(Wire("pair?"), socket)
                        // Broadcasts don't loop back on macOS; also ask this machine directly.
                        runCatching {
                            val text = json.encodeToString(Wire.serializer(), Wire("pair?"))
                            socket.send(Datagram(buildPacket { writeText(text) }, InetSocketAddress("127.0.0.1", port)))
                        }
                        delay(700)
                    }
                }
                while (true) {
                    val datagram = socket.receive()
                    val wire = runCatching { json.decodeFromString(Wire.serializer(), datagram.packet.readString()) }.getOrNull()
                    val from = datagram.address as? InetSocketAddress
                    if (wire?.t == "pairing" && from != null) {
                        val host = from.ip() to (wire.p ?: port)
                        if (host !in found) found += host
                    }
                }
            }
            return found
        } finally {
            socket.close()
            sel.close()
        }
    }

    private suspend fun ensureSockets() = lock.withLock {
        if (selector != null) return@withLock
        val sel = SelectorManager()
        selector = sel
        udp = runCatching {
            aSocket(sel).udp().bind(InetSocketAddress("0.0.0.0", port)) { broadcast = true; reuseAddress = true; reusePort = true }
        }.recoverCatching {
            // Android has no SO_REUSEPORT.
            aSocket(sel).udp().bind(InetSocketAddress("0.0.0.0", port)) { broadcast = true; reuseAddress = true }
        }.onFailure { println("GrooveSync UDP: ${it.message}") }.getOrNull()
        tcp = runCatching { aSocket(sel).tcp().bind("0.0.0.0", port) }
            .recoverCatching { aSocket(sel).tcp().bind("0.0.0.0", 0) }
            .onFailure { println("GrooveSync TCP: ${it.message}") }.getOrNull()
        hosting?.let { current ->
            _state.value = _state.value.copy(qrPayload = qrPayloadFor(current.code))
        }
        udp?.let { socket -> scope.launch { listenUdp(socket) } }
        tcp?.let { server ->
            scope.launch {
                while (true) {
                    val client = runCatching { server.accept() }.getOrElse { break }
                    launch {
                        runCatching { serve(client) }.onFailure { println("GrooveSync: ${it.message}") }
                        client.close()
                    }
                }
            }
        }
    }

    private fun closeSockets() {
        udp?.close(); udp = null
        tcp?.close(); tcp = null
        selector?.close(); selector = null
    }

    private suspend fun listenUdp(socket: BoundDatagramSocket) {
        while (true) {
            val datagram = runCatching { socket.receive() }.getOrElse { break }
            val from = datagram.address as? InetSocketAddress ?: continue
            val wire = runCatching { json.decodeFromString(Wire.serializer(), datagram.packet.readString()) }.getOrNull() ?: continue
            when (wire.t) {
                "pair?" -> if (hosting != null) runCatching {
                    socket.send(Datagram(buildPacket { writeText(json.encodeToString(Wire.serializer(), Wire("pairing", p = tcpPort, n = deviceName()))) }, from))
                }
                "hello" -> {
                    val group = store.read(GROUP)?.unb64() ?: continue
                    if (wire.d == deviceId || wire.g != Crypto.groupId(group)) continue
                    val host = from.ip()
                    scope.launch {
                        learn(wire.d, host, wire.p)
                        val due = lock.withLock { now() - (lastSynced[host] ?: 0) > HELLO_EVERY_MS }
                        if (wire.s == true || due) syncWith(host, wire.p ?: port)
                    }
                }
            }
        }
    }

    private suspend fun serve(socket: Socket) {
        val input = socket.openReadChannel()
        val output = socket.openWriteChannel(autoFlush = true)
        val first = input.receive(10_000)
        val from = (socket.remoteAddress as? InetSocketAddress)?.ip()
        when (first.t) {
            "pair" -> hostPair(first, from, input, output)
            "sync" -> answerSync(first, from, output)
            "msg" -> from?.let { answerMessage(first, it, output) }
        }
    }

    // Android refuses socket work on the main thread.
    private suspend fun <T> talk(host: String, port: Int, block: suspend (ByteReadChannel, ByteWriteChannel) -> T): T = withContext(Dispatchers.Default) {
        val sel = SelectorManager()
        try {
            val socket = withTimeout(5_000) { aSocket(sel).tcp().connect(host, port) }
            try {
                block(socket.openReadChannel(), socket.openWriteChannel(autoFlush = true))
            } finally {
                socket.close()
            }
        } finally {
            sel.close()
        }
    }

    private suspend fun ByteWriteChannel.send(wire: Wire) {
        writeStringUtf8(json.encodeToString(Wire.serializer(), wire) + "\n")
        flush()
    }

    private suspend fun ByteReadChannel.receive(timeoutMs: Long): Wire =
        json.decodeFromString(Wire.serializer(), withTimeout(timeoutMs) { readLine() } ?: error("Connection closed"))

    private fun readPeers(): List<SyncPeer> = runCatching {
        json.decodeFromString(ListSerializer(StoredPeer.serializer()), store.read(PEERS) ?: "[]").map { SyncPeer(it.id, it.name, it.last) }
    }.getOrDefault(emptyList())

    private fun remember(id: String, name: String) {
        if (id == deviceId) return
        val peers = readPeers().filter { it.id != id } + SyncPeer(id, name, now())
        store.write(PEERS, json.encodeToString(ListSerializer(StoredPeer.serializer()), peers.map { StoredPeer(it.id, it.name, it.lastSyncMs) }))
        _state.value = _state.value.copy(peers = peers.sortedBy { it.name.lowercase() })
    }

    private fun newCode() = (0 until CODE_LENGTH).joinToString("") { (CryptographyRandom.nextInt(10)).toString() }

    private fun freshCode(excluding: String): String {
        var candidate = newCode()
        while (candidate == excluding) candidate = newCode()
        return candidate
    }

    private fun bestLanHost(): String? {
        val addrs = runCatching { lanAddresses() }.getOrDefault(emptyList())
            .map { it.address }
            .filter { addr ->
                val first = (addr ushr 24) and 0xff
                val second = (addr ushr 16) and 0xff
                first != 127 && first != 0 && !(first == 169 && second == 254)
            }
        val preferred = addrs.firstOrNull { addr ->
            val first = (addr ushr 24) and 0xff
            val second = (addr ushr 16) and 0xff
            (first == 192 && second == 168) || first == 10 || (first == 172 && second in 16..31)
        } ?: addrs.firstOrNull()
        return preferred?.dotted()
    }

    private fun qrPayloadFor(code: String): String {
        val boundPort = (tcp?.localAddress as? InetSocketAddress)?.port
        return PairingQr(code, bestLanHost(), boundPort).encode()
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private fun ByteArray.b64() = Base64.encode(this)
    private fun String.unb64() = Base64.decode(this)
    /** The sender's IP as text; `hostname` would do a reverse DNS lookup. */
    private fun InetSocketAddress.ip(): String =
        resolveAddress()?.takeIf { it.size == 4 }?.joinToString(".") { (it.toInt() and 0xff).toString() } ?: hostname

    private fun Int.dotted() = listOf(24, 16, 8, 0).joinToString(".") { (this ushr it and 0xff).toString() }

    companion object {
        const val OTP_WINDOW_MS = 60_000L
        const val OTP_GRACE_MS = 10_000L
        private const val PORT = 47823
        private const val CODE_LENGTH = 6
        private const val HELLO_EVERY_MS = 2 * 60_000L
        private const val GROUP = "sync.group"
        private const val PEERS = "sync.peers"
        private val PROOF = "groove-setup".encodeToByteArray()
    }
}

private object Crypto {
    private val provider get() = CryptographyProvider.Default

    suspend fun keyPair(): ECDH.KeyPair = provider.get(ECDH).keyPairGenerator(EC.Curve.P256).generateKey()

    suspend fun publicBytes(keys: ECDH.KeyPair): ByteArray = keys.publicKey.encodeToByteArray(EC.PublicKey.Format.RAW)

    /** ECDH, then a deliberately slow derivation mixing in the code, so a wrong code can't be checked offline cheaply. */
    suspend fun pairKey(keys: ECDH.KeyPair, peer: ByteArray, code: String, hostPub: ByteArray, joinerPub: ByteArray): ByteArray {
        val ecdh = provider.get(ECDH)
        val peerKey = ecdh.publicKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PublicKey.Format.RAW, peer)
        val shared = keys.privateKey.sharedSecretGenerator().generateSharedSecretToByteArray(peerKey)
        val salt = provider.get(SHA256).hasher().hash(shared + hostPub + joinerPub)
        return withContext(Dispatchers.Default) {
            provider.get(PBKDF2).secretDerivation(SHA256, 200_000, 256.bits, salt).deriveSecretToByteArray(code.encodeToByteArray())
        }
    }

    suspend fun seal(key: ByteArray, plain: ByteArray): ByteArray =
        provider.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, key).cipher().encrypt(plain)

    suspend fun open(key: ByteArray, sealed: ByteArray): ByteArray =
        provider.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, key).cipher().decrypt(sealed)

    suspend fun groupId(group: ByteArray): String =
        provider.get(SHA256).hasher().hash(group).take(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    fun random(size: Int): ByteArray = CryptographyRandom.nextBytes(size)
}
