package dev.filippo.groove.downloads

import dev.filippo.groove.platform.md5Hex
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.subsonic.SearchResult
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.ArtistDetail
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.AlbumDetail
import dev.filippo.groove.subsonic.PlaylistDetail
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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

/** Filesystem-safe, collision-free stem for canonical or bare item IDs. */
internal fun safeFileStem(id: String): String {
    val simple = id.isNotEmpty() && id.length <= 120 && !id.startsWith("cid_") &&
        id.all { it.isLetterOrDigit() || it == '-' || it == '_' }
    return if (simple) id else "cid_${md5Hex(id)}"
}

internal fun trackFileName(songId: String, suffix: String?): String {
    val ext = suffix?.filter { it.isLetterOrDigit() }?.ifEmpty { null } ?: "audio"
    return "${safeFileStem(songId)}.$ext"
}

/** Rejects Subsonic HTTP 200 JSON error bodies and reverse-proxy HTML/XML error pages before caching them as audio. */
internal fun isRejectedAudioContentType(contentType: String?): Boolean {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return mime.startsWith("application/json") ||
        mime.startsWith("text/") ||
        mime.startsWith("application/xml") ||
        mime.startsWith("application/xhtml")
}

/** Derives a real audio extension from Content-Type when song.suffix is missing (required by Apple AVFoundation). */
internal fun audioExtensionFromContentType(contentType: String?): String? =
    when (contentType?.substringBefore(';')?.trim()?.lowercase()) {
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/mp4", "audio/x-m4a", "audio/m4a", "audio/aac" -> "m4a"
        "audio/ogg", "application/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
        "audio/aiff", "audio/x-aiff" -> "aiff"
        "audio/webm" -> "webm"
        else -> null
    }

/** Verifies an on-disk cached track exists, is non-empty, and does not start with a JSON/HTML/XML error payload. */
internal fun isValidAudioFile(path: Path): Boolean {
    val size = SystemFileSystem.metadataOrNull(path)?.size ?: return false
    if (size <= 0L) return false
    return runCatching {
        SystemFileSystem.source(path).buffered().use { src ->
            val buf = ByteArray(minOf(size, 64L).toInt())
            val n = src.readAtMostTo(buf)
            val first = (0 until n).map { buf[it].toInt().toChar() }.firstOrNull { !it.isWhitespace() } ?: return@use false
            first != '{' && first != '<'
        }
    }.getOrDefault(false)
}

