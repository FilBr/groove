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
    ): Device {
        // Without a fake Navidrome nothing answers there: server calls fail fast, so only the device-to-device paths are exercised.
        val creds = Credentials.fromPassword(server, user, "pw-$user")
        val http = navidrome?.http ?: HttpClient { install(WebSockets) }
        val client = SubsonicClient(http, creds)
        val engine = Engine()
        val player = PlayerController(engine, { client }, scope)
        val store = Memory()
        val link = if (sidecar) SidecarLink(http, scope, { creds }, id, MutableStateFlow(true)).also { it.start() } else null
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
        val home = Identity.of("Filippo", "http://192.168.0.12:4533", "https://music.example.com/")
        assertTrue(home.matches(Identity.of("filippo", "https://MUSIC.example.com")))
        assertFalse(home.matches(Identity.of("guest", "https://music.example.com")))
        assertFalse(home.matches(Identity.of("filippo", "https://other.example")))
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
}

private const val TEST_PORT = 47924
private const val SIDECAR_PORT = 47925
private const val LAN_PORT = 47926
private const val LOCAL_HANDOFF_PORT = 47927

private fun md5Hex(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
