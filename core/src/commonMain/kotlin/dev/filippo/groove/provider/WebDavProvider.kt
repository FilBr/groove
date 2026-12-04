package dev.filippo.groove.provider

import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Song
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal data class DavEntry(
    val href: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val contentType: String? = null,
)

class WebDavProvider(
    private val http: HttpClient,
    override val config: ServerConfig,
    private val auth: ServerAuth,
    override val baseUrl: String = config.url.trimEnd('/'),
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    private val readRangeTags: Boolean = true,
) : MusicProvider {
    private val basePath: String = extractBasePath(baseUrl)

    override val capabilities: ProviderCapabilities = CAPABILITIES

    @OptIn(ExperimentalEncodingApi::class)
    override fun authHeaders(): Map<String, String> = buildMap {
        putAll(config.headers)
        when (val a = auth) {
            is ServerAuth.Basic -> {
                val user = a.username.ifEmpty { config.username }
                val encoded = Base64.encode("$user:${a.password}".encodeToByteArray())
                put(HttpHeaders.Authorization, "Basic $encoded")
            }
            is ServerAuth.AccessToken -> put(HttpHeaders.Authorization, "Bearer ${a.token}")
            ServerAuth.None, is ServerAuth.ApiKey, is ServerAuth.SubsonicToken -> Unit
        }
    }

    override suspend fun ping() {
        val response = propfind("", depth = "0")
        if (!response.status.isSuccess()) {
            error("WebDAV HTTP ${response.status.value}")
        }
    }

    override suspend fun serverVersion(): String? {
        val response = propfind("", depth = "0")
        if (!response.status.isSuccess()) error("WebDAV HTTP ${response.status.value}")
        val server = response.headers[HttpHeaders.Server]?.trim()?.takeIf { it.isNotBlank() }
        return if (server != null) "WebDAV ($server)" else "WebDAV"
    }

    override suspend fun syncSnapshot(
        cursor: String?,
        onProgress: (SyncProgress) -> Unit,
    ): LibrarySnapshot = coroutineScope {
        data class RawAudio(
            val relativePath: String,
            val dirPath: String,
            val sizeBytes: Long,
            val suffix: String,
        )

        val visitedDirs = linkedSetOf("")
        var currentLevel = listOf("")
        val rawAudioFiles = mutableListOf<RawAudio>()
        val coverByDir = mutableMapOf<String, Pair<Int, String>>()
        val playlistPaths = mutableListOf<String>()
        val gate = Semaphore(concurrency.coerceAtLeast(1))

        var depth = 0
        while (currentLevel.isNotEmpty() && depth <= maxDepth) {
            val batchResults = currentLevel.map { dirRel ->
                async {
                    gate.withPermit {
                        val resp = propfind(dirRel, depth = "1")
                        if (!resp.status.isSuccess()) {
                            if (dirRel.isEmpty()) error("WebDAV PROPFIND failed: HTTP ${resp.status.value}")
                            return@withPermit dirRel to emptyList<DavEntry>()
                        }
                        dirRel to parseMultistatus(resp.bodyAsText())
                    }
                }
            }.awaitAll()

            val nextLevel = mutableListOf<String>()
            for ((dirRel, entries) in batchResults) {
                for (entry in entries) {
                    val relPath = toRelativePath(entry.href) ?: continue
                    // Skip the directory itself returned in its own PROPFIND response.
                    if (relPath == dirRel) continue

                    if (entry.isDirectory) {
                        if (depth < maxDepth && visitedDirs.add(relPath)) {
                            nextLevel += relPath
                        }
                        continue
                    }

                    val fileName = relPath.substringAfterLast('/')
                    if (fileName.startsWith(".")) continue
                    val parentDir = relPath.substringBeforeLast('/', "")

                    val coverPrio = AudioTagReader.coverPriority(fileName)
                    if (coverPrio >= 0) {
                        val existing = coverByDir[parentDir]
                        if (existing == null || coverPrio < existing.first) {
                            coverByDir[parentDir] = coverPrio to relPath
                        }
                        continue
                    }

                    if (AudioTagReader.isPlaylistFile(fileName)) {
                        playlistPaths += relPath
                        continue
                    }

                    if (AudioTagReader.isAudioFile(fileName)) {
                        rawAudioFiles += RawAudio(
                            relativePath = relPath,
                            dirPath = parentDir,
                            sizeBytes = entry.sizeBytes,
                            suffix = AudioTagReader.extensionOf(fileName),
                        )
                    }
                }
            }
            currentLevel = nextLevel
            depth++
        }

        val totalWork = rawAudioFiles.size + playlistPaths.size
        onProgress(SyncProgress(0, totalWork))
        val progressLock = Mutex()
        var done = 0
        suspend fun tick() {
            val count = progressLock.withLock { ++done }
            onProgress(SyncProgress(count, totalWork))
        }

        val discoveredAudio = rawAudioFiles.map { item ->
            async {
                gate.withPermit {
                    val fallback = AudioTagReader.parsePathMetadata(item.relativePath)
                    val tags = if (readRangeTags) {
                        runCatching { fetchHeaderTags(item.relativePath, item.sizeBytes) }.getOrNull() ?: AudioMetadata()
                    } else {
                        AudioMetadata()
                    }
                    val merged = AudioTagReader.merge(tags, fallback)
                    tick()
                    DiscoveredAudioFile(
                        relativePath = item.relativePath,
                        metadata = merged,
                        sizeBytes = item.sizeBytes,
                        suffix = item.suffix,
                        coverRelativePath = coverByDir[item.dirPath]?.second,
                    )
                }
            }
        }.awaitAll()

        val discoveredPlaylists = playlistPaths.map { plPath ->
            async {
                gate.withPermit {
                    val content = runCatching { fetchPlaylistText(plPath) }.getOrNull()
                    tick()
                    content?.let {
                        DiscoveredPlaylistFile(
                            relativePath = plPath,
                            name = plPath.substringAfterLast('/').substringBeforeLast('.'),
                            content = it,
                        )
                    }
                }
            }
        }.awaitAll().filterNotNull()

        buildLibrarySnapshotFromFiles(discoveredAudio, discoveredPlaylists)
    }

    override fun streamUrl(remoteSongId: String, maxBitRate: Int, format: String?): String = fileUrl(remoteSongId)

    override fun streamUrlFrom(remoteSongId: String, offsetSeconds: Int, format: String, maxBitRate: Int): String? = null

    override fun downloadUrl(remoteSongId: String): String = fileUrl(remoteSongId)

    override fun coverUrl(remoteCoverId: String?, size: Int): String? =
        remoteCoverId?.takeIf { it.isNotBlank() }?.let(::fileUrl)

    override suspend fun lyrics(song: Song): Lyrics? = null
    override suspend fun setStarred(remoteId: String, starred: Boolean) = Unit
    override suspend fun setRating(remoteId: String, rating: Int) = Unit
    override suspend fun scrobble(remoteSongId: String, submission: Boolean, timeMs: Long?) = Unit
    override suspend fun similarSongs(remoteSongId: String, count: Int): List<Song> = emptyList()
    override suspend fun artistInfo(remoteArtistId: String): ArtistInfo = ArtistInfo()
    override suspend fun topSongs(artistName: String, count: Int): List<Song> = emptyList()

    override suspend fun makePlaylist(name: String, songRemoteIds: List<String>): String =
        throw UnsupportedOperationException("WebDAV playlists are read-only")

    override suspend fun addToPlaylist(remotePlaylistId: String, songRemoteIds: List<String>) =
        throw UnsupportedOperationException("WebDAV playlists are read-only")

    override suspend fun removeFromPlaylist(remotePlaylistId: String, indices: List<Int>) =
        throw UnsupportedOperationException("WebDAV playlists are read-only")

    override suspend fun setPlaylistSongs(remotePlaylistId: String, songRemoteIds: List<String>) =
        throw UnsupportedOperationException("WebDAV playlists are read-only")

    override suspend fun deletePlaylist(remotePlaylistId: String) =
        throw UnsupportedOperationException("WebDAV playlists are read-only")

    internal fun fileUrl(relativePath: String, trailingSlash: Boolean = false): String {
        val segments = relativePath.trim('/').split('/').filter { it.isNotEmpty() }
        val encoded = segments.joinToString("/") { it.encodeURLPathPart() }
        val joined = if (encoded.isEmpty()) baseUrl else "$baseUrl/$encoded"
        return if (trailingSlash && !joined.endsWith("/")) "$joined/" else joined
    }

    private suspend fun propfind(relativeDir: String, depth: String) =
        http.request(fileUrl(relativeDir, trailingSlash = true)) {
            method = PROPFIND_METHOD
            header("Depth", depth)
            contentType(ContentType.Application.Xml)
            authHeaders().forEach { (k, v) -> header(k, v) }
            setBody(PROPFIND_BODY)
        }

    private suspend fun fetchHeaderTags(relativePath: String, sizeBytes: Long): AudioMetadata {
        val endByte = AudioTagReader.HEADER_READ_BYTES - 1
        var bytes = ByteArray(0)
        http.prepareGet(fileUrl(relativePath)) {
            header(HttpHeaders.Range, "bytes=0-$endByte")
            authHeaders().forEach { (k, v) -> header(k, v) }
        }.execute { response ->
            if (!response.status.isSuccess()) return@execute
            // Read at most HEADER_READ_BYTES even if server ignores Range and returns 200 OK.
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(AudioTagReader.HEADER_READ_BYTES)
            var total = 0
            while (total < buffer.size && !channel.isClosedForRead) {
                val n = channel.readAvailable(buffer, total, buffer.size - total)
                if (n <= 0) break
                total += n
            }
            bytes = if (total == buffer.size) buffer else buffer.copyOf(total)
        }
        return if (bytes.isNotEmpty()) AudioTagReader.parseTags(bytes, sizeBytes.takeIf { it > 0L }) else AudioMetadata()
    }

    private suspend fun fetchPlaylistText(relativePath: String): String? {
        val resp = http.get(fileUrl(relativePath)) {
            authHeaders().forEach { (k, v) -> header(k, v) }
        }
        if (!resp.status.isSuccess()) return null
        return resp.bodyAsText().take(MAX_PLAYLIST_CHARS)
    }

    internal fun toRelativePath(rawHref: String): String? {
        val pathOnly = rawHref.trim()
            .let { if ("://" in it) runCatching { Url(it).encodedPath }.getOrDefault(it) else it }
            .substringBefore('?')
            .substringBefore('#')
        val decoded = percentDecode(pathOnly).replace('\\', '/')
        val clean = decoded.trimEnd('/')
        if (basePath.isEmpty()) return clean.trimStart('/')
        if (clean == basePath) return ""
        if (clean.startsWith("$basePath/")) return clean.removePrefix("$basePath/")
        // Handle servers returning root-relative hrefs when basePath casing or normalization differs.
        if (clean.equals(basePath, ignoreCase = true)) return ""
        if (clean.startsWith("$basePath/", ignoreCase = true)) return clean.substring(basePath.length + 1)
        return null
    }

    companion object {
        const val DEFAULT_MAX_DEPTH = 12
        const val DEFAULT_CONCURRENCY = 6
        private const val MAX_PLAYLIST_CHARS = 262_144

        private val PROPFIND_METHOD = HttpMethod("PROPFIND")
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype/>
    <d:getcontentlength/>
    <d:getcontenttype/>
  </d:prop>
</d:propfind>"""

        val CAPABILITIES = ProviderCapabilities(
            localUrl = true,
        )

        private val RESPONSE_RE = Regex(
            """<(?:[a-zA-Z0-9_-]+:)?response\b[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?response>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val HREF_RE = Regex(
            """<(?:[a-zA-Z0-9_-]+:)?href\b[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?href>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val RESOURCETYPE_RE = Regex(
            """<(?:[a-zA-Z0-9_-]+:)?resourcetype\b[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?resourcetype>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val COLLECTION_RE = Regex(
            """<(?:[a-zA-Z0-9_-]+:)?collection\b""",
            RegexOption.IGNORE_CASE,
        )
        private val CONTENT_LENGTH_RE = Regex(
            """<(?:[a-zA-Z0-9_-]+:)?getcontentlength\b[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?getcontentlength>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val CONTENT_TYPE_RE = Regex(
            """<(?:[a-zA-Z0-9_-]+:)?getcontenttype\b[^>]*>(.*?)</(?:[a-zA-Z0-9_-]+:)?getcontenttype>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val NUMERIC_ENTITY_RE = Regex("""&#(x?[0-9a-fA-F]+);""")

        internal fun parseMultistatus(xml: String): List<DavEntry> =
            RESPONSE_RE.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val rawHref = HREF_RE.find(block)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
                val href = decodeXmlEntities(rawHref)
                val resourceType = RESOURCETYPE_RE.find(block)?.groupValues?.get(1).orEmpty()
                val isDir = COLLECTION_RE.containsMatchIn(resourceType) || href.endsWith("/")
                val size = CONTENT_LENGTH_RE.find(block)?.groupValues?.get(1)?.trim()?.toLongOrNull() ?: 0L
                val contentType = CONTENT_TYPE_RE.find(block)?.groupValues?.get(1)?.trim()?.let(::decodeXmlEntities)?.ifEmpty { null }
                DavEntry(href = href, isDirectory = isDir, sizeBytes = size, contentType = contentType)
            }.toList()

        internal fun decodeXmlEntities(raw: String): String {
            val basic = raw
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
            return NUMERIC_ENTITY_RE.replace(basic) { m ->
                val spec = m.groupValues[1]
                val code = if (spec.startsWith("x", ignoreCase = true)) {
                    spec.substring(1).toIntOrNull(16)
                } else {
                    spec.toIntOrNull(10)
                }
                code?.toChar()?.toString() ?: m.value
            }
        }

        internal fun percentDecode(input: String): String {
            if ('%' !in input) return input
            val src = input.encodeToByteArray()
            val out = ByteArray(src.size)
            var outLen = 0
            var i = 0
            while (i < src.size) {
                val b = src[i]
                if (b == '%'.code.toByte() && i + 2 < src.size) {
                    val hi = hexVal((src[i + 1].toInt() and 0xFF).toChar())
                    val lo = hexVal((src[i + 2].toInt() and 0xFF).toChar())
                    if (hi >= 0 && lo >= 0) {
                        out[outLen++] = ((hi shl 4) or lo).toByte()
                        i += 3
                        continue
                    }
                }
                out[outLen++] = b
                i++
            }
            return out.decodeToString(0, outLen)
        }

        private fun hexVal(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        private fun extractBasePath(url: String): String {
            val raw = runCatching { Url(url).encodedPath }.getOrDefault("")
            val decoded = percentDecode(raw).replace('\\', '/').trimEnd('/')
            return if (decoded == "/") "" else decoded
        }

        fun factory(http: HttpClient): ProviderFactory =
            ProviderFactory { config, auth -> WebDavProvider(http, config, auth) }
    }
}