/** A file:// URI for an absolute path, with forward slashes and spaces and other specials percent-encoded. */
internal fun fileUri(path: String): String {
    val unix = path.replace('\\', '/').let { if (it.startsWith("/")) it else "/$it" }
    val safe = "-._~/:"
    return "file://" + unix.encodeToByteArray().joinToString("") { b ->
        val c = (b.toInt() and 0xFF).toChar()
        if (c.isLetterOrDigit() && c.code < 128 || c in safe) c.toString() else "%" + (b.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
    }
}

/** An album or playlist saved for offline listening. */
@Serializable
data class DownloadedCollection(
    val id: String,
    /** "album" or "playlist". */
    val kind: String,
    val name: String,
    val artist: String? = null,
    val artistId: String? = null,
    val coverArt: String? = null,
    val songIds: List<String> = emptyList(),
    val addedAt: Long = 0,
    /** Kept as far as it got; nothing more is fetched until resumed. */
    val paused: Boolean = false,
) {
    val isAlbum: Boolean get() = kind == KIND_ALBUM

    companion object {
        const val KIND_ALBUM = "album"
        const val KIND_PLAYLIST = "playlist"
    }
}

/** Songs of a collection still being fetched. */
data class DownloadProgress(val done: Int, val total: Int, val failed: Int, val paused: Boolean = false)

data class DownloadsState(
    val collections: List<DownloadedCollection> = emptyList(),
    /** By collection id, only while it has songs left to fetch. */
    val progress: Map<String, DownloadProgress> = emptyMap(),
    /** Song ids with a complete file on disk. */
    val songIds: Set<String> = emptySet(),
    val bytes: Long = 0,
    /** Songs of saved collections, downloaded or not. */
    val wanted: Set<String> = emptySet(),
    /** Fraction received of each song being downloaded right now. */
    val active: Map<String, Float> = emptyMap(),
    /** Downloads are held because the connection is metered and Wi-Fi only is on. */
    val waitingForWifi: Boolean = false,
    /** Recently played songs kept in the rolling cache. */
    val cached: Set<String> = emptySet(),
    val cacheBytes: Long = 0,
) {
    /** Plays without a connection: downloaded or cached. */
    fun playable(id: String): Boolean = id in songIds || id in cached

    fun collection(id: String): DownloadedCollection? = collections.firstOrNull { it.id == id }
    fun isSaved(id: String): Boolean = collections.any { it.id == id }
    fun hasSong(id: String): Boolean = id in songIds
    /** Waiting to be downloaded (or in progress) as part of a saved collection. */
    fun isPending(id: String): Boolean = id in wanted && id !in songIds
    /** 0–1 while the song is downloading, otherwise -1. */
    fun songFraction(id: String): Float = active[id] ?: -1f

    /** Overall 0–1 for a collection, counting partly received songs. */
    fun fraction(collectionId: String): Float {
        val c = collection(collectionId) ?: return 0f
        if (c.songIds.isEmpty()) return 1f
        val done = c.songIds.count { it in songIds } + c.songIds.sumOf { (active[it] ?: 0f).toDouble() }.toFloat()
        return (done / c.songIds.size).coerceIn(0f, 1f)
    }
}

@Serializable
private data class Index(
    val collections: List<DownloadedCollection> = emptyList(),
    val songs: Map<String, Song> = emptyMap(),
    /** Song id to file name inside the tracks folder. */
    val files: Map<String, String> = emptyMap(),
)

/** Saves albums and playlists as original files in a folder the app gives it, and plays them from there. */
class Downloads internal constructor(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val client: () -> SubsonicClient?,
    private val resolveDownload: ((String) -> Pair<String, Map<String, String>>?)?,
    private val resolveCover: ((coverArt: String, serverId: String?, size: Int) -> Pair<String, Map<String, String>>?)?,
) {
    internal constructor(
        http: HttpClient,
        scope: CoroutineScope,
        client: () -> SubsonicClient?,
    ) : this(http, scope, client, null, null)
    private data class CoverRef(val coverArt: String, val serverId: String?)

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var dir: Path? = null
    private var index = Index()
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val queued = mutableSetOf<String>()
    private var workers: List<Job> = emptyList()
    private val failed = mutableSetOf<String>()
    /** File sizes by song id, so publishing doesn't stat every file. */
    private val sizes = mutableMapOf<String, Long>()

    private val allowed = MutableStateFlow(true)
    /** Cover and artist picture files saved under covers/, by file name. */
    private var covers: Set<String> = emptySet()
    private var coverJob: Job? = null

    private val _state = MutableStateFlow(DownloadsState())
    val state: StateFlow<DownloadsState> = _state.asStateFlow()

    internal val cache = SongCache(http, scope, client, { it in index.files }, resolveDownload) { ids, bytes ->
        _state.update { it.copy(cached = ids, cacheBytes = bytes) }
    }

    /** Recently played songs on disk, most recent first. */
    fun cachedSongs(): List<Song> = cache.songs()

    fun clearCache() = cache.clear()

    /** Called once at startup, before resuming playback, with a writable folder; loads what was saved and resumes unfinished songs. */
    fun enable(directory: String) {
        if (dir != null) return
        val base = Path(directory)
        dir = base
        // Read synchronously so a resumed queue already plays from disk.
        runCatching {
            SystemFileSystem.createDirectories(Path(base, "tracks"))
            val file = Path(base, "index.json")
            if (SystemFileSystem.exists(file)) index = json.decodeFromString<Index>(SystemFileSystem.source(file).buffered().use { it.readString() })
        }
        // Half-written files from a download cut off by quitting.
        for (folder in listOf("tracks", "covers")) runCatching {
            SystemFileSystem.list(Path(base, folder)).filter { it.name.endsWith(".part") }.forEach { SystemFileSystem.delete(it, mustExist = false) }
        }
        // Drops missing or poisoned (JSON/HTML error payload) track files from prior runs.
        val invalidTracks = index.files.filterValues { !isValidAudioFile(Path(base, "tracks", it)) }
        invalidTracks.values.forEach { runCatching { SystemFileSystem.delete(Path(base, "tracks", it), mustExist = false) } }
        index = index.copy(files = index.files - invalidTracks.keys)
        index.files.forEach { (id, name) -> sizes[id] = SystemFileSystem.metadataOrNull(Path(base, "tracks", name))?.size ?: 0 }
        covers = runCatching { SystemFileSystem.list(Path(base, "covers")).map { it.name }.filterNot { it.endsWith(".part") }.toSet() }.getOrDefault(emptySet())
        publish()
        workers = List(2) { scope.launch { work() } }
        cache.enable(Path(base, "cache"))
        index.collections.forEach { enqueueMissing(it) }
        syncCovers()
    }

    /** Saved copy of a cover or artist picture, or null to load it from the server. */
    fun coverPath(coverArt: String?): String? = coverPath(coverArt, null)

    fun coverPath(coverArt: String?, serverId: String?): String? {
        val base = dir ?: return null
        val key = coverArt?.takeIf { it.isNotEmpty() }?.let { coverKey(it, serverId) } ?: return null
        val name = coverFile(key).takeIf { it in covers } ?: return null
        return Path(base, "covers", name).toString()
    }

    /** Writes pre-generated artwork bytes (used by `--demo` mode) into the local covers directory. */
    fun seedCover(coverArt: String, serverId: String?, bytes: ByteArray) {
        val base = dir ?: return
        if (coverArt.isEmpty() || bytes.isEmpty()) return
        val name = coverFile(coverKey(coverArt, serverId))
        runCatching {
            val coversDir = Path(base, "covers")
            SystemFileSystem.createDirectories(coversDir)
            val dest = Path(coversDir, name)
            SystemFileSystem.sink(dest).buffered().use { it.write(bytes) }
            covers = covers + name
        }
    }

    private fun coverKey(coverArt: String, serverId: String?): String =
        if (!serverId.isNullOrEmpty() && CanonicalId.parse(coverArt) == null) CanonicalId(serverId, coverArt).encode() else coverArt

    private fun coverFile(coverKey: String): String {
        val simple = coverKey.isNotEmpty() && coverKey.length <= 120 && !coverKey.startsWith("cid_") &&
            coverKey.all { it.isLetterOrDigit() || it in "._-" }
        return if (simple) coverKey else "cid_${md5Hex(coverKey)}"
    }

    /** Covers of saved collections and their songs' albums, plus album artists' pictures. */
    private fun wantedCovers(): Set<CoverRef> = buildSet {
        index.collections.forEach { c -> c.coverArt?.let { add(CoverRef(it, CanonicalId.parse(c.id)?.serverId)) } }
        index.songs.values.forEach { s -> s.coverArt?.let { add(CoverRef(it, CanonicalId.parse(s.id)?.serverId)) } }
        artists().forEach { a -> a.coverArt?.let { add(CoverRef(it, CanonicalId.parse(a.id)?.serverId)) } }
    }

    /** Fetches missing covers one at a time so they show offline. */
    private fun syncCovers() {
        if (coverJob?.isActive == true || !allowed.value) return
        val base = dir ?: return
        coverJob = scope.launch(Dispatchers.Default) {
            runCatching { SystemFileSystem.createDirectories(Path(base, "covers")) }
            for (ref in wantedCovers()) {
                val name = coverFile(coverKey(ref.coverArt, ref.serverId))
                if (name in covers || !allowed.value) continue
                val target = resolveCover?.invoke(ref.coverArt, ref.serverId, 600)
                    ?: client()?.let { c -> c.coverUrl(ref.coverArt, 600)?.let { it to c.credentials.headers } }
                    ?: continue
                runCatching {
                    http.prepareGet(target.first) { target.second.forEach { (k, v) -> header(k, v) } }.execute { response ->
                        val type = response.headers["Content-Type"].orEmpty()
                        if (!response.status.isSuccess() || !type.startsWith("image")) return@execute
                        val bytes = response.bodyAsChannel().readBuffer()
                        val tmp = Path(base, "covers", "$name.part")
                        SystemFileSystem.sink(tmp).buffered().use { it.transferFrom(bytes) }
                        SystemFileSystem.atomicMove(tmp, Path(base, "covers", name))
                        covers = covers + name
                    }
                }
            }
        }
    }

    /** A playable file URL for a downloaded song, or null to stream it. */
    fun localUrl(songId: String): String? {
        val base = dir ?: return null
        val name = index.files[songId] ?: return cache.localUrl(songId)
        return fileUri(Path(base, "tracks", name).toString())
    }

    /** Songs of a saved collection in order, from the stored copy (works offline). */
    fun songs(collectionId: String): List<Song> {
        val c = index.collections.firstOrNull { it.id == collectionId } ?: return emptyList()
        return c.songIds.mapNotNull { index.songs[it] }
    }

    /** Every song with a file on disk, newest collections first. */
    fun allSongs(): List<Song> = index.collections.sortedByDescending { it.addedAt }
        .flatMap { it.songIds }.distinct().filter { it in index.files }.mapNotNull { index.songs[it] }

    /** A saved album, or one with songs downloaded through playlists, rebuilt from the stored copy. */
    fun album(id: String): AlbumDetail? {
        index.collections.firstOrNull { it.id == id && it.isAlbum }?.let {
            return AlbumDetail(it.id, it.name, it.artist, it.artistId, it.coverArt, song = songs(id))
        }
        val songs = downloadedSongs().filter { it.albumId == id }.ifEmpty { return null }
            .sortedWith(compareBy({ it.discNumber ?: 1 }, { it.track ?: 0 }))
        val a = albumOf(id, songs)
        return AlbumDetail(a.id, a.name, a.artist, a.artistId, a.coverArt, a.year, songs)
    }

    /** Albums saved whole (even before their songs arrive) or with any song downloaded, by name. */
    fun albums(): List<Album> {
        val result = linkedMapOf<String, Album>()
        index.collections.filter { it.isAlbum }.forEach { result[it.id] = Album(it.id, it.name, it.artist, it.artistId, it.coverArt, it.songIds.size) }
        downloadedSongs().filter { it.albumId != null }.groupBy { it.albumId!! }.forEach { (id, songs) ->
            if (id !in result) result[id] = albumOf(id, songs)
        }
        return result.values.sortedBy { it.name.lowercase() }
    }

    /** Album artists of [albums], by name; pictures use Navidrome's artist cover id. */
    fun artists(): List<Artist> = albums().filter { it.artistId != null }.groupBy { it.artistId!! }
        .map { (id, albums) ->
            val remoteId = CanonicalId.parse(id)?.remoteId ?: id
            Artist(id, albums.first().artist ?: "Unknown artist", albums.size, "ar-$remoteId")
        }
        .sortedBy { it.name.lowercase() }

    fun artist(id: String): ArtistDetail? {
        val albums = albums().filter { it.artistId == id }.ifEmpty { return null }
        val remoteId = CanonicalId.parse(id)?.remoteId ?: id
        return ArtistDetail(id, albums.first().artist ?: "Unknown artist", "ar-$remoteId", albums.size, albums)
    }

    /** Saved playlists, newest first. */
    fun playlists(): List<Playlist> = index.collections.filter { !it.isAlbum }.sortedByDescending { it.addedAt }
        .map { Playlist(it.id, it.name, it.songIds.size, it.coverArt) }

    /** Search of downloaded songs, albums and artists; every word must match. */
    fun search(query: String): SearchResult {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return SearchResult()
        fun matches(vararg fields: String?) = fields.filterNotNull().joinToString(" ").lowercase().let { text -> words.all { it in text } }
        return SearchResult(
            artist = artists().filter { matches(it.name) },
            album = albums().filter { matches(it.name, it.artist) },
            song = (downloadedSongs() + cache.songs()).distinctBy { it.id }.filter { matches(it.title, it.artist, it.album) }.sortedBy { it.title.lowercase() },
        )
    }

    private fun downloadedSongs(): List<Song> = index.files.keys.mapNotNull { index.songs[it] }

    private fun albumOf(id: String, songs: List<Song>): Album {
        val s = songs.first()
        val albumArtist = s.displayAlbumArtist ?: s.artist
        // A track's own artist id only stands for the album artist when the names match.
        val artistId = s.artistId.takeIf { s.displayAlbumArtist == null || s.displayAlbumArtist == s.artist }
        return Album(id, s.album ?: "Unknown album", albumArtist, artistId, s.coverArt, songs.size, s.year)
    }

    fun playlist(id: String): PlaylistDetail? = index.collections.firstOrNull { it.id == id && !it.isAlbum }?.let {
        PlaylistDetail(it.id, it.name, it.coverArt, songs(id))
    }

    fun saveAlbum(album: AlbumDetail) = save(
        DownloadedCollection(album.id, DownloadedCollection.KIND_ALBUM, album.name, album.artist, album.artistId, album.coverArt, album.song.map { it.id }, now()),
        album.song,
    )

    fun savePlaylist(playlist: PlaylistDetail) = save(
        DownloadedCollection(playlist.id, DownloadedCollection.KIND_PLAYLIST, playlist.name, coverArt = playlist.coverArt, songIds = playlist.entry.map { it.id }, addedAt = now()),
        playlist.entry,
    )

    /** Brings a saved album up to date with fresh data (no-op when it isn't saved or nothing changed). */
    fun syncAlbum(album: AlbumDetail) {
        val old = index.collections.firstOrNull { it.id == album.id } ?: return
        if (old.songIds == album.song.map { it.id } && old.name == album.name && old.coverArt == album.coverArt) return
        saveAlbum(album)
    }

    /** Same for a saved playlist: new songs are fetched, removed ones deleted. */
    fun syncPlaylist(playlist: PlaylistDetail) {
        val old = index.collections.firstOrNull { it.id == playlist.id } ?: return
        if (old.songIds == playlist.entry.map { it.id } && old.name == playlist.name && old.coverArt == playlist.coverArt) return
        savePlaylist(playlist)
    }

    private fun save(collection: DownloadedCollection, songs: List<Song>) {
        scope.launch {
            lock.withLock {
                val existing = index.collections.firstOrNull { it.id == collection.id }
                val kept = collection.copy(addedAt = existing?.addedAt ?: collection.addedAt, paused = existing?.paused ?: false)
                index = index.copy(
                    collections = index.collections.filter { it.id != collection.id } + kept,
                    songs = index.songs + songs.associateBy { it.id },
                )
                prune()
                write()
            }
            publish()
            enqueueMissing(collection)
            syncCovers()
        }
    }

    fun remove(collectionId: String) {
        scope.launch {
            lock.withLock {
                index = index.copy(collections = index.collections.filter { it.id != collectionId })
                prune()
                write()
            }
            publish()
        }
    }

    fun removeAll() {
        scope.launch {
            lock.withLock {
                index = index.copy(collections = emptyList())
                prune()
                write()
            }
            publish()
        }
    }

    private fun enqueueMissing(collection: DownloadedCollection) {
        if (collection.paused) return publish()
        collection.songIds.filter { it !in index.files && queued.add(it) }.forEach { queue.trySend(it) }
        publish()
    }

    /** False holds new and in-flight songs (Wi-Fi only on a metered connection); true picks them up again. */
    fun setAllowed(value: Boolean, forWifi: Boolean = !value) {
        _state.update { it.copy(waitingForWifi = forWifi) }
        if (allowed.value == value) return
        allowed.value = value
        if (value) {
            index.collections.forEach { enqueueMissing(it) }
            syncCovers()
        }
    }

    private suspend fun work() {
        for (songId in queue) {
            allowed.first { it }
            val result = runCatching { fetch(songId) }
            val ok = result.isSuccess || result.exceptionOrNull() is Paused
            queued.remove(songId)
            // Allowed again before this one noticed it had stopped.
            if (result.exceptionOrNull() is Paused && allowed.value && wantedNow(songId) && songId !in index.files && queued.add(songId)) queue.trySend(songId)
            setActive(songId, null)
            if (!ok) failed += songId
            publish()
        }
    }

    private suspend fun fetch(songId: String) {
        val base = dir ?: return
        // Skips songs whose collection was removed while they waited.
        if (!wantedNow(songId) || songId in index.files) return
        val target = resolveDownload?.invoke(songId)
            ?: client()?.let { it.downloadUrl(songId) to it.credentials.headers }
            ?: error("Not signed in")
        val song = index.songs[songId]
        var name = trackFileName(songId, song?.suffix)
        val part = Path(base, "tracks", "$name.part")
        withContext(Dispatchers.Default) {
            try {
                http.prepareGet(target.first) {
                    target.second.forEach { (k, v) -> header(k, v) }
                }.execute { response ->
                    if (!response.status.isSuccess()) error("HTTP ${response.status.value}")
                    val ct = response.headers["Content-Type"]
                    if (isRejectedAudioContentType(ct)) error("Server returned $ct instead of audio")
                    if (song?.suffix.isNullOrBlank()) {
                        audioExtensionFromContentType(ct)?.let { ext -> name = trackFileName(songId, ext) }
                    }
                    val body = response.bodyAsChannel()
                    val total = response.headers["Content-Length"]?.toLongOrNull() ?: 0L
                    var received = 0L
                    var reported = 0L
                    setActive(songId, 0f)
                    SystemFileSystem.sink(part).buffered().use { sink ->
                        while (!body.isClosedForRead) {
                            // Stops mid-song when its collections were paused or removed.
                            if (!wantedNow(songId) || !allowed.value) throw Paused()
                            val chunk = body.readBuffer(64 * 1024)
                            received += chunk.size
                            sink.transferFrom(chunk)
                            // Reports about every 2% so the UI isn't flooded.
                            if (total > 0 && received - reported > total / 50) {
                                reported = received
                                setActive(songId, received.toFloat() / total)
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                runCatching { SystemFileSystem.delete(part, mustExist = false) }
                throw e
            }
            SystemFileSystem.atomicMove(part, Path(base, "tracks", name))
            sizes[songId] = SystemFileSystem.metadataOrNull(Path(base, "tracks", name))?.size ?: 0
        }
        failed -= songId
        lock.withLock {
            index = index.copy(files = index.files + (songId to name))
            // The collection may have gone while this song downloaded.
            prune()
            write()
        }
    }

    /** Deletes files and song records no saved collection refers to. Call with [lock] held. */
    private suspend fun prune() {
        val base = dir ?: return
        val wanted = index.collections.flatMap { it.songIds }.toSet()
        val stale = index.files.filterKeys { it !in wanted }
        withContext(Dispatchers.Default) {
            stale.values.forEach { runCatching { SystemFileSystem.delete(Path(base, "tracks", it), mustExist = false) } }
        }
        stale.keys.forEach { sizes.remove(it) }
        index = index.copy(files = index.files - stale.keys, songs = index.songs.filterKeys { it in wanted })
        val keep = wantedCovers().map { coverFile(coverKey(it.coverArt, it.serverId)) }.toSet()
        val unused = covers.filter { it !in keep }
        withContext(Dispatchers.Default) { unused.forEach { runCatching { SystemFileSystem.delete(Path(base, "covers", it), mustExist = false) } } }
        covers = covers - unused.toSet()
    }

    private suspend fun write() {
        val base = dir ?: return
        val text = json.encodeToString(Index.serializer(), index)
        withContext(Dispatchers.Default) {
            val tmp = Path(base, "index.json.tmp")
            SystemFileSystem.sink(tmp).buffered().use { it.writeString(text) }
            SystemFileSystem.atomicMove(tmp, Path(base, "index.json"))
        }
    }

    private fun setActive(songId: String, fraction: Float?) {
        _state.update { if (fraction == null) it.copy(active = it.active - songId) else it.copy(active = it.active + (songId to fraction)) }
    }

    private fun publish() {
        val files = index.files
        val progress = index.collections.mapNotNull { c ->
            val left = c.songIds.count { it !in files }
            if (left == 0) null else c.id to DownloadProgress(c.songIds.size - left, c.songIds.size, c.songIds.count { it in failed }, c.paused)
        }.toMap()
        val wanted = index.collections.flatMapTo(mutableSetOf()) { it.songIds }
        _state.update { it.copy(collections = index.collections.sortedByDescending { c -> c.addedAt }, progress = progress, songIds = files.keys, bytes = sizes.values.sum(), wanted = wanted) }
    }

    /** Retries songs that failed, e.g. after coming back online. */
    fun pause(collectionId: String) = setPaused({ it.id == collectionId }, true)
    fun resume(collectionId: String) = setPaused({ it.id == collectionId }, false)
    fun pauseAll() = setPaused({ true }, true)
    fun resumeAll() = setPaused({ true }, false)

    private fun setPaused(match: (DownloadedCollection) -> Boolean, paused: Boolean) {
        scope.launch {
            lock.withLock {
                index = index.copy(collections = index.collections.map { if (match(it)) it.copy(paused = paused) else it })
                write()
            }
            if (!paused) index.collections.filter(match).forEach { failed.removeAll(it.songIds.toSet()) }
            index.collections.forEach { enqueueMissing(it) }
            publish()
        }
    }

    /** Some saved collection that isn't paused still needs this song. */
    private fun wantedNow(songId: String) = index.collections.any { !it.paused && songId in it.songIds }

    private class Paused : Exception()

    fun retry() {
        cache.retry()
        failed.clear()
        index.collections.forEach { enqueueMissing(it) }
        syncCovers()
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
