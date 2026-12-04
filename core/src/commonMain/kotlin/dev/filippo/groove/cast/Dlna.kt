package dev.filippo.groove.cast

import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.provider.CanonicalId
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.utils.io.core.buildPacket
import io.ktor.utils.io.core.writeText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readString

/** A UPnP MediaRenderer on the LAN. */
internal data class DlnaRenderer(
    val location: String,
    val udn: String,
    val name: String,
    val model: String,
    val avTransport: String,
    val renderingControl: String?,
)

internal object Ssdp {
    private const val SEARCH = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
        "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"

    /** Searches the LAN; renderers seen before ([known] description URLs) are checked directly in case multicast is blocked. */
    suspend fun discover(http: HttpClient, known: Set<String>, timeoutMs: Long = 3_000): List<DlnaRenderer> = coroutineScope {
        val found = runCatching { search(timeoutMs) }.onFailure { println("GrooveCast SSDP failed: ${it.message}") }.getOrDefault(emptyList())
        (found + known).distinct()
            .map { async { runCatching { withTimeout(4_000) { describe(http, it) } }.getOrNull() } }
            .awaitAll().filterNotNull().distinctBy { it.udn }
    }

    private suspend fun search(timeoutMs: Long): List<String> {
        val selector = SelectorManager()
        val socket = aSocket(selector).udp().bind()
        try {
            val group = InetSocketAddress("239.255.255.250", 1900)
            repeat(2) { socket.send(Datagram(buildPacket { writeText(SEARCH) }, group)) }
            val locations = mutableSetOf<String>()
            withTimeoutOrNull(timeoutMs) {
                while (true) {
                    val reply = socket.receive().packet.readString()
                    Regex("(?im)^location:\\s*(\\S+)").find(reply)?.let { locations += it.groupValues[1] }
                }
            }
            return locations.toList()
        } finally {
            socket.close()
            selector.close()
        }
    }

    private suspend fun describe(http: HttpClient, location: String): DlnaRenderer? {
        val xml = http.get(location).bodyAsText()
        if (!xml.contains("MediaRenderer")) return null
        val base = tag(xml, "URLBase")?.trimEnd('/') ?: Regex("^(https?://[^/]+)").find(location)?.value ?: return null
        val services = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[1] }.toList()
        fun control(type: String) = services.firstOrNull { tag(it, "serviceType")?.contains(":$type:") == true }
            ?.let { tag(it, "controlURL") }?.let { if (it.startsWith("http")) it else base + "/" + it.trimStart('/') }
        return DlnaRenderer(
            location = location,
            udn = tag(xml, "UDN") ?: location,
            name = tag(xml, "friendlyName") ?: "Speaker",
            model = listOfNotNull(tag(xml, "manufacturer"), tag(xml, "modelName")).joinToString(" "),
            avTransport = control("AVTransport") ?: return null,
            renderingControl = control("RenderingControl"),
        )
    }
}

internal data class DlnaPosition(val positionMs: Long?, val durationMs: Long?, val trackUri: String?)

/** SOAP calls to a renderer's AVTransport and RenderingControl services. */
internal class DlnaControl(private val http: HttpClient, val renderer: DlnaRenderer) {
    private suspend fun soap(service: String, url: String, action: String, args: List<Pair<String, String>>): String {
        val type = "urn:schemas-upnp-org:service:$service:1"
        val body = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
            append("<u:$action xmlns:u=\"$type\">")
            args.forEach { (k, v) -> append("<$k>${escapeXml(v)}</$k>") }
            append("</u:$action></s:Body></s:Envelope>")
        }
        if (!action.startsWith("Get")) println("GrooveCast DLNA ${kotlin.time.Clock.System.now().toString().substring(11, 19)} → $action ${args.filter { it.first != "CurrentURIMetaData" && it.first != "NextURIMetaData" }.joinToString { "${it.first}=${it.second.take(60)}" }}")
        val response = withTimeout(5_000) {
            http.post(url) {
                header("SOAPACTION", "\"$type#$action\"")
                setBody(TextContent(body, ContentType.parse("text/xml; charset=\"utf-8\"")))
            }
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) error("$action failed: ${tag(text, "errorDescription") ?: response.status}")
        return text
    }

    private suspend fun av(action: String, vararg args: Pair<String, String>) =
        soap("AVTransport", renderer.avTransport, action, listOf("InstanceID" to "0") + args)

    private suspend fun rc(action: String, vararg args: Pair<String, String>) =
        soap("RenderingControl", renderer.renderingControl ?: error("No volume control"), action, listOf("InstanceID" to "0", "Channel" to "Master") + args)

    val hasVolume get() = renderer.renderingControl != null

    suspend fun setUri(item: EngineItem, url: String) { av("SetAVTransportURI", "CurrentURI" to url, "CurrentURIMetaData" to didl(item, url)) }
    suspend fun setNext(item: EngineItem, url: String) { av("SetNextAVTransportURI", "NextURI" to url, "NextURIMetaData" to didl(item, url)) }
    suspend fun play() { av("Play", "Speed" to "1") }
    suspend fun pause() { av("Pause") }
    suspend fun seek(ms: Long) { av("Seek", "Unit" to "REL_TIME", "Target" to upnpTime(ms)) }
    suspend fun transportState(): String? = tag(av("GetTransportInfo"), "CurrentTransportState")

    suspend fun position(): DlnaPosition {
        val xml = av("GetPositionInfo")
        return DlnaPosition(parseUpnpTime(tag(xml, "RelTime")), parseUpnpTime(tag(xml, "TrackDuration")), tag(xml, "TrackURI"))
    }

    suspend fun volume(): Int? = tag(rc("GetVolume"), "CurrentVolume")?.toIntOrNull()
    suspend fun setVolume(percent: Int) { rc("SetVolume", "DesiredVolume" to percent.toString()) }
    suspend fun muted(): Boolean = tag(rc("GetMute"), "CurrentMute").let { it == "1" || it == "true" }
    suspend fun setMute(mute: Boolean) { rc("SetMute", "DesiredMute" to if (mute) "1" else "0") }
}

