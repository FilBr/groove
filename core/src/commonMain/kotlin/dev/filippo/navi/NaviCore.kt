package dev.filippo.navi

import dev.filippo.navi.continuity.Continuity
import dev.filippo.navi.continuity.ContinuityClient
import dev.filippo.navi.continuity.ServerContinuity
import dev.filippo.navi.continuity.RemoteCommand
import dev.filippo.navi.continuity.RemoteSession
import dev.filippo.navi.discover.SoulSyncClient
import dev.filippo.navi.discover.SoulSyncSettings
import dev.filippo.navi.discover.SoulSyncState
import dev.filippo.navi.platform.KeyValueStore
import dev.filippo.navi.platform.ResponseCache
import dev.filippo.navi.player.AudioEngine
import dev.filippo.navi.player.AutoRadio
import dev.filippo.navi.player.PlayerController
import dev.filippo.navi.player.QueueMemory
import dev.filippo.navi.subsonic.Credentials
import dev.filippo.navi.subsonic.Song
import dev.filippo.navi.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** A Navidrome instance remembered for the login form; headers are one `Name: value` per line. */
data class SavedServer(val url: String, val username: String, val headers: String)

data class HubSettings(val url: String, val token: String, val deviceName: String)

/** What the player bar shows: this device, or the remote device that is currently playing. */
data class NowPlaying(
    val queue: List<Song>,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    val remoteDeviceName: String?,
    val remote: RemoteSession?,
) {
    val current: Song? get() = queue.getOrNull(index)
}

