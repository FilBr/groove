package dev.filippo.groove

import dev.filippo.groove.setup.SetupStep
import dev.filippo.groove.subsonic.redact
import kotlin.time.Clock
import dev.filippo.groove.subsonic.ScrobbleQueue
import dev.filippo.groove.cast.CastManager
import dev.filippo.groove.cast.SwitchingEngine
import dev.filippo.groove.continuity.Continuity
import dev.filippo.groove.continuity.Elsewhere
import dev.filippo.groove.continuity.GrooveContinuity
import dev.filippo.groove.continuity.Identity
import dev.filippo.groove.continuity.RemoteCommand
import dev.filippo.groove.continuity.RemoteSession
import dev.filippo.groove.continuity.SidecarLink
import dev.filippo.groove.demo.DemoFixtures
import dev.filippo.groove.discover.AcquireBackend
import dev.filippo.groove.discover.AcquireClient
import dev.filippo.groove.discover.AurralClient
import dev.filippo.groove.discover.AurralSettings
import dev.filippo.groove.discover.DiscoverTrack
import dev.filippo.groove.discover.Names
import dev.filippo.groove.discover.SoulSyncClient
import dev.filippo.groove.discover.SoulSyncSettings
import dev.filippo.groove.discover.SoulSyncState
import dev.filippo.groove.downloads.Downloads
import dev.filippo.groove.library.AlbumSort
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.LibraryRepository
import dev.filippo.groove.library.LibrarySync
import dev.filippo.groove.library.SourceFilter
import dev.filippo.groove.library.SyncStatus
import dev.filippo.groove.library.UnifiedArtist
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.AutoRadio
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.PlayerController
import dev.filippo.groove.player.QueueMemory
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.player.ReplayGainMode
import dev.filippo.groove.player.StreamQuality
import dev.filippo.groove.player.TrackVariant
import dev.filippo.groove.player.VariantDisplay
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.JellyfinDialect
import dev.filippo.groove.provider.JellyfinProvider
import dev.filippo.groove.provider.LmsProvider
import dev.filippo.groove.provider.LocalFilesProvider
import dev.filippo.groove.provider.MusicProvider
import dev.filippo.groove.provider.OpenSubsonicProvider
import dev.filippo.groove.provider.PlexAccountClient
import dev.filippo.groove.provider.PlexConnection
import dev.filippo.groove.provider.PlexPin
import dev.filippo.groove.provider.PlexProvider
import dev.filippo.groove.provider.PlexResource
import dev.filippo.groove.provider.ProviderFactory
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.provider.ServerManager
import dev.filippo.groove.provider.WebDavProvider
import dev.filippo.groove.provider.normalizeLocalPath
import dev.filippo.groove.search.SearchHistory
import dev.filippo.groove.player.withoutVariants
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.AlbumDetail
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ArtistDetail
import dev.filippo.groove.subsonic.ArtistInfo
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.PlaylistDetail
import dev.filippo.groove.subsonic.SearchResult
import dev.filippo.groove.subsonic.ServerStatus
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.serialization.json.Json
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import dev.filippo.groove.share.SongLinkResolver
import dev.filippo.groove.share.SongLinks
import dev.filippo.groove.share.LinkCache
import dev.filippo.groove.share.SpotifyApi
import dev.filippo.groove.share.YouTubeApi
import dev.filippo.groove.sync.LOGIN_KEYS
import dev.filippo.groove.sync.SettingsSync
import dev.filippo.groove.sync.SyncedStore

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
    val shuffle: Boolean = false,
    val repeat: Int = RepeatMode.OFF,
) {
    val current: Song? get() = queue.getOrNull(index)
}

/** Result of resolving a canonical or bare item ID to its originating server and provider. */
data class ResolvedTarget(
    val serverId: String,
    val remoteId: String,
    val provider: MusicProvider,
)

/** Rolling song cache size until changed in Settings. */
const val DEFAULT_SONG_CACHE = 2L * 1024 * 1024 * 1024

private fun defaultHttpClient(): HttpClient = HttpClient {
    install(WebSockets) { pingIntervalMillis = 20.seconds.inWholeMilliseconds }
    install(HttpTimeout) { connectTimeoutMillis = 10_000 }
}