internal fun tag(xml: String, name: String): String? =
    Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim()?.let(::unescapeXml)

internal fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

internal fun unescapeXml(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

internal fun upnpTime(ms: Long): String {
    val s = ms / 1000
    return "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
}

/** "1:02:03.500" → ms; null for NOT_IMPLEMENTED or empty values. */
internal fun parseUpnpTime(value: String?): Long? {
    val parts = value?.split(':')?.takeIf { it.size == 3 } ?: return null
    val h = parts[0].toLongOrNull() ?: return null
    val m = parts[1].toLongOrNull() ?: return null
    val sec = parts[2].toDoubleOrNull() ?: return null
    return (h * 3600 + m * 60) * 1000 + (sec * 1000).toLong()
}

/** The song id in a stream or relay URL. */
internal fun songIdOf(url: String?): String? = url?.let {
    Regex("[?&]id=([^&]+)|/song/([^./?]+)").find(unescapeXml(it))?.let { m ->
        m.groupValues[1].takeIf { g -> g.isNotEmpty() }
            ?: m.groupValues[2].takeIf { g -> g.isNotEmpty() }?.let(StreamRelay::decodeRelayId)
    }
}

private fun mimeFor(suffix: String?) = when (suffix?.lowercase()) {
    "flac" -> "audio/flac"
    "m4a", "aac", "alac", "mp4" -> "audio/mp4"
    "ogg", "opus", "oga" -> "audio/ogg"
    "wav" -> "audio/wav"
    "aif", "aiff" -> "audio/aiff"
    "dsf", "dff" -> "audio/dsd"
    else -> "audio/mpeg"
}

/** OP=01 tells the renderer the stream supports byte ranges, so it seeks and resumes instead of restarting. */
internal fun protocolInfo(suffix: String?): String {
    val mime = mimeFor(suffix)
    val profile = if (mime == "audio/mpeg") "DLNA.ORG_PN=MP3;" else ""
    return "http-get:*:$mime:${profile}DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
}

internal fun didl(item: EngineItem, url: String = item.url): String = buildString {
    append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
    append("<item id=\"${escapeXml(item.id)}\" parentID=\"0\" restricted=\"1\">")
    append("<dc:title>${escapeXml(item.title)}</dc:title>")
    item.artist?.let { append("<upnp:artist>${escapeXml(it)}</upnp:artist><dc:creator>${escapeXml(it)}</dc:creator>") }
    item.album?.let { append("<upnp:album>${escapeXml(it)}</upnp:album>") }
    StreamRelay.coverUrlBeside(url, item.coverArt, CanonicalId.parse(item.id)?.serverId)?.let { append("<upnp:albumArtURI>${escapeXml(it)}</upnp:albumArtURI>") }
    append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
    val duration = item.durationMs.takeIf { it > 0 }?.let { " duration=\"${upnpTime(it)}.000\"" }.orEmpty()
    append("<res protocolInfo=\"${protocolInfo(item.suffix)}\"$duration>${escapeXml(url)}</res>")
    append("</item></DIDL-Lite>")
}
