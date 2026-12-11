package dev.filippo.groove.player

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@Serializable
internal data class SavedQueue(val songs: List<Song>, val index: Int, val positionMs: Long, val savedAtMs: Long, val changedBy: String? = null)

/** Keeps the queue and position on disk and on the server so playback can resume after a restart. */
@OptIn(ExperimentalTime::class)
internal class QueueMemory(
    private val store: KeyValueStore,
    private val player: PlayerController,
    private val client: () -> SubsonicClient?,
    private val scope: CoroutineScope,
    private val isLocalOnlySong: (String) -> Boolean = { false },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var active = false
    private var restoreJob: Job? = null
    private var watchJob: Job? = null
    private var lastId: String? = null
    private var lastPlaying = false
    private var lastLocal = 0L
    private var lastRemote = 0L
    private var pushedIds: List<String>? = null

    /** Whether this device may overwrite the server queue (false while another device holds the session). */
    var canPush: () -> Boolean = { true }

    /** Set to check, while playing, that nobody else saved the queue meanwhile; called instead of saving when someone did. */
    var onTakenOver: ((SavedQueue) -> Unit)? = null
    private var playingAtLastPush = false
    private var yielded = false

    private val _queueRev = MutableStateFlow(0L)
    /** Time of the last server save whose song list differed from the one before. */
    val queueRev: StateFlow<Long> = _queueRev.asStateFlow()

    /** Loads the newer of the local and server copies, paused, then starts recording changes. */
    fun restore() {
        restoreJob?.cancel()
        active = false
        restoreJob = scope.launch {
            val local = readLocal()
            if (local != null && player.state.value.queue.isEmpty()) apply(local)
            val remote = runCatching { client()?.playQueue() }.getOrNull()
            val s = player.state.value
            val untouched = !s.playing && s.current?.id == local?.let { it.songs.getOrNull(it.index)?.id }
            // The server copy only wins when another client saved it after our last local save.
            if (remote != null && untouched && !isOurs(remote) && remote.savedAtMs > (local?.savedAtMs ?: 0)) {
                apply(remote)
                adopt(remote)
            }
            active = true
            if (watchJob == null) watchJob = scope.launch {
                launch { player.state.collect { record(it) } }
                player.userActions.collect {
                    delay(300)
                    saveBoth()
                }
            }
        }
    }

    fun stop() {
        restoreJob?.cancel()
        active = false
    }

    /** Saves to disk and waits (briefly) for the server copy, e.g. when the app quits. */
    suspend fun saveNow() {
        val s = player.state.value
        val c = client()
        val current = s.current ?: return
        if (!active) return
        saveLocal(s, now())
        if (c != null && canPush()) withTimeoutOrNull(2_000) { runCatching { push(c, s, current.id) } }
    }

    /** Saves the paused queue at [positionMs] for another device to continue, then stops saving until playback resumes here. */
    suspend fun handOver(positionMs: Long) {
        val s = player.state.value.copy(positionMs = positionMs)
        s.current ?: return
        val c = client() ?: return
        saveLocal(s, now())
        val (ids, targetId, targetPos) = remoteWindow(s) ?: return
        pushLock.withLock {
            c.savePlayQueue(ids, targetId, targetPos)
            store.write(PUSHED, "$targetId@$targetPos")
            if (ids != pushedIds) {
                pushedIds = ids
                _queueRev.value = now()
            }
            yielded = true
            playingAtLastPush = false
        }
    }

    /** This device just took the session over deliberately, so its next save mustn't read as someone else's. */
    fun tookOver() {
        yielded = false
        playingAtLastPush = false
    }

    private fun saveBoth() {
        val s = player.state.value
        if (!active || s.current == null) return
        val now = now()
        saveLocal(s, now)
        saveRemote(s, now)
    }

    private fun apply(q: SavedQueue) {
        if (q.songs.isEmpty()) return
        val index = q.index.coerceIn(q.songs.indices)
        lastId = q.songs[index].id
        val duration = q.songs[index].duration * 1000L
        val position = if (duration > 0 && q.positionMs >= duration - 2_000) 0 else q.positionMs
        player.load(q.songs, index, position, play = false)
    }

    private fun record(s: PlaybackState) {
        val song = s.current
        if (!active || song == null) return
        val now = now()
        val changed = song.id != lastId || s.playing != lastPlaying
        if (changed || (s.playing && now - lastLocal >= 5_000)) saveLocal(s, now)
        if (changed || (s.playing && now - lastRemote >= 15_000)) saveRemote(s, now)
        lastId = song.id
        lastPlaying = s.playing
    }

    private fun saveLocal(s: PlaybackState, now: Long) {
        lastLocal = now
        store.write(KEY, json.encodeToString(SavedQueue.serializer(), SavedQueue(s.queue, s.index, s.positionMs, now)))
    }

    private fun saveRemote(s: PlaybackState, now: Long) {
        val c = client() ?: return
        val current = s.current ?: return
        if (!canPush()) return
        lastRemote = now
        scope.launch { runCatching { push(c, s, current.id) } }
    }

    /** Marks a copy loaded from the server as the one this device now continues from. */
    fun adopt(remote: SavedQueue) {
        store.write(PUSHED, signature(remote))
    }

    private val pushLock = Mutex()

    private suspend fun push(c: SubsonicClient, s: PlaybackState, currentId: String) = pushLock.withLock {
        if (yielded) {
            if (!s.playing) return@withLock
            yielded = false
            playingAtLastPush = false
        }
        val check = onTakenOver
        if (check != null && playingAtLastPush && s.playing) {
            val remote = runCatching { c.playQueue() }.getOrNull()
            if (remote != null && store.read(PUSHED) != null && !isOurs(remote)) {
                yielded = true
                playingAtLastPush = false
                check(remote)
                return@withLock
            }
        }
        playingAtLastPush = s.playing
        // Keeps the request URL short for very long queues and drops device-local tracks.
        val (ids, targetId, targetPos) = remoteWindow(s) ?: return@withLock
        c.savePlayQueue(ids, targetId, targetPos)
        store.write(PUSHED, "$targetId@$targetPos")
        if (ids != pushedIds) {
            pushedIds = ids
            _queueRev.value = now()
        }
    }

    private fun remoteWindow(s: PlaybackState): Triple<List<String>, String, Long>? {
        val current = s.current ?: return null
        val remoteSongs = s.queue.filterNot { isLocalOnlySong(it.id) }
        if (remoteSongs.isEmpty()) return null
        val currentIsLocal = isLocalOnlySong(current.id)
        val targetSong = if (!currentIsLocal) {
            current
        } else {
            s.queue.drop((s.index + 1).coerceAtLeast(0)).firstOrNull { !isLocalOnlySong(it.id) } ?: remoteSongs.first()
        }
        val targetIndex = remoteSongs.indexOfFirst { it.id == targetSong.id }.coerceAtLeast(0)
        val start = (targetIndex - 100).coerceAtLeast(0)
        val ids = remoteSongs.subList(start, minOf(remoteSongs.size, start + 300)).map { it.id }
        val targetPos = if (currentIsLocal) 0L else s.positionMs
        return Triple(ids, targetSong.id, targetPos)
    }

    /** Whether [remote] is the last copy this device saved. */
    fun isOurs(remote: SavedQueue): Boolean = store.read(PUSHED) == signature(remote)

    private fun signature(q: SavedQueue) = "${q.songs.getOrNull(q.index)?.id}@${q.positionMs}"

    private fun readLocal(): SavedQueue? =
        store.read(KEY)?.let { runCatching { json.decodeFromString(SavedQueue.serializer(), it) }.getOrNull() }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private companion object {
        const val KEY = "playQueue"
        const val PUSHED = "playQueuePushed"
    }
}