@OptIn(ExperimentalUuidApi::class, ExperimentalCoroutinesApi::class)
class GrooveCore internal constructor(
    store: KeyValueStore,
    engine: AudioEngine,
    private val platform: String,
    private val defaultDeviceName: String,
    val scope: CoroutineScope,
    private val cache: ResponseCache?,
    libraryDbPath: String,
    val http: HttpClient,
) {
    constructor(
        store: KeyValueStore,
        engine: AudioEngine,
        platform: String,
        defaultDeviceName: String,
        scope: CoroutineScope,
        cache: ResponseCache? = null,
        libraryDbPath: String = LibraryDatabase.IN_MEMORY_PATH,
    ) : this(store, engine, platform, defaultDeviceName, scope, cache, libraryDbPath, defaultHttpClient())

    constructor(
        store: KeyValueStore,
        engine: AudioEngine,
        platform: String,
        defaultDeviceName: String,
        cache: ResponseCache?,
    ) : this(store, engine, platform, defaultDeviceName, MainScope(), cache, LibraryDatabase.IN_MEMORY_PATH, defaultHttpClient())

    constructor(
        store: KeyValueStore,
        engine: AudioEngine,
        platform: String,
        defaultDeviceName: String,
        cache: ResponseCache?,
        libraryDbPath: String,
    ) : this(store, engine, platform, defaultDeviceName, MainScope(), cache, libraryDbPath, defaultHttpClient())

    private val store = SyncedStore(store)
    internal val scrobbles = ScrobbleQueue(this.store)

    private val _credentials = MutableStateFlow(loadCredentials())
    val credentials: StateFlow<Credentials?> = _credentials.asStateFlow()

    private val _setupDone = MutableStateFlow(
        // "1" done, "0" pending; installs signed in before setup existed skip it.
        (store.read("setupDone") ?: (if (_credentials.value != null) "1" else "0").also { store.write("setupDone", it) }) == "1",
    )
    /** Whether this device has finished (or skipped) the setup shown after signing in. Per device. */
    val setupDone: StateFlow<Boolean> = _setupDone.asStateFlow()

    fun finishSetup() {
        store.write("setupDone", "1")
        _setupDone.value = true
    }

    /** Shows setup again on this device; signing out does this too. */
    fun restartSetup() {
        store.write("setupDone", "0")
        _setupDone.value = false
    }

    /** Whether a setup step already has something set up, e.g. after joining with a code. */
    fun isSetUp(step: SetupStep): Boolean = when (step) {
        SetupStep.HOME -> homeWifi.value.isNotEmpty() || localServer.value.isNotBlank()
        SetupStep.SPEAKERS -> cast.homeAssistant.configured
        SetupStep.DISCOVER -> anyDiscoverConfigured || spotifyConfigured || youTubeConfigured
        SetupStep.DEVICES -> sync.state.value.paired
    }

    private var lastClient: SubsonicClient? = null

    private val _localServer = MutableStateFlow(store.read("localServer").orEmpty())
    /** Optional LAN address of the same server, used instead of the public one whenever it answers. */
    val localServer: StateFlow<String> = _localServer.asStateFlow()

    private val _usingLocal = MutableStateFlow(store.read("usingLocal") == "1" && _localServer.value.isNotBlank())
    val usingLocal: StateFlow<Boolean> = _usingLocal.asStateFlow()

    private val _homeWifi = MutableStateFlow(store.read("homeWifi")?.split('\n')?.filter { it.isNotBlank() }.orEmpty())
    /** Wi-Fi names where the local address is used; empty means wherever it answers. */
    val homeWifi: StateFlow<List<String>> = _homeWifi.asStateFlow()

    private val _wifiName = MutableStateFlow<String?>(null)
    /** The Wi-Fi this device is on: null when unknown (no permission), "" when not on Wi-Fi. */
    val wifiName: StateFlow<String?> = _wifiName.asStateFlow()

    fun saveHomeWifi(names: List<String>) {
        val clean = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        store.write("homeWifi", clean.joinToString("\n").ifEmpty { null })
        _homeWifi.value = clean
        serverManager.invalidateProviders()
        probeLocal()
        cast.recheckHomeAssistant()
        recheckDiscover()
    }

    /** Platforms report the current Wi-Fi name here (null if it can't be read, "" when not on Wi-Fi). */
    fun wifiChanged(name: String?) {
        if (name == _wifiName.value) return
        _wifiName.value = name
        // Leaving Wi-Fi for mobile data makes any LAN localUrl unreachable immediately; don't wait 800ms for probeLocal.
        if (!atHome() && _usingLocal.value) {
            _usingLocal.value = false
            store.write("usingLocal", null)
        }
        serverManager.invalidateProviders()
        probeLocal()
        cast.recheckHomeAssistant()
        recheckDiscover()
    }

    /** Whether the local address should be tried on this network. */
    private fun atHome(): Boolean {
        val wifi = _wifiName.value
        if (wifi == "") return false
        val homes = _homeWifi.value
        return homes.isEmpty() || wifi == null || wifi in homes
    }

    private val serverStatus = ServerStatus().also { it.onFailure = { scope.launch { if (!checking) checkServer() } } }

    private val _offlineOnly = MutableStateFlow(store.read("offlineOnly") == "1").also { serverStatus.offlineOnly.value = it.value }
    /** Offline mode: no server requests; only downloads play and pages come from what's saved. */
    val offlineOnly: StateFlow<Boolean> = _offlineOnly.asStateFlow()

    /** Whether the last server request got an answer. */
    val serverReachable: StateFlow<Boolean> = serverStatus.reachable

    /** Offline mode is on or the server can't be reached: only downloaded songs play. */
    val offline: StateFlow<Boolean> = combine(_offlineOnly, serverStatus.reachable) { only, reachable -> only || !reachable }
        .stateIn(scope, SharingStarted.Eagerly, _offlineOnly.value)

    fun setOfflineOnly(on: Boolean) {
        store.write("offlineOnly", if (on) "1" else null)
        serverStatus.offlineOnly.value = on
        _offlineOnly.value = on
        updateDownloadsAllowed()
        if (!on) checkServer()
    }

    private var checkJob: Job? = null
    private val checking get() = checkJob?.isActive == true

    /** Two failed pings mark the server unreachable; then it's pinged every 20 s until it answers. */
    private fun checkServer() {
        if (demoMode) return
        checkJob?.cancel()
        checkJob = scope.launch {
            var misses = 0
            while (!_offlineOnly.value) {
                val c = client.value ?: break
                val ok = runCatching { withTimeout(8_000) { SubsonicClient(http, c.credentials, null, c.baseUrl).ping() } }.isSuccess
                if (ok) { serverStatus.reached(true); break }
                if (++misses >= 2) serverStatus.reached(false)
                delay(if (misses < 2) 3_000 else 20_000)
            }
        }
    }

    private fun baseUrl(c: Credentials, local: Boolean) = _localServer.value.takeIf { local && it.isNotBlank() } ?: c.serverUrl

    // Reuses the client for unchanged credentials so screens don't reload twice at startup.
    private fun clientFor(c: Credentials?, local: Boolean): SubsonicClient? {
        if (c == null) return null
        val base = baseUrl(c, local)
        val status = if (demoMode) null else serverStatus
        return lastClient?.takeIf { it.credentials == c && it.baseUrl == base } ?: SubsonicClient(http, c, cache, base, status).also { lastClient = it }
    }

    private val _client = MutableStateFlow(clientFor(_credentials.value, _usingLocal.value))
    val client: StateFlow<SubsonicClient?> = _client.asStateFlow()

    private fun refreshClient() {
        _client.value = clientFor(_credentials.value, _usingLocal.value)
    }

    init {
        scope.launch {
            combine(_credentials, _usingLocal, _localServer) { c, local, _ -> clientFor(c, local) }
                .collect { _client.value = it }
        }
    }

    private fun effectiveBaseUrl(config: ServerConfig): String {
        val local = config.localUrl.trim().trimEnd('/').takeIf { it.isNotBlank() }
        if (local == null || !atHome()) return config.url.trimEnd('/')
        if (config.id == ServerManager.PRIMARY_SERVER_ID && _localServer.value.isNotBlank()) {
            return if (_usingLocal.value) local else config.url.trimEnd('/')
        }
        return local
    }

    val deviceId: String = store.read("deviceId") ?: Uuid.random().toString().also { store.write("deviceId", it) }

    private fun currentDeviceName(): String =
        store.read("deviceName")?.takeIf { it.isNotBlank() } ?: defaultDeviceName

    val serverManager = ServerManager(
        this.store,
        mapOf(
            ProviderType.OPENSUBSONIC to ProviderFactory { config, auth ->
                OpenSubsonicProvider(
                    http = http,
                    config = config,
                    auth = auth,
                    cache = cache,
                    baseUrl = effectiveBaseUrl(config),
                    status = serverStatus,
                )
            },
            ProviderType.JELLYFIN to ProviderFactory { config, auth ->
                JellyfinProvider(
                    http = http,
                    config = config,
                    auth = auth,
                    baseUrl = effectiveBaseUrl(config),
                    deviceName = currentDeviceName(),
                    defaultDeviceId = deviceId,
                )
            },
            ProviderType.EMBY to ProviderFactory { config, auth ->
                JellyfinProvider(
                    http = http,
                    config = config,
                    auth = auth,
                    baseUrl = effectiveBaseUrl(config),
                    deviceName = currentDeviceName(),
                    defaultDeviceId = deviceId,
                )
            },
            ProviderType.PLEX to ProviderFactory { config, auth ->
                PlexProvider(
                    http = http,
                    config = config,
                    auth = auth,
                    baseUrl = effectiveBaseUrl(config),
                    defaultClientId = deviceId,
                )
            },
            ProviderType.LMS to ProviderFactory { config, auth ->
                LmsProvider(
                    http = http,
                    config = config,
                    auth = auth,
                    baseUrl = effectiveBaseUrl(config),
                )
            },
            ProviderType.WEBDAV to ProviderFactory { config, auth ->
                WebDavProvider(
                    http = http,
                    config = config,
                    auth = auth,
                    baseUrl = effectiveBaseUrl(config),
                )
            },
            ProviderType.LOCAL to ProviderFactory { config, _ ->
                LocalFilesProvider(config = config)
            },
        ),
    )

    val libraryDb = LibraryDatabase(libraryDbPath).also { db ->
        serverManager.list().forEach { db.upsertServer(it) }
    }
    val library = LibraryRepository(libraryDb)
    val librarySync = LibrarySync(libraryDb, serverManager)

    val servers: StateFlow<List<ServerConfig>> = serverManager.servers
    val syncStatus: StateFlow<Map<String, SyncStatus>> = librarySync.status

    private val _sourceFilter = MutableStateFlow(loadSourceFilter())
    val sourceFilter: StateFlow<SourceFilter> = _sourceFilter.asStateFlow()

    fun setSourceFilter(filter: SourceFilter) {
        val clean = filter.serverIds.filter { it.isNotBlank() }.toSet()
        store.write("sourceFilter", if (clean.isEmpty()) null else Json.encodeToString(clean.sorted()))
        _sourceFilter.value = SourceFilter(clean)
    }

    fun addServer(config: ServerConfig, auth: ServerAuth) {
        serverManager.upsert(config, auth)
        serverManager.get(config.id)?.let { libraryDb.upsertServer(it) }
        if (!demoMode && (resuming || backgroundStarted) && config.enabled && config.type != ProviderType.LOCAL && _continuity.value == null) {
            restartContinuity()
        }
    }

    fun updateServer(config: ServerConfig, auth: ServerAuth? = null) {
        serverManager.upsert(config, auth)
        serverManager.get(config.id)?.let { libraryDb.upsertServer(it) }
        if (!demoMode && (resuming || backgroundStarted) && config.enabled && config.type != ProviderType.LOCAL && _continuity.value == null) {
            restartContinuity()
        }
    }

    fun removeServer(id: String) {
        serverManager.remove(id)
        libraryDb.deleteServerLibrary(id)
        librarySync.clearStatus(id)
        if (id in _sourceFilter.value.serverIds) {
            setSourceFilter(SourceFilter(_sourceFilter.value.serverIds - id))
        }
    }

    fun setServerEnabled(id: String, enabled: Boolean) {
        serverManager.setEnabled(id, enabled)
        serverManager.get(id)?.let { libraryDb.upsertServer(it) }
    }

    @Throws(Exception::class)
    suspend fun syncLibraries(serverId: String? = null) {
        if (serverId != null) librarySync.syncServer(serverId) else librarySync.syncAll()
    }

    @Throws(Exception::class)
    suspend fun testServer(config: ServerConfig, auth: ServerAuth): String {
        val provider = serverManager.createProvider(config, auth)
            ?: throw IllegalArgumentException("Unsupported server type: ${config.type}")
        return runCatching {
            withTimeout(8_000) {
                provider.ping()
                runCatching { provider.serverVersion() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Reachable"
            }
        }.getOrElse { throw Exception("Not reachable: ${redact(it.message) ?: it::class.simpleName}") }
    }

    private fun primaryProvider(): MusicProvider? {
        serverManager.provider(ServerManager.PRIMARY_SERVER_ID)?.let { return it }
        client.value?.let { c ->
            val cfg = ServerConfig(
                id = ServerManager.PRIMARY_SERVER_ID,
                name = ServerManager.deriveServerName(c.credentials.serverUrl),
                type = ProviderType.OPENSUBSONIC,
                url = c.credentials.serverUrl,
                localUrl = _localServer.value,
                username = c.credentials.username,
                headers = c.credentials.headers,
            )
            return OpenSubsonicProvider(cfg, c)
        }
        return serverManager.list().firstOrNull { it.enabled }?.let { serverManager.provider(it.id) }
    }

    /** Resolves a canonical or legacy bare ID to its server ID, remote ID, and provider. */
    fun resolve(id: String): ResolvedTarget? {
        val parsed = CanonicalId.parse(id)
        if (parsed != null) {
            val provider = serverManager.provider(parsed.serverId) ?: return null
            return ResolvedTarget(parsed.serverId, parsed.remoteId, provider)
        }
        val primary = primaryProvider() ?: return null
        return ResolvedTarget(primary.config.id, id, primary)
    }

    fun streamUrl(song: Song, quality: StreamQuality = StreamQuality.ORIGINAL): String? {
        val target = resolve(song.id) ?: return null
        return target.provider.streamUrl(target.remoteId, quality.maxBitRate, quality.format)
    }

    fun streamUrlFrom(song: Song, offsetSeconds: Int): String? {
        val target = resolve(song.id) ?: return null
        return target.provider.streamUrlFrom(target.remoteId, offsetSeconds)
    }

    fun downloadUrl(song: Song): String? {
        val target = resolve(song.id) ?: return null
        return target.provider.downloadUrl(target.remoteId)
    }

    fun coverUrl(coverArt: String?, size: Int = 300, serverId: String? = null): String? {
        val raw = coverArt?.takeIf { it.isNotBlank() } ?: return null
        if (!serverId.isNullOrEmpty()) {
            val provider = serverManager.provider(serverId) ?: return null
            val parsed = CanonicalId.parse(raw)
            val remote = if (parsed != null && parsed.serverId == serverId) parsed.remoteId else raw
            return provider.coverUrl(remote, size)
        }
        val parsed = CanonicalId.parse(raw)
        if (parsed != null) {
            val provider = serverManager.provider(parsed.serverId) ?: return null
            return provider.coverUrl(parsed.remoteId, size)
        }
        return primaryProvider()?.coverUrl(raw, size)
    }

    fun authHeadersFor(id: String): Map<String, String> =
        resolve(id)?.provider?.authHeaders().orEmpty()

    /** Extracts a configured server ID from a canonical entity or cover ID, or null for bare/synthetic IDs. */
    fun serverIdOf(entityId: String?): String? {
        val raw = entityId?.takeIf { it.isNotBlank() } ?: return null
        val parsed = CanonicalId.parse(raw) ?: return null
        return parsed.serverId.takeIf { serverManager.get(it) != null }
    }

    fun coverAuthHeaders(coverArt: String?, serverId: String? = null): Map<String, String> {
        val sid = serverId?.takeIf { it.isNotBlank() } ?: serverIdOf(coverArt)
        if (sid != null) return serverManager.provider(sid)?.authHeaders().orEmpty()
        return primaryProvider()?.authHeaders().orEmpty()
    }

    /** Scopes cover cache keys per server so identical remote cover IDs never collide on disk. */
    fun coverCacheKey(coverArt: String, serverId: String? = null): String =
        if (!serverId.isNullOrEmpty() && CanonicalId.parse(coverArt) == null) CanonicalId(serverId, coverArt).encode() else coverArt

    /** Watches configured servers and online state, syncing libraries in the background without blocking startup. */
    private var backgroundSyncJob: Job? = null
    private var backgroundStarted: Boolean = false

    fun startBackgroundSync() {
        backgroundStarted = true
        if (!demoMode && _continuity.value == null && hasNetworkServer()) restartContinuity()
        backgroundSyncJob?.cancel()
        backgroundSyncJob = scope.launch {
            // Skip automatic full-library crawls for single-Navidrome setups (which query live) and on metered mobile data.
            combine(servers, offline, _metered) { list, off, metered ->
                val enabled = list.filter { it.enabled }
                val needsIndex = enabled.size > 1 || (enabled.size == 1 && (enabled[0].id != ServerManager.PRIMARY_SERVER_ID || enabled[0].type != ProviderType.OPENSUBSONIC))
                Triple(needsIndex, off, metered)
            }
                .distinctUntilChanged()
                .collect { (needsIndex, off, metered) ->
                    if (!needsIndex && !demoMode && library.hasSyncedData()) {
                        // Drop stale pre-0.3.0 primary SQLite rows so single-Navidrome never serves purged album IDs.
                        libraryDb.deleteServerLibrary(ServerManager.PRIMARY_SERVER_ID)
                    } else if (needsIndex && !off && metered != true) {
                        launch { runCatching { syncLibraries() } }
                    }
                }
        }
    }

    /** Clears cached API metadata and refreshes the SQLite index (or purges stale primary rows on single-Navidrome). */
    fun clearMetadataCache() {
        cache?.clear()
        if (demoMode) return
        if (useUnifiedLibrary()) {
            scope.launch { runCatching { syncLibraries() } }
        } else if (library.hasSyncedData()) {
            libraryDb.deleteServerLibrary(ServerManager.PRIMARY_SERVER_ID)
        }
        recheckDiscover()
    }

    /** Whether Library and Search should read from the unified SQLite index instead of live single-server calls. */
    fun useUnifiedLibrary(): Boolean {
        val enabled = servers.value.filter { it.enabled }
        if (enabled.size > 1) return true
        if (enabled.size == 1 && (enabled[0].id != ServerManager.PRIMARY_SERVER_ID || enabled[0].type != ProviderType.OPENSUBSONIC)) return true
        return sourceFilter.value.serverIds.isNotEmpty() && library.hasSyncedData()
    }

    fun newServerId(): String = Uuid.random().toString()

    fun openSubsonicAuth(url: String, username: String, secret: String): ServerAuth {
        val trimmed = secret.trim()
        if (trimmed.startsWith(Credentials.API_KEY_PREFIX)) return ServerAuth.ApiKey(trimmed)
        val creds = Credentials.fromPassword(url, username.trim(), trimmed)
        return ServerAuth.SubsonicToken(creds.token, creds.salt)
    }

    /** Authenticates a Jellyfin or Emby server via API key or username/password, verifies reachability, and returns config + auth. */
    @Throws(Exception::class)
    suspend fun authenticateJellyfin(
        type: ProviderType,
        serverUrl: String,
        username: String,
        password: String,
        apiKey: String = "",
        headers: Map<String, String> = emptyMap(),
    ): Pair<ServerConfig, ServerAuth> {
        val dialect = JellyfinDialect.forType(type)
        val rawUrl = serverUrl.trim()
        require(rawUrl.isNotEmpty()) { "Server URL must not be blank" }
        val fullUrl = (if ("://" in rawUrl) rawUrl else "https://$rawUrl").trimEnd('/')
        val cleanUser = username.trim()
        val cleanKey = apiKey.trim()
        val devName = currentDeviceName()

        val (auth, resolvedUser) = runCatching {
            withTimeout(10_000) {
                if (cleanKey.isNotEmpty()) {
                    JellyfinProvider.authenticateApiKey(
                        http = http,
                        baseUrl = fullUrl,
                        apiKey = cleanKey,
                        username = cleanUser,
                        deviceId = deviceId,
                        dialect = dialect,
                        deviceName = devName,
                        headers = headers,
                    )
                } else {
                    require(cleanUser.isNotEmpty()) { "Username is required when signing in with a password" }
                    val token = JellyfinProvider.authenticateByName(
                        http = http,
                        baseUrl = fullUrl,
                        username = cleanUser,
                        password = password,
                        deviceId = deviceId,
                        dialect = dialect,
                        deviceName = devName,
                        headers = headers,
                    )
                    token to cleanUser
                }
            }
        }.getOrElse { throw Exception(redact(it.message) ?: it::class.simpleName ?: "Authentication failed") }

        val config = ServerConfig(
            id = newServerId(),
            name = serverDisplayName(fullUrl),
            type = type,
            url = fullUrl,
            username = resolvedUser,
            headers = headers,
        )
        testServer(config, auth)
        return config to auth
    }

    private fun plexAccount(clientId: String = deviceId): PlexAccountClient =
        PlexAccountClient(http, clientId.trim().ifEmpty { deviceId })

    fun plexAuth(token: String, clientId: String = deviceId): ServerAuth =
        ServerAuth.AccessToken(token = token.trim(), clientId = clientId.trim().ifEmpty { deviceId })

    fun plexUrls(connections: List<PlexConnection>): Pair<String, String> =
        plexAccount().pickUrls(connections)

    @Throws(Exception::class)
    suspend fun startPlexPin(): PlexPin = plexAccount().createPin()

    @Throws(Exception::class)
    suspend fun pollPlexPin(pin: PlexPin): String? = plexAccount().pollPin(pin.id, pin.code)

    @Throws(Exception::class)
    suspend fun plexResources(token: String): List<PlexResource> = plexAccount().resources(token.trim())

    @Throws(Exception::class)
    suspend fun connectPlexServer(
        name: String,
        url: String,
        localUrl: String = "",
        token: String,
        clientId: String = deviceId,
    ): ServerConfig {
        val cleanToken = token.trim()
        require(cleanToken.isNotEmpty()) { "Plex token is required" }
        val rawUrl = url.trim()
        require(rawUrl.isNotEmpty()) { "Plex server URL is required" }
        val fullUrl = (if ("://" in rawUrl) rawUrl else "https://$rawUrl").trimEnd('/')
        val rawLocal = localUrl.trim()
        val fullLocal = if (rawLocal.isBlank()) "" else (if ("://" in rawLocal) rawLocal else "http://$rawLocal").trimEnd('/')
        val resolvedClientId = clientId.trim().ifEmpty { deviceId }
        val displayName = name.trim().ifEmpty { serverDisplayName(fullUrl) }
        val username = runCatching {
            withTimeout(4_000) { plexAccount(resolvedClientId).username(cleanToken) }
        }.getOrNull().orEmpty()
        val config = ServerConfig(
            id = newServerId(),
            name = displayName,
            type = ProviderType.PLEX,
            url = fullUrl,
            localUrl = fullLocal,
            enabled = true,
            username = username,
        )
        val auth = ServerAuth.AccessToken(token = cleanToken, clientId = resolvedClientId)
        testServer(config, auth)
        addServer(config, auth)
        return config
    }

    fun serverAuth(type: ProviderType, url: String, username: String, secret: String): ServerAuth {
        val user = username.trim()
        return when (type) {
            ProviderType.OPENSUBSONIC -> openSubsonicAuth(url, user, secret)
            ProviderType.LMS -> if (user.isNotEmpty() || secret.isNotEmpty()) ServerAuth.Basic(user, secret) else ServerAuth.None
            ProviderType.WEBDAV -> when {
                user.isNotEmpty() -> ServerAuth.Basic(user, secret)
                secret.isNotBlank() -> ServerAuth.AccessToken(secret.trim())
                else -> ServerAuth.None
            }
            ProviderType.LOCAL, ProviderType.JELLYFIN, ProviderType.EMBY, ProviderType.PLEX -> ServerAuth.None
        }
    }

    fun normalizeServerUrl(type: ProviderType, rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return when (type) {
            ProviderType.LOCAL -> normalizeLocalPath(trimmed)
            ProviderType.LMS -> (if ("://" in trimmed) trimmed else "http://$trimmed").trimEnd('/')
            else -> (if ("://" in trimmed) trimmed else "https://$trimmed").trimEnd('/')
        }
    }

    fun parseHeaders(raw: String): Map<String, String> = ServerManager.parseLegacyHeaders(raw)

    fun formatHeaders(headers: Map<String, String>): String =
        headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }

    fun serverDisplayName(url: String): String = ServerManager.deriveServerName(url)

    fun serverDisplayName(url: String, type: ProviderType): String = when (type) {
        ProviderType.LOCAL -> normalizeLocalPath(url).replace('\\', '/').trimEnd('/').substringAfterLast('/').ifEmpty { "Local folder" }
        else -> ServerManager.deriveServerName(url)
    }

    fun isLocalOnlySong(songId: String): Boolean {
        val sid = CanonicalId.parse(songId)?.serverId ?: return false
        return serverManager.get(sid)?.type == ProviderType.LOCAL
    }

    private fun isLocallyPlayable(songId: String): Boolean =
        downloads.state.value.playable(songId) || isLocalOnlySong(songId)

    fun providerLabel(type: ProviderType): String = when (type) {
        ProviderType.OPENSUBSONIC -> "OpenSubsonic"
        ProviderType.JELLYFIN -> "Jellyfin"
        ProviderType.EMBY -> "Emby"
        ProviderType.PLEX -> "Plex"
        ProviderType.LOCAL -> "Local folder"
        ProviderType.WEBDAV -> "WebDAV"
        ProviderType.LMS -> "Lyrion (LMS)"
    }

    fun libraryAlbums(sortType: String, filter: SourceFilter = sourceFilter.value, limit: Int = 50, offset: Int = 0): List<Album> {
        val sort = when (sortType) {
            "alphabeticalByArtist" -> AlbumSort.ALPHABETICAL_BY_ARTIST
            "newest" -> AlbumSort.NEWEST
            "recent" -> AlbumSort.RECENT
            "frequent" -> AlbumSort.FREQUENT
            "highest" -> AlbumSort.HIGHEST
            "byYear" -> AlbumSort.BY_YEAR
            "random" -> AlbumSort.RANDOM
            else -> AlbumSort.ALPHABETICAL_BY_NAME
        }
        return library.albums(sort = sort, filter = filter, limit = limit, offset = offset)
    }

    fun libraryArtists(filter: SourceFilter = sourceFilter.value): List<Artist> =
        library.artists(filter).map(::toArtist)

    fun libraryPlaylists(filter: SourceFilter = sourceFilter.value): List<Playlist> =
        library.playlists(filter)

    fun librarySearch(query: String, filter: SourceFilter = sourceFilter.value, limit: Int = 50): SearchResult {
        val res = library.search(query, filter, limit)
        return SearchResult(
            artist = res.artists.map(::toArtist),
            album = res.albums,
            song = res.songs,
        )
    }

    fun librarySearchPlaylists(query: String, filter: SourceFilter = sourceFilter.value, limit: Int = 50): List<Playlist> =
        library.search(query, filter, limit).playlists

    private fun isUnifiedOrCanonicalId(id: String): Boolean =
        CanonicalId.parse(id) != null || id.startsWith("mbid:") || id.startsWith("name:") || id.startsWith("id:")

    fun cachedUnifiedArtist(idOrKey: String): ArtistDetail? {
        if (!useUnifiedLibrary() && !isUnifiedOrCanonicalId(idOrKey)) return null
        val detail = library.unifiedArtistDetail(idOrKey, sourceFilter.value) ?: return null
        val u = detail.artist
        return ArtistDetail(
            id = u.key,
            name = u.name,
            coverArt = unifiedCoverArt(u),
            albumCount = detail.albums.size,
            album = detail.albums,
        )
    }

    @Throws(Exception::class)
    suspend fun loadArtistInfo(idOrKey: String): ArtistInfo? {
        if (demoMode) {
            val name = library.unifiedArtistDetail(idOrKey, SourceFilter.ALL)?.artist?.name ?: return null
            return DemoFixtures.artistInfo(name)
        }
        val unified = if (useUnifiedLibrary() || isUnifiedOrCanonicalId(idOrKey)) {
            library.unifiedArtistDetail(idOrKey, sourceFilter.value)
        } else null
        if (unified != null) {
            var fallback: ArtistInfo? = null
            for (cid in unified.artist.sourceIds) {
                val provider = serverManager.provider(cid.serverId) ?: continue
                val info = runCatching { provider.artistInfo(cid.remoteId) }.getOrNull() ?: continue
                val canonical = info.copy(
                    similarArtist = info.similarArtist.map { sim ->
                        sim.copy(
                            id = CanonicalId(cid.serverId, sim.id).encode(),
                            coverArt = sim.coverArt?.let { CanonicalId(cid.serverId, it).encode() },
                        )
                    },
                )
                if (!canonical.biography.isNullOrBlank()) return canonical
                if (fallback == null && canonical.similarArtist.isNotEmpty()) fallback = canonical
            }
            return fallback
        }
        val parsed = CanonicalId.parse(idOrKey)
        if (parsed != null) {
            val provider = serverManager.provider(parsed.serverId) ?: return null
            return runCatching { provider.artistInfo(parsed.remoteId) }.getOrNull()
        }
        return client.value?.let { runCatching { it.artistInfo(idOrKey) }.getOrNull() }
    }

    /** Other artists' albums featuring [artist] (works across both single-Navidrome and unified multi-server libraries). */
    @Throws(Exception::class)
    suspend fun loadArtistAppearsOn(artist: ArtistDetail): List<Album> {
        val owned = artist.album.map { it.id }.toSet()
        val isLiveId = serverIdOf(artist.id) == null && !isUnifiedOrCanonicalId(artist.id)
        if (isLiveId && !useUnifiedLibrary()) {
            return client.value?.let { runCatching { it.appearsOn(artist.id, artist.name, owned) }.getOrNull() }.orEmpty()
        }
        val featuredSongs = loadArtistAppearsOnSongs(artist)
        return featuredSongs
            .filter { it.albumId != null && it.albumId !in owned }
            .groupBy { it.albumId!! }
            .map { (id, songs) ->
                val first = songs.first()
                Album(
                    id = id,
                    name = first.album.orEmpty(),
                    artist = first.displayAlbumArtist ?: first.artist,
                    coverArt = first.coverArt,
                    songCount = songs.size,
                    year = first.year,
                )
            }
            .sortedByDescending { it.year ?: 0 }
    }

    /** Tracks by other artists that credit [artist] (used to populate Popular/Play on featured-only artists). */
    @Throws(Exception::class)
    suspend fun loadArtistAppearsOnSongs(artist: ArtistDetail): List<Song> {
        val owned = artist.album.map { it.id }.toSet()
        val isLiveId = serverIdOf(artist.id) == null && !isUnifiedOrCanonicalId(artist.id)
        val candidates = if (isLiveId && !useUnifiedLibrary()) {
            client.value?.let { runCatching { it.search(artist.name).song }.getOrNull() }.orEmpty()
        } else {
            library.search(artist.name, sourceFilter.value).songs
        }
        return candidates
            .filter { s ->
                s.albumId !in owned &&
                    (s.artistId == artist.id || s.artists.any { it.id == artist.id || it.name.equals(artist.name, ignoreCase = true) })
            }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<Song> { it.playCount ?: 0 }.thenByDescending { it.year ?: 0 })
    }

    @Throws(Exception::class)
    suspend fun loadArtistTopSongs(artist: ArtistDetail, count: Int = 10): List<Song> {
        if (demoMode) return DemoFixtures.topSongs(artist.name).take(count)
        val liveTop = client.value?.let { runCatching { it.topSongs(artist.name, count) }.getOrNull() }.orEmpty()
        if (liveTop.isNotEmpty() && !useUnifiedLibrary()) return liveTop.take(count)
        val fromLibrary = artist.album.flatMap { album ->
            library.albumDetail(album.id)?.song.orEmpty()
        }
        if (fromLibrary.isNotEmpty()) {
            return fromLibrary
                .sortedWith(compareByDescending<Song> { it.playCount ?: 0 }.thenBy { it.track ?: Int.MAX_VALUE })
                .distinctBy { it.id }
                .take(count)
        }
        if (liveTop.isNotEmpty()) return liveTop.take(count)
        return loadArtistAppearsOnSongs(artist).take(count)
    }

    @Throws(Exception::class)
    suspend fun loadAlbum(id: String): AlbumDetail? {
        val sid = serverIdOf(id)
        if (sid != null) {
            library.albumDetail(id)?.let { return it }
            val target = resolve(id) ?: return null
            val provider = target.provider as? OpenSubsonicProvider ?: return null
            return canonicalizeAlbum(sid, provider.client.album(target.remoteId))
        }
        return client.value?.album(id)
    }

    @Throws(Exception::class)
    suspend fun loadPlaylist(id: String): PlaylistDetail? {
        val sid = serverIdOf(id)
        if (sid != null) {
            library.playlistDetail(id)?.let { return it }
            val target = resolve(id) ?: return null
            val provider = target.provider as? OpenSubsonicProvider ?: return null
            return canonicalizePlaylist(sid, provider.client.playlist(target.remoteId))
        }
        return client.value?.playlist(id)
    }

    @Throws(Exception::class)
    suspend fun addToPlaylist(playlistId: String, songs: List<Song>) {
        val target = resolve(playlistId)
        if (target != null) {
            target.provider.addToPlaylist(target.remoteId, songs.map { resolve(it.id)?.remoteId ?: it.id })
        } else {
            client.value?.addToPlaylist(playlistId, songs.map { it.id })
        }
    }

    @Throws(Exception::class)
    suspend fun removeFromPlaylist(playlistId: String, indices: List<Int>) {
        val target = resolve(playlistId)
        if (target != null) {
            target.provider.removeFromPlaylist(target.remoteId, indices)
        } else {
            client.value?.removeFromPlaylist(playlistId, indices)
        }
    }

    @Throws(Exception::class)
    suspend fun setPlaylistSongs(playlistId: String, songs: List<Song>) {
        val target = resolve(playlistId)
        if (target != null) {
            target.provider.setPlaylistSongs(target.remoteId, songs.map { resolve(it.id)?.remoteId ?: it.id })
        } else {
            client.value?.setPlaylistSongs(playlistId, songs.map { it.id })
        }
    }

    @Throws(Exception::class)
    suspend fun makePlaylist(name: String, songs: List<Song>) {
        val firstServer = songs.firstOrNull()?.let { serverIdOf(it.id) }
        val provider = firstServer?.let { serverManager.provider(it) }
        if (provider != null) {
            provider.makePlaylist(name, songs.map { resolve(it.id)?.remoteId ?: it.id })
        } else {
            client.value?.makePlaylist(name, songs.map { it.id })
        }
    }

    private fun unifiedCoverArt(u: UnifiedArtist): String? {
        val cover = u.coverArt?.takeIf { it.isNotBlank() } ?: return null
        val sid = u.coverArtServerId?.takeIf { it.isNotBlank() } ?: return cover
        return if (CanonicalId.parse(cover) == null) CanonicalId(sid, cover).encode() else cover
    }

    private fun toArtist(u: UnifiedArtist): Artist = Artist(
        id = u.key,
        name = u.name,
        coverArt = unifiedCoverArt(u),
        albumCount = u.albumCount,
        musicBrainzId = u.musicBrainzId,
    )

    private fun canonicalizeAlbum(serverId: String, album: AlbumDetail): AlbumDetail = album.copy(
        id = CanonicalId(serverId, album.id).encode(),
        artistId = album.artistId?.takeIf { it.isNotBlank() }?.let { CanonicalId(serverId, it).encode() },
        song = album.song.map { canonicalizeSong(serverId, it) },
    )

    private fun canonicalizePlaylist(serverId: String, playlist: PlaylistDetail): PlaylistDetail = playlist.copy(
        id = CanonicalId(serverId, playlist.id).encode(),
        entry = playlist.entry.map { canonicalizeSong(serverId, it) },
    )

    private fun canonicalizeSong(serverId: String, song: Song): Song = song.copy(
        id = CanonicalId(serverId, song.id).encode(),
        artistId = song.artistId?.takeIf { it.isNotBlank() }?.let { CanonicalId(serverId, it).encode() },
        albumId = song.albumId?.takeIf { it.isNotBlank() }?.let { CanonicalId(serverId, it).encode() },
        artists = song.artists.map { ref ->
            if (ref.id.isNotBlank()) ArtistRef(CanonicalId(serverId, ref.id).encode(), ref.name) else ref
        },
    )

    @Throws(Exception::class)
    suspend fun setStarred(id: String, starred: Boolean) {
        val target = resolve(id) ?: throw IllegalStateException("Server not found")
        target.provider.setStarred(target.remoteId, starred)
        val cid = CanonicalId(target.serverId, target.remoteId).encode()
        runCatching {
            libraryDb.updateSongStarred(cid, if (starred) Clock.System.now().toString() else null)
        }
    }

    @Throws(Exception::class)
    suspend fun setRating(id: String, rating: Int) {
        val target = resolve(id) ?: throw IllegalStateException("Server not found")
        target.provider.setRating(target.remoteId, rating)
        val cid = CanonicalId(target.serverId, target.remoteId).encode()
        runCatching { libraryDb.updateSongRating(cid, rating) }
    }

    /** Starred / liked songs across all enabled sources (falls back to OpenSubsonic getStarred2 before first sync). */
    @Throws(Exception::class)
    suspend fun favouriteSongs(filter: SourceFilter = _sourceFilter.value): List<Song> {
        val local = library.favouriteSongs(filter)
        if (local.isNotEmpty() || library.hasSyncedData(filter)) return local
        return runCatching { client.value?.starredSongs().orEmpty() }.getOrDefault(emptyList())
    }

    fun topRatedSongs(filter: SourceFilter = _sourceFilter.value, minRating: Int = 4): List<Song> =
        library.topRatedSongs(filter, minRating)

    fun recentHistorySongs(filter: SourceFilter = _sourceFilter.value): List<Song> =
        library.recentHistorySongs(filter)

    /** Genres across enabled sources (falls back to OpenSubsonic getGenres before first sync). */
    @Throws(Exception::class)
    suspend fun libraryGenres(filter: SourceFilter = _sourceFilter.value): List<dev.filippo.groove.library.GenreSummary> {
        val local = library.genres(filter)
        if (local.isNotEmpty() || library.hasSyncedData(filter)) return local
        return runCatching {
            client.value?.genres().orEmpty().map { (name, songs, albums) ->
                dev.filippo.groove.library.GenreSummary(name, songs, albums)
            }
        }.getOrDefault(emptyList())
    }

    @Throws(Exception::class)
    suspend fun genreSongs(genre: String, filter: SourceFilter = _sourceFilter.value): List<Song> {
        val local = library.songsByGenre(genre, filter)
        if (local.isNotEmpty() || library.hasSyncedData(filter)) return local
        return runCatching { client.value?.songsByGenre(genre).orEmpty() }.getOrDefault(emptyList())
    }

    fun genreAlbums(genre: String, filter: SourceFilter = _sourceFilter.value): List<Album> =
        library.albumsByGenre(genre, filter)

    fun libraryDecades(filter: SourceFilter = _sourceFilter.value): List<dev.filippo.groove.library.YearBucket> =
        library.decades(filter)

    fun decadeAlbums(decade: Int, filter: SourceFilter = _sourceFilter.value): List<Album> =
        library.albumsByDecade(decade, filter)

    fun decadeSongs(decade: Int, filter: SourceFilter = _sourceFilter.value): List<Song> =
        library.songsByDecade(decade, filter)

    private val lrcLib = dev.filippo.groove.lyrics.LrcLibClient(http, cache)

    @Throws(Exception::class)
    suspend fun lyrics(song: Song): Lyrics? {
        if (demoMode) return DemoFixtures.lyricsFor(song)
        val providerLyrics = resolve(song.id)?.let { target ->
            runCatching { target.provider.lyrics(song.copy(id = target.remoteId)) }.getOrNull()
        }
        if (providerLyrics != null && providerLyrics.lines.isNotEmpty()) return providerLyrics
        if (_lrclibFallback.value && !offline.value) {
            lrcLib.fetch(song)?.let { return it }
        }
        return providerLyrics
    }

    /** Cached lyrics without making network calls (checks Subsonic cache and LRCLIB cache). */
    fun cachedLyrics(song: Song): Lyrics? {
        if (demoMode) return DemoFixtures.lyricsFor(song)
        if (serverIdOf(song.id) == null) {
            client.value?.cachedLyrics(song)?.takeIf { it.lines.isNotEmpty() }?.let { return it }
        }
        return if (_lrclibFallback.value) lrcLib.peek(song) else null
    }

    var demoMode: Boolean = false
        private set

    /** Populates an offline multi-server fixture library and initial queue for `--demo` runs and UI tests. */
    fun enterDemoMode() {
        demoMode = true
        checkJob?.cancel()
        serverStatus.reached(true)
        lastClient = null
        val demoCreds = Credentials(DemoFixtures.navidromeConfig.url, DemoFixtures.navidromeConfig.username, "demo-token", "demo-salt")
        _credentials.value = demoCreds
        refreshClient()
        finishSetup()
        addServer(DemoFixtures.navidromeConfig, DemoFixtures.navidromeAuth)
        addServer(DemoFixtures.jellyfinConfig, DemoFixtures.jellyfinAuth)
        libraryDb.replaceServerLibrary(DemoFixtures.NAVIDROME_ID, DemoFixtures.navidromeSnapshot())
        libraryDb.replaceServerLibrary(DemoFixtures.JELLYFIN_ID, DemoFixtures.jellyfinSnapshot())
        DemoFixtures.seedCovers(downloads)
        player.load(DemoFixtures.defaultQueueSongs(), startIndex = 0, play = false)
    }

    private fun loadSourceFilter(): SourceFilter {
        val raw = store.read("sourceFilter")?.takeIf { it.isNotBlank() } ?: return SourceFilter.ALL
        val ids = runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull()
            ?: raw.split('\n').filter { it.isNotBlank() }
        return SourceFilter(ids.toSet())
    }

    private fun syncPrimaryServer(creds: Credentials) {
        val auth = if (creds.usesApiKey) ServerAuth.ApiKey(creds.apiKey) else ServerAuth.SubsonicToken(creds.token, creds.salt)
        val existing = serverManager.get(ServerManager.PRIMARY_SERVER_ID)
        val config = ServerConfig(
            id = ServerManager.PRIMARY_SERVER_ID,
            name = existing?.name?.takeIf { it.isNotBlank() } ?: ServerManager.deriveServerName(creds.serverUrl),
            type = ProviderType.OPENSUBSONIC,
            url = creds.serverUrl.trimEnd('/'),
            localUrl = _localServer.value.trim().trimEnd('/'),
            enabled = existing?.enabled ?: true,
            username = creds.username,
            headers = creds.headers,
        )
        serverManager.upsert(config, auth)
        serverManager.get(config.id)?.let { libraryDb.upsertServer(it) }
    }

    private var probeJob: Job? = null

    /** Call when the network changes: re-checks whether the local address is reachable. */
    fun networkChanged() {
        if (demoMode) return
        probeLocal()
        recheckDiscover()
        if (!serverStatus.reachable.value) checkServer()
        cast.refresh()
        downloads.retry()
    }

    private fun probeLocal() {
        probeJob?.cancel()
        probeJob = scope.launch {
            delay(800)
            val c = _credentials.value ?: return@launch
            val local = _localServer.value.trim().takeIf { it.isNotBlank() }
            val reachable = local != null && atHome() && withTimeoutOrNull(2_500) {
                runCatching { SubsonicClient(http, c, null, local).ping() }.isSuccess
            } == true
            if (reachable == _usingLocal.value) return@launch
            val leavingLocal = _usingLocal.value
            _usingLocal.value = reachable
            store.write("usingLocal", if (reachable) "1" else null)
            serverManager.invalidateProviders(ServerManager.PRIMARY_SERVER_ID)
            val base = baseUrl(c, reachable)
            client.first { it?.baseUrl == base }
            // Leaving home breaks the local stream, so the playing song moves over too (a DLNA cast moves to Music Assistant).
            if (!(leavingLocal && cast.leftHome())) player.refreshUrls(restartCurrent = leavingLocal && player.state.value.current != null)
        }
    }

    /** The signed-in server's name and version for About, e.g. "Navidrome 0.65.0"; null if unknown or unreachable. */
    @Throws(Exception::class)
    suspend fun serverVersion(): String? = runCatching { client.value?.serverVersion() }.getOrNull()

    /** Checks a local address with the saved login, or throws why it failed. */
    @Throws(Exception::class)
    suspend fun testLocalServer(url: String): String {
        val c = _credentials.value ?: throw Exception("Sign in first")
        if (!atHome()) return "Saved for home Wi-Fi"
        val base = url.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }
        return runCatching { withTimeout(4_000) { SubsonicClient(http, c, null, base).ping() }; "Reachable" }
            .getOrElse { throw Exception("Not reachable: ${redact(it.message) ?: it::class.simpleName}") }
    }

    fun saveLocalServer(url: String) {
        val value = url.trim().trimEnd('/').let { if (it.isNotBlank() && "://" !in it) "http://$it" else it }
        store.write("localServer", value.ifEmpty { null })
        _localServer.value = value
        serverManager.get(ServerManager.PRIMARY_SERVER_ID)?.let { existing ->
            serverManager.upsert(existing.copy(localUrl = value))
            serverManager.get(existing.id)?.let { libraryDb.upsertServer(it) }
        }
        if (value.isEmpty()) {
            val wasLocal = _usingLocal.value
            _usingLocal.value = false
            store.write("usingLocal", null)
            serverManager.invalidateProviders(ServerManager.PRIMARY_SERVER_ID)
            val c = _credentials.value ?: return
            if (wasLocal) scope.launch {
                client.first { it?.baseUrl == c.serverUrl }
                player.refreshUrls(restartCurrent = player.state.value.playing)
            }
        } else {
            networkChanged()
        }
    }

    private val engines = SwitchingEngine(engine)

    /** Albums and playlists saved for offline listening; the app calls `downloads.enable(folder)` to turn it on. */
    val downloads = Downloads(
        http,
        scope,
        client = { client.value },
        resolveDownload = { songId ->
            resolve(songId)?.let { it.provider.downloadUrl(it.remoteId) to it.provider.authHeaders() }
        },
        resolveCover = { coverArt, serverId, size ->
            val url = coverUrl(coverArt, size, serverId)
            val headers = if (!serverId.isNullOrEmpty()) {
                serverManager.provider(serverId)?.authHeaders().orEmpty()
            } else {
                authHeadersFor(coverArt)
            }
            url?.let { it to headers }
        },
    )

    /** Shared offline-aware browse, search, and playback model for Android Auto and CarPlay. */
    val carLibrary = dev.filippo.groove.car.CarLibrary(this)

    /** Recent searches, shown when the search field is empty; shared with paired devices through settings sync. */
    val searchHistory = SearchHistory(store) { client.value }

    /** Checks GitHub Releases for newer Groove versions and streams platform installers. */
    val updater = dev.filippo.groove.update.AppUpdater(http, store, platform, scope)

    init {
        scope.launch { client.collect { if (it != null) runCatching { searchHistory.refresh() } } }
    }

    private val _mobileQuality = MutableStateFlow(
        StreamQuality.entries.firstOrNull { it.name == store.read("mobileQuality") } ?: StreamQuality.ORIGINAL,
    )
    /** Streaming quality cap on metered (cellular) networks; Wi-Fi always streams original quality. */
    val mobileQuality: StateFlow<StreamQuality> = _mobileQuality.asStateFlow()

    fun setMobileQuality(quality: StreamQuality) {
        store.write("mobileQuality", quality.name.takeIf { quality != StreamQuality.ORIGINAL })
        _mobileQuality.value = quality
        if (_metered.value == true) player.refreshUrls(restartCurrent = false)
    }

    private val _scrobbling = MutableStateFlow(store.read("scrobbling") != "0")
    /** Whether plays and now-playing updates are scrobbled to Navidrome. */
    val scrobbling: StateFlow<Boolean> = _scrobbling.asStateFlow()

    fun setScrobbling(on: Boolean) {
        store.write("scrobbling", if (on) null else "0")
        _scrobbling.value = on
    }

    private val _replayGain = MutableStateFlow(
        ReplayGainMode.entries.firstOrNull { it.name == store.read("replayGain") } ?: ReplayGainMode.OFF,
    )
    /** ReplayGain mode (used on desktop libmpv). */
    val replayGain: StateFlow<ReplayGainMode> = _replayGain.asStateFlow()

    fun setReplayGain(mode: ReplayGainMode) {
        store.write("replayGain", mode.name.takeIf { mode != ReplayGainMode.OFF })
        _replayGain.value = mode
    }

    private val _audioOutputDevice = MutableStateFlow(store.read("audioOutputDevice")?.takeIf { it.isNotBlank() } ?: "auto")
    /** Selected desktop audio output device ID ("auto" = OS default). */
    val audioOutputDevice: StateFlow<String> = _audioOutputDevice.asStateFlow()

    fun setAudioOutputDevice(deviceId: String) {
        val clean = deviceId.trim().ifEmpty { "auto" }
        store.write("audioOutputDevice", clean.takeIf { it != "auto" })
        _audioOutputDevice.value = clean
    }

    private val _audioExclusive = MutableStateFlow(store.read("audioExclusive") == "1")
    /** Desktop exclusive audio output mode (WASAPI / ALSA bit-perfect bypass). */
    val audioExclusive: StateFlow<Boolean> = _audioExclusive.asStateFlow()

    fun setAudioExclusive(on: Boolean) {
        store.write("audioExclusive", if (on) "1" else null)
        _audioExclusive.value = on
    }

    private val _lrclibFallback = MutableStateFlow(store.read("lrclibFallback") != "0")
    /** Fetches synced lyrics from LRCLIB when the music server has none. */
    val lrclibFallback: StateFlow<Boolean> = _lrclibFallback.asStateFlow()

    fun setLrclibFallback(on: Boolean) {
        store.write("lrclibFallback", if (on) null else "0")
        _lrclibFallback.value = on
    }

    private val _crossfadeSeconds = MutableStateFlow(
        (store.read("crossfadeSeconds")?.toIntOrNull() ?: 0).coerceIn(0, dev.filippo.groove.player.Crossfade.MAX_SECONDS),
    )
    /** Crossfade duration in seconds between consecutive tracks (0 = off / gapless). */
    val crossfadeSeconds: StateFlow<Int> = _crossfadeSeconds.asStateFlow()

    fun setCrossfadeSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, dev.filippo.groove.player.Crossfade.MAX_SECONDS)
        store.write("crossfadeSeconds", clamped.takeIf { it > 0 }?.toString())
        _crossfadeSeconds.value = clamped
        engines.setCrossfadeMs(clamped * 1000L)
    }

    private val _metered = MutableStateFlow<Boolean?>(null)
    /** Whether the current connection is metered; null where the platform doesn't report it. */
    val networkMetered: StateFlow<Boolean?> = _metered.asStateFlow()

    val player = PlayerController(
        engines,
        { client.value },
        scope,
        localUrl = { downloads.localUrl(it) },
        streamQuality = { if (_metered.value == true) _mobileQuality.value else StreamQuality.ORIGINAL },
        resolveItem = { song, quality ->
            val local = downloads.localUrl(song.id)
            val url = local ?: streamUrl(song, quality)
            url?.let {
                EngineItem(
                    id = song.id,
                    url = it,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    coverArt = song.coverArt,
                    durationMs = song.duration * 1000L,
                    suffix = song.suffix,
                    headers = if (local != null) emptyMap() else authHeadersFor(song.id),
                )
            }
        },
    )

    private val _downloadsWifiOnly = MutableStateFlow(store.read("downloadsWifiOnly") == "1")
    /** Hold downloads while the connection is metered (mobile data, metered hotspots). */
    val downloadsWifiOnly: StateFlow<Boolean> = _downloadsWifiOnly.asStateFlow()

    fun setDownloadsWifiOnly(on: Boolean) {
        store.write("downloadsWifiOnly", if (on) "1" else null)
        _downloadsWifiOnly.value = on
        updateDownloadsAllowed()
    }

    fun meteredChanged(metered: Boolean) {
        val changed = _metered.value != metered
        _metered.value = metered
        updateDownloadsAllowed()
        if (changed && _mobileQuality.value != StreamQuality.ORIGINAL) {
            player.refreshUrls(restartCurrent = false)
        }
    }

    private val _songCacheLimit = MutableStateFlow(store.read("songCacheBytes")?.toLongOrNull() ?: DEFAULT_SONG_CACHE)
    /** Bytes of recently played songs kept on disk; 0 turns the cache off. */
    val songCacheLimit: StateFlow<Long> = _songCacheLimit.asStateFlow()

    fun setSongCacheLimit(bytes: Long) {
        store.write("songCacheBytes", if (bytes == DEFAULT_SONG_CACHE) null else bytes.toString())
        _songCacheLimit.value = bytes
        downloads.cache.limit = bytes
    }

    private fun updateDownloadsAllowed() {
        val wifi = _downloadsWifiOnly.value && _metered.value == true
        downloads.setAllowed(!wifi && !_offlineOnly.value, forWifi = wifi)
    }

    /** Speakers to play through: Music Assistant players, via Home Assistant. */
    val cast = CastManager(
        http,
        store,
        scope,
        engines,
        player,
        { client.value },
        pullSession = {
            if (nowPlaying.value.remote != null) {
                val c = _continuity.value
                if (c != null) {
                    withTimeoutOrNull(10_000) { c.pullNow() }
                } else {
                    playOn(deviceId)
                    withTimeoutOrNull(10_000) { player.state.first { it.current != null } }
                }
            }
        },
        atHome = { atHome() },
        resolveStream = { songId, offset ->
            resolve(songId)?.let { target ->
                val url = if (offset != null && offset > 0) {
                    target.provider.streamUrlFrom(target.remoteId, offset) ?: target.provider.streamUrl(target.remoteId)
                } else {
                    target.provider.streamUrl(target.remoteId)
                }
                url to target.provider.authHeaders()
            }
        },
        resolveCover = { coverArt, size ->
            val url = coverUrl(coverArt, size)
            url?.let { it to authHeadersFor(coverArt) }
        },
        providerTypeForServer = { serverId -> serverManager.get(serverId)?.type },
        hasRelayableProvider = {
            serverManager.enabledProviders().values.any { p ->
                p.baseUrl.startsWith("http://") || p.config.type != ProviderType.OPENSUBSONIC
            }
        },
    )

    private val queueMemory = QueueMemory(store, player, { client.value }, scope, ::isLocalOnlySong)
    private var resuming = false

    private val radio = AutoRadio(store, player, { client.value }, scope, { skippedVariants }, ::resolve)

    /** Track versions left out when shuffling and from autoplay picks. */
    var skippedVariants: Set<TrackVariant>
        get() = TrackVariant.parse(store.read("skippedVariants"))
        set(value) { store.write("skippedVariants", TrackVariant.format(value)) }

    var variantDisplay: VariantDisplay
        get() = VariantDisplay.entries.firstOrNull { it.name == store.read("variantDisplay") } ?: VariantDisplay.SHOW
        set(value) { store.write("variantDisplay", value.name.takeIf { value != VariantDisplay.SHOW }) }

    /** Ids in [songs] that album and artist pages dim or hide: skipped versions, unless that's all of them (a live album, say). */
    fun variantIds(songs: List<Song>): Set<String> {
        val skipped = skippedVariants
        if (variantDisplay == VariantDisplay.SHOW || skipped.isEmpty()) return emptySet()
        val ids = songs.filter { song -> skipped.any { it.matches(song) } }.map { it.id }.toSet()
        return if (ids.size == songs.map { it.id }.toSet().size) emptySet() else ids
    }

    fun setVariantSkipped(variant: TrackVariant, skipped: Boolean) {
        skippedVariants = if (skipped) skippedVariants + variant else skippedVariants - variant
    }

    /** When on, similar songs (AudioMuse-AI via getSimilarSongs) are queued as the queue runs out. */
    var autoplay: Boolean
        get() = radio.enabled
        set(value) { radio.enabled = value }

    private var remoteRadioJob: Job? = null

    /** Plays [song] immediately (or keeps it playing seamlessly if it's already current) and seeds endless radio with similar songs. */
    fun startSongRadio(song: Song) {
        remoteRadioJob?.cancel()
        val remote = remoteTarget()
        val now = nowPlaying.value
        val alreadyCurrent = now.current?.id == song.id
        if (remote != null) {
            if (!alreadyCurrent) {
                playSongs(listOf(song), startIndex = 0)
            } else {
                // Trim existing upcoming remote tracks so radio songs take over right after the current song without restarting it.
                for (i in now.queue.lastIndex downTo (now.index + 1)) removeFromQueue(i)
                if (!now.playing) control(RemoteCommand("play")) { player.play() }
            }
            remoteRadioJob = scope.launch {
                radio.fetchSimilarBatch(song, blocked = setOf(song.id)) { batch ->
                    if (remoteTarget() == remote) addToQueue(batch)
                }
            }
        } else {
            if (alreadyCurrent) {
                player.trimAfterCurrent()
                if (!player.state.value.playing) player.play()
            } else {
                playSongs(listOf(song), startIndex = 0)
            }
            radio.startFrom(song)
        }
    }

    /** Now Playing draws the seek bar as the song's waveform (on by default; only "off" is stored). */
    var waveformSeekBar: Boolean
        get() = store.read("waveformSeekBar") != "0"
        set(value) { store.write("waveformSeekBar", if (value) null else "0") }

    /** Whether pages show music from SoulSync or Aurral that isn't in the library. */
    var showMissing: Boolean
        get() = store.read("showMissing") != "false"
        set(value) { store.write("showMissing", if (value) null else "false") }

    private val _soulSyncUsingLocal = MutableStateFlow(false)
    /** Whether SoulSync is reached through its local address right now. */
    val soulSyncUsingLocal: StateFlow<Boolean> = _soulSyncUsingLocal.asStateFlow()

    private val _aurralUsingLocal = MutableStateFlow(false)
    /** Whether Aurral is reached through its local address right now. */
    val aurralUsingLocal: StateFlow<Boolean> = _aurralUsingLocal.asStateFlow()

    private var discoverCheck: Job? = null

    private val _soulSyncUnavailable = MutableStateFlow(store.read("discoverUnavailable") == "1")
    /** The active discovery backend can't be reached, so Discover shelves and tabs stay hidden until it recovers. */
    val soulSyncUnavailable: StateFlow<Boolean> = _soulSyncUnavailable.asStateFlow()
    private var soulSyncProbe: Job? = null

    private fun setDiscoverUnavailable(unavailable: Boolean) {
        _soulSyncUnavailable.value = unavailable
        store.write("discoverUnavailable", if (unavailable) "1" else null)
    }

    val soulSyncSettings: SoulSyncSettings
        get() = SoulSyncSettings(store.read("soulsyncUrl").orEmpty(), store.read("soulsyncKey").orEmpty(), store.read("soulsyncLocalUrl").orEmpty())

    val aurralSettings: AurralSettings
        get() = AurralSettings(store.read("aurralUrl").orEmpty(), store.read("aurralKey").orEmpty(), store.read("aurralLocalUrl").orEmpty())

    val anyDiscoverConfigured: Boolean
        get() = soulSyncSettings.configured || aurralSettings.configured

    val activeBackend: AcquireBackend?
        get() {
            val hasSoulSync = soulSyncSettings.configured
            val hasAurral = aurralSettings.configured
            if (!hasSoulSync && !hasAurral) return null
            val preferred = AcquireBackend.fromId(store.read("acquireBackend"))
            return when {
                preferred == AcquireBackend.AURRAL && hasAurral -> AcquireBackend.AURRAL
                preferred == AcquireBackend.SOULSYNC && hasSoulSync -> AcquireBackend.SOULSYNC
                hasAurral -> AcquireBackend.AURRAL
                else -> AcquireBackend.SOULSYNC
            }
        }

    val preferredAcquireBackend: AcquireBackend
        get() = activeBackend ?: AcquireBackend.fromId(store.read("acquireBackend")) ?: AcquireBackend.AURRAL

    private val _soulSync = MutableStateFlow(loadAcquireClient())
    /** Present when SoulSync or Aurral is configured: finds missing music and requests it. */
    val soulSync: StateFlow<AcquireClient?> = _soulSync.asStateFlow()

    /** Switches the active discovery & acquisition backend when both SoulSync and Aurral are configured. */
    fun saveAcquireBackend(backend: AcquireBackend) {
        store.write("acquireBackend", backend.id)
        _soulSync.value = loadAcquireClient()
        recheckDiscover()
    }

    /** Saves SoulSync's public address and key; removing them also removes the local address. */
    fun saveSoulSync(url: String, apiKey: String) {
        val wasConfigured = soulSyncSettings.configured
        store.write("soulsyncUrl", url.trim().ifEmpty { null })
        store.write("soulsyncKey", apiKey.trim().ifEmpty { null })
        if (url.isBlank() || apiKey.isBlank()) store.write("soulsyncLocalUrl", null)
        if (!wasConfigured && soulSyncSettings.configured) {
            store.write("acquireBackend", AcquireBackend.SOULSYNC.id)
        }
        _soulSync.value = loadAcquireClient()
        recheckDiscover()
    }

    /** Saves Aurral's public address and API key; removing them also removes the local address. */
    fun saveAurral(url: String, apiKey: String) {
        val wasConfigured = aurralSettings.configured
        store.write("aurralUrl", url.trim().ifEmpty { null })
        store.write("aurralKey", apiKey.trim().ifEmpty { null })
        if (url.isBlank() || apiKey.isBlank()) store.write("aurralLocalUrl", null)
        if (!wasConfigured && aurralSettings.configured) {
            store.write("acquireBackend", AcquireBackend.AURRAL.id)
        }
        _soulSync.value = loadAcquireClient()
        recheckDiscover()
    }

    /** Picks each discovery service's local address on a home Wi-Fi when it answers, otherwise the public one. */
    private fun recheckDiscover() {
        discoverCheck?.cancel()
        discoverCheck = scope.launch {
            delay(800)
            val home = atHome()
            val ss = soulSyncSettings
            val ssLocal = ss.localUrl.takeIf { ss.configured && it.isNotBlank() && home }
            val ssReachable = ssLocal != null && withTimeoutOrNull(2_500) {
                runCatching { SoulSyncClient(http, ss.copy(url = ssLocal)).check() }.isSuccess
            } == true

            val au = aurralSettings
            val auLocal = au.localUrl.takeIf { au.configured && it.isNotBlank() && home }
            val auReachable = auLocal != null && withTimeoutOrNull(2_500) {
                runCatching { AurralClient(http, au.copy(url = auLocal)).check() }.isSuccess
            } == true

            val changed = ssReachable != _soulSyncUsingLocal.value || auReachable != _aurralUsingLocal.value
            _soulSyncUsingLocal.value = ssReachable
            _aurralUsingLocal.value = auReachable
            if (changed) {
                _soulSync.value = loadAcquireClient()
            } else {
                _soulSync.value?.let { probeDiscover(it) }
            }
        }
    }

    fun saveSoulSyncLocal(url: String) {
        store.write("soulsyncLocalUrl", url.trim().trimEnd('/').ifEmpty { null }?.let { if ("://" in it) it else "http://$it" })
        _soulSyncUsingLocal.value = false
        _soulSync.value = loadAcquireClient()
        recheckDiscover()
    }

    /** Checks a local SoulSync address with the saved key, or throws why it failed. */
    @Throws(Exception::class)
    suspend fun testSoulSyncLocal(url: String): String {
        val settings = soulSyncSettings.takeIf { it.configured } ?: throw Exception("Connect SoulSync first")
        if (!atHome()) return "Saved for home Wi-Fi"
        val base = url.trim().let { if ("://" in it) it else "http://$it" }
        return runCatching { withTimeout(4_000) { SoulSyncClient(http, settings.copy(url = base)).check() }; "SoulSync answers here" }
            .getOrElse { throw Exception("Not reachable from here: ${redact(it.message) ?: it::class.simpleName}") }
    }

    fun saveAurralLocal(url: String) {
        store.write("aurralLocalUrl", url.trim().trimEnd('/').ifEmpty { null }?.let { if ("://" in it) it else "http://$it" })
        _aurralUsingLocal.value = false
        _soulSync.value = loadAcquireClient()
        recheckDiscover()
    }

    /** Checks a local Aurral address with the saved API key, or throws why it failed. */
    @Throws(Exception::class)
    suspend fun testAurralLocal(url: String): String {
        val settings = aurralSettings.takeIf { it.configured } ?: throw Exception("Connect Aurral first")
        if (!atHome()) return "Saved for home Wi-Fi"
        val base = url.trim().let { if ("://" in it) it else "http://$it" }
        return runCatching { withTimeout(4_000) { AurralClient(http, settings.copy(url = base)).check() }; "Aurral answers here" }
            .getOrElse { throw Exception("Not reachable from here: ${redact(it.message) ?: it::class.simpleName}") }
    }

    /** Uses a SoulSync instance for this run only, without saving it (screenshot testing). */
    fun previewSoulSync(url: String, apiKey: String) {
        _soulSync.value = SoulSyncClient(http, SoulSyncSettings(url, apiKey))
    }

    /** Uses an Aurral instance for this run only, without saving it. */
    fun previewAurral(url: String, apiKey: String) {
        _soulSync.value = AurralClient(http, AurralSettings(url, apiKey))
    }

    private val linkResolver = SongLinkResolver(http)

    /** Spotify / YouTube Music / song.link links for a song; plain search links when offline or not found. */
    @Throws(Exception::class)
    suspend fun songLinks(title: String, artist: String, isrc: String?): SongLinks =
        if (_offlineOnly.value) linkResolver.searchLinks(title, artist) else linkResolver.song(title, artist, isrc)

    @Throws(Exception::class)
    suspend fun albumLinks(title: String, artist: String): SongLinks =
        if (_offlineOnly.value) linkResolver.searchLinks(title, artist) else linkResolver.album(title, artist)

    /** Spotify / YouTube Music search links, without any request (e.g. for songs not in the library). */
    fun searchLinks(title: String, artist: String): SongLinks = linkResolver.searchLinks(title, artist)

    private val directLinks = LinkCache()

    val spotifyClientId: String get() = store.read("spotifyClientId").orEmpty()
    val spotifyClientSecret: String get() = store.read("spotifyClientSecret").orEmpty()
    val spotifyConfigured: Boolean get() = spotifyClientId.isNotBlank() && spotifyClientSecret.isNotBlank()
    private var spotifyApi: SpotifyApi? = null

    val youTubeApiKey: String get() = store.read("youtubeApiKey").orEmpty()
    val youTubeConfigured: Boolean get() = youTubeApiKey.isNotBlank()

    /** Checks a Spotify app's client id and secret; throws with Spotify's reason when they don't work. */
    @Throws(Exception::class)
    suspend fun testSpotify(clientId: String, clientSecret: String) {
        withTimeout(10_000) { SpotifyApi(http, clientId.trim(), clientSecret.trim()).check() }
    }

    /** Saves the Spotify app keys; empty values remove them. */
    fun saveSpotify(clientId: String, clientSecret: String) {
        store.write("spotifyClientId", clientId.trim().ifEmpty { null })
        store.write("spotifyClientSecret", clientSecret.trim().ifEmpty { null })
        spotifyApi = null
        scope.launch { directLinks.clear() }
    }

    /** Checks a YouTube Data API key; throws with Google's reason when it doesn't work. */
    @Throws(Exception::class)
    suspend fun testYouTube(apiKey: String) {
        withTimeout(10_000) { YouTubeApi(http, apiKey.trim()).check() }
    }

    /** Saves the YouTube Data API key; empty removes it. */
    fun saveYouTube(apiKey: String) {
        store.write("youtubeApiKey", apiKey.trim().ifEmpty { null })
        scope.launch { directLinks.clear() }
    }

    /** The song's or album's Spotify page when the Spotify keys are set and it's found, else a Spotify search. */
    @Throws(Exception::class)
    suspend fun spotifyLink(title: String, artist: String, isrc: String?, album: Boolean): String {
        val search = searchLinks(title, artist).spotify
        if (_offlineOnly.value || !spotifyConfigured) return search
        val api = spotifyApi ?: SpotifyApi(http, spotifyClientId, spotifyClientSecret).also { spotifyApi = it }
        val key = "s|$album|$title|$artist|$isrc"
        return runCatching {
            withTimeout(8_000) { directLinks.get(key) { if (album) api.album(title, artist) else api.track(title, artist, isrc) } }
        }.getOrNull() ?: search
    }

    /** The song's or album's YouTube Music page when the YouTube key is set and it's found, else a YouTube Music search. */
    @Throws(Exception::class)
    suspend fun youTubeMusicLink(title: String, artist: String, album: Boolean): String {
        val search = searchLinks(title, artist).youtubeMusic
        if (_offlineOnly.value || !youTubeConfigured) return search
        val api = YouTubeApi(http, youTubeApiKey)
        val key = "y|$album|$title|$artist"
        return runCatching {
            withTimeout(8_000) { directLinks.get(key) { if (album) api.album(title, artist) else api.track(title, artist) } }
        }.getOrNull() ?: search
    }

    /** Verifies a SoulSync URL and key before saving them; returns the server version if reported. */
    @Throws(Exception::class)
    suspend fun testSoulSync(url: String, apiKey: String): String =
        SoulSyncClient(http, SoulSyncSettings(url, apiKey)).check()

    /** Verifies an Aurral URL and API key before saving them; returns the server version if reported. */
    @Throws(Exception::class)
    suspend fun testAurral(url: String, apiKey: String): String =
        AurralClient(http, AurralSettings(url, apiKey)).check()

    /** Best effort: starts a Navidrome scan so finished downloads show up sooner (ignored unless admin). */
    fun scanForArrivals() {
        val c = client.value ?: return
        scope.launch { runCatching { c.startScan() } }
    }

    /** Current wishlist/queue and downloads, or null without SoulSync or Aurral. */
    @Throws(Exception::class)
    suspend fun soulSyncState(): SoulSyncState? = _soulSync.value?.state()

    private val discoverMatches = mutableMapOf<String, Song?>()

    /** Library songs for the recommendations SoulSync says are owned, keyed by [DiscoverTrack.id]. */
    @Throws(Exception::class)
    suspend fun libraryMatches(tracks: List<DiscoverTrack>): Map<String, Song> {
        val c = client.value ?: return emptyMap()
        fun key(t: DiscoverTrack) = "${Names.normalize(t.title)}|${Names.normalize(t.artist)}|${Names.normalize(t.album)}"
        val todo = tracks.filter { it.owned && key(it) !in discoverMatches }.distinctBy(::key)
        val gate = Semaphore(6)
        val found = coroutineScope {
            todo.map { t -> async { gate.withPermit { runCatching { key(t) to findSong(c, t) }.getOrNull() } } }.awaitAll()
        }
        found.filterNotNull().forEach { (k, song) -> discoverMatches[k] = song }
        return tracks.mapNotNull { t -> discoverMatches[key(t)]?.let { t.id to it } }.toMap()
    }

    private suspend fun findSong(c: SubsonicClient, t: DiscoverTrack): Song? {
        val title = t.title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").substringBefore(" - ").trim().ifEmpty { t.title }
        fun pick(songs: List<Song>): Song? {
            val same = songs.filter { s ->
                Names.same(s.title, t.title) && (Names.sameArtist(s.artist, t.artist) || s.artists.any { Names.sameArtist(it.name, t.artist) })
            }
            return same.firstOrNull { Names.same(it.album, t.album) } ?: same.firstOrNull()
        }
        return pick(c.search("$title ${t.artist}").song) ?: pick(c.search(title).song)
    }

    private fun loadAcquireClient(): AcquireClient? {
        val client: AcquireClient? = when (activeBackend) {
            AcquireBackend.AURRAL -> aurralSettings.takeIf { it.configured }?.let { s ->
                AurralClient(http, if (_aurralUsingLocal.value && s.localUrl.isNotBlank()) s.copy(url = s.localUrl) else s, cache)
            }
            AcquireBackend.SOULSYNC -> soulSyncSettings.takeIf { it.configured }?.let { s ->
                SoulSyncClient(http, if (_soulSyncUsingLocal.value && s.localUrl.isNotBlank()) s.copy(url = s.localUrl) else s, cache)
            }
            null -> null
        }
        if (client != null) {
            probeDiscover(client)
        } else {
            soulSyncProbe?.cancel()
            setDiscoverUnavailable(false)
        }
        return client
    }

    /** Verifies live reachability of the active discovery backend (even if a cached page exists) and retries while down. */
    private fun probeDiscover(client: AcquireClient) {
        if (demoMode) return
        soulSyncProbe?.cancel()
        soulSyncProbe = scope.launch {
            client.discovery.loadSaved()
            while (true) {
                val ok = runCatching { withTimeout(8_000) { client.check() } }.isSuccess
                setDiscoverUnavailable(!ok)
                if (ok) {
                    runCatching { client.discovery.page(false) }
                    return@launch
                }
                delay(60_000)
            }
        }
    }

    /** Marks the active discovery service unreachable after a failed live call and schedules background recovery probes. */
    fun reportDiscoverUnavailable() {
        val active = _soulSync.value ?: return
        setDiscoverUnavailable(true)
        probeDiscover(active)
    }

    private val _hub = MutableStateFlow(loadHub())
    val hub: StateFlow<HubSettings> = _hub.asStateFlow()

    private var pendingSidecarHistory: String? = null

    /** Shares sign-in, integrations, hidden speakers and version settings with this user's other devices. */
    val sync = SettingsSync(this.store, deviceId, { _hub.value.deviceName }, scope, { foregroundFlow.value }) { applySynced(it) }.also { sync ->
        sync.share("searchHistory", searchHistory::exportDoc, searchHistory::importDoc)
        searchHistory.onChange = {
            sync.changed()
            pushSidecarHistory()
        }
        searchHistory.onRefresh = sync::syncNow
    }

    private fun pushSidecarHistory() {
        val sidecar = _sidecar.value ?: return
        scope.launch { sync.sealForGroup(searchHistory.exportDoc())?.let { sidecar.sendDoc(SEARCH_HISTORY_DOC, it) } }
    }

    private fun receiveSidecarHistory(body: String) {
        pendingSidecarHistory = body
        scope.launch {
            if (sync.openFromGroup(body)?.let { searchHistory.importDoc(it); true } == true) pendingSidecarHistory = null
        }
    }

    private val _syncRevision = MutableStateFlow(0)
    /** Bumps whenever another device changed a synced setting here, so open settings screens can reload. */
    val syncRevision: StateFlow<Int> = _syncRevision.asStateFlow()

    private fun applySynced(changed: Set<String>) {
        if ("localServer" in changed) _localServer.value = store.read("localServer").orEmpty()
        if ("homeWifi" in changed) _homeWifi.value = store.read("homeWifi")?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        if ("localServer" in changed || "homeWifi" in changed) {
            if (_localServer.value.isBlank() && _usingLocal.value) saveLocalServer("") else probeLocal()
        }
        if (changed.any { it.startsWith("soulsync") || it.startsWith("aurral") || it == "acquireBackend" }) {
            _soulSync.value = loadAcquireClient()
            recheckDiscover()
        }
        if (changed.any { it.startsWith("ha") }) cast.refresh()
        if ("castHidden" in changed) cast.reloadHidden()
        if ("lrclibFallback" in changed) _lrclibFallback.value = store.read("lrclibFallback") != "0"
        if (changed.any { it.startsWith("spotify") || it == "youtubeApiKey" }) {
            spotifyApi = null
            scope.launch { directLinks.clear() }
        }
        if (ServerManager.SERVERS_KEY in changed || changed.any { it.startsWith("server.") }) {
            val beforeIds = serverManager.list().map { it.id }.toSet()
            serverManager.reload()
            val after = serverManager.list()
            val afterIds = after.map { it.id }.toSet()
            (beforeIds - afterIds).forEach { id ->
                libraryDb.deleteServerLibrary(id)
                librarySync.clearStatus(id)
            }
            after.forEach { libraryDb.upsertServer(it) }
        }
        _syncRevision.value++
    }

    /** Sets this device up from another one showing a setup code: signs in and copies the shared settings. */
    @Throws(Exception::class)
    suspend fun setUpFromDevice(code: String) {
        val login = sync.join(code)
        if (_credentials.value != null || login["server"] == null) return
        LOGIN_KEYS.forEach { store.write(it, login[it]) }
        store.write("lastServer", login["server"])
        store.write("lastUsername", login["username"])
        store.write("lastHeaders", login["headers"])
        val creds = loadCredentials() ?: return
        syncPrimaryServer(creds)
        _credentials.value = creds
        refreshClient()
        restartContinuity()
        if (resuming) queueMemory.restore()
    }

    private val _continuity = MutableStateFlow<Continuity?>(null)
    /** Present while signed in: through the hub when one is configured, otherwise through Navidrome. */
    val continuity: StateFlow<Continuity?> = _continuity.asStateFlow()

    private val foregroundFlow = MutableStateFlow(true)

    /** Set false while the app is in the background so Continuity polls only during playback. */
    var foreground: Boolean
        get() = foregroundFlow.value
        set(value) {
            val wasForeground = foregroundFlow.value
            foregroundFlow.value = value
            if (value && !wasForeground && !demoMode) updater.checkIfStale()
        }

    private val focusedFlow = MutableStateFlow(true)

    /** Whether the user is looking at the app right now; other devices then poll faster for its commands. */
    var focused: Boolean
        get() = focusedFlow.value
        set(value) { focusedFlow.value = value }

    private val pickerFlow = MutableStateFlow(false)
    private var pickerOpen = false
    private var pickerLinger: Job? = null

    /** The system output picker (Android) opened or closed: counts as using the app, so other devices follow commands quickly. */
    fun outputPicker(open: Boolean) {
        pickerOpen = open
        if (open) {
            pickerLinger?.cancel()
            pickerFlow.value = true
        } else lingerPicker()
    }

    /** A device was picked in the system output picker: keeps the fast pace a while for the next switch. */
    fun outputSwitched() {
        pickerFlow.value = true
        if (!pickerOpen) lingerPicker()
    }

    private fun lingerPicker() {
        pickerLinger?.cancel()
        pickerLinger = scope.launch { delay(60_000); pickerFlow.value = false }
    }

    private val continuityForeground = combine(foregroundFlow, pickerFlow) { fg, p -> fg || p }.stateIn(scope, SharingStarted.Eagerly, true)
    private val continuityFocus = combine(focusedFlow, foregroundFlow, pickerFlow) { f, fg, p -> (f && fg) || p }.stateIn(scope, SharingStarted.Eagerly, true)

    private val _sidecar = MutableStateFlow<SidecarLink?>(null)

    /** Connected to the optional Groove sidecar on the server, which adds Continuity and search history away from home. */
    val sidecarConnected: StateFlow<Boolean> = _sidecar.flatMapLatest { it?.connected ?: flowOf(false) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val remotePlaying = _continuity.flatMapLatest { c ->
        c?.remote?.map { it?.state?.playing == true } ?: flowOf(false)
    }

    private val sidecarWanted = combine(
        continuityForeground,
        player.state.map { it.playing }.distinctUntilChanged(),
        remotePlaying.distinctUntilChanged(),
    ) { fg, localPlaying, remote -> fg || localPlaying || remote }
        .stateIn(scope, SharingStarted.Eagerly, true)

    private val castingTo: StateFlow<String?> = cast.active.map { it?.name }.stateIn(scope, SharingStarted.Eagerly, null)

    /** A session on a device this one can't reach directly (another network, or another app), offered as "Continue here". */
    val elsewhere: StateFlow<Elsewhere?> = _continuity.flatMapLatest { it?.elsewhere ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Picks up [elsewhere] here; the other device pauses once it notices. */
    fun continueHere() {
        _continuity.value?.continueHere()
    }

    private val remoteInfo = _continuity.flatMapLatest { c ->
        if (c == null) flowOf(null)
        else combine(c.activeDeviceId, c.devices, c.remote) { active, devices, remote ->
            val device = devices.firstOrNull { it.id == active && it.id != deviceId }
            if (device != null && remote != null) (remote.state.speaker?.let { "$it via ${device.name}" } ?: device.name) to remote else null
        }
    }

    private val _localVolume = MutableStateFlow<Int?>(null)
    private var onLocalVolumeSet: ((Int) -> Unit)? = null

    /** Connects this device's local playback volume (0–100) so other Groove devices can see and adjust it. */
    fun bindLocalVolume(initial: Int?, onRemoteSet: (Int) -> Unit) {
        _localVolume.value = initial?.coerceIn(0, 100)
        onLocalVolumeSet = onRemoteSet
    }

    /** Reports this device's local playback volume (0–100) to Continuity peers. */
    fun reportLocalVolume(percent: Int?) {
        _localVolume.value = percent?.coerceIn(0, 100)
    }

    private val reportedVolume: StateFlow<Int?> = combine(cast.active, cast.volume, _localVolume) { casting, castVol, localVol ->
        if (casting != null) castVol else localVol
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val nowPlaying: StateFlow<NowPlaying> = combine(player.state, remoteInfo) { local, remote ->
        if (remote != null) {
            val (name, session) = remote
            val song = session.state.queue.getOrNull(session.state.index)
            NowPlaying(session.state.queue, session.state.index, session.positionNow(), (song?.duration ?: 0) * 1000L,
                session.state.playing, name, session, session.state.shuffle, session.state.repeat)
        } else {
            NowPlaying(local.queue, local.index, local.positionMs, local.durationMs, local.playing, null, null, local.shuffle, local.repeat)
        }
    }.stateIn(scope, SharingStarted.Eagerly, NowPlaying(emptyList(), -1, 0, 0, false, null, null))

    /** Active remote Groove device's output volume (0–100), or null when local or unavailable. */
    val remoteVolume: StateFlow<Int?> = nowPlaying
        .map { it.remote?.state?.volume }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Adjusts output volume (0–100) on the currently active remote Groove device. */
    fun setRemoteVolume(percent: Int) {
        val target = remoteTarget() ?: return
        _continuity.value?.command(target, RemoteCommand("volume", percent.coerceIn(0, 100).toLong()))
    }

    private val sleepTrackKey: StateFlow<String?> = nowPlaying
        .map { np -> np.current?.let { "${np.index}:${it.id}" } }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val sleepTimerController = dev.filippo.groove.player.SleepTimer(
        scope = scope,
        trackKey = sleepTrackKey,
        onPause = { pause() },
        localVolume = { if (remoteTarget() == null && cast.active.value == null) _localVolume.value else null },
        setLocalVolume = { pct ->
            if (remoteTarget() == null && cast.active.value == null) onLocalVolumeSet?.invoke(pct)
        },
    )

    val sleepTimer: StateFlow<dev.filippo.groove.player.SleepTimerState> = sleepTimerController.state

    fun startSleepTimer(minutes: Int, fadeOut: Boolean = true) = sleepTimerController.startMinutes(minutes, fadeOut)
    fun startSleepTimerEndOfTrack() = sleepTimerController.startEndOfTrack()
    fun extendSleepTimer(minutes: Int) = sleepTimerController.extendMinutes(minutes)
    fun cancelSleepTimer() = sleepTimerController.cancel()

    init {
        engines.setCrossfadeMs(_crossfadeSeconds.value * 1000L)
        recheckDiscover()
        store.read("playerModes")?.split(",")?.let { (shuffle, repeat) -> player.adoptModes(shuffle == "1", repeat.toIntOrNull() ?: 0) }
        scope.launch {
            player.state.map { "${if (it.shuffle) 1 else 0},${it.repeat}" }.distinctUntilChanged().drop(1).collect { store.write("playerModes", it) }
        }
        scope.launch {
            var saved = downloads.state.value.songIds
            downloads.state.map { it.songIds + it.cached }.distinctUntilChanged().collect { now ->
                player.localFilesChanged((now - saved) + (saved - now))
                saved = now
            }
        }
        updateDownloadsAllowed()
        downloads.cache.limit = _songCacheLimit.value
        scope.launch {
            sync.state.map { it.paired }.distinctUntilChanged().drop(1).collect { paired ->
                if (paired) {
                    pendingSidecarHistory?.let { body -> sync.openFromGroup(body)?.let(searchHistory::importDoc); pendingSidecarHistory = null }
                    pushSidecarHistory()
                }
            }
        }
        scope.launch { offline.collect { downloads.cache.setAllowed(!it) } }
        scope.launch {
            // The playing song and the next two; on mobile data the playing one is already streaming, so only what's next is fetched.
            player.state.map { s -> if (s.index < 0) emptyList() else s.queue.drop(s.index).take(3) }
                .distinctUntilChanged { a, b -> a.map { it.id } == b.map { it.id } }
                .collect { downloads.cache.follow(it, skipFirst = _metered.value == true) }
        }
        scope.launch {
            offline.drop(1).collect { off ->
                if (off) {
                    player.keepOnly { isLocallyPlayable(it) }
                    if (!_offlineOnly.value) checkServer()
                } else {
                    downloads.retry()
                }
            }
        }
        restartContinuity()
        watchScrobbles()
        cast.refresh()
        scope.launch {
            while (true) {
                if (_localServer.value.isNotBlank()) probeLocal()
                delay(120_000)
            }
        }
    }

    /** The last instance signed in to, kept after signing out so the login form can be pre-filled. */
    val savedServer: SavedServer?
        get() = store.read("lastServer")?.let { SavedServer(it, store.read("lastUsername").orEmpty(), store.read("lastHeaders").orEmpty()) }

    /** Signs in with a password, or with a Navidrome API key typed in the password field (the username is then optional). */
    @Throws(Exception::class)
    suspend fun login(serverUrl: String, username: String, password: String, headers: Map<String, String>) {
        val url = serverUrl.trim().let { if ("://" in it) it else "https://$it" }
        val creds = if (password.trim().startsWith(Credentials.API_KEY_PREFIX)) {
            keyCredentials(url, password, headers)
        } else {
            Credentials.fromPassword(url, username.trim(), password, headers).also { SubsonicClient(http, it).ping() }
        }
        store.write("lastServer", creds.serverUrl)
        store.write("lastUsername", creds.username)
        store.write("lastHeaders", headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null })
        saveCredentials(creds)
        syncPrimaryServer(creds)
        _credentials.value = creds
        refreshClient()
        restartContinuity()
        if (resuming) queueMemory.restore()
    }

    /** Whether this device signs in with an API key rather than a password token. */
    val usesApiKey: Boolean get() = _credentials.value?.usesApiKey == true

    /** Switches the signed-in account to a Navidrome API key, keeping the server and its headers. */
    @Throws(Exception::class)
    suspend fun useApiKey(key: String) {
        val current = _credentials.value ?: throw IllegalStateException("Sign in first")
        if (!key.trim().startsWith(Credentials.API_KEY_PREFIX)) throw IllegalArgumentException("Navidrome API keys start with ${Credentials.API_KEY_PREFIX}")
        val creds = keyCredentials(current.serverUrl, key, current.headers)
        saveCredentials(creds)
        syncPrimaryServer(creds)
        store.write("lastUsername", creds.username)
        _credentials.value = creds
        refreshClient()
        restartContinuity()
    }

    private suspend fun keyCredentials(url: String, key: String, headers: Map<String, String>): Credentials {
        val probe = Credentials.fromApiKey(url, "", key, headers)
        return probe.copy(username = SubsonicClient(http, probe).tokenUsername())
    }

    private fun saveCredentials(creds: Credentials) {
        store.write("server", creds.serverUrl)
        store.write("username", creds.username)
        store.write("token", creds.token.ifEmpty { null })
        store.write("salt", creds.salt.ifEmpty { null })
        store.write("apiKey", creds.apiKey.ifEmpty { null })
        store.write("headers", creds.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null })
    }

    /** Reloads the last queue (paused, at its saved position) and keeps saving it from now on. */
    fun resumeLastSession() {
        resuming = true
        if (_credentials.value != null) queueMemory.restore()
    }

    /** Saves the current queue immediately without ending Continuity (e.g. hiding to tray or backgrounding). */
    @Throws(Exception::class)
    suspend fun saveQueueNow() {
        queueMemory.saveNow()
    }

    /** Saves the queue and signs off from Continuity (call only when the app is actually terminating). */
    @Throws(Exception::class)
    suspend fun saveSession() {
        queueMemory.saveNow()
        (_continuity.value as? GrooveContinuity)?.leave()
    }

    fun logout() {
        queueMemory.stop()
        player.pause()
        val leaving = _continuity.value as? GrooveContinuity
        // Paired devices belong to one Navidrome user; signing out leaves the group (after saying goodbye).
        scope.launch {
            leaving?.leave()
            sync.leave()
        }
        LOGIN_KEYS.forEach { store.write(it, null) }
        removeServer(ServerManager.PRIMARY_SERVER_ID)
        _credentials.value = null
        refreshClient()
        restartSetup()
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

    fun playSongs(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) = play(songs, startIndex, shuffle)

    private fun play(all: List<Song>, from: Int, shuffle: Boolean) {
        var songs = all
        var startIndex = from
        // Offline, only downloaded, cached, and local-folder songs can play: start at the first one from the chosen song on.
        if (offline.value && remoteTarget() == null) {
            val start = (from until all.size).firstOrNull { isLocallyPlayable(all[it].id) } ?: return
            songs = all.filter { isLocallyPlayable(it.id) }
            startIndex = songs.indexOf(all[start])
        }
        if (songs.isEmpty()) return
        if (!shuffle) {
            if (nowPlaying.value.shuffle) setShuffle(false)
            control(RemoteCommand("load", startIndex.toLong(), songs)) { player.load(songs, startIndex) }
            return
        }
        val pool = songs.withoutVariants(skippedVariants)
        val first = pool.indices.random()
        val list = listOf(pool[first]) + pool.filterIndexed { i, _ -> i != first }.withoutVariants(skippedVariants).shuffled()
        control(RemoteCommand("load", 0, list)) { player.load(list, 0, original = songs) }
    }

    fun toggleShuffle() = setShuffle(!nowPlaying.value.shuffle)

    fun setShuffle(on: Boolean) {
        control(RemoteCommand("shuffle", if (on) 1 else 0)) { player.setShuffle(on) }
    }

    /** Off → all → one → off. */
    fun cycleRepeat() = setRepeat((nowPlaying.value.repeat + 1) % 3)

    fun setRepeat(mode: Int) {
        val normalized = mode.coerceIn(RepeatMode.OFF, RepeatMode.ONE)
        control(RemoteCommand("repeat", normalized.toLong())) { player.setRepeat(normalized) }
    }

    fun toggle() = control(RemoteCommand("toggle")) { player.toggle() }
    fun pause() = control(RemoteCommand("pause")) { player.pause() }
    fun next() = control(RemoteCommand("next")) { player.next() }
    fun previous() = control(RemoteCommand("previous")) { player.previous() }
    fun seekTo(ms: Long) = control(RemoteCommand("seek", ms)) { player.seekTo(ms) }
    fun skipTo(index: Int) = control(RemoteCommand("skipTo", index.toLong())) { player.skipTo(index) }

    /** Adds to the queue without interrupting: next when autoplay is choosing songs, at the end otherwise. */
    fun addToQueue(songs: List<Song>) {
        val list = if (offline.value && remoteTarget() == null) songs.filter { isLocallyPlayable(it.id) } else songs
        if (list.isEmpty()) return
        control(RemoteCommand("enqueue", queue = list)) { player.enqueue(list) }
    }

    /** Right after the playing song. */
    fun playNext(songs: List<Song>) {
        val list = if (offline.value && remoteTarget() == null) songs.filter { isLocallyPlayable(it.id) } else songs
        if (list.isEmpty()) return
        control(RemoteCommand("enqueue", 1, queue = list)) { player.playNext(list) }
    }

    /** A display preference saved on this device; null means the default. */
    fun setting(key: String): String? = store.read("ui.$key")

    fun saveSetting(key: String, value: String?) = store.write("ui.$key", value)

    fun moveInQueue(from: Int, to: Int) = control(RemoteCommand("move", from.toLong(), to = to.toLong())) { player.move(from, to) }

    fun removeFromQueue(index: Int) = control(RemoteCommand("remove", index.toLong())) { player.remove(index) }

    fun playOn(targetDeviceId: String) {
        if (cast.active.value != null) {
            // Leaving a speaker: stop it quietly before handing the session to the chosen device.
            val leaving = targetDeviceId != deviceId
            cast.stopCasting(resume = !leaving) { if (leaving) _continuity.value?.transferTo(targetDeviceId) }
            return
        }
        _continuity.value?.transferTo(targetDeviceId)
    }

    /** Who this device is signed in as, across Navidrome or any other enabled network provider. */
    private fun identity(): Identity {
        val creds = _credentials.value
        if (creds != null) return Identity.of(creds.username, creds.serverUrl, _localServer.value)
        val srv = serverManager.list().firstOrNull { it.enabled && it.type != ProviderType.LOCAL } ?: return Identity()
        return Identity.of(srv.username.ifBlank { srv.type.name.lowercase() }, srv.url, srv.localUrl)
    }

    /** Builds ordered sidecar probe/auth targets across every enabled network server (Navidrome, Jellyfin, Emby, Plex, WebDAV, LMS). */
    private fun sidecarTargets(): List<dev.filippo.groove.continuity.SidecarTarget> {
        val explicitHub = _hub.value.url.trim()
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<dev.filippo.groove.continuity.SidecarTarget>()
        fun addUnique(items: List<dev.filippo.groove.continuity.SidecarTarget>) {
            for (item in items) {
                if (item.authHeaders.isEmpty()) continue
                if (seen.add(item.baseUrl)) out += item
            }
        }
        addUnique(
            dev.filippo.groove.continuity.sidecarTargetsForCredentials(
                _credentials.value,
                localUrl = _localServer.value,
                explicitHubUrl = explicitHub,
            ),
        )
        for (cfg in serverManager.list()) {
            if (!cfg.enabled || cfg.type == ProviderType.LOCAL) continue
            val auth = serverManager.auth(cfg.id)
            val headers = dev.filippo.groove.continuity.sidecarAuthHeaders(cfg, auth)
            if (headers.isEmpty()) continue
            val bases = dev.filippo.groove.continuity.sidecarCandidateBases(cfg.url, cfg.localUrl, if (out.isEmpty()) explicitHub else "")
            addUnique(bases.map { base -> dev.filippo.groove.continuity.SidecarTarget(base, cfg.headers, headers) })
        }
        return out
    }

    private fun hasNetworkServer(): Boolean =
        _credentials.value != null || serverManager.list().any { it.enabled && it.type != ProviderType.LOCAL }

    private fun restartContinuity() {
        _continuity.value?.stop()
        _continuity.value = null
        _sidecar.value?.let { old ->
            // Gives a signing-out device's goodbye time to go out first.
            scope.launch { delay(3_000); old.stop() }
        }
        _sidecar.value = null
        if (!hasNetworkServer()) return
        val sidecar = SidecarLink(http, scope, ::sidecarTargets, deviceId, sidecarWanted).apply {
            onDoc = { name, body -> if (name == SEARCH_HISTORY_DOC) receiveSidecarHistory(body) }
            onReady = ::pushSidecarHistory
            start()
        }
        _sidecar.value = sidecar
        _continuity.value = GrooveContinuity(
            scope, player, queueMemory, { client.value }, store, sync, ::identity,
            deviceId, _hub.value.deviceName, platform, continuityForeground, continuityFocus, castingTo, sidecar,
            stopHere = {
                if (cast.active.value == null) player.pause()
                else CompletableDeferred<Unit>().also { done -> cast.stopCasting(resume = false) { done.complete(Unit) } }.await()
            },
            isLocalOnlySong = ::isLocalOnlySong,
            localVolume = reportedVolume,
            onSetLocalVolume = { percent ->
                if (cast.active.value != null) cast.setVolume(percent)
                else onLocalVolumeSet?.invoke(percent)
            },
        ).also { it.start() }
    }



    private fun watchScrobbles() = scope.launch {
        // Back online: send what was played meanwhile.
        launch { offline.collect { if (!it) flushScrobbles() } }
        var lastId: String? = null
        var lastStartMs = 0L
        var lastDurationMs = 0L
        var maxPosition = 0L
        player.state.collect { s ->
            val song = s.current
            if (song?.id != lastId) {
                val prev = lastId
                if (_scrobbling.value && prev != null && lastDurationMs > 30_000 && maxPosition >= minOf(lastDurationMs / 2, 240_000)) {
                    val target = resolve(prev)
                    val play = ScrobbleQueue.Play(prev, lastStartMs, target?.serverId ?: CanonicalId.parse(prev)?.serverId)
                    launch {
                        val sent = if (offline.value || target == null) {
                            false
                        } else if (!target.provider.capabilities.scrobble) {
                            true
                        } else {
                            runCatching { target.provider.scrobble(target.remoteId, submission = true, timeMs = play.timeMs) }.isSuccess
                        }
                        if (!sent) scrobbles.add(play)
                    }
                }
                lastStartMs = Clock.System.now().toEpochMilliseconds()
                if (song != null && s.playing) {
                    val target = resolve(song.id)
                    if (target != null) {
                        val cid = CanonicalId(target.serverId, target.remoteId).encode()
                        val iso = Clock.System.now().toString()
                        launch { runCatching { libraryDb.recordSongPlayed(cid, iso) } }
                    }
                }
                if (_scrobbling.value && song != null && !offline.value) launch {
                    val target = resolve(song.id)
                    if (target != null && target.provider.capabilities.scrobble) {
                        runCatching { target.provider.scrobble(target.remoteId, submission = false) }
                    }
                }
                lastId = song?.id
                maxPosition = 0
            }
            lastDurationMs = s.durationMs
            if (s.positionMs > maxPosition) maxPosition = s.positionMs
        }
    }

    private fun resolveScrobble(play: ScrobbleQueue.Play): ResolvedTarget? {
        if (!play.serverId.isNullOrEmpty()) {
            val provider = serverManager.provider(play.serverId) ?: return null
            val parsed = CanonicalId.parse(play.songId)
            val remoteId = if (parsed != null && parsed.serverId == play.serverId) parsed.remoteId else play.songId
            return ResolvedTarget(play.serverId, remoteId, provider)
        }
        return resolve(play.songId)
    }

    internal suspend fun flushScrobbles() {
        if (serverManager.list().isEmpty() && client.value == null) return
        scrobbles.flush { play ->
            val target = resolveScrobble(play) ?: error("Server unavailable for ${play.songId}")
            if (target.provider.capabilities.scrobble) {
                target.provider.scrobble(target.remoteId, submission = true, timeMs = play.timeMs)
            }
        }
    }

    private fun loadCredentials(): Credentials? {
        val server = store.read("server") ?: return null
        val headers = store.read("headers").orEmpty().lines().mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()
        val username = store.read("username") ?: return null
        store.read("apiKey")?.takeIf { it.isNotEmpty() }?.let { return Credentials.fromApiKey(server, username, it, headers) }
        return Credentials(
            serverUrl = server,
            username = username,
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

private const val SEARCH_HISTORY_DOC = "searchHistory"
