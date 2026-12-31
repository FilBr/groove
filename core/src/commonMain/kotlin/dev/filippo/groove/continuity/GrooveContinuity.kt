package dev.filippo.groove.continuity

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.PlayerController
import dev.filippo.groove.player.QueueMemory
import dev.filippo.groove.player.SavedQueue
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import dev.filippo.groove.subsonic.redact
import dev.filippo.groove.sync.SettingsSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.TimeSource

/** What each device tells the others on the home network. */
@Serializable
internal data class DeviceStatus(
    val id: String,
    val name: String,
    val platform: String,
    /** The Navidrome account this device is signed in to; others ignore statuses from a different one. */
    val user: Identity = Identity(),
    /** Local time this status arrived; devices not heard from for [ONLINE_MS] are offline. Not sent. */
    val seen: Long = 0,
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
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    /** Speaker this device is casting to. */
    val speaker: String? = null,
    /** Effective output volume (0–100), or null when not controllable. */
    val volume: Int? = null,
    /** Going away (app quitting or signing out). */
    val bye: Boolean = false,
    /** Current track comes from a device-local folder unavailable to remote devices. */
    val localOnly: Boolean = false,
    /** Slimmed queue snapshot carried directly for non-Subsonic / multi-server peers and release handoffs. */
    val queue: List<Song>? = null,
    val cmds: List<ServerCommand> = emptyList(),
)

/** Navidrome user and the addresses of their server, compared case-insensitively. */
@Serializable
internal data class Identity(val username: String = "", val servers: List<String> = emptyList()) {
    fun matches(other: Identity): Boolean =
        username.isNotEmpty() && username.equals(other.username, ignoreCase = true) && servers.any { it in other.servers }

    companion object {
        fun of(username: String, vararg urls: String?) = Identity(
            username.lowercase(),
            urls.mapNotNull { url -> url?.substringAfter("://")?.substringBefore('/')?.lowercase()?.takeIf { it.isNotBlank() } }.distinct(),
        )
    }
}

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
    /** Songs for "enqueue" (IDs for backward compatibility with older peers). */
    val songIds: List<String>? = null,
    /** Inline slimmed songs for provider-agnostic "load", "takeover", and "enqueue" without needing Subsonic playQueue. */
    val songs: List<Song>? = null,
    /** Destination for "move". */
    val index: Int? = null,
)

/**
 * Continuity without anything extra on the server:
 * - At home, paired devices (settings sync) send each other their status and commands directly, encrypted, the moment
 *   something changes: Spotify Connect–style control.
 * - Anywhere, the Navidrome play queue carries the session: a device that isn't reachable directly shows up as
 *   [elsewhere] ("Continue here"), and a device that notices its queue was taken over pauses.
 */
