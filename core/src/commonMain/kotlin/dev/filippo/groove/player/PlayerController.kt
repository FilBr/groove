package dev.filippo.groove.player

import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlin.time.TimeSource

data class PlaybackState(
    val queue: List<Song> = emptyList(),
    val index: Int = -1,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = RepeatMode.OFF,
) {
    val current: Song? get() = queue.getOrNull(index)
}

/** Local playback on this device. Must be called from the main thread. */
class PlayerController(
    private val engine: AudioEngine,
    private val client: () -> SubsonicClient?,
    scope: CoroutineScope,
    /** A downloaded copy of the song, played instead of streaming. */
    private val localUrl: (String) -> String? = { null },
    /** Streaming quality cap applied to remote stream URLs (e.g. cellular bitrate cap). */
    private val streamQuality: () -> StreamQuality = { StreamQuality.ORIGINAL },
) {
    private val engineState = MutableStateFlow(EngineState())
    private val queue = MutableStateFlow<List<Song>>(emptyList())
    private val modes = MutableStateFlow(false to RepeatMode.OFF)
    /** The queue's order before shuffling, restored when shuffle is turned off. */
    private var unshuffled: List<Song>? = null
    /** Songs autoplay added; "Add to queue" goes in front of them. */
    private var radioIds = emptySet<String>()
    private val _userActions = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** Emits on explicit user/remote actions (load, seek, skip) so continuity can publish promptly. */
    val userActions = _userActions.asSharedFlow()

    val state: StateFlow<PlaybackState> = combine(queue, engineState, modes) { q, e, m ->
        PlaybackState(
            queue = q,
            index = e.index,
            positionMs = e.positionMs,
            durationMs = if (e.durationMs > 0) e.durationMs else (q.getOrNull(e.index)?.duration ?: 0) * 1000L,
            playing = e.playing,
            buffering = e.buffering,
            shuffle = m.first,
            repeat = m.second,
        )
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackState())

    val queueFlow: StateFlow<List<Song>> = queue.asStateFlow()

    private var stateMark = TimeSource.Monotonic.markNow()

    /** Position right now, extrapolated from the engine's last (periodic) report. */
    fun positionNow(): Long {
        val e = engineState.value
        val pos = if (e.playing && !e.buffering) e.positionMs + stateMark.elapsedNow().inWholeMilliseconds else e.positionMs
        return if (e.durationMs > 0) pos.coerceAtMost(e.durationMs) else pos
    }

    init {
        engine.setListener(object : EngineListener {
            override fun onStateChanged(state: EngineState) {
                engineState.value = state
                stateMark = TimeSource.Monotonic.markNow()
            }
        })
    }

    /** [original] is the unshuffled order when [songs] was already shuffled; it turns shuffle on. */
    fun load(songs: List<Song>, startIndex: Int = 0, positionMs: Long = 0, play: Boolean = true, original: List<Song>? = null) {
        val c = client() ?: return
        if (songs.isEmpty()) return
        queue.value = songs
        unshuffled = original
        radioIds = emptySet()
        if (original != null) modes.value = true to modes.value.second
        engine.setQueue(
            songs.map { item(c, it) },
            startIndex.coerceIn(songs.indices),
            positionMs,
            play,
        )
        _userActions.tryEmit(Unit)
    }

    fun append(songs: List<Song>, fromRadio: Boolean = false) {
        val c = client() ?: return
        if (songs.isEmpty()) return
        queue.value = queue.value + songs
        unshuffled = unshuffled?.plus(songs)
        radioIds = if (fromRadio) radioIds + songs.map { it.id } else radioIds - songs.map { it.id }.toSet()
        engine.addItems(songs.map { item(c, it) })
    }

    /** Like Spotify: after the songs already added this way, before autoplay's picks; the end of the queue otherwise. */
    fun enqueue(songs: List<Song>) {
        val c = client() ?: return
        if (songs.isEmpty()) return
        val s = state.value
        if (s.index !in s.queue.indices) return load(songs, 0, play = false)
        val at = (s.index + 1 until s.queue.size).firstOrNull { s.queue[it].id in radioIds }
        if (at == null) return append(songs).also { _userActions.tryEmit(Unit) }
        radioIds = radioIds - songs.map { it.id }.toSet()
        val q = s.queue.toMutableList().apply { addAll(at, songs) }
        queue.value = q
        unshuffled = unshuffled?.plus(songs)
        engine.replaceQueue(q.map { item(c, it) }, s.index)
        _userActions.tryEmit(Unit)
    }

    /** Right after the playing song. */
    fun playNext(songs: List<Song>) {
        val c = client() ?: return
        if (songs.isEmpty()) return
        val s = state.value
        if (s.index !in s.queue.indices) return load(songs, 0, play = false)
        radioIds = radioIds - songs.map { it.id }.toSet()
        val q = s.queue.toMutableList().apply { addAll(s.index + 1, songs) }
        queue.value = q
        unshuffled = unshuffled?.plus(songs)
        engine.replaceQueue(q.map { item(c, it) }, s.index)
        _userActions.tryEmit(Unit)
    }

    /** Moves an upcoming or earlier song; the playing one keeps playing. */
    fun move(from: Int, to: Int) {
        val c = client() ?: return
        val s = state.value
        if (from !in s.queue.indices || to !in s.queue.indices || from == to || from == s.index) return
        val q = s.queue.toMutableList().apply { add(to, removeAt(from)) }
        val index = when {
            from < s.index && to >= s.index -> s.index - 1
            from > s.index && to <= s.index -> s.index + 1
            else -> s.index
        }
        queue.value = q
        engine.replaceQueue(q.map { item(c, it) }, index)
        _userActions.tryEmit(Unit)
    }

    fun remove(at: Int) {
        val c = client() ?: return
        val s = state.value
        if (at !in s.queue.indices || at == s.index) return
        val removed = s.queue[at]
        val q = s.queue.toMutableList().apply { removeAt(at) }
        queue.value = q
        unshuffled = unshuffled?.let { o -> o.indexOf(removed).takeIf { it >= 0 }?.let { o.toMutableList().apply { removeAt(it) } } ?: o }
        engine.replaceQueue(q.map { item(c, it) }, if (at < s.index) s.index - 1 else s.index)
        _userActions.tryEmit(Unit)
    }

    private fun item(c: SubsonicClient, song: Song): EngineItem {
        val q = streamQuality()
        return EngineItem(
            id = song.id,
            url = localUrl(song.id) ?: c.streamUrl(song.id, q.maxBitRate, q.format),
            title = song.title,
            artist = song.artist,
            album = song.album,
            coverArt = song.coverArt,
            durationMs = song.duration * 1000L,
            suffix = song.suffix,
        )
    }

    /** Switches queued songs between streaming and their downloaded copy when [changed] songs were saved or removed. */
    fun localFilesChanged(changed: Set<String>) {
        val s = state.value
        if (s.queue.withIndex().any { (i, song) -> i != s.index && song.id in changed }) refreshUrls(restartCurrent = false)
    }

    /** Drops upcoming and earlier songs that can't play (offline and not downloaded); the playing song stays. */
    fun keepOnly(playable: (String) -> Boolean) {
        val c = client() ?: return
        val s = state.value
        if (s.index !in s.queue.indices || s.queue.all { playable(it.id) }) return
        val kept = s.queue.filterIndexed { i, song -> i == s.index || playable(song.id) }
        val index = s.queue.take(s.index).count { playable(it.id) }
        queue.value = kept
        unshuffled = unshuffled?.filter { it.id == s.current?.id || playable(it.id) }
        engine.replaceQueue(kept.map { item(c, it) }, index)
    }

    /** Rebuilds stream URLs after the server address changed; [restartCurrent] also reloads the playing song in place. */
    /** The queue with stream URLs from the current client. */
    internal fun freshItems(): List<EngineItem>? {
        val c = client() ?: return null
        return state.value.queue.map { item(c, it) }
    }

    fun refreshUrls(restartCurrent: Boolean) {
        val s = state.value
        if (s.index !in s.queue.indices) return
        val items = freshItems() ?: return
        if (restartCurrent) engine.setQueue(items, s.index, positionNow(), s.playing) else engine.replaceQueue(items, s.index)
    }

    fun setShuffle(on: Boolean) {
        if (on == modes.value.first) return
        modes.value = on to modes.value.second
        val s = state.value
        val current = s.current
        val c = client()
        if (current == null || c == null) return
        val (songs, index) = if (on) {
            unshuffled = s.queue
            (listOf(current) + s.queue.filterIndexed { i, _ -> i != s.index }.shuffled()) to 0
        } else {
            val original = unshuffled?.takeIf { o -> o.any { it.id == current.id } } ?: return
            unshuffled = null
            original to original.indexOfFirst { it.id == current.id }
        }
        queue.value = songs
        engine.replaceQueue(songs.map { item(c, it) }, index)
        _userActions.tryEmit(Unit)
    }

    /** Applies a mode without reordering, e.g. adopting another device's session. */
    fun adoptModes(shuffle: Boolean, repeat: Int) {
        if (!shuffle) unshuffled = null
        modes.value = shuffle to modes.value.second
        setRepeat(repeat)
    }

    fun setRepeat(mode: Int) {
        modes.value = modes.value.first to mode
        engine.setRepeat(mode)
        _userActions.tryEmit(Unit)
    }

    fun play() = engine.play().also { _userActions.tryEmit(Unit) }
    fun pause() = engine.pause().also { _userActions.tryEmit(Unit) }
    fun toggle() = if (state.value.playing) pause() else play()
    fun seekTo(ms: Long) {
        engine.seekTo(ms)
        _userActions.tryEmit(Unit)
    }
    fun skipTo(index: Int) = engine.skipTo(index).also { _userActions.tryEmit(Unit) }

    fun next() {
        val s = state.value
        if (s.index + 1 < s.queue.size) skipTo(s.index + 1)
        else if (s.repeat == RepeatMode.ALL && s.queue.isNotEmpty()) skipTo(0)
    }

    fun previous() {
        val s = state.value
        if (s.positionMs > 3000 || s.index <= 0) seekTo(0) else skipTo(s.index - 1)
    }
}
