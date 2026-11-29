package dev.filippo.groove.continuity

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.PlayerController
import dev.filippo.groove.player.QueueMemory
import dev.filippo.groove.subsonic.CONTINUITY_MARKER
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.TimeSource

/** What each device publishes in the comment of its own hidden playlist. */
@Serializable
internal data class DeviceStatus(
    val id: String,
    val name: String,
    val platform: String,
    /** Wall-clock ms of this write; devices not seen for [ONLINE_MS] are offline. */
    val seen: Long,
    /** When this device last started playing; the latest claim holds the session. */
    val claim: Long = 0,
    val playing: Boolean = false,
    /** When playback last stopped; a paused device stays controllable for a while. */
    val pausedAt: Long = 0,
    val pos: Long = 0,
    /** When [pos] was sampled. */
    val at: Long = 0,
    val song: Song? = null,
    /** Bumped whenever this device saved a different song list to the server play queue. */
    val queueRev: Long = 0,
    /** The user has the app on screen and may send commands any moment. */
    val focus: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    /** Speaker this device is casting to. */
    val speaker: String? = null,
    val cmds: List<ServerCommand> = emptyList(),
)

/** Last known state of the other devices, so the active one shows right away at launch. */
@Serializable
internal data class ContinuityCache(
    val statuses: List<DeviceStatus>,
    val queueOwner: String? = null,
    val queueRev: Long = 0,
    val queue: List<Song> = emptyList(),
)

@Serializable
internal data class ServerCommand(
    val id: String,
    val to: String,
    val action: String,
    val at: Long,
    val value: Long? = null,
    val songId: String? = null,
    val target: String? = null,
    val shuffle: Boolean? = null,
    val repeat: Int? = null,
    /** Songs for "enqueue". */
    val songIds: List<String>? = null,
    /** Destination for "move". */
    val index: Int? = null,
)

/**
 * Continuity through Navidrome alone: each device writes its status (and commands for others) into the
 * comment of its own hidden playlist, polls everyone else's, and the session queue lives in the play queue.
 */