@OptIn(ExperimentalTime::class, FlowPreview::class)
class GrooveContinuity internal constructor(
    private val scope: CoroutineScope,
    private val player: PlayerController,
    private val queueMemory: QueueMemory,
    private val client: () -> SubsonicClient?,
    private val store: KeyValueStore,
    private val sync: SettingsSync?,
    private val identity: () -> Identity,
    override val deviceId: String,
    private val deviceName: String,
    private val platform: String,
    private val foreground: StateFlow<Boolean>,
    private val focused: StateFlow<Boolean> = foreground,
    private val speaker: StateFlow<String?> = MutableStateFlow(null),
    /** Relays the same messages between this user's devices away from home, when the server has one. */
    private val sidecar: SidecarLink? = null,
    /** Stops playback here for another device; a casting device also lets go of its speaker. */
    private val stopHere: suspend () -> Unit = { player.pause() },
    /** Returns true for tracks stored only on this device (e.g. Local folder provider). */
    private val isLocalOnlySong: (String) -> Boolean = { false },
    /** Effective local output volume (0–100), or null when not controllable. */
    private val localVolume: StateFlow<Int?> = MutableStateFlow(null),
    /** Applies a remote volume request (0–100) on this device. */
    private val onSetLocalVolume: (Int) -> Unit = {},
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

    private val _elsewhere = MutableStateFlow<Elsewhere?>(null)
    override val elsewhere: StateFlow<Elsewhere?> = _elsewhere.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val jobs = mutableListOf<Job>()
    private val stateLock = Mutex()
    private val publishRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val statusArrived = MutableSharedFlow<DeviceStatus>(extraBufferCapacity = 16)
    private val volumeOut = Channel<Pair<String, Int>>(Channel.CONFLATED)
    private var lastVolumeCommandAt = 0L
    private var lastVolumeCommandTarget: String? = null
    private var lastVolumeCommandValue: Int? = null
    private var volumeHoldJob: Job? = null

    private var claim = store.read(KEY_CLAIM)?.toLongOrNull() ?: 0L
    private var pausedAt = store.read(KEY_PAUSED_AT)?.toLongOrNull() ?: 0L
    private var wasPlaying = false

    private fun updateClaim(at: Long = now()) {
        claim = at
        store.write(KEY_CLAIM, at.toString())
    }

    private fun updatePausedAt(at: Long = now()) {
        pausedAt = at
        store.write(KEY_PAUSED_AT, at.toString())
    }
    private var statuses: Map<String, DeviceStatus> = emptyMap()
    private var lanSeen: Map<String, Long> = emptyMap()
    private var online: Map<String, DeviceStatus> = emptyMap()
    private var outbox: List<ServerCommand> = emptyList()
    private val executed = LinkedHashSet<String>()

    private var remoteKey: Any? = null
    private var queueCache: Pair<String, Long>? = null
    private var queueSongs: List<Song> = emptyList()
    private var serverQueue: SavedQueue? = null

    private val cacheKey get() = client()?.credentials?.let { "continuityCache@${it.serverUrl}|${it.username}" }

    init {
        queueMemory.canPush = { player.state.value.playing || (online.values.none { it.claim > claim } && _elsewhere.value == null) }
    }

    override fun start() {
        restoreCache()
        sync?.onMessage = { from, kind, body -> if (kind == KIND) scope.launch { receive(from, body, viaLan = true) } }
        sync?.onPeerFound = { publishRequests.tryEmit(Unit) }
        sidecar?.onMessage = { from, kind, body -> if (kind == KIND) scope.launch { receive(from, body, viaLan = false) } }
        sidecar?.onPeerGone = { from -> scope.launch { peerGone(from) } }
        sidecar?.onReadyPeers = { peers -> scope.launch { reconcileSidecarPeers(peers) } }
        jobs += scope.launch { sidecar?.ready?.collect { publishRequests.tryEmit(Unit) } }
        jobs += scope.launch { foreground.drop(1).collect { fg -> if (fg) stateLock.withLock { refresh() } } }
        queueMemory.onTakenOver = { takenOver(it) }
        jobs += scope.launch { publishLoop() }
        jobs += scope.launch { volumePublishLoop() }
        jobs += scope.launch { expireLoop() }
        jobs += scope.launch { elsewhereLoop() }
        jobs += scope.launch {
            player.state.map { it.playing }.distinctUntilChanged().collect { playing ->
                if (playing && !wasPlaying) {
                    updateClaim()
                    _elsewhere.value = null
                }
                if (!playing && wasPlaying) updatePausedAt()
                wasPlaying = playing
            }
        }
        _connected.value = true
        removeLegacyMailboxes()
    }

    override fun stop() {
        volumeHoldJob?.cancel()
        volumeHoldJob = null
        jobs.forEach { it.cancel() }
        jobs.clear()
        sync?.onMessage = null
        sync?.onPeerFound = null
        sidecar?.onMessage = null
        queueMemory.canPush = { true }
        queueMemory.onTakenOver = null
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

    override fun continueHere() {
        val session = _elsewhere.value ?: return
        val queue = serverQueue ?: return
        _elsewhere.value = null
        updateClaim()
        queueMemory.adopt(queue)
        queueMemory.tookOver()
        val index = queue.index.coerceIn(queue.songs.indices)
        player.load(queue.songs, index, session.positionNow(), play = true)
    }

    override fun command(target: String, command: RemoteCommand) {
        val session = _remote.value
        when (command.action) {
            "load" -> scope.launch {
                val rawQueue = command.queue ?: return@launch
                val rawIndex = (command.value ?: 0).toInt().coerceIn(rawQueue.indices)
                val queue = rawQueue.filterNot { isLocalOnlySong(it.id) }
                if (queue.isEmpty()) {
                    _lastError.value = "Local folder tracks can't be sent to another device"
                    return@launch
                }
                val chosen = rawQueue[rawIndex]
                val index = queue.indexOfFirst { it.id == chosen.id }.takeIf { it >= 0 }
                    ?: rawQueue.drop(rawIndex + 1).firstNotNullOfOrNull { s -> queue.indexOfFirst { it.id == s.id }.takeIf { it >= 0 } }
                    ?: 0
                // Save to Navidrome playQueue best-effort for legacy peers; inline songs carry the queue for every provider.
                if (client() != null && queue.all { dev.filippo.groove.provider.CanonicalId.parse(it.id) == null }) {
                    runCatching { saveQueue(queue, index) }
                }
                send(ServerCommand(newId(), target, "load", now(), songId = queue[index].id, songs = queueWindow(queue, index)))
            }
            "skipTo" -> {
                val songId = command.value?.let { session?.state?.queue?.getOrNull(it.toInt())?.id }
                send(ServerCommand(newId(), target, "skipTo", now(), command.value, songId))
            }
            "enqueue" -> {
                val remoteSongs = command.queue?.filterNot { isLocalOnlySong(it.id) }
                val remoteIds = remoteSongs?.map { it.id }
                if (command.queue != null && remoteIds.isNullOrEmpty()) {
                    _lastError.value = "Local folder tracks can't be queued on another device"
                    return
                }
                send(
                    ServerCommand(
                        newId(), target, "enqueue", now(), command.value,
                        songIds = remoteIds,
                        songs = remoteSongs?.take(INLINE_QUEUE_MAX)?.map { it.slim() },
                    ),
                )
            }
            "move", "remove" -> {
                val songId = command.value?.let { session?.state?.queue?.getOrNull(it.toInt())?.id }
                send(ServerCommand(newId(), target, command.action, now(), command.value, songId, index = command.to?.toInt()))
            }
            "volume" -> {
                val clamped = command.value?.toInt()?.coerceIn(0, 100) ?: return
                lastVolumeCommandAt = now()
                lastVolumeCommandTarget = target
                lastVolumeCommandValue = clamped
                volumeOut.trySend(target to clamped)
                volumeHoldJob?.cancel()
                volumeHoldJob = scope.launch {
                    delay(VOLUME_HOLD_MS + 50L)
                    stateLock.withLock { updateActive(now()) }
                }
            }
            else -> send(ServerCommand(newId(), target, command.action, now(), command.value))
        }
        // Reflects the change right away instead of waiting for the device to answer.
        if (session != null) {
            val st = session.state
            val optimistic = when (command.action) {
                "toggle" -> st.copy(playing = !st.playing, positionMs = session.positionNow())
                "pause" -> st.copy(playing = false, positionMs = session.positionNow())
                "seek" -> st.copy(positionMs = command.value ?: st.positionMs)
                "shuffle" -> st.copy(shuffle = command.value == 1L)
                "repeat" -> st.copy(repeat = command.value?.toInt() ?: st.repeat)
                "volume" -> command.value?.toInt()?.coerceIn(0, 100)?.let { st.copy(volume = it) }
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
        val state = player.state.value
        val song = state.current ?: return
        val remoteQueue = state.queue.filterNot { isLocalOnlySong(it.id) }
        if (remoteQueue.isEmpty()) {
            _lastError.value = "Local folder tracks can't be handed off to another device"
            return
        }
        val currentIsLocal = isLocalOnlySong(song.id)
        val targetSong = if (!currentIsLocal) {
            song
        } else {
            state.queue.drop((state.index + 1).coerceAtLeast(0)).firstOrNull { !isLocalOnlySong(it.id) } ?: remoteQueue.first()
        }
        scope.launch {
            stopHere()
            val pos = if (currentIsLocal) 0L else player.positionNow()
            // Save to Navidrome playQueue best-effort when signed in; inline songs carry takeover for every provider.
            if (client() != null && remoteQueue.all { dev.filippo.groove.provider.CanonicalId.parse(it.id) == null }) {
                runCatching { queueMemory.handOver(pos) }
            }
            val s = player.state.value
            val targetIdx = remoteQueue.indexOfFirst { it.id == targetSong.id }.coerceAtLeast(0)
            send(
                ServerCommand(
                    newId(), target, "takeover", now(), pos, targetSong.id,
                    shuffle = s.shuffle, repeat = s.repeat,
                    songs = queueWindow(remoteQueue, targetIdx),
                ),
            )
        }
    }

    /** Tells the active remote device to stop and, once it has (or after [RELEASE_WAIT_MS]), starts its latest session here. */
    private fun pull() {
        scope.launch { pullNow() }
    }

    override suspend fun pullNow() {
        val from = _activeDeviceId.value?.let { online[it] } ?: run { continueHere(); return }
        val fallbackSong = from.song ?: return
        updateClaim()
        // Ask the peer to stop and flush its latest track/queue before reading playQueue, so handoff never resumes a stale song.
        send(ServerCommand(newId(), from.id, "release", now()))
        val stopped = if (from.playing) awaitStopped(from.id) else null
        val effective = stopped ?: from
        val targetSong = effective.song ?: fallbackSong
        val inlineQueue = stopped?.queue?.takeIf { it.isNotEmpty() } ?: effective.queue?.takeIf { it.isNotEmpty() }
        val saved = if (inlineQueue == null) runCatching { client()?.playQueue() }.getOrNull() else null
        val queue = inlineQueue ?: saved?.songs.orEmpty()
        if (effective.localOnly && queue.isEmpty()) {
            _lastError.value = "Local folder tracks can't be played on this device"
            return
        }
        saved?.let(queueMemory::adopt)
        queueMemory.tookOver()
        val (songs, index) = when {
            effective.localOnly -> queue to (saved?.index?.coerceIn(queue.indices) ?: 0)
            else -> queue.indexOfFirst { it.id == targetSong.id }.let { if (it >= 0) queue to it else listOf(targetSong) to 0 }
        }
        val startPos = if (effective.localOnly) 0L else (stopped?.pos ?: livePosition(effective))
        player.load(songs, index, startPos, play = true)
        player.adoptModes(effective.shuffle, effective.repeat)
        if (!effective.localOnly && stopped == null && from.playing) catchUp { livePosition(from) }
    }

    /** The device's status once it reports being paused; null if it doesn't in time. */
    private suspend fun awaitStopped(id: String): DeviceStatus? = withTimeoutOrNull(RELEASE_WAIT_MS) {
        statusArrived.first { it.id == id && !it.playing }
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

    private suspend fun receive(from: String, body: String, viaLan: Boolean = false) {
        val status = runCatching { json.decodeFromString(DeviceStatus.serializer(), body) }.getOrNull() ?: return
        // Only this user's devices count, even inside the same sync group.
        if (status.id != from || status.id == deviceId || !status.user.matches(me())) return
        val isNew: Boolean
        val due: List<ServerCommand>
        stateLock.withLock {
            // The same status can come both directly and through the sidecar, in any order.
            if (!status.bye && (statuses[from]?.at ?: 0) > status.at) return
            isNew = from !in online
            val receivedAt = now()
            if (status.bye) {
                statuses = statuses - from
                lanSeen = lanSeen - from
            } else {
                statuses = statuses + (from to status.copy(seen = receivedAt))
                if (viaLan) lanSeen = lanSeen + (from to receivedAt)
            }
            refresh()
            // Compare command age on the sender's clock so wall-clock skew across devices never drops commands.
            due = status.cmds.filter { it.to == deviceId && it.id !in executed && (status.at - it.at) in -5_000 until COMMAND_TTL_MS }
            executed += due.map { it.id }
            while (executed.size > MAX_EXECUTED) executed.remove(executed.first())
        }
        statusArrived.tryEmit(status)
        // Lets a device that just appeared learn about this one right away.
        if (isNew && !status.bye) publishRequests.tryEmit(Unit)
        due.forEach(::execute)
    }

    /** Immediately clears a peer whose sidecar WebSocket disconnected (e.g. shutdown or crash). */
    private suspend fun peerGone(from: String) {
        if (from == deviceId) return
        stateLock.withLock {
            if (from !in statuses) return
            val recentLan = lanSeen[from]?.let { now() - it < LAN_GRACE_MS } == true
            if (recentLan) return
            statuses = statuses - from
            lanSeen = lanSeen - from
            refresh()
        }
    }

    /** Drops cached/stale remote peers that are absent after a fresh sidecar sync. */
    private suspend fun reconcileSidecarPeers(connectedPeers: Set<String>) {
        stateLock.withLock {
            val now = now()
            val stale = statuses.keys.filter { id ->
                id !in connectedPeers && (lanSeen[id]?.let { now - it < LAN_GRACE_MS } != true)
            }
            if (stale.isEmpty()) return
            statuses = statuses - stale.toSet()
            lanSeen = lanSeen - stale.toSet()
            refresh()
        }
    }

    /** Drops devices that went quiet. */
    private suspend fun expireLoop() {
        while (true) {
            delay(EXPIRE_EVERY_MS)
            // Don't evict the last-known remote session while we intentionally disconnected the sidecar in the background.
            if (!foreground.value && !player.state.value.playing && sidecar != null && !sidecar.connected.value) continue
            stateLock.withLock { refresh() }
        }
    }

    private suspend fun refresh() {
        val now = now()
        statuses = statuses.filterValues { st ->
            val ttl = if (st.playing) PLAYING_ONLINE_MS else ONLINE_MS
            now - st.seen < ttl
        }
        lanSeen = lanSeen.filterKeys { it in statuses }
        online = statuses
        _devices.value = listOf(DeviceInfo(deviceId, deviceName, platform)) +
            online.values.sortedBy { it.name }.map { DeviceInfo(it.id, it.name, it.platform) }
        updateActive(now)
        saveCache()
    }

    private fun restoreCache() {
        val key = cacheKey ?: return
        val cache = store.read(key)?.let { runCatching { json.decodeFromString(ContinuityCache.serializer(), it) }.getOrNull() } ?: return
        val now = now()
        statuses = cache.statuses.filter {
            val ttl = if (it.playing) PLAYING_ONLINE_MS else ONLINE_MS
            it.id != deviceId && now - it.seen < ttl
        }.associateBy { it.id }
        online = statuses
        if (online.isEmpty()) return
        _devices.value = listOf(DeviceInfo(deviceId, deviceName, platform)) +
            online.values.sortedBy { it.name }.map { DeviceInfo(it.id, it.name, it.platform) }
        if (cache.queueOwner != null) {
            queueCache = cache.queueOwner to cache.queueRev
            queueSongs = cache.queue
        }
        scope.launch { stateLock.withLock { updateActive(now) } }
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
            latest != null && latest.claim > claim && pausedAgeMs(latest, now) < PAUSED_ACTIVE_MS -> latest
            else -> null
        }
        _activeDeviceId.value = active?.id ?: deviceId
        if (active == null) {
            remoteKey = null
            _remote.value = null
            return
        }
        // A device under direct control isn't "elsewhere".
        _elsewhere.value = null
        val song = active.song ?: return
        val inlineQueue = active.queue?.takeIf { it.isNotEmpty() }
        if (inlineQueue != null) {
            queueSongs = inlineQueue
            queueCache = active.id to active.queueRev
        } else if (active.queueRev > 0 && queueCache != active.id to active.queueRev) {
            queueSongs = runCatching { client()?.playQueue()?.songs }.getOrNull().orEmpty()
            queueCache = active.id to active.queueRev
        }
        val reportedVol = active.volume?.coerceIn(0, 100)
        if (lastVolumeCommandTarget == active.id && reportedVol != null && reportedVol == lastVolumeCommandValue) {
            lastVolumeCommandTarget = null
            lastVolumeCommandValue = null
        }
        val effectiveVol = if (
            reportedVol != null &&
            lastVolumeCommandTarget == active.id &&
            lastVolumeCommandValue != null &&
            now - lastVolumeCommandAt < VOLUME_HOLD_MS
        ) lastVolumeCommandValue else reportedVol
        val key = Triple(active.copy(seen = 0, cmds = emptyList()), queueCache, effectiveVol)
        if (key == remoteKey) return
        remoteKey = key
        val index = queueSongs.indexOfFirst { it.id == song.id }
        val (queue, i) = if (index >= 0) queueSongs to index else listOf(song) to 0
        _remote.value = RemoteSession(SessionState(active.id, queue, i, livePosition(active), active.playing, active.shuffle, active.repeat, active.speaker, effectiveVol), TimeSource.Monotonic.markNow())
    }

    private fun execute(command: ServerCommand) {
        when (command.action) {
            "play" -> player.play()
            "pause" -> player.pause()
            "release" -> scope.launch {
                stopHere()
                runCatching { queueMemory.saveNow() }
                runCatching { publish(includeQueue = true) }
            }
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
            "volume" -> command.value?.toInt()?.coerceIn(0, 100)?.let(onSetLocalVolume)
            "enqueue" -> scope.launch {
                val inline = command.songs?.takeIf { it.isNotEmpty() }
                val songs = inline ?: run {
                    val c = client() ?: return@launch
                    command.songIds.orEmpty().map { id -> async { runCatching { c.song(id) }.getOrNull() } }.awaitAll().filterNotNull()
                }
                if (songs.isEmpty()) return@launch
                if (command.value == 1L) player.playNext(songs) else player.enqueue(songs)
            }
            "move", "remove" -> {
                val queue = player.state.value.queue
                val from = queue.indexOfFirst { it.id == command.songId }.takeIf { it >= 0 && command.songId != null } ?: command.value?.toInt() ?: return
                if (command.action == "remove") player.remove(from) else command.index?.let { player.move(from, it) }
            }
            "load", "takeover" -> scope.launch {
                val inline = command.songs?.takeIf { it.isNotEmpty() }
                val saved = if (inline == null) runCatching { client()?.playQueue() }.getOrNull() else null
                saved?.let(queueMemory::adopt)
                val queue = inline ?: saved?.songs ?: return@launch
                val index = queue.indexOfFirst { it.id == command.songId }
                if (index < 0) return@launch
                updateClaim()
                queueMemory.tookOver()
                val position = if (command.action == "takeover") command.value ?: 0 else 0
                player.load(queue, index, position, play = true)
                if (command.shuffle != null && command.repeat != null) player.adoptModes(command.shuffle, command.repeat)
                if (position > 0) catchUp { position }
            }
        }
    }

    /** Another client saved the play queue while this device was playing: it took the session, so stop here. */
    private fun takenOver(remote: SavedQueue) {
        scope.launch { stopHere() }
        serverQueue = remote
        _elsewhere.value = remote.toElsewhere()
    }

    /** Watches the server play queue for a session going on somewhere this device can't reach directly. */
    private suspend fun elsewhereLoop() {
        val watching = combine(foreground, player.state.map { it.playing }) { fg, playing -> fg && !playing }.distinctUntilChanged()
        while (true) {
            watching.first { it }
            checkElsewhere()
            withTimeoutOrNull(ELSEWHERE_POLL_MS) { focused.drop(1).first { it } }
        }
    }

    private suspend fun checkElsewhere() {
        val c = client() ?: return
        val remote = runCatching { c.playQueue() }.getOrNull()
        serverQueue = remote
        val fresh = remote != null && remote.songs.isNotEmpty() && !queueMemory.isOurs(remote) && now() - remote.savedAtMs < ELSEWHERE_MS
        val now = now()
        val directlyVisible = online.values.any { it.playing || pausedAgeMs(it, now) < ELSEWHERE_MS }
        _elsewhere.value = if (fresh && !directlyVisible && !player.state.value.playing) remote!!.toElsewhere() else null
    }

    private fun SavedQueue.toElsewhere(): Elsewhere {
        val song = songs[index.coerceIn(songs.indices)]
        val age = (now() - savedAtMs).coerceAtLeast(0)
        // Playing devices save every few seconds, so a fresh save means it's most likely still playing.
        val playing = age < PLAYING_SAVE_MS
        val duration = song.duration * 1000L
        val position = (positionMs + if (playing) age else 0).let { if (duration > 0) it.coerceAtMost(duration) else it }
        return Elsewhere(song, position, playing, changedBy.takeIf { !it.equals(CLIENT_NAME, ignoreCase = true) }, TimeSource.Monotonic.markNow())
    }

    private suspend fun publishLoop() {
        val heartbeat = flow {
            while (true) {
                delay(if (player.state.value.playing) PLAYING_HEARTBEAT_MS else HEARTBEAT_MS)
                if (foreground.value || player.state.value.playing) {
                    sync?.announce()
                    emit(Unit)
                }
            }
        }
        val changes = player.state.map { listOf(it.current?.id, it.playing, it.index, it.buffering, it.shuffle, it.repeat) }.distinctUntilChanged().drop(1).map { }
        val focusChanges = combine(focused, foreground) { f, fg -> f && fg }.distinctUntilChanged().drop(1).map { }
        sync?.announce()
        merge(
            flow { emit(Unit) },
            changes,
            focusChanges,
            player.userActions,
            queueMemory.queueRev.drop(1).map { },
            speaker.drop(1).map { },
            localVolume.drop(1).map { },
            publishRequests,
            heartbeat,
        )
            .debounce(150)
            .collect { runCatching { publish() }.onFailure { if (it is CancellationException) throw it; _lastError.value = redact(it.message) } }
    }

    private suspend fun volumePublishLoop() {
        for ((target, percent) in volumeOut) {
            val now = now()
            val cmd = ServerCommand(newId(), target, "volume", now, percent.toLong())
            outbox = outbox.filter { now - it.at < COMMAND_TTL_MS && !(it.to == target && it.action == "volume") } + cmd
            runCatching { publish() }.onFailure { if (it is CancellationException) throw it }
            delay(VOLUME_SEND_INTERVAL_MS)
        }
    }

    /** Tells the other devices right away that this one is going, e.g. when the app quits or signs out. */
    internal suspend fun leave() {
        stop()
        withTimeoutOrNull(2_000) { runCatching { publish(bye = true) } }
    }

    private suspend fun publish(bye: Boolean = false, includeQueue: Boolean = false) {
        if (sync == null && sidecar == null) return
        val s = player.state.value
        val now = now()
        outbox = outbox.filter { now - it.at < COMMAND_TTL_MS }
        val nonSubsonicQueue = s.queue.isNotEmpty() && (client() == null || s.queue.any { dev.filippo.groove.provider.CanonicalId.parse(it.id) != null })
        val inlineQueue = if (!bye && (includeQueue || nonSubsonicQueue) && s.queue.isNotEmpty()) {
            val remote = s.queue.filterNot { isLocalOnlySong(it.id) }
            val idx = s.current?.id?.let { id -> remote.indexOfFirst { it.id == id } }?.coerceAtLeast(0) ?: 0
            queueWindow(remote, idx, if (includeQueue) INLINE_QUEUE_MAX else INLINE_STATUS_QUEUE_MAX).takeIf { it.isNotEmpty() }
        } else null
        val status = DeviceStatus(
            id = deviceId,
            name = deviceName,
            platform = platform,
            user = me(),
            claim = claim,
            playing = s.playing && !bye,
            pausedAt = pausedAt,
            pos = player.positionNow(),
            at = now,
            song = s.current?.slim(),
            queueRev = queueMemory.queueRev.value,
            shuffle = s.shuffle,
            repeat = s.repeat,
            speaker = speaker.value.takeIf { !bye },
            volume = localVolume.value?.coerceIn(0, 100).takeIf { !bye },
            bye = bye,
            localOnly = s.current?.let { isLocalOnlySong(it.id) } == true,
            queue = inlineQueue,
            cmds = outbox,
        )
        val text = json.encodeToString(DeviceStatus.serializer(), status)
        sidecar?.send(KIND, text)
        sync?.sendToPeers(KIND, text)
    }

    /** Slices a queue window around [index] and strips heavy fields so LAN/sidecar frames stay compact. */
    private fun queueWindow(queue: List<Song>, index: Int, limit: Int = INLINE_QUEUE_MAX): List<Song> {
        if (queue.isEmpty()) return emptyList()
        if (queue.size <= limit) return queue.map { it.slim() }
        val safeIdx = index.coerceIn(queue.indices)
        val before = (limit / 3).coerceAtMost(safeIdx)
        val start = (safeIdx - before).coerceAtLeast(0)
        val end = (start + limit).coerceAtMost(queue.size)
        return queue.subList(start, end).map { it.slim() }
    }

    /** Older builds kept a hidden "Groove · <device>" playlist per device: remove this user's. */
    private fun removeLegacyMailboxes() {
        if (store.read(LEGACY_CLEANED) == client()?.credentials?.username) return
        scope.launch {
            val c = client() ?: return@launch
            val me = c.credentials.username
            val mailboxes = runCatching { c.allPlaylists() }.getOrNull()?.filter { it.isContinuity && it.owner.equals(me, ignoreCase = true) } ?: return@launch
            val failed = mailboxes.count { runCatching { c.deletePlaylist(it.id) }.isFailure }
            if (failed == 0) store.write(LEGACY_CLEANED, me)
        }
    }

    private var lastIdentity = Identity()

    /** Still known while signing out, so the goodbye reaches the other devices. */
    private fun me(): Identity = identity().takeIf { it.username.isNotEmpty() }?.also { lastIdentity = it } ?: lastIdentity

    /** Estimates current playback position using local receive time ([DeviceStatus.seen]) so cross-device clock skew never shifts position. */
    private fun livePosition(status: DeviceStatus): Long {
        if (!status.playing) return status.pos.coerceAtLeast(0)
        val elapsed = if (status.seen > 0) (now() - status.seen).coerceAtLeast(0) else 0L
        return (status.pos + elapsed).coerceAtLeast(0)
    }

    /** Elapsed time since [status] paused, combining sender-clock pause age + receiver-clock time since receipt (immune to clock skew). */
    private fun pausedAgeMs(status: DeviceStatus, now: Long): Long {
        if (status.pausedAt <= 0L) return Long.MAX_VALUE
        val senderAge = (status.at - status.pausedAt).coerceAtLeast(0L)
        val localAge = if (status.seen > 0L) (now - status.seen).coerceAtLeast(0L) else 0L
        return senderAge + localAge
    }

    private fun Song.slim() = Song(id, title, artist, album, albumId, coverArt, duration, suffix = suffix, artistId = artistId)

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private fun newId() = "$deviceId-${now()}-${Random.nextInt(1000)}"

    private companion object {
        const val KIND = "continuity"
        const val CLIENT_NAME = "groove"
        const val LEGACY_CLEANED = "continuityLegacyCleaned"
        const val KEY_CLAIM = "continuity.claim"
        const val KEY_PAUSED_AT = "continuity.pausedAt"
        const val CATCH_UP_MS = 400L
        const val RELEASE_WAIT_MS = 3_000L
        const val HEARTBEAT_MS = 30_000L
        const val PLAYING_HEARTBEAT_MS = 10_000L
        const val ONLINE_MS = 75_000L
        const val PLAYING_ONLINE_MS = 25_000L
        const val LAN_GRACE_MS = 5_000L
        const val EXPIRE_EVERY_MS = 5_000L
        const val COMMAND_TTL_MS = 20_000L
        const val MAX_EXECUTED = 500
        const val PAUSED_ACTIVE_MS = 10 * 60_000L
        const val ELSEWHERE_POLL_MS = 15_000L
        const val ELSEWHERE_MS = 2 * 60_000L
        const val PLAYING_SAVE_MS = 20_000L
        const val INLINE_QUEUE_MAX = 150
        const val INLINE_STATUS_QUEUE_MAX = 60
        const val VOLUME_HOLD_MS = 600L
        const val VOLUME_SEND_INTERVAL_MS = 100L
    }
}
