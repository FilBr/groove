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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@Serializable
internal data class SavedQueue(val songs: List<Song>, val index: Int, val positionMs: Long, val savedAtMs: Long)

/** Keeps the queue and position on disk and on the server so playback can resume after a restart. */
@OptIn(ExperimentalTime::class)
internal class QueueMemory(
    private val store: KeyValueStore,
    private val player: PlayerController,
    private val client: () -> SubsonicClient?,
    private val scope: CoroutineScope,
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
            if (remote != null && untouched && !isOurs(remote) && remote.savedAtMs > (local?.savedAtMs ?: 0)) apply(remote)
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

    /** Saves the current queue to the server right away, e.g. before handing playback to another device. */
    suspend fun pushNow() {
        val s = player.state.value
        val current = s.current ?: return
        val c = client() ?: return
        saveLocal(s, now())
        push(c, s, current.id)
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

    private suspend fun push(c: SubsonicClient, s: PlaybackState, currentId: String) {
        // Keeps the request URL short for very long queues.
        val start = (s.index - 100).coerceAtLeast(0)
        val ids = s.queue.subList(start, minOf(s.queue.size, start + 300)).map { it.id }
        c.savePlayQueue(ids, currentId, s.positionMs)
        store.write(PUSHED, "$currentId@${s.positionMs}")
        if (ids != pushedIds) {
            pushedIds = ids
            _queueRev.value = now()
        }
    }

    private fun isOurs(remote: SavedQueue): Boolean =
        store.read(PUSHED) == "${remote.songs.getOrNull(remote.index)?.id}@${remote.positionMs}"

    private fun readLocal(): SavedQueue? =
        store.read(KEY)?.let { runCatching { json.decodeFromString(SavedQueue.serializer(), it) }.getOrNull() }

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private companion object {
        const val KEY = "playQueue"
        const val PUSHED = "playQueuePushed"
    }
}
