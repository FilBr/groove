package dev.filippo.groove.cast

import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.subsonic.redact
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.PlayerController
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Finds speakers on the network and moves this device's playback onto one of them. */
class CastManager internal constructor(
    private val http: HttpClient,
    private val store: KeyValueStore,
    private val scope: CoroutineScope,
    private val engines: SwitchingEngine,
    private val player: PlayerController,
    private val client: () -> SubsonicClient?,
    /** Brings a session playing on another Continuity device over here first. */
    private val pullSession: suspend () -> Unit,
    /** Whether this device is on a home Wi-Fi (or the Wi-Fi name can't be read). */
    private val atHome: () -> Boolean = { true },
    private val resolveStream: ((songId: String, offsetSeconds: Int?) -> Pair<String, Map<String, String>>?)? = null,
    private val resolveCover: ((coverArt: String, size: Int) -> Pair<String, Map<String, String>>?)? = null,
    private val providerTypeForServer: (String) -> ProviderType? = { null },
    private val hasRelayableProvider: () -> Boolean = { false },
) {
    private val _targets = MutableStateFlow<List<CastTarget>>(emptyList())
    /** Speakers to offer under Play On: those found, minus hidden ones (unless playing). */
    val targets: StateFlow<List<CastTarget>> = _targets.asStateFlow()

    private val discovered = MutableStateFlow<List<CastTarget>>(emptyList())
    private val _hidden = MutableStateFlow(readHidden())
    /** Ids of speakers left out of Play On. */
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()

    private val _allTargets = MutableStateFlow<List<CastTarget>>(emptyList())
    /** Every speaker for Settings: those found, plus hidden ones not found right now (so they can be shown again). */
    val allTargets: StateFlow<List<CastTarget>> = _allTargets.asStateFlow()

    /** Hidden speakers, saved as "id<TAB>name" lines so they're listed even when not found. */
    private fun readHidden(): Set<String> = hiddenEntries().keys

    private fun hiddenEntries(): Map<String, String> = store.read("castHidden").orEmpty().lines()
        .filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') }

    internal fun reloadHidden() {
        _hidden.value = readHidden()
    }

    fun setHidden(target: CastTarget, hidden: Boolean) {
        val entries = hiddenEntries().toMutableMap()
        if (hidden) entries[target.id] = target.name else entries.remove(target.id)
        store.write("castHidden", entries.entries.joinToString("\n") { "${it.key}\t${it.value}" }.ifEmpty { null })
        _hidden.value = entries.keys
    }

    private fun publishTargets() {
        val all = discovered.value
        val active = _active.value?.id
        _targets.value = all.filter { it.id !in _hidden.value || it.id == active }
        _allTargets.value = all + hiddenEntries().filterKeys { id -> all.none { it.id == id } }
            .map { (id, name) -> CastTarget(id, name, if (id.startsWith("dlna:")) CastTarget.KIND_DLNA else CastTarget.KIND_HOME_ASSISTANT, "Not found right now") }
    }

    private val _active = MutableStateFlow<CastTarget?>(null)
    /** The speaker playing right now, or null when this device plays itself. */
    val active: StateFlow<CastTarget?> = _active.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _volume = MutableStateFlow<Int?>(null)
    /** The speaker's volume (0–100) while casting; null when unknown or not casting. */
    val volume: StateFlow<Int?> = _volume.asStateFlow()
    private var volumeWatch: Job? = null

    /** Raises by at most 15 points per call, so a stray tap high on a slider can't blast the speaker. */
    fun setVolume(percent: Int) {
        val engine = engines.cast ?: return
        val current = engine.volume.value ?: return
        val clamped = minOf(percent, current + 15).coerceIn(0, 100)
        engine.setVolume(clamped)
        _active.value?.let { rememberSpeakerVolume(it.id, clamped) }
    }

    /** DLNA renderers by target id; a speaker also known to Music Assistant is listed once, under its MA id. */
    private val renderers = mutableMapOf<String, DlnaRenderer>()

    private val relay = StreamRelay(
        http, scope,
        upstream = { id, offset ->
            resolveStream?.invoke(id, offset)
                ?: client()?.let { (if (offset != null) it.streamUrlFrom(id, offset) else it.streamUrl(id)) to it.credentials.headers }
        },
        coverUpstream = { coverArt ->
            resolveCover?.invoke(coverArt, 600)
                ?: client()?.let { c -> c.coverUrl(coverArt, 600)?.let { it to c.credentials.headers } }
        },
    )

    /** DLNA uses the in-app relay on the home LAN for local HTTP or non-OpenSubsonic providers. */
    private fun dlnaUsable(): Boolean {
        val current = player.state.value.current
        if (current != null && resolveStream != null) {
            val type = CanonicalId.parse(current.id)?.let { providerTypeForServer(it.serverId) }
            val url = resolveStream.invoke(current.id, null)?.first
            if (url != null) {
                return url.startsWith("http://") || (atHome() && type != null && type != ProviderType.OPENSUBSONIC)
            }
        }
        return client()?.streamUrl("x")?.startsWith("http://") == true || (atHome() && hasRelayableProvider())
    }

    /** Set until the first search, which picks up a speaker still playing from the last run. */
    private var reattachPending = true
    private var discovery: Job? = null
    private var connecting: Job? = null
    private var current: CastEngine? = null

    val homeAssistant: HomeAssistantSettings
        get() = HomeAssistantSettings(store.read("haUrl").orEmpty(), store.read("haToken").orEmpty(), store.read("haLocalUrl").orEmpty())

    var leavingHome: LeavingHome
        get() = LeavingHome.entries.firstOrNull { it.name == store.read("castLeavingHome") } ?: LeavingHome.PAUSE_HERE
        set(value) { store.write("castLeavingHome", value.name.takeIf { value != LeavingHome.PAUSE_HERE }) }

    /** When on, starting a cast restores the speaker's last volume set from Groove (never raises it above its current level without user action). */
    var rememberVolume: Boolean
        get() = store.read("castRememberVolume") != "0"
        set(value) { store.write("castRememberVolume", if (value) null else "0") }

    private fun speakerVolumes(): MutableMap<String, Int> = store.read("castSpeakerVolumes").orEmpty().lines()
        .filter { '\t' in it }
        .mapNotNull { line -> line.substringAfter('\t').toIntOrNull()?.let { line.substringBefore('\t') to it.coerceIn(0, 100) } }
        .toMap(mutableMapOf())

    private fun savedVolume(targetId: String): Int? = speakerVolumes()[targetId]

    private fun rememberSpeakerVolume(targetId: String, percent: Int) {
        val map = speakerVolumes()
        val clamped = percent.coerceIn(0, 100)
        if (map[targetId] == clamped) return
        map[targetId] = clamped
        store.write("castSpeakerVolumes", map.entries.joinToString("\n") { "${it.key}\t${it.value}" }.ifEmpty { null })
    }

    init {
        listOf("maUrl", "maToken", "maProvider").forEach { if (store.read(it) != null) store.write(it, null) }
        scope.launch { combine(discovered, _hidden, _active) { _, _, _ -> }.collect { publishTargets() } }
    }

    private val _haUsingLocal = MutableStateFlow(false)
    /** Whether Home Assistant is reached through its local address right now. */
    val haUsingLocal: StateFlow<Boolean> = _haUsingLocal.asStateFlow()
    private var haCheck: Job? = null

    /** Home Assistant through whichever address is current, so a cast follows network changes. */
    private fun homeAssistantApi() = HomeAssistantApi(http, homeAssistant.token) {
        val s = homeAssistant
        if (_haUsingLocal.value && s.localUrl.isNotBlank()) s.localUrl else s.url
    }

    /** Picks Home Assistant's local address on a home Wi-Fi when it answers, otherwise the public one. */
    fun recheckHomeAssistant(): Job {
        haCheck?.cancel()
        return scope.launch {
            val settings = homeAssistant
            val local = settings.localUrl.takeIf { settings.configured && it.isNotBlank() && atHome() }
            _haUsingLocal.value = local != null && withTimeoutOrNull(2_500) {
                runCatching { HomeAssistantApi(http, settings.token) { local }.version() }.isSuccess
            } == true
        }.also { haCheck = it }
    }

    /** Saves the public address and token; removing them also removes the local address. */
    fun saveHomeAssistant(url: String, token: String) {
        store.write("haUrl", url.trim().ifEmpty { null })
        store.write("haToken", token.trim().ifEmpty { null })
        if (url.isBlank() || token.isBlank()) store.write("haLocalUrl", null)
        refresh()
    }

    fun saveHomeAssistantLocal(url: String) {
        store.write("haLocalUrl", url.trim().trimEnd('/').ifEmpty { null }?.let { if ("://" in it) it else "http://$it" })
        recheckHomeAssistant()
    }

    /** Checks the public address and token; describes what was found, or throws why it failed. */
    @Throws(Exception::class)
    suspend fun testHomeAssistant(url: String, token: String): String = runCatching {
        withTimeout(8_000) {
            val api = HomeAssistantApi(http, HomeAssistantSettings(url, token))
            val version = api.version()
            val players = api.players()
            "$version · " + if (players.isEmpty()) "no Music Assistant speakers — add the Music Assistant integration" else "${players.size} Music Assistant speakers"
        }
    }.getOrElse { throw Exception("Not reachable: ${redact(it.message) ?: it::class.simpleName}") }

    /** Checks a local address with the saved token, or throws why it failed. */
    @Throws(Exception::class)
    suspend fun testHomeAssistantLocal(url: String): String {
        val token = homeAssistant.token.ifBlank { throw Exception("Connect Home Assistant first") }
        val base = url.trim().let { if ("://" in it) it else "http://$it" }
        return runCatching { withTimeout(4_000) { HomeAssistantApi(http, token) { base }.version() } + " answers here" }
            .getOrElse { throw Exception("Not reachable from here: ${redact(it.message) ?: it::class.simpleName}") }
    }

    /** Looks for speakers again: DLNA renderers on the LAN, and Music Assistant players through Home Assistant. */
    fun refresh() {
        discovery?.cancel()
        discovery = scope.launch {
            _searching.value = true
            try {
                val ha = homeAssistant.takeIf { it.configured }?.let {
                    async {
                        recheckHomeAssistant().join()
                        runCatching { withTimeout(8_000) { homeAssistantApi().players() } }.getOrDefault(emptyList())
                    }
                }
                val known = store.read("castLocations")?.split('\n')?.filter { it.isNotBlank() }?.toSet().orEmpty()
                val dlna = async { runCatching { Ssdp.discover(http, known) }.getOrDefault(emptyList()) }
                val maPlayers = ha?.await().orEmpty()
                val found = dlna.await()
                if (found.isNotEmpty()) store.write("castLocations", (known + found.map { it.location }).joinToString("\n"))
                renderers.clear()
                val dlnaOnly = found.mapNotNull { r ->
                    val ma = maPlayers.firstOrNull { it.name.equals(r.name, ignoreCase = true) }
                    if (ma != null) { renderers[ma.id] = r; null }
                    else CastTarget("dlna:${r.udn}", r.name, CastTarget.KIND_DLNA, "DLNA, at home only").also { renderers[it.id] = r }
                }
                discovered.value = maPlayers.map { if (it.id in renderers) it.copy(detail = "DLNA at home, Music Assistant away") else it } + dlnaOnly
                println("GrooveCast found ${maPlayers.size} MA, ${found.size} DLNA (${found.map { it.name }})")
                if (reattachPending) {
                    reattachPending = false
                    runCatching { reattach() }.onFailure { println("GrooveCast reattach failed: ${redact(it.message)}") }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _searching.value = false
            }
        }
    }

    fun castTo(target: CastTarget) {
        if (_active.value?.id == target.id) return
        connecting?.cancel()
        connecting = scope.launch {
            _error.value = null
            try {
                pullSession()
                val engine = engineFor(target)
                val s = player.state.value
                engines.switchTo(engine, s.index, player.positionNow(), s.playing)
                activate(target, engine, restoreVolume = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(redact(e.message) ?: "Couldn't play on ${target.name}")
            }
        }
    }

    private fun engineFor(target: CastTarget): CastEngine {
        val renderer = renderers[target.id]
        if (renderer != null && dlnaUsable()) {
            println("GrooveCast ${target.name} via DLNA")
            val host = Regex("://([^:/]+)").find(renderer.avTransport)?.groupValues?.get(1).orEmpty()
            relay.allow(host)
            lateinit var engine: DlnaEngine
            engine = DlnaEngine(DlnaControl(http, renderer), { item, offset -> relay.urlFor(item.id, item.suffix, host, offset) }, target, scope) { dlnaFailed(target, engine, it) }
            return engine
        }
        if (target.kind != CastTarget.KIND_HOME_ASSISTANT) error("${target.name} can only be played on the home network, with Navidrome's local address")
        return musicAssistantEngine(target)
    }

    private fun musicAssistantEngine(target: CastTarget, takeSpeaker: Boolean = false): CastEngine {
        println("GrooveCast ${target.name} via Music Assistant")
        return HomeAssistantEngine(
            homeAssistantApi(),
            target,
            "opensubsonic",
            scope,
            takeSpeaker,
            trackUri = { item -> musicAssistantTrackUri(item.id, providerTypeForServer) },
            onError = ::fail,
        )
    }

    /** DLNA can fail where Music Assistant still works (e.g. a VPN with no route to the speaker), so such speakers move over. */
    private fun dlnaFailed(target: CastTarget, engine: DlnaEngine, message: String) {
        if (current !== engine || _active.value?.id != target.id) return
        if (engine.reached || target.kind != CastTarget.KIND_HOME_ASSISTANT) return fail(message)
        println("GrooveCast DLNA failed ($message), moving ${target.name} to Music Assistant")
        val s = player.state.value
        val fallback = musicAssistantEngine(target)
        engines.switchTo(fallback, s.index, player.positionNow(), s.playing)
        activate(target, fallback)
    }

    /** The home network is gone, so a DLNA speaker can't reach this device's stream: per [leavingHome], playback comes back here paused or moves to Music Assistant. */
    internal fun leftHome(): Boolean {
        val target = _active.value ?: return false
        if (current !is DlnaEngine) return false
        val musicAssistant = target.kind == CastTarget.KIND_HOME_ASSISTANT
        if (!musicAssistant || leavingHome == LeavingHome.PAUSE_HERE) {
            println("GrooveCast left home, pausing ${target.name} and coming back here")
            // Out of DLNA's reach now, so Home Assistant ends the buffered stream by moving the speaker off that input.
            if (musicAssistant) scope.launch { homeAssistantApi().moveSpeakerToAirPlay(target.id) }
            stopCasting(resume = false) { player.refreshUrls(restartCurrent = false) }
            fail(if (musicAssistant) "Left the home network, so ${target.name} paused and playback came back here" else "${target.name} is only reachable on the home network")
            return true
        }
        println("GrooveCast left home, moving ${target.name} to Music Assistant")
        val s = player.state.value
        // The speaker is still playing what it buffered of the DLNA stream, so its input has to move first.
        val fallback = musicAssistantEngine(target, takeSpeaker = true)
        engines.switchTo(fallback, s.index, player.positionNow(), s.playing, freshItems = player.freshItems())
        activate(target, fallback)
        return true
    }

    private fun activate(target: CastTarget, engine: CastEngine, restoreVolume: Boolean = false) {
        current = engine
        _active.value = target
        store.write("castActive", target.id)
        store.write("castRoute", if (engine is DlnaEngine) "dlna" else "ha")
        volumeWatch?.cancel()
        val remembered = if (restoreVolume && rememberVolume) savedVolume(target.id) else null
        var restored = false
        volumeWatch = scope.launch {
            engine.volume.collect { reported ->
                _volume.value = reported
                if (!restored && remembered != null && reported != null) {
                    restored = true
                    if (reported > remembered) {
                        println("GrooveCast capping ${target.name} volume $reported -> $remembered")
                        engine.setVolume(remembered)
                    }
                }
            }
        }
    }

    /** Like Spotify Connect: a speaker left playing when the app quit is controlled again on the next launch. */
    private suspend fun reattach() {
        val id = store.read("castActive") ?: return
        if (_active.value != null) return
        val target = discovered.value.firstOrNull { it.id == id } ?: return println("GrooveCast reattach: $id not among ${discovered.value.map { it.id }}")
        val queue = withTimeoutOrNull(20_000) { player.state.first { it.current != null } }?.queue ?: return println("GrooveCast reattach: no queue")
        val renderer = renderers[target.id]
        val (songId, playing) = if (store.read("castRoute") == "dlna" && renderer != null && dlnaUsable()) {
            val control = DlnaControl(http, renderer)
            val playing = when (val state = control.transportState()) {
                "PLAYING", "TRANSITIONING" -> true
                "PAUSED_PLAYBACK" -> false
                else -> return println("GrooveCast reattach: renderer $state")
            }
            songIdOf(control.position().trackUri) to playing
        } else {
            if (target.kind != CastTarget.KIND_HOME_ASSISTANT) return
            val api = homeAssistantApi()
            val current = api.queue(target.id)?.get("current_item")?.toString().orEmpty()
            // MA names the song by its library id; the provider's remote id is in its provider mappings.
            val song = queue.firstOrNull {
                val remoteId = CanonicalId.parse(it.id)?.remoteId ?: it.id
                current.contains("track/$remoteId\"") || current.contains("\"item_id\":\"$remoteId\"")
            }
            val playing = when (val state = api.state(target.id).str("state")) {
                "playing" -> true
                "paused" -> false
                else -> return println("GrooveCast reattach: speaker $state")
            }
            song?.id to playing
        }
        val index = queue.indexOfFirst { it.id == songId }.takeIf { it >= 0 } ?: return println("GrooveCast reattach: song not in queue")
        if (_active.value != null || player.state.value.playing) return println("GrooveCast reattach: busy")
        val engine = engineFor(target)
        if (engine is DlnaEngine) relay.ensureStarted()
        engines.switchTo(engine, index, 0, playing, adopt = true)
        activate(target, engine)
        println("GrooveCast reattached to ${target.name}")
    }

    /** Pauses the speaker, then continues on this device where the speaker actually stopped (paused unless [resume]); [then] runs once it has. */
    fun stopCasting(resume: Boolean = true, then: () -> Unit = {}) {
        connecting?.cancel()
        if (_active.value == null) return then()
        val engine = engines.cast
        val wasPlaying = resume && player.state.value.playing
        _active.value = null
        store.write("castActive", null)
        store.write("castRoute", null)
        volumeWatch?.cancel()
        _volume.value = null
        scope.launch {
            val stoppedAt = engine?.stop()
            val s = player.state.value
            val position = stoppedAt ?: player.positionNow()
            println("GrooveCast back to this device at index ${s.index} ${position}ms (speaker said ${stoppedAt}ms, estimate ${player.positionNow()}ms)")
            engines.switchTo(null, s.index, position, wasPlaying)
            then()
        }
    }

    private fun fail(message: String) {
        _error.value = message
        println("GrooveCast $message")
    }
}
