package dev.filippo.groove.downloads

import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
private data class CachedSong(val file: String, val size: Long, val used: Long, val song: Song)

@Serializable
private data class CacheIndex(val songs: Map<String, CachedSong> = emptyMap())

/** Keeps the playing and upcoming songs on disk up to [limit] bytes, dropping the least recently played first. */
internal class SongCache(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val client: () -> SubsonicClient?,
    /** Whether a song already has a downloaded copy, so it isn't cached twice. */
    private val downloaded: (String) -> Boolean,
    private val resolveDownload: ((String) -> Pair<String, Map<String, String>>?)? = null,
    private val changed: (ids: Set<String>, bytes: Long) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var dir: Path? = null
    private var index = CacheIndex()
    private val failed = mutableSetOf<String>()
    private val targets = MutableStateFlow<List<Song>>(emptyList())
    private val allowed = MutableStateFlow(true)
    private val limitFlow = MutableStateFlow(0L)
    /** Bumped when a fetch ends so the worker looks again. */
    private val attempts = MutableStateFlow(0)

    var limit: Long
        get() = limitFlow.value
        set(value) {
            limitFlow.value = value
            scope.launch { lock.withLock { evict(); write() }; publish() }
        }

    fun enable(directory: Path) {
        if (dir != null) return
        dir = directory
        runCatching {
            SystemFileSystem.createDirectories(directory)
            val file = Path(directory, "index.json")
            if (SystemFileSystem.exists(file)) index = json.decodeFromString<CacheIndex>(SystemFileSystem.source(file).buffered().use { it.readString() })
        }
        // Drop missing, poisoned JSON/HTML error payloads, or extensionless .audio files that AVFoundation cannot open.
        val bad = index.songs.filterValues { entry ->
            val p = Path(directory, entry.file)
            entry.file.endsWith(".audio") || !isValidAudioFile(p)
        }
        bad.values.forEach { runCatching { SystemFileSystem.delete(Path(directory, it.file), mustExist = false) } }
        index = index.copy(songs = index.songs - bad.keys)
        if (bad.isNotEmpty()) scope.launch { lock.withLock { write() } }
        // Leftovers from fetches cut off by quitting.
        runCatching { SystemFileSystem.list(directory).filter { it.name.endsWith(".part") }.forEach { SystemFileSystem.delete(it, mustExist = false) } }
        publish()
        scope.launch { work() }
    }

    fun localUrl(songId: String): String? {
        val base = dir ?: return null
        val entry = index.songs[songId] ?: return null
        return fileUri(Path(base, entry.file).toString())
    }

    fun has(songId: String): Boolean = songId in index.songs

    /** Cached songs, most recently played first. */
    fun songs(): List<Song> = index.songs.values.sortedByDescending { it.used }.map { it.song }

    /** The playing song and the next few; the first counts as just played. [skipFirst] leaves it to streaming. */
    fun follow(window: List<Song>, skipFirst: Boolean) {
        window.firstOrNull()?.let { touch(it.id) }
        targets.value = if (skipFirst) window.drop(1) else window
    }

    fun setAllowed(value: Boolean) {
        if (value && !allowed.value) failed.clear()
        allowed.value = value
    }

    fun retry() {
        failed.clear()
        attempts.value++
    }

    fun clear() {
        scope.launch {
            lock.withLock {
                val base = dir ?: return@withLock
                withContext(Dispatchers.Default) { index.songs.values.forEach { runCatching { SystemFileSystem.delete(Path(base, it.file), mustExist = false) } } }
                index = CacheIndex()
                write()
            }
            publish()
        }
    }

    private fun touch(songId: String) {
        if (songId !in index.songs) return
        scope.launch {
            lock.withLock {
                index.songs[songId]?.let { index = index.copy(songs = index.songs + (songId to it.copy(used = now()))) }
                write()
            }
        }
    }

    private fun needed(song: Song) = song.id !in index.songs && song.id !in failed && !downloaded(song.id)

    private suspend fun work() {
        while (true) {
            val song = combine(targets, allowed, limitFlow, attempts) { list, ok, limit, _ ->
                if (!ok || limit <= 0 || dir == null) null else list.firstOrNull(::needed)
            }.filterNotNull().first()
            try {
                fetch(song)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Dropped) {
            } catch (_: Throwable) {
                failed += song.id
            }
            attempts.value++
        }
    }

    private suspend fun fetch(song: Song) {
        val base = dir ?: return
        val target = resolveDownload?.invoke(song.id)
            ?: client()?.let { it.downloadUrl(song.id) to it.credentials.headers }
            ?: throw Dropped()
        var name = trackFileName(song.id, song.suffix)
        val part = Path(base, "$name.part")
        withContext(Dispatchers.Default) {
            try {
                http.prepareGet(target.first) { target.second.forEach { (k, v) -> header(k, v) } }.execute { response ->
                    if (!response.status.isSuccess()) error("HTTP ${response.status.value}")
                    val ct = response.headers["Content-Type"]
                    if (isRejectedAudioContentType(ct)) error("Server returned $ct instead of audio")
                    if (song.suffix.isNullOrBlank()) {
                        audioExtensionFromContentType(ct)?.let { ext -> name = trackFileName(song.id, ext) }
                    }
                    val body = response.bodyAsChannel()
                    SystemFileSystem.sink(part).buffered().use { sink ->
                        while (!body.isClosedForRead) {
                            // Skipped past, went offline or the cache was turned off.
                            if (targets.value.none { it.id == song.id } || !allowed.value || limitFlow.value <= 0) throw Dropped()
                            sink.transferFrom(body.readBuffer(64 * 1024))
                        }
                    }
                }
                SystemFileSystem.atomicMove(part, Path(base, name))
            } catch (e: Throwable) {
                runCatching { SystemFileSystem.delete(part, mustExist = false) }
                throw e
            }
        }
        val size = SystemFileSystem.metadataOrNull(Path(base, name))?.size ?: 0
        lock.withLock {
            index = index.copy(songs = index.songs + (song.id to CachedSong(name, size, now(), song)))
            evict()
            write()
        }
        publish()
    }

    /** Drops the least recently played songs over the limit (never the ones being followed) and copies that were downloaded since. Call with [lock] held. */
    private suspend fun evict() {
        val base = dir ?: return
        val keep = targets.value.map { it.id }.toSet()
        val drop = mutableSetOf<String>()
        index.songs.keys.filterTo(drop) { downloaded(it) }
        var total = index.songs.filterKeys { it !in drop }.values.sumOf { it.size }
        for ((id, entry) in index.songs.entries.sortedBy { it.value.used }) {
            if (total <= limitFlow.value) break
            if (id in drop || id in keep) continue
            drop += id
            total -= entry.size
        }
        if (drop.isEmpty()) return
        withContext(Dispatchers.Default) { drop.forEach { id -> index.songs[id]?.let { runCatching { SystemFileSystem.delete(Path(base, it.file), mustExist = false) } } } }
        index = index.copy(songs = index.songs - drop)
    }

    private suspend fun write() {
        val base = dir ?: return
        val text = json.encodeToString(CacheIndex.serializer(), index)
        withContext(Dispatchers.Default) {
            val tmp = Path(base, "index.json.tmp")
            SystemFileSystem.sink(tmp).buffered().use { it.writeString(text) }
            SystemFileSystem.atomicMove(tmp, Path(base, "index.json"))
        }
    }

    private fun publish() = changed(index.songs.keys, index.songs.values.sumOf { it.size })

    private class Dropped : Exception()

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
