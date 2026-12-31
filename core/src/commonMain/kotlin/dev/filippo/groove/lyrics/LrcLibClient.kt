package dev.filippo.groove.lyrics

import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.subsonic.LyricLine
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Song
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class LrcLibRecord(
    val id: Long = 0,
    val trackName: String? = null,
    val artistName: String? = null,
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
)

/** Keyless LRCLIB fallback client with in-memory + disk positive/negative caching. */
class LrcLibClient(
    private val http: HttpClient,
    private val cache: ResponseCache? = null,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val memoryLock = Mutex()
    private val memory = LinkedHashMap<String, CachedResult>()

    private data class CachedResult(val lyrics: Lyrics?)

    /** Returns previously fetched lyrics without touching the network. */
    fun peek(song: Song): Lyrics? {
        val key = cacheKey(song) ?: return null
        val raw = cache?.read(key) ?: return null
        return decodeCached(raw)
    }

    /** Looks up synced or plain lyrics from LRCLIB, caching both hits and misses. */
    suspend fun fetch(song: Song): Lyrics? {
        val key = cacheKey(song) ?: return null
        memoryLock.withLock { memory[key] }?.let { return it.lyrics }
        cache?.read(key)?.let { raw ->
            val decoded = decodeCached(raw)
            remember(key, decoded)
            return decoded
        }

        val track = song.title.trim()
        val artist = (song.artist ?: song.artists.firstOrNull()?.name).orEmpty().trim()
        if (track.isEmpty() || artist.isEmpty()) return null

        val record = requestExact(track, artist, song.album?.trim(), song.duration)
            ?: requestSearch(track, artist, song.duration)

        if (record == null) {
            cache?.write(key, SENTINEL_NONE)
            remember(key, null)
            return null
        }

        val lyrics = toLyrics(record)
        if (lyrics == null) {
            cache?.write(key, SENTINEL_NONE)
            remember(key, null)
            return null
        }

        cache?.write(key, json.encodeToString(LrcLibRecord.serializer(), record))
        remember(key, lyrics)
        return lyrics
    }

    private suspend fun requestExact(track: String, artist: String, album: String?, durationSec: Int): LrcLibRecord? {
        val response = runCatching {
            http.get("$baseUrl/api/get") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("track_name", track)
                parameter("artist_name", artist)
                if (!album.isNullOrBlank()) parameter("album_name", album)
                if (durationSec > 0) parameter("duration", durationSec)
            }
        }.getOrNull() ?: return null
        if (response.status != HttpStatusCode.OK) return null
        return runCatching { json.decodeFromString<LrcLibRecord>(response.bodyAsText()) }.getOrNull()
    }

    private suspend fun requestSearch(track: String, artist: String, durationSec: Int): LrcLibRecord? {
        val response = runCatching {
            http.get("$baseUrl/api/search") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("track_name", track)
                parameter("artist_name", artist)
            }
        }.getOrNull() ?: return null
        if (response.status != HttpStatusCode.OK) return null
        val list = runCatching { json.decodeFromString<List<LrcLibRecord>>(response.bodyAsText()) }.getOrNull().orEmpty()
        if (list.isEmpty()) return null
        val filtered = if (durationSec > 0) {
            list.filter { rec ->
                val d = rec.duration ?: return@filter true
                kotlin.math.abs(d - durationSec) <= 6.0
            }
        } else {
            list
        }
        val candidates = filtered.ifEmpty { list }
        return candidates.firstOrNull { !it.syncedLyrics.isNullOrBlank() }
            ?: candidates.firstOrNull { !it.plainLyrics.isNullOrBlank() || it.instrumental }
    }

    private fun decodeCached(raw: String): Lyrics? {
        if (raw == SENTINEL_NONE) return null
        val rec = runCatching { json.decodeFromString<LrcLibRecord>(raw) }.getOrNull() ?: return null
        return toLyrics(rec)
    }

    private suspend fun remember(key: String, lyrics: Lyrics?) {
        memoryLock.withLock {
            memory[key] = CachedResult(lyrics)
            if (memory.size > MAX_MEMORY) memory.remove(memory.keys.first())
        }
    }

    private fun cacheKey(song: Song): String? {
        val title = normalize(song.title)
        val artist = normalize(song.artist ?: song.artists.firstOrNull()?.name.orEmpty())
        if (title.isEmpty() || artist.isEmpty()) return null
        return "lrclib:$artist|$title|${song.duration}"
    }

    private fun normalize(value: String): String =
        value.trim().lowercase().replace(Regex("\\s+"), " ")

    companion object {
        const val DEFAULT_BASE_URL = "https://lrclib.net"
        private const val USER_AGENT = "Groove/0.5.0 (https://github.com/FilBr/groove)"
        private const val SENTINEL_NONE = "__NONE__"
        private const val MAX_MEMORY = 256
        private val TIMESTAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
        private val OFFSET_TAG = Regex("""^\[offset:([+-]?\d+)]$""", RegexOption.IGNORE_CASE)

        private fun toLyrics(record: LrcLibRecord): Lyrics? {
            if (!record.syncedLyrics.isNullOrBlank()) {
                val parsed = parseLrc(record.syncedLyrics)
                if (parsed.isNotEmpty()) return Lyrics(synced = true, lines = parsed)
            }
            if (!record.plainLyrics.isNullOrBlank()) {
                val lines = record.plainLyrics.lines().map { LyricLine(0, it.trim()) }.filter { it.value.isNotEmpty() }
                if (lines.isNotEmpty()) return Lyrics(synced = false, lines = lines)
            }
            if (record.instrumental) return Lyrics(synced = false, lines = emptyList())
            return null
        }

        /** Parses standard LRC timestamps including multi-timestamp lines and optional `[offset:ms]`. */
        fun parseLrc(raw: String): List<LyricLine> {
            var offsetMs = 0L
            val parsed = mutableListOf<LyricLine>()
            for (line in raw.lines()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                OFFSET_TAG.matchEntire(trimmed)?.let { m ->
                    offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
                    continue
                }
                val matches = TIMESTAMP.findAll(trimmed).toList()
                if (matches.isEmpty()) continue
                val text = TIMESTAMP.replace(trimmed, "").trim()
                for (m in matches) {
                    val mins = m.groupValues[1].toLongOrNull() ?: continue
                    val secs = m.groupValues[2].toLongOrNull() ?: continue
                    val fracStr = m.groupValues[3]
                    val millis = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> fracStr.take(3).toLongOrNull() ?: 0L
                    }
                    val startMs = maxOf(0L, mins * 60_000L + secs * 1_000L + millis - offsetMs)
                    parsed += LyricLine(startMs, text)
                }
            }
            return parsed.sortedBy { it.start }
        }
    }
}