@OptIn(ExperimentalTime::class, FlowPreview::class)
class ServerContinuity internal constructor(
    private val scope: CoroutineScope,
    private val player: PlayerController,
    private val queueMemory: QueueMemory,
    private val client: () -> SubsonicClient?,
    private val store: KeyValueStore,
    override val deviceId: String,
    private val deviceName: String,
    private val platform: String,
    private val foreground: StateFlow<Boolean>,
    private val focused: StateFlow<Boolean> = foreground,
    private val speaker: StateFlow<String?> = MutableStateFlow(null),
) : Continuity {
    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _devices = MutableStateFlow(listOf(DeviceInfo(deviceId, deviceName, platform)))
    override val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()

    private val _activeDeviceId = MutableStateFlow<String?>(deviceId)
    override val activeDeviceId: StateFlow<String?> = _activeDeviceId.asStateFlow()

    private val _remote = MutableStateFlow<RemoteSession?>(null)
    override val remote: StateFlow<RemoteSession?> = _remote.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val jobs = mutableListOf<Job>()
    private val writeLock = Mutex()
    private val publishRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var claim = 0L
    private var pausedAt = 0L
    private var wasPlaying = false
    private var online: Map<String, DeviceStatus> = emptyMap()
    private var outbox: List<ServerCommand> = emptyList()
    private val executed = mutableSetOf<String>()
    private var cleaned = false

    private var remoteKey: Any? = null
    private var queueCache: Pair<String, Long>? = null
    private var queueSongs: List<Song> = emptyList()

    private val playlistKey get() = client()?.credentials?.let { "continuityPlaylist@${it.serverUrl}|${it.username}" }
    private val playlistName get() = "Groove · $deviceName"
    private val cacheKey get() = client()?.credentials?.let { "continuityCache@${it.serverUrl}|${it.username}" }

    init {
        queueMemory.canPush = { player.state.value.playing || online.values.none { it.claim > claim } }
    }

    override fun start() {
        jobs += scope.launch { pollLoop() }
        jobs += scope.launch { publishLoop() }
        jobs += scope.launch {
            player.state.map { it.playing }.distinctUntilChanged().collect { playing ->
                if (playing && !wasPlaying) claim = now()
                if (!playing && wasPlaying) pausedAt = now()
                wasPlaying = playing
            }
        }
    }

    override fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        queueMemory.canPush = { true }
        _connected.value = false
    }

    override fun transferTo(target: String) {
        val active = _activeDeviceId.value
        when {
            target == deviceId -> pull()
            active == null || active == deviceId -> handOff(target)
            else -> send(ServerCommand(newId(), active, "transfer", now(), target = target))
        }
    }

    override fun command(target: String, command: RemoteCommand) {
        val session = _remote.value
        when (command.action) {
            "load" -> scope.launch {
                val queue = command.queue ?: return@launch
                val index = (command.value ?: 0).toInt().coerceIn(queue.indices)
                runCatching { saveQueue(queue, index) }.onFailure { _lastError.value = it.message; return@launch }
                send(ServerCommand(newId(), target, "load", now(), songId = queue[index].id))
            }
            "skipTo" -> {
                val songId = command.value?.let { session?.state?.queue?.getOrNull(it.toInt())?.id }
                send(ServerCommand(newId(), target, "skipTo", now(), command.value, songId))
            }
            "enqueue" -> send(ServerCommand(newId(), target, "enqueue", now(), command.value, songIds = command.queue?.map { it.id }))
            "move", "remove" -> {
                val songId = command.value?.let { session?.state?.queue?.getOrNull(it.toInt())?.id }
                send(ServerCommand(newId(), target, command.action, now(), command.value, songId, index = command.to?.toInt()))
            }
            else -> send(ServerCommand(newId(), target, command.action, now(), command.value))
        }
        // Reflects the change right away instead of waiting for the next poll.
        if (session != null) {
            val st = session.state
            val optimistic = when (command.action) {
                "toggle" -> st.copy(playing = !st.playing, positionMs = session.positionNow())
                "seek" -> st.copy(positionMs = command.value ?: st.positionMs)
                "shuffle" -> st.copy(shuffle = command.value == 1L)
                "repeat" -> st.copy(repeat = command.value?.toInt() ?: st.repeat)
                "move" -> {
                    val from = command.value?.toInt() ?: -1
                    val to = command.to?.toInt() ?: -1
                    if (from in st.queue.indices && to in st.queue.indices && from != st.index) {
                        val q = st.queue.toMutableList().apply { add(to, removeAt(from)) }
                        st.copy(queue = q, index = q.indexOf(st.queue[st.index]).takeIf { it >= 0 } ?: st.index)
                    } else null
                }
                "remove" -> {
                    val at = command.value?.toInt() ?: -1
                    if (at in st.queue.indices && at != st.index) st.copy(queue = st.queue.filterIndexed { i, _ -> i != at }, index = if (at < st.index) st.index - 1 else st.index) else null
                }
                else -> null
            }
            if (optimistic != null) _remote.value = RemoteSession(optimistic, TimeSource.Monotonic.markNow())
        }
    }

    private fun handOff(target: String) {
        val song = player.state.value.current ?: return
        scope.launch {
            runCatching { queueMemory.pushNow() }.onFailure { _lastError.value = it.message; return@launch }
            player.pause()
            val pos = player.positionNow()
            val s = player.state.value
            send(ServerCommand(newId(), target, "takeover", now(), pos, song.id, shuffle = s.shuffle, repeat = s.repeat))
        }
    }

    /** Tells the active remote device to stop and, once it has (or after [RELEASE_WAIT_MS]), starts its session here where it stopped. */
    private fun pull() {
        val from = _activeDeviceId.value?.let { online[it] } ?: return
        val song = from.song ?: return
        scope.launch {
            claim = now()
            send(ServerCommand(newId(), from.id, "release", now()))
            val queue = runCatching { client()?.playQueue()?.songs }.getOrNull().orEmpty()
            val (songs, index) = queue.indexOfFirst { it.id == song.id }.let { if (it >= 0) queue to it else listOf(song) to 0 }
            val stopped = if (from.playing) awaitStopped(from.id) else from
            val stoppedOnSong = stopped?.takeIf { it.song?.id == song.id }
            player.load(songs, index, stoppedOnSong?.pos ?: livePosition(from), play = true)
            player.adoptModes(from.shuffle, from.repeat)
            if (stoppedOnSong == null && from.playing) catchUp { livePosition(from) }
        }
    }

    /** The device's status once it reports being paused, read straight from its mailbox; null if it doesn't in time. */
    private suspend fun awaitStopped(id: String): DeviceStatus? = withTimeoutOrNull(RELEASE_WAIT_MS) {
        while (true) {
            delay(250)
            val status = runCatching {
                client()?.allPlaylists()?.filter { it.isContinuity }?.firstNotNullOfOrNull { p ->
                    runCatching { json.decodeFromString(DeviceStatus.serializer(), p.comment!!.removePrefix(CONTINUITY_MARKER)) }.getOrNull()?.takeIf { it.id == id }
                }
            }.getOrNull()
            if (status != null && !status.playing) return@withTimeoutOrNull status
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** Once playback has really started (after buffering), seeks once if it lags [target] noticeably. */
    private suspend fun catchUp(target: () -> Long) {
        val started = withTimeoutOrNull(10_000) {
            player.state.first { it.playing && !it.buffering && it.positionMs > 0 }
            delay(300)
        }
        if (started == null) return
        val lag = target() - player.positionNow()
        if (lag > CATCH_UP_MS) player.seekTo(target())
    }

    private suspend fun saveQueue(queue: List<Song>, index: Int) {
        val c = client() ?: return
        val start = (index - 100).coerceAtLeast(0)
        c.savePlayQueue(queue.subList(start, minOf(queue.size, start + 300)).map { it.id }, queue[index].id, 0)
    }

    private fun send(command: ServerCommand) {
        outbox = outbox.filter { now() - it.at < COMMAND_TTL_MS } + command
        publishRequests.tryEmit(Unit)
    }

    private suspend fun pollLoop() {
        restoreCache()
        while (true) {
            // Keeps following a playing remote device in the background, so the notification stays current.
            val awake = combine(foreground, player.state.map { it.playing }, _remote.map { it != null }) { fg, local, remote ->
                fg || local || remote
            }
            // A device that just stopped (e.g. handed off) keeps following for a while, like Spotify.
            // Idle devices still look now and then, so one that starts playing elsewhere shows up.
            if (!awake.first() && now() - pausedAt > PAUSED_ACTIVE_MS) withTimeoutOrNull(IDLE_POLL_MS) { awake.first { it } }
            try {
                poll()
                _connected.value = true
                _lastError.value = null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _connected.value = false
                _lastError.value = e.message ?: e::class.simpleName
            }
            val interacting = online.values.any { it.focus } || (focused.value && _activeDeviceId.value != deviceId)
            val interval = when {
                interacting -> FAST_POLL_MS
                // Playing here with other devices around: a hand-off to elsewhere should silence this one soon.
                _activeDeviceId.value == deviceId && player.state.value.playing && online.keys.any { it != deviceId } -> PLAYING_POLL_MS
                foreground.value && focused.value -> POLL_MS
                else -> BACKGROUND_POLL_MS
            }
            // Wakes early when this device gains focus so its controls feel live right away.
            withTimeoutOrNull(interval) { focused.drop(1).first { it } }
        }
    }

    private suspend fun poll() {
        val c = client() ?: return
        val playlists = c.allPlaylists().filter { it.isContinuity }
        val now = now()
        val statuses = playlists.mapNotNull { p ->
            val status = runCatching { json.decodeFromString(DeviceStatus.serializer(), p.comment!!.removePrefix(CONTINUITY_MARKER)) }.getOrNull()
            status?.let { p to it }
        }
        statuses.firstOrNull { it.second.id == deviceId }?.let { (p, _) ->
            playlistKey?.let { store.write(it, p.id) }
            if (p.name != playlistName) runCatching { c.updatePlaylist(p.id, name = playlistName) }
        }
        if (!cleaned) {
            cleaned = true
            statuses.filter { now - it.second.seen > STALE_MS && it.second.id != deviceId }
                .forEach { runCatching { c.deletePlaylist(it.first.id) } }
        }
        online = statuses.map { it.second }.filter { it.id != deviceId && now - it.seen < ONLINE_MS }.associateBy { it.id }
        _devices.value = listOf(DeviceInfo(deviceId, deviceName, platform)) +
            online.values.sortedBy { it.name }.map { DeviceInfo(it.id, it.name, it.platform) }
        updateActive(now)
        saveCache()
        online.values.forEach { status ->
            status.cmds.filter { it.to == deviceId && it.id !in executed && now - it.at < COMMAND_TTL_MS }.forEach {
                executed += it.id
                execute(it)
            }
        }
    }

    private suspend fun restoreCache() {
        val key = cacheKey ?: return
        val cache = store.read(key)?.let { runCatching { json.decodeFromString(ContinuityCache.serializer(), it) }.getOrNull() } ?: return
        val now = now()
        online = cache.statuses.filter { it.id != deviceId && now - it.seen < ONLINE_MS }.associateBy { it.id }
        if (online.isEmpty()) return
        _devices.value = listOf(DeviceInfo(deviceId, deviceName, platform)) +
            online.values.sortedBy { it.name }.map { DeviceInfo(it.id, it.name, it.platform) }
        if (cache.queueOwner != null) {
            queueCache = cache.queueOwner to cache.queueRev
            queueSongs = cache.queue
        }
        updateActive(now)
    }

    private fun saveCache() {
        val key = cacheKey ?: return
        val owner = queueCache?.takeIf { it.first in online }
        val cache = ContinuityCache(
            statuses = online.values.map { it.copy(cmds = emptyList()) },
            queueOwner = owner?.first,
            queueRev = owner?.second ?: 0,
            queue = if (owner != null) queueSongs.take(300).map { it.slim() } else emptyList(),
        )
        val text = json.encodeToString(ContinuityCache.serializer(), cache)
        if (text != lastCache) {
            lastCache = text
            store.write(key, text)
        }
    }

    private var lastCache: String? = null

    private suspend fun updateActive(now: Long) {
        val playingRemote = online.values.filter { it.playing && it.song != null }.maxByOrNull { it.claim }
        val latest = online.values.filter { it.song != null }.maxByOrNull { it.claim }
        val active = when {
            player.state.value.playing -> null
            playingRemote != null -> playingRemote
            latest != null && latest.claim > claim && now - latest.pausedAt < PAUSED_ACTIVE_MS -> latest
            else -> null
        }
        _activeDeviceId.value = active?.id ?: deviceId
        if (active == null) {
            remoteKey = null
            _remote.value = null
            return
        }
        val song = active.song ?: return
        if (active.queueRev > 0 && queueCache != active.id to active.queueRev) {
            queueSongs = runCatching { client()?.playQueue()?.songs }.getOrNull().orEmpty()
            queueCache = active.id to active.queueRev
        }
        val key = active.copy(seen = 0, cmds = emptyList()) to queueCache
        if (key == remoteKey) return
        remoteKey = key
        val index = queueSongs.indexOfFirst { it.id == song.id }
        val (queue, i) = if (index >= 0) queueSongs to index else listOf(song) to 0
        _remote.value = RemoteSession(SessionState(active.id, queue, i, livePosition(active), active.playing, active.shuffle, active.repeat, active.speaker), TimeSource.Monotonic.markNow())
    }

    private fun execute(command: ServerCommand) {
        when (command.action) {
            "play" -> player.play()
            "pause", "release" -> player.pause()
            "toggle" -> player.toggle()
            "next" -> player.next()
            "previous" -> player.previous()
            "seek" -> command.value?.let(player::seekTo)
            "skipTo" -> {
                val queue = player.state.value.queue
                val byId = queue.indexOfFirst { it.id == command.songId }
                val index = if (byId >= 0) byId else command.value?.toInt() ?: return
                if (index in queue.indices) player.skipTo(index)
            }
            "transfer" -> command.target?.let(::transferTo)
            "shuffle" -> player.setShuffle(command.value == 1L)
            "repeat" -> command.value?.let { player.setRepeat(it.toInt()) }
            "enqueue" -> scope.launch {
                val c = client() ?: return@launch
                val songs = command.songIds.orEmpty().map { id -> async { runCatching { c.song(id) }.getOrNull() } }.awaitAll().filterNotNull()
                if (command.value == 1L) player.playNext(songs) else player.enqueue(songs)
            }
            "move", "remove" -> {
                val queue = player.state.value.queue
                val from = queue.indexOfFirst { it.id == command.songId }.takeIf { it >= 0 && command.songId != null } ?: command.value?.toInt() ?: return
                if (command.action == "remove") player.remove(from) else command.index?.let { player.move(from, it) }
            }
            "load", "takeover" -> scope.launch {
                val queue = runCatching { client()?.playQueue()?.songs }.getOrNull() ?: return@launch
                val index = queue.indexOfFirst { it.id == command.songId }
                if (index < 0) return@launch
                claim = now()
                val position = if (command.action == "takeover") command.value ?: 0 else 0
                player.load(queue, index, position, play = true)
                if (command.shuffle != null && command.repeat != null) player.adoptModes(command.shuffle, command.repeat)
                if (position > 0) catchUp { position }
            }
        }
    }

    private suspend fun publishLoop() {
        val heartbeat = flow {
            while (true) {
                delay(HEARTBEAT_MS)
                if (foreground.value || player.state.value.playing) emit(Unit)
            }
        }
        val changes = player.state.map { listOf(it.current?.id, it.playing, it.index, it.buffering, it.shuffle, it.repeat) }.distinctUntilChanged().drop(1).map { }
        val focusChanges = combine(focused, foreground) { f, fg -> f && fg }.distinctUntilChanged().drop(1).map { }
        merge(flow { emit(Unit) }, changes, focusChanges, player.userActions, queueMemory.queueRev.drop(1).map { }, speaker.drop(1).map { }, publishRequests, heartbeat)
            .debounce(300)
            .collect { runCatching { publish() }.onFailure { if (it is CancellationException) throw it; _lastError.value = it.message } }
    }

    /** Marks this device offline right away, e.g. when the app quits. */
    internal suspend fun leave() {
        stop()
        withTimeoutOrNull(2_000) { runCatching { publish(offline = true) } }
    }

    private suspend fun publish(offline: Boolean = false): Unit = writeLock.withLock {
        val c = client() ?: return
        val s = player.state.value
        val now = now()
        outbox = outbox.filter { now - it.at < COMMAND_TTL_MS }
        val status = DeviceStatus(
            id = deviceId,
            name = deviceName,
            platform = platform,
            seen = if (offline) 0 else now,
            claim = claim,
            playing = s.playing && !offline,
            pausedAt = pausedAt,
            pos = player.positionNow(),
            at = now,
            song = s.current?.slim(),
            queueRev = queueMemory.queueRev.value,
            focus = focused.value && foreground.value && !offline,
            shuffle = s.shuffle,
            repeat = s.repeat,
            speaker = speaker.value.takeIf { !offline },
            cmds = outbox,
        )
        val comment = CONTINUITY_MARKER + json.encodeToString(DeviceStatus.serializer(), status)
        val key = playlistKey ?: return
        val id = store.read(key) ?: c.createPlaylist(playlistName).also { store.write(key, it) }
        try {
            c.updatePlaylist(id, comment = comment)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // The playlist was deleted elsewhere: start a new one.
            val fresh = c.createPlaylist(playlistName)
            store.write(key, fresh)
            c.updatePlaylist(fresh, comment = comment)
        }
    }

    private fun livePosition(status: DeviceStatus): Long =
        if (status.playing) (status.pos + now() - status.at).coerceAtLeast(0) else status.pos

    private fun Song.slim() = Song(id, title, artist, album, albumId, coverArt, duration, artistId = artistId)


    private fun now() = Clock.System.now().toEpochMilliseconds()

    private fun newId() = "$deviceId-${now()}-${Random.nextInt(1000)}"

    private companion object {
        const val CATCH_UP_MS = 400L
        const val FAST_POLL_MS = 1_000L
        const val POLL_MS = 3_000L
        const val PLAYING_POLL_MS = 2_000L
        const val RELEASE_WAIT_MS = 3_000L
        const val BACKGROUND_POLL_MS = 5_000L
        const val IDLE_POLL_MS = 60_000L
        const val HEARTBEAT_MS = 30_000L
        const val ONLINE_MS = 75_000L
        const val COMMAND_TTL_MS = 20_000L
        const val PAUSED_ACTIVE_MS = 10 * 60_000L
        const val STALE_MS = 30L * 24 * 60 * 60_000
    }
}
