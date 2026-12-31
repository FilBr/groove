package dev.filippo.groove.continuity

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.PlayerController
import dev.filippo.groove.player.QueueMemory
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import dev.filippo.groove.sync.SettingsSync
import dev.filippo.groove.sync.SyncedStore
import dev.filippo.groove.hub.MemoryDocStore
import dev.filippo.groove.hub.Sidecar
import dev.filippo.groove.hub.Verifier
import dev.filippo.groove.hub.sidecarModule
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrooveContinuityTest {
    private class Memory : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class Engine : AudioEngine {
        private var listener: EngineListener? = null
        private var items: List<EngineItem> = emptyList()
        private var index = -1
        var playing = false
            private set

        private fun emit() = listener?.onStateChanged(EngineState(index, 1_000, 180_000, playing, false))
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items; index = startIndex; playing = playWhenReady; emit()
        }
        override fun play() { playing = true; emit() }
        override fun pause() { playing = false; emit() }
        override fun seekTo(positionMs: Long) { emit() }
        override fun skipTo(index: Int) { this.index = index; emit() }
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) { this.items = items; this.index = index; emit() }
        override fun setRepeat(mode: Int) {}
    }

    /** Keeps one play queue like Navidrome does, shared by every device signed in to it. */
    private class FakeNavidrome(songs: List<Song>) {
        private val catalog = songs.associateBy { it.id }
        private val json = Json { encodeDefaults = false }
        @Volatile private var saved: String? = null

        val http = HttpClient(MockEngine { request ->
            val form = (request.body as? FormDataContent)?.formData
            val extra = when (request.url.encodedPath.substringAfterLast('/')) {
                "savePlayQueue" -> {
                    val entry = form?.getAll("id").orEmpty().mapNotNull { catalog[it] }
                    val queue = buildJsonObject {
                        put("entry", json.encodeToJsonElement(ListSerializer(Song.serializer()), entry))
                        put("current", form?.get("current"))
                        put("position", form?.get("position")?.toLong())
                        put("changed", Instant.now().toString())
                        put("changedBy", "groove")
                    }
                    saved = ""","playQueue":$queue"""
                    ""
                }
                "getPlayQueue" -> saved.orEmpty()
                else -> ""
            }
            respond("""{"subsonic-response":{"status":"ok","version":"1.16.1"$extra}}""", headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
    }

    private class Device(val id: String, val player: PlayerController, val engine: Engine, val continuity: GrooveContinuity) {
        val song get() = player.state.value.current?.id
    }

    private fun device(
        scope: CoroutineScope,
        id: String,
        user: String,
        sync: SettingsSync?,
        server: String = "http://127.0.0.1:9",
        sidecar: Boolean = false,
        navidrome: FakeNavidrome? = null,
        stops: MutableList<String>? = null,
        isLocalOnlySong: (String) -> Boolean = { false },
        store: Memory = Memory(),
    ): Device {
        // Without a fake Navidrome nothing answers there: server calls fail fast, so only the device-to-device paths are exercised.
        val creds = Credentials.fromPassword(server, user, "pw-$user")
        val http = navidrome?.http ?: HttpClient { install(WebSockets) }
        val client = SubsonicClient(http, creds)
        val engine = Engine()
        val player = PlayerController(engine, { client }, scope)
        val link = if (sidecar) SidecarLink(http, scope, { sidecarTargetsForCredentials(creds) }, id, MutableStateFlow(true)).also { it.start() } else null
        val continuity = GrooveContinuity(
            scope, player, QueueMemory(store, player, { client }, scope, isLocalOnlySong), { client }, store, sync,
            { Identity.of(user, server) }, id, id, "test", MutableStateFlow(true), sidecar = link,
            stopHere = { synchronized(stops ?: this) { stops?.add(id) }; player.pause() },
            isLocalOnlySong = isLocalOnlySong,
        )
        return Device(id, player, engine, continuity)
    }

    private suspend fun waitFor(what: String, check: () -> Boolean) {
        var waited = 0
        while (!check()) {
            if (waited > 10_000) error("Timed out waiting for $what")
            delay(100); waited += 100
        }
    }

    @Test
    fun identityMatchesSameUserOnAnyServerAddress() {
        val home = Identity.of("Alice", "http://192.168.1.12:4533", "https://music.example.com/")
        assertTrue(home.matches(Identity.of("alice", "https://MUSIC.example.com")))
        assertFalse(home.matches(Identity.of("guest", "https://music.example.com")))
        assertFalse(home.matches(Identity.of("alice", "https://other.example")))
        assertFalse(Identity().matches(Identity()))
    }

    @Test
    fun controlAwayFromHomeThroughTheSidecar() = runBlocking(Dispatchers.Default) {
        // Each user's password is "pw-<user>", checked like Navidrome would.
        val verifier = Verifier { auth -> auth.username?.takeIf { md5Hex("pw-$it" + auth.salt) == auth.token } }
        val server = embeddedServer(Netty, port = SIDECAR_PORT) { sidecarModule(Sidecar(MemoryDocStore()), verifier) }.start(wait = false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val url = "http://127.0.0.1:$SIDECAR_PORT"
            val a = device(scope, "A", "filippo", null, url, sidecar = true)
            val b = device(scope, "B", "filippo", null, url, sidecar = true)
            val c = device(scope, "C", "guest", null, url, sidecar = true)
            listOf(a, b, c).forEach { it.continuity.start() }

            a.player.load(listOf(Song("s1", "One", duration = 180)))
            waitFor("B to see A playing") { b.continuity.activeDeviceId.value == "A" && b.continuity.remote.value?.state?.playing == true }
            b.continuity.command("A", RemoteCommand("pause"))
            waitFor("A to pause") { !a.engine.playing }

            delay(1_000)
            assertEquals(listOf("C"), c.continuity.devices.value.map { it.id })
            assertTrue(a.continuity.devices.value.none { it.id == "C" })
        } finally {
            scope.cancel()
            server.stop(0, 0)
        }
    }

    @Test
    fun controlBetweenPairedDevicesOfTheSameUserOnly() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val syncs = listOf("A", "B", "C").map { SettingsSync(SyncedStore(Memory()), it, { it }, scope, { true }, TEST_PORT) {} }
        val (sa, sb, sc) = syncs
        val unpaired = SettingsSync(SyncedStore(Memory()), "U", { "U" }, scope, { true }, TEST_PORT) {}
        sa.startPairing()
        delay(500)
        sb.join(sa.state.value.code!!)
        sa.startPairing()
        delay(500)
        sc.join(sa.state.value.code!!)

        val sealed = sa.sealForGroup("{\"items\":[\"boards of canada\"]}")!!
        assertFalse(sealed.contains("boards"))
        assertEquals("{\"items\":[\"boards of canada\"]}", sb.openFromGroup(sealed))
        assertEquals(null, unpaired.openFromGroup(sealed))

        val a = device(scope, "A", "filippo", sa)
        val b = device(scope, "B", "Filippo", sb)
        val c = device(scope, "C", "guest", sc)
        listOf(a, b, c).forEach { it.continuity.start() }

        a.player.load(listOf(Song("s1", "One", duration = 180), Song("s2", "Two", duration = 180)))
        waitFor("B to see A playing") { b.continuity.activeDeviceId.value == "A" && b.continuity.remote.value?.state?.playing == true }
        assertEquals("s1", b.continuity.remote.value!!.state.queue[b.continuity.remote.value!!.state.index].id)
        assertTrue(b.continuity.devices.value.any { it.id == "A" })

        b.continuity.command("A", RemoteCommand("pause"))
        waitFor("A to pause") { !a.engine.playing }

        // Same sync group, different Navidrome user: sees nothing and controls nothing.
        delay(1_000)
        assertEquals(listOf("C"), c.continuity.devices.value.map { it.id })
        assertTrue(a.continuity.devices.value.none { it.id == "C" })
        a.player.play()
        c.continuity.command("A", RemoteCommand("pause"))
        delay(1_500)
        assertTrue(a.engine.playing)
        scope.cancel()
    }

    @Test
    fun handOffAndControlOverTheHomeNetworkAlone() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val mix = listOf(Song("s1", "One", duration = 180), Song("s2", "Two", duration = 180), Song("s3", "Three", duration = 180))
        val album = listOf(Song("x1", "Album one", duration = 180), Song("x2", "Album two", duration = 180))
        val navidrome = FakeNavidrome(mix + album)
        val (sa, sb) = listOf("A", "B").map { SettingsSync(SyncedStore(Memory()), it, { it }, scope, { true }, LAN_PORT) {} }
        sa.startPairing()
        delay(500)
        sb.join(sa.state.value.code!!)

        // A casting device lets go of its speaker through stopHere, so hand-offs and pulls must go through it.
        val stops = mutableListOf<String>()
        val a = device(scope, "A", "filippo", sa, navidrome = navidrome, stops = stops)
        val b = device(scope, "B", "filippo", sb, navidrome = navidrome, stops = stops)
        listOf(a, b).forEach { it.continuity.start() }
        try {
            a.player.load(mix)
            waitFor("B to see A playing") { b.continuity.activeDeviceId.value == "A" && b.continuity.remote.value?.state?.playing == true }

            a.continuity.transferTo("B")
            waitFor("B to take over, playing") { b.engine.playing && b.song == "s1" }
            assertFalse(a.engine.playing)
            assertEquals(listOf("A"), synchronized(stops) { stops.toList() })
            waitFor("A to see B playing") { a.continuity.activeDeviceId.value == "B" }

            a.continuity.command("B", RemoteCommand("next"))
            waitFor("B to skip") { b.song == "s2" }
            a.continuity.command("B", RemoteCommand("toggle"))
            waitFor("B to pause") { !b.engine.playing }
            a.continuity.command("B", RemoteCommand("toggle"))
            waitFor("B to resume") { b.engine.playing }

            a.continuity.command("B", RemoteCommand("load", 0, album))
            waitFor("B to play the album") { b.engine.playing && b.song == "x1" }
            waitFor("A to see the album playing on B") { a.continuity.remote.value?.state?.let { it.queue.getOrNull(it.index)?.id } == "x1" }

            a.continuity.transferTo("A")
            waitFor("A to pull the album back") { a.engine.playing && a.song == "x1" }
            waitFor("B to stop") { !b.engine.playing }
            assertEquals(listOf("A", "B"), synchronized(stops) { stops.toList() })

            b.continuity.command("A", RemoteCommand("next"))
            waitFor("A to skip from B") { a.song == "x2" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun handOffDegradesGracefullyWhenQueueContainsLocalOnlyTracks() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val localTrack = Song("local-1:Artist/Album/01.flac", "Local Only", duration = 180)
        val remoteTrack1 = Song("s1", "Remote One", duration = 180)
        val remoteTrack2 = Song("s2", "Remote Two", duration = 180)
        val navidrome = FakeNavidrome(listOf(remoteTrack1, remoteTrack2))
        val (sa, sb) = listOf("A", "B").map { SettingsSync(SyncedStore(Memory()), it, { it }, scope, { true }, LOCAL_HANDOFF_PORT) {} }
        sa.startPairing()
        delay(500)
        sb.join(sa.state.value.code!!)

        val isLocal: (String) -> Boolean = { it.startsWith("local-1:") }
        val a = device(scope, "A", "filippo", sa, navidrome = navidrome, isLocalOnlySong = isLocal)
        val b = device(scope, "B", "filippo", sb, navidrome = navidrome, isLocalOnlySong = isLocal)
        listOf(a, b).forEach { it.continuity.start() }
        try {
            // Queue with only local tracks refuses handoff cleanly and keeps local playback running.
            a.player.load(listOf(localTrack))
            waitFor("B to see A") { b.continuity.devices.value.any { it.id == "A" } }
            a.continuity.transferTo("B")
            delay(300)
            assertTrue(a.engine.playing, "Local-only playback must keep playing when handoff is rejected")
            assertFalse(b.engine.playing, "Remote device must not start playing an unplayable local track")
            assertTrue(a.continuity.lastError.value?.contains("Local folder") == true)

            // Mixed queue strips local tracks and hands off the next remote-playable track cleanly.
            a.player.load(listOf(localTrack, remoteTrack1, remoteTrack2), startIndex = 0)
            waitFor("A to load mixed queue") { a.player.state.value.queue.size == 3 }
            a.continuity.transferTo("B")
            waitFor("B to take over remoteTrack1") { b.engine.playing && b.song == "s1" }
            assertFalse(a.engine.playing)
            assertEquals(listOf("s1", "s2"), b.player.state.value.queue.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun restartedDeviceKeepsClaimOverPreviouslyPausedPeer() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val mix = listOf(Song("s1", "One", duration = 180), Song("s2", "Two", duration = 180))
        val navidrome = FakeNavidrome(mix)
        val macStore = Memory()
        val phoneStore = Memory()
        val macSync = SettingsSync(SyncedStore(macStore), "MAC", { "Mac" }, scope, { true }, RESTART_CLAIM_PORT) {}
        val phoneSync = SettingsSync(SyncedStore(phoneStore), "PHONE", { "Phone" }, scope, { true }, RESTART_CLAIM_PORT) {}
        macSync.startPairing()
        delay(500)
        phoneSync.join(macSync.state.value.code!!)

        val mac = device(scope, "MAC", "filippo", macSync, navidrome = navidrome, store = macStore)
        val phone = device(scope, "PHONE", "filippo", phoneSync, navidrome = navidrome, store = phoneStore)
        mac.continuity.start()
        phone.continuity.start()
        try {
            // Mac plays and pauses first.
            mac.player.load(mix, 0, play = true)
            waitFor("Phone to see Mac playing") { phone.continuity.activeDeviceId.value == "MAC" }
            mac.player.pause()
            delay(150)

            // Phone plays more recently, then pauses and restarts (fresh GrooveContinuity reading persisted store).
            phone.player.load(mix, 1, play = true)
            waitFor("Mac to see Phone playing") { mac.continuity.activeDeviceId.value == "PHONE" }
            phone.player.pause()
            delay(150)
            phone.continuity.stop()

            val phoneRestarted = device(scope, "PHONE", "filippo", phoneSync, navidrome = navidrome, store = phoneStore)
            phoneRestarted.continuity.start()
            delay(800)
            // Persisted claim from Phone is newer than Mac's paused claim, so restarted Phone stays active.
            assertEquals("PHONE", phoneRestarted.continuity.activeDeviceId.value)
            phoneRestarted.continuity.stop()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clockSkewedPeerStillReportsAccurateLivePositionAndCommands() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val mix = listOf(Song("s1", "Losing My Religion", duration = 268))
        val navidrome = FakeNavidrome(mix)
        val (sa, sb) = listOf("A", "B").map { SettingsSync(SyncedStore(Memory()), it, { it }, scope, { true }, CLOCK_SKEW_PORT) {} }
        sa.startPairing()
        delay(500)
        sb.join(sa.state.value.code!!)
        val receiver = device(scope, "B", "filippo", sb, navidrome = navidrome)
        receiver.continuity.start()
        try {
            // Simulate a Windows peer whose system clock is 30 seconds BEHIND the receiver's clock, playing at 60s.
            val skewedSenderClock = System.currentTimeMillis() - 30_000L
            val skewedStatus = DeviceStatus(
                id = "A",
                name = "Windows PC",
                platform = "windows",
                user = Identity.of("filippo", "http://127.0.0.1:9"),
                claim = skewedSenderClock,
                playing = true,
                pausedAt = 0L,
                pos = 60_000L,
                at = skewedSenderClock,
                song = mix.first(),
                queueRev = 0,
                shuffle = false,
                repeat = 0,
            )
            sa.sendToPeers("continuity", Json.encodeToString(DeviceStatus.serializer(), skewedStatus))
            waitFor("B to receive skewed peer status") { receiver.continuity.remote.value != null }
            val pos = receiver.continuity.remote.value!!.positionNow()
            // Must stay right around 60s (NOT 90s from adding 30s of clock skew!).
            assertTrue(pos in 59_500L..64_000L, "Expected ~60s despite 30s clock skew, got ${pos}ms")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun handoverPullAndEnqueueWorkWithoutNavidromeForNonSubsonicProviders() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Canonical Jellyfin/Plex IDs and NO Subsonic client (client = { null }) at all.
        val jfTracks = listOf(
            Song("jf-1:track1", "Let It Happen", artist = "Tame Impala", duration = 466, suffix = "flac"),
            Song("jf-1:track2", "Nangs", artist = "Tame Impala", duration = 107, suffix = "flac"),
        )
        val extraTrack = Song("plex-1:track3", "Instant Crush", artist = "Daft Punk", duration = 337, suffix = "mp3")
        val (sa, sb) = listOf("A", "B").map { SettingsSync(SyncedStore(Memory()), it, { it }, scope, { true }, NON_SUBSONIC_PORT) {} }
        sa.startPairing()
        delay(500)
        sb.join(sa.state.value.code!!)

        fun nonSubsonicDevice(id: String, sync: SettingsSync): Device {
            val engine = Engine()
            val player = PlayerController(
                engine,
                { null },
                scope,
                resolveItem = { song, _ ->
                    dev.filippo.groove.player.EngineItem(song.id, "https://jf.test/${song.id}", song.title, song.artist, song.album, song.coverArt, song.duration * 1000L, song.suffix)
                },
            )
            val store = Memory()
            val continuity = GrooveContinuity(
                scope, player, QueueMemory(store, player, { null }, scope), { null }, store, sync,
                { Identity.of("alice", "https://jf.test") }, id, id, "test", MutableStateFlow(true),
                stopHere = { player.pause() },
            )
            return Device(id, player, engine, continuity)
        }

        val a = nonSubsonicDevice("A", sa)
        val b = nonSubsonicDevice("B", sb)
        a.continuity.start()
        b.continuity.start()
        try {
            a.player.load(jfTracks, 0, play = true)
            waitFor("B to see A playing Jellyfin queue") {
                b.continuity.activeDeviceId.value == "A" &&
                    b.continuity.remote.value?.state?.queue?.map { it.id } == listOf("jf-1:track1", "jf-1:track2")
            }

            // Hand off from A -> B with zero Navidrome server involved.
            a.continuity.transferTo("B")
            waitFor("B to take over Jellyfin queue") {
                b.engine.playing && b.song == "jf-1:track1" && b.player.state.value.queue.size == 2
            }
            assertFalse(a.engine.playing)

            // Enqueue a Plex track onto B from A without Navidrome.
            a.continuity.command("B", RemoteCommand("enqueue", 0, queue = listOf(extraTrack)))
            waitFor("B to enqueue Plex track") { b.player.state.value.queue.map { it.id }.contains("plex-1:track3") }

            // Pull playback back from B -> A without Navidrome.
            a.continuity.transferTo("A")
            waitFor("A to pull full Jellyfin+Plex queue") {
                a.engine.playing && a.song == "jf-1:track1" && a.player.state.value.queue.map { it.id } == listOf("jf-1:track1", "jf-1:track2", "plex-1:track3")
            }
            waitFor("B to stop") { !b.engine.playing }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun remoteVolumeReportingAndControlWorksAcrossDevices() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tracks = listOf(Song("s1", "Track One", duration = 180))
        val navidrome = FakeNavidrome(tracks)
        val (sa, sb) = listOf("A", "B").map { SettingsSync(SyncedStore(Memory()), it, { it }, scope, { true }, VOLUME_PORT) {} }
        sa.startPairing()
        delay(500)
        sb.join(sa.state.value.code!!)

        val volA = MutableStateFlow<Int?>(65)
        val volB = MutableStateFlow<Int?>(null)
        val creds = Credentials.fromPassword("http://127.0.0.1:9", "filippo", "pw")
        val client = SubsonicClient(navidrome.http, creds)
        fun makeDevice(id: String, sync: SettingsSync, vol: MutableStateFlow<Int?>): Device {
            val engine = Engine()
            val player = PlayerController(engine, { client }, scope)
            val store = Memory()
            val continuity = GrooveContinuity(
                scope, player, QueueMemory(store, player, { client }, scope), { client }, store, sync,
                { Identity.of("filippo", "http://127.0.0.1:9") }, id, id, "test", MutableStateFlow(true),
                stopHere = { player.pause() },
                localVolume = vol,
                onSetLocalVolume = { vol.value = it },
            )
            return Device(id, player, engine, continuity)
        }

        val a = makeDevice("A", sa, volA)
        val b = makeDevice("B", sb, volB)
        a.continuity.start()
        b.continuity.start()
        try {
            a.player.load(tracks, 0, play = true)
            waitFor("B to see A playing with volume 65") {
                b.continuity.activeDeviceId.value == "A" && b.continuity.remote.value?.state?.volume == 65
            }

            // Rapid remote drag from B coalesces cleanly and updates A's volume.
            b.continuity.command("A", RemoteCommand("volume", 50))
            b.continuity.command("A", RemoteCommand("volume", 35))
            assertEquals(35, b.continuity.remote.value?.state?.volume)
            waitFor("A volume to update to 35") { volA.value == 35 }

            // Local volume change on A propagates back to B after hold window or when matching.
            volA.value = 80
            waitFor("B to observe A's local volume change to 80") {
                b.continuity.remote.value?.state?.volume == 80
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun abruptSidecarDisconnectClearsRemotePlayingImmediately() = runBlocking(Dispatchers.Default) {
        val verifier = Verifier { auth -> auth.username?.takeIf { md5Hex("pw-$it" + auth.salt) == auth.token } }
        val server = embeddedServer(Netty, port = DISCONNECT_PORT) { sidecarModule(Sidecar(MemoryDocStore()), verifier) }.start(wait = false)
        val scopeA = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scopeB = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val url = "http://127.0.0.1:$DISCONNECT_PORT"
            val a = device(scopeA, "WIN", "filippo", null, url, sidecar = true)
            val b = device(scopeB, "PHONE", "filippo", null, url, sidecar = true)
            a.continuity.start()
            b.continuity.start()

            a.player.load(listOf(Song("s1", "One", duration = 180)))
            waitFor("PHONE to see WIN playing") {
                b.continuity.activeDeviceId.value == "WIN" && b.continuity.remote.value?.state?.playing == true
            }

            // Simulate abrupt power-off / crash on WIN (no bye=true sent; WebSocket just drops).
            scopeA.cancel()

            waitFor("PHONE to clear WIN immediately on sidecar disconnect") {
                b.continuity.activeDeviceId.value == "PHONE" &&
                    b.continuity.remote.value == null &&
                    b.continuity.devices.value.none { it.id == "WIN" }
            }
        } finally {
            scopeA.cancel()
            scopeB.cancel()
            server.stop(0, 0)
        }
    }
}

private const val TEST_PORT = 47924
private const val SIDECAR_PORT = 47925
private const val LAN_PORT = 47926
private const val LOCAL_HANDOFF_PORT = 47927
private const val RESTART_CLAIM_PORT = 47928
private const val CLOCK_SKEW_PORT = 47929
private const val NON_SUBSONIC_PORT = 47930
private const val VOLUME_PORT = 47931
private const val DISCONNECT_PORT = 47932

private fun md5Hex(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