@OptIn(ExperimentalUuidApi::class, ExperimentalCoroutinesApi::class)
class NaviCore(
    private val store: KeyValueStore,
    engine: AudioEngine,
    private val platform: String,
    private val defaultDeviceName: String,
    val scope: CoroutineScope,
    private val cache: ResponseCache? = null,
) {
    constructor(store: KeyValueStore, engine: AudioEngine, platform: String, defaultDeviceName: String, cache: ResponseCache?) :
        this(store, engine, platform, defaultDeviceName, MainScope(), cache)

    val http = HttpClient {
        install(WebSockets) { pingIntervalMillis = 20.seconds.inWholeMilliseconds }
        install(HttpTimeout) { connectTimeoutMillis = 10_000 }
    }

    private val _credentials = MutableStateFlow(loadCredentials())
    val credentials: StateFlow<Credentials?> = _credentials.asStateFlow()

    private var lastClient: SubsonicClient? = null

    // Reuses the client for unchanged credentials so screens don't reload twice at startup.
    private fun clientFor(c: Credentials?): SubsonicClient? =
        if (c == null) null
        else lastClient?.takeIf { it.credentials == c } ?: SubsonicClient(http, c, cache).also { lastClient = it }

    val client: StateFlow<SubsonicClient?> = _credentials
        .map { clientFor(it) }
        .stateIn(scope, SharingStarted.Eagerly, clientFor(_credentials.value))

    val player = PlayerController(engine, { client.value }, scope)

    private val queueMemory = QueueMemory(store, player, { client.value }, scope)
    private var resuming = false

    private val radio = AutoRadio(store, player, { client.value }, scope)

    /** When on, similar songs (AudioMuse-AI via getSimilarSongs) are queued as the queue runs out. */
    var autoplay: Boolean
        get() = radio.enabled
        set(value) { radio.enabled = value }

    /** Whether pages show SoulSync music that isn't in the library. */
    var showMissing: Boolean
        get() = store.read("showMissing") != "false"
        set(value) { store.write("showMissing", if (value) null else "false") }

    private val _soulSync = MutableStateFlow(loadSoulSync())
    /** Present when a SoulSync instance is configured: finds missing music and wishlists it. */
    val soulSync: StateFlow<SoulSyncClient?> = _soulSync.asStateFlow()

    val soulSyncSettings: SoulSyncSettings
        get() = SoulSyncSettings(store.read("soulsyncUrl").orEmpty(), store.read("soulsyncKey").orEmpty())

    fun saveSoulSync(url: String, apiKey: String) {
        store.write("soulsyncUrl", url.trim().ifEmpty { null })
        store.write("soulsyncKey", apiKey.trim().ifEmpty { null })
        _soulSync.value = loadSoulSync()
    }

    /** Uses a SoulSync instance for this run only, without saving it (screenshot testing). */
    fun previewSoulSync(url: String, apiKey: String) {
        _soulSync.value = SoulSyncClient(http, SoulSyncSettings(url, apiKey))
    }

    /** Verifies a URL and key before saving them; returns the server version if reported. */
    @Throws(Exception::class)
    suspend fun testSoulSync(url: String, apiKey: String): String =
        SoulSyncClient(http, SoulSyncSettings(url, apiKey)).check()

    /** Current wishlist and downloads, or null without SoulSync. */
    @Throws(Exception::class)
    suspend fun soulSyncState(): SoulSyncState? {
        val client = _soulSync.value ?: return null
        val wishlist = client.wishlist()
        val downloads = runCatching { client.downloads() }.getOrDefault(emptyList())
        return SoulSyncState(wishlist, downloads)
    }

    private fun loadSoulSync(): SoulSyncClient? =
        soulSyncSettings.takeIf { it.configured }?.let { SoulSyncClient(http, it) }

    val deviceId: String = store.read("deviceId") ?: Uuid.random().toString().also { store.write("deviceId", it) }

    private val _hub = MutableStateFlow(loadHub())
    val hub: StateFlow<HubSettings> = _hub.asStateFlow()

    private val _continuity = MutableStateFlow<Continuity?>(null)
    /** Present while signed in: through the hub when one is configured, otherwise through Navidrome. */
    val continuity: StateFlow<Continuity?> = _continuity.asStateFlow()

    private val foregroundFlow = MutableStateFlow(true)

    /** Set false while the app is in the background so Continuity polls only during playback. */
    var foreground: Boolean
        get() = foregroundFlow.value
        set(value) { foregroundFlow.value = value }

    private val focusedFlow = MutableStateFlow(true)

    /** Whether the user is looking at the app right now; other devices then poll faster for its commands. */
    var focused: Boolean
        get() = focusedFlow.value
        set(value) { focusedFlow.value = value }

    private val remoteInfo = _continuity.flatMapLatest { c ->
        if (c == null) flowOf(null)
        else combine(c.activeDeviceId, c.devices, c.remote) { active, devices, remote ->
            val device = devices.firstOrNull { it.id == active && it.id != deviceId }
            if (device != null && remote != null) device.name to remote else null
        }
    }

    val nowPlaying: StateFlow<NowPlaying> = combine(player.state, remoteInfo) { local, remote ->
        if (remote != null) {
            val (name, session) = remote
            val song = session.state.queue.getOrNull(session.state.index)
            NowPlaying(session.state.queue, session.state.index, session.positionNow(), (song?.duration ?: 0) * 1000L,
                session.state.playing, name, session)
        } else {
            NowPlaying(local.queue, local.index, local.positionMs, local.durationMs, local.playing, null, null)
        }
    }.stateIn(scope, SharingStarted.Eagerly, NowPlaying(emptyList(), -1, 0, 0, false, null, null))

    init {
        restartContinuity()
        watchScrobbles()
    }

    /** The last instance signed in to, kept after signing out so the login form can be pre-filled. */
    val savedServer: SavedServer?
        get() = store.read("lastServer")?.let { SavedServer(it, store.read("lastUsername").orEmpty(), store.read("lastHeaders").orEmpty()) }

    @Throws(Exception::class)
    suspend fun login(serverUrl: String, username: String, password: String, headers: Map<String, String>) {
        val url = serverUrl.trim().let { if ("://" in it) it else "https://$it" }
        val creds = Credentials.fromPassword(url, username.trim(), password, headers)
        SubsonicClient(http, creds).ping()
        store.write("lastServer", creds.serverUrl)
        store.write("lastUsername", creds.username)
        store.write("lastHeaders", headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null })
        store.write("server", creds.serverUrl)
        store.write("username", creds.username)
        store.write("token", creds.token)
        store.write("salt", creds.salt)
        store.write("headers", headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null })
        _credentials.value = creds
        restartContinuity()
        if (resuming) queueMemory.restore()
    }

    /** Reloads the last queue (paused, at its saved position) and keeps saving it from now on. */
    fun resumeLastSession() {
        resuming = true
        if (_credentials.value != null) queueMemory.restore()
    }

    @Throws(Exception::class)
    suspend fun saveSession() {
        queueMemory.saveNow()
        (_continuity.value as? ServerContinuity)?.leave()
    }

    fun logout() {
        queueMemory.stop()
        player.pause()
        listOf("server", "username", "token", "salt", "headers").forEach { store.write(it, null) }
        _credentials.value = null
        restartContinuity()
    }

    fun saveHub(settings: HubSettings) {
        store.write("hubUrl", settings.url.trim().ifEmpty { null })
        store.write("hubToken", settings.token.ifEmpty { null })
        store.write("deviceName", settings.deviceName.trim().ifEmpty { null })
        _hub.value = loadHub()
        restartContinuity()
    }

    /** Device that should receive playback controls, or null to act locally. */
    private fun remoteTarget(): String? =
        nowPlaying.value.remote?.let { _continuity.value?.activeDeviceId?.value }

    private fun control(command: RemoteCommand, local: () -> Unit) {
        val target = remoteTarget()
        val c = _continuity.value
        if (target != null && c != null) c.command(target, command) else local()
    }

    fun playSongs(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val (list, index) = if (shuffle) songs.shuffled() to 0 else songs to startIndex
        control(RemoteCommand("load", index.toLong(), list)) { player.load(list, index) }
    }

    fun toggle() = control(RemoteCommand("toggle")) { player.toggle() }
    fun next() = control(RemoteCommand("next")) { player.next() }
    fun previous() = control(RemoteCommand("previous")) { player.previous() }
    fun seekTo(ms: Long) = control(RemoteCommand("seek", ms)) { player.seekTo(ms) }
    fun skipTo(index: Int) = control(RemoteCommand("skipTo", index.toLong())) { player.skipTo(index) }

    fun playOn(targetDeviceId: String) {
        _continuity.value?.transferTo(targetDeviceId)
    }

    private fun restartContinuity() {
        _continuity.value?.stop()
        _continuity.value = null
        val hub = _hub.value
        if (_credentials.value == null) return
        if (hub.url.isBlank() || hub.token.isBlank()) {
            _continuity.value = ServerContinuity(scope, player, queueMemory, { client.value }, store, deviceId, hub.deviceName, platform, foregroundFlow, focusedFlow)
                .also { it.start() }
            return
        }
        _continuity.value = ContinuityClient(
            http = http,
            scope = scope,
            player = player,
            deviceId = deviceId,
            deviceName = hub.deviceName,
            platform = platform,
            hubUrl = hub.url,
            hubToken = hub.token,
        ).also { it.start() }
    }

    private fun watchScrobbles() = scope.launch {
        var lastId: String? = null
        var lastDurationMs = 0L
        var maxPosition = 0L
        player.state.collect { s ->
            val song = s.current
            if (song?.id != lastId) {
                val prev = lastId
                if (prev != null && lastDurationMs > 30_000 && maxPosition >= minOf(lastDurationMs / 2, 240_000)) {
                    launch { runCatching { client.value?.scrobble(prev, submission = true) } }
                }
                if (song != null) launch { runCatching { client.value?.scrobble(song.id, submission = false) } }
                lastId = song?.id
                maxPosition = 0
            }
            lastDurationMs = s.durationMs
            if (s.positionMs > maxPosition) maxPosition = s.positionMs
        }
    }

    private fun loadCredentials(): Credentials? {
        val server = store.read("server") ?: return null
        val headers = store.read("headers").orEmpty().lines().mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()
        return Credentials(
            serverUrl = server,
            username = store.read("username") ?: return null,
            token = store.read("token") ?: return null,
            salt = store.read("salt") ?: return null,
            headers = headers,
        )
    }

    private fun loadHub() = HubSettings(
        url = store.read("hubUrl").orEmpty(),
        token = store.read("hubToken").orEmpty(),
        deviceName = store.read("deviceName") ?: defaultDeviceName,
    )
}
