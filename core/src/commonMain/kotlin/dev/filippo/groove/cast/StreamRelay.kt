package dev.filippo.groove.cast

import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.subsonic.redact
import kotlin.io.encoding.Base64
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Re-serves Navidrome streams on the LAN with the DLNA headers renderers look for before they'll seek
 * (Navidrome sends none), passing Range requests through.
 */
internal class StreamRelay(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val port: Int = PORT,
    /** Navidrome's URL and headers for a song, starting at the given second if not null. */
    private val upstream: (songId: String, offsetSeconds: Int?) -> Pair<String, Map<String, String>>?,
    /** Navidrome's URL and headers for a cover. */
    private val coverUpstream: (coverArt: String) -> Pair<String, Map<String, String>>?,
) {
    /** Speakers handed a link; nothing else on the network may use the relay. */
    private var allowed = setOf<String>()
    private var allowAny = false

    private var server: ServerSocket? = null
    private var selector: SelectorManager? = null
    private val lock = Mutex()

    suspend fun ensureStarted() {
        lock.withLock { server ?: start() }
    }

    /** The relay's URL for [songId] from [offsetSeconds] (an MP3, see [upstream]), reachable from [rendererHost]; starts the relay on first use. */
    suspend fun urlFor(songId: String, suffix: String?, rendererHost: String, offsetSeconds: Int = 0): String {
        val port = lock.withLock { (server ?: start()).localAddress.let { (it as InetSocketAddress).port } }
        val ip = localAddressToward(rendererHost) ?: error("No network route to the speaker")
        allow(rendererHost)
        val ext = if (offsetSeconds > 0) "mp3" else suffix?.filter { it.isLetterOrDigit() }?.ifEmpty { null } ?: "mp3"
        val from = if (offsetSeconds > 0) "?t=$offsetSeconds" else ""
        return "http://$ip:$port/song/${encodeRelayId(songId)}.$ext$from"
    }

    private suspend fun start(): ServerSocket {
        val sel = SelectorManager()
        // A fixed port keeps links valid across relaunches, so a speaker left playing can be re-attached.
        val socket = try {
            aSocket(sel).tcp().bind("0.0.0.0", port)
        } catch (e: Exception) {
            aSocket(sel).tcp().bind("0.0.0.0", 0)
        }
        selector = sel
        server = socket
        scope.launch {
            while (true) {
                val client = runCatching { socket.accept() }.getOrElse { break }
                launch { runCatching { serve(client) }.onFailure { println("GrooveCast relay: ${redact(it.message)}") }; client.close() }
            }
        }
        return socket
    }

    private suspend fun serve(socket: Socket) {
        val input = socket.openReadChannel()
        val output = socket.openWriteChannel(autoFlush = false)
        val requestLine = input.readUTF8Line() ?: return
        val headers = buildMap {
            while (true) {
                val line = input.readUTF8Line() ?: break
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) put(line.substring(0, i).trim().lowercase(), line.substring(i + 1).trim())
            }
        }
        val (method, path) = requestLine.split(' ').let { it.getOrNull(0) to it.getOrNull(1).orEmpty() }
        val range = headers["range"]
        val songId = Regex("^/song/([^./?]+)").find(path)?.groupValues?.get(1)?.let(::decodeRelayId)
        val coverArt = Regex("^/cover/([^./?]+)").find(path)?.groupValues?.get(1)?.let(::decodeRelayId)
        val offset = Regex("[?&]t=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull()
        val target = if (!fromSpeaker(socket)) null else songId?.let { upstream(it, offset) } ?: coverArt?.let(coverUpstream)
        if (target == null || (method != "GET" && method != "HEAD")) {
            output.writeStringUtf8("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            output.flush()
            return
        }
        http.prepareGet(target.first) {
            target.second.forEach { (k, v) -> header(k, v) }
            range?.let { header(HttpHeaders.Range, it) }
        }.execute { response ->
            val keep = listOf(HttpHeaders.ContentType, HttpHeaders.ContentLength, HttpHeaders.ContentRange, HttpHeaders.LastModified)
            val head = buildString {
                append("HTTP/1.1 ${response.status.value} ${response.status.description}\r\n")
                keep.forEach { name -> response.headers[name]?.let { append("$name: $it\r\n") } }
                append("Accept-Ranges: bytes\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("Connection: close\r\n\r\n")
            }
            println("GrooveCast relay $method ${range ?: "whole"} → ${response.status.value} ${response.headers[HttpHeaders.ContentRange] ?: response.headers[HttpHeaders.ContentLength].orEmpty()}")
            output.writeStringUtf8(head)
            if (method == "GET") response.bodyAsChannel().copyTo(output)
            output.flush()
        }
    }

    /** Lets the speaker at [host] fetch from the relay, e.g. one still playing from the last run. */
    fun allow(host: String) {
        if (ipv4(host) != null) allowed = allowed + host else allowAny = true
    }

    private fun fromSpeaker(socket: Socket): Boolean {
        if (allowAny) return true
        val bytes = (socket.remoteAddress as? InetSocketAddress)?.resolveAddress() ?: return false
        if (bytes.size != 4) return false
        return bytes.joinToString(".") { (it.toInt() and 0xff).toString() } in allowed
    }

    fun stop() {
        server?.close()
        selector?.close()
        server = null
        selector = null
    }

    companion object {
        const val PORT = 47870
        private const val B64_PREFIX = "b64_"
        private val urlSafeBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

        internal fun encodeRelayId(id: String): String {
            val plain = id.isNotEmpty() && !id.startsWith(B64_PREFIX) && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }
            return if (plain) id else B64_PREFIX + urlSafeBase64.encode(id.encodeToByteArray())
        }

        internal fun decodeRelayId(segment: String): String =
            if (segment.startsWith(B64_PREFIX)) {
                runCatching { urlSafeBase64.decode(segment.removePrefix(B64_PREFIX)).decodeToString() }.getOrDefault(segment)
            } else {
                segment
            }

        /** The relay's link for a cover, on the same host as the relay's [songUrl]; null for any other link. */
        fun coverUrlBeside(songUrl: String, coverArt: String?, serverId: String? = null): String? {
            val raw = coverArt?.takeIf { it.isNotEmpty() } ?: return null
            val key = if (!serverId.isNullOrEmpty() && CanonicalId.parse(raw) == null) CanonicalId(serverId, raw).encode() else raw
            val id = encodeRelayId(key).ifEmpty { return null }
            val base = Regex("^(http://[^/]+)/song/").find(songUrl)?.groupValues?.get(1) ?: return null
            return "$base/cover/$id.jpg"
        }
    }
}

/** This device's address on the interface that reaches [host]. */
/** An IPv4 address of this device (as a big-endian int) and its network prefix length. */
internal data class LanAddress(val address: Int, val prefix: Int)

internal expect fun lanAddresses(): List<LanAddress>

private fun ipv4(host: String): Int? = host.split('.').takeIf { it.size == 4 }
    ?.map { it.toIntOrNull()?.takeIf { b -> b in 0..255 } ?: return null }?.fold(0) { acc, b -> (acc shl 8) or b }

private fun Int.dotted() = listOf(24, 16, 8, 0).joinToString(".") { (this ushr it and 0xff).toString() }

/** Prefers this device's address on the speaker's subnet, since a VPN can route (or block) the speaker on another interface. */
internal suspend fun localAddressToward(host: String): String? {
    val target = ipv4(host)
    if (target != null) {
        lanAddresses().firstOrNull { it.prefix in 1..31 && (it.address xor target) ushr (32 - it.prefix) == 0 }?.let { return it.address.dotted() }
    }
    return routeAddressToward(host)
}

private suspend fun routeAddressToward(host: String): String? = runCatching {
    val selector = SelectorManager()
    try {
        val socket = aSocket(selector).udp().connect(InetSocketAddress(host, 1900))
        try {
            (socket.localAddress as? InetSocketAddress)?.resolveAddress()?.takeIf { it.size == 4 && it.any { b -> b != 0.toByte() } }
                ?.joinToString(".") { (it.toInt() and 0xff).toString() }
        } finally {
            socket.close()
        }
    } finally {
        selector.close()
    }
}.getOrNull()
