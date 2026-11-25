package dev.filippo.groove

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/** Two devices handing playback around through a real Navidrome. Runs only with GROOVE_IT_SERVER set. */
@OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
class ServerContinuityIT {
    private class MemStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class FakeEngine(private val scope: CoroutineScope) : AudioEngine {
        private var buffering = false
        private var listener: EngineListener? = null
        var items: List<EngineItem> = emptyList()
            private set
        private var index = -1
        private var playing = false
        private var base = 0L
        private var since = System.currentTimeMillis()

        init {
            scope.launch { while (isActive) { delay(500); emit() } }
        }

        val position get() = if (playing && !buffering) base + System.currentTimeMillis() - since else base

        private fun emit() = listener?.onStateChanged(EngineState(index, position, items.getOrNull(index)?.durationMs ?: 0, playing, buffering))
        private fun rebase(pos: Long = position) { base = pos; since = System.currentTimeMillis() }

        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items; index = startIndex; base = startPositionMs; playing = playWhenReady
            // Simulates a stream buffering for a second before audio starts.
            buffering = playWhenReady
            emit()
            if (playWhenReady) scope.launch { delay(1_000); since = System.currentTimeMillis(); buffering = false; emit() }
        }
        override fun play() { rebase(); playing = true; emit() }
        override fun pause() { rebase(); playing = false; emit() }
        override fun seekTo(positionMs: Long) { rebase(positionMs); emit() }
        override fun skipTo(index: Int) { this.index = index; rebase(0); emit() }
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) { this.items = items; this.index = index; emit() }
        override fun setRepeat(mode: Int) {}
    }

    @Test
    fun playlistEdits() = runBlocking {
        val server = System.getenv("GROOVE_IT_SERVER") ?: return@runBlocking
        val client = dev.filippo.groove.subsonic.SubsonicClient(io.ktor.client.HttpClient(), dev.filippo.groove.subsonic.Credentials.fromPassword(server, "test", "test"))
        val songs = client.randomSongs(4).map { it.id }
        val id = client.makePlaylist("IT playlist", songs.take(2))
        client.addToPlaylist(id, songs.drop(2))
        val entries = client.playlist(id).entry.map { it.id }
        client.removeFromPlaylist(id, listOf(0, 2))
        val left = client.playlist(id).entry.map { it.id }
        client.setPlaylistSongs(id, songs.reversed())
        val reordered = client.playlist(id).entry.map { it.id }
        client.deletePlaylist(id)
        assertTrue(reordered == songs.reversed(), "after reordering got $reordered")
        assertTrue(entries == songs, "playlist holds $entries, expected $songs")
        assertTrue(left == listOf(songs[1], songs[3]), "after removing got $left")
    }

    @Test
    fun localAddressWhenReachable() = runBlocking {
        val server = System.getenv("GROOVE_IT_SERVER") ?: return@runBlocking
        val local = server.replace("localhost", "127.0.0.1")
        val main = newSingleThreadContext("main")
        val scope = CoroutineScope(SupervisorJob() + main)
        try {
            withContext(main) {
                val engine = FakeEngine(scope)
                val core = GrooveCore(MemStore(), engine, "macos", "Mac", scope)
                core.login(server, "test", "test", emptyMap())
                core.playSongs(core.client.value!!.randomSongs(3), 0)
                suspend fun waitFor(what: String, check: () -> Boolean) {
                    val start = System.currentTimeMillis()
                    while (!check()) {
                        if (System.currentTimeMillis() - start > 8_000) fail("Timed out: $what")
                        delay(100)
                    }
                    println("$what: ${System.currentTimeMillis() - start}ms")
                }
                core.saveLocalServer(local)
                waitFor("switched to local") { core.usingLocal.value && core.client.value?.baseUrl == local }
                waitFor("queue streams from local") { engine.items.isNotEmpty() && engine.items.all { it.url.startsWith(local) } }
                core.saveLocalServer("http://127.0.0.1:9")
                waitFor("back to public") { !core.usingLocal.value && core.client.value?.baseUrl == server }
                waitFor("queue streams from public") { engine.items.all { it.url.startsWith(server) } }
                core.continuity.value?.stop()
            }
        } finally {
            scope.cancel()
            main.close()
        }
    }

    @Test
    fun handoffThroughNavidrome() = runBlocking {
        val server = System.getenv("GROOVE_IT_SERVER") ?: return@runBlocking
        val main = newSingleThreadContext("main")
        val scope = CoroutineScope(SupervisorJob() + main)
        try {
            withContext(main) {
                val engA = FakeEngine(scope)
                val engB = FakeEngine(scope)
                val setup = dev.filippo.groove.subsonic.SubsonicClient(io.ktor.client.HttpClient(), dev.filippo.groove.subsonic.Credentials.fromPassword(server, "test", "test"))
                setup.allPlaylists().filter { it.isContinuity }.forEach { setup.deletePlaylist(it.id) }
                val a = GrooveCore(MemStore(), engA, "macos", "Mac", scope)
                val storeB = MemStore()
                val b = GrooveCore(storeB, engB, "android", "Phone", scope)
                a.login(server, "test", "test", emptyMap())
                b.login(server, "test", "test", emptyMap())
                a.resumeLastSession()
                b.resumeLastSession()
                delay(1_000)
                val songs = a.client.value!!.randomSongs(3)

                suspend fun waitFor(what: String, timeoutMs: Long = 12_000, check: () -> Boolean): Long {
                    val start = System.currentTimeMillis()
                    while (!check()) {
                        if (System.currentTimeMillis() - start > timeoutMs) {
                            for (c in listOf(a, b)) {
                                val k = c.continuity.value!!
                                println("${c.deviceId.take(4)} devices=${k.devices.value.map { it.name + ":" + it.id.take(4) }} active=${k.activeDeviceId.value?.take(4)} err=${k.lastError.value} now=${c.nowPlaying.value.remoteDeviceName}/${c.nowPlaying.value.current?.title} local=${c.player.state.value.playing}")
                            }
                            fail("Timed out: $what")
                        }
                        delay(100)
                    }
                    return (System.currentTimeMillis() - start).also { println("$what: ${it}ms") }
                }

                a.playSongs(songs, 1)
                waitFor("B sees A playing") { b.nowPlaying.value.remoteDeviceName == "Mac" && b.nowPlaying.value.current?.id == songs[1].id }
                waitFor("B has A's full queue") { b.nowPlaying.value.queue.size == 3 }
                delay(2_000)
                val drift = b.nowPlaying.value.remote!!.positionNow() - engA.position
                println("remote position drift: ${drift}ms")
                assertTrue(kotlin.math.abs(drift) < 1_000)

                b.toggle()
                waitFor("A paused by B") { !a.player.state.value.playing }
                b.toggle()
                waitFor("A resumed by B") { a.player.state.value.playing }
                b.next()
                waitFor("A skipped by B") { a.player.state.value.index == 2 }

                waitFor("B sees the skip") { b.nowPlaying.value.current?.id == songs[2].id }
                b.toggleShuffle()
                waitFor("A shuffled by B") { a.player.state.value.shuffle && a.player.state.value.index == 0 && a.player.state.value.current?.id == songs[2].id }
                assertTrue(a.player.state.value.playing, "shuffle must not interrupt playback")
                b.cycleRepeat()
                waitFor("A repeats all") { a.player.state.value.repeat == 1 }
                waitFor("B sees shuffle + repeat") { b.nowPlaying.value.shuffle && b.nowPlaying.value.repeat == 1 && b.nowPlaying.value.index == 0 }
                delay(3_000)
                b.playOn(b.deviceId)
                waitFor("B playing after pull") { b.player.state.value.playing && b.player.state.value.current?.id == songs[2].id }
                assertTrue(b.player.state.value.shuffle && b.player.state.value.repeat == 1, "pull keeps shuffle/repeat")
                val pullStart = System.currentTimeMillis()
                val aAtPull = engA.position
                delay(2_000)
                val pullLag = aAtPull + (System.currentTimeMillis() - pullStart) - engB.position
                println("pull: B behind A's timeline by ${pullLag}ms")
                assertTrue(kotlin.math.abs(pullLag) < 400, "pull lag $pullLag")
                waitFor("A released") { !a.player.state.value.playing }
                waitFor("A sees B active") { a.nowPlaying.value.remoteDeviceName == "Phone" }

                b.playOn(a.deviceId)
                waitFor("B paused for hand-off") { !b.player.state.value.playing }
                val pausedAt = engB.position
                waitFor("A playing after hand-off") { a.player.state.value.playing && a.player.state.value.current?.id == songs[2].id }
                delay(1_200)
                val handoffLag = pausedAt - (engA.position - 200)
                println("hand-off resume vs pause point: ${-handoffLag}ms")
                assertTrue(kotlin.math.abs(handoffLag) < 700, "hand-off lag $handoffLag")
                assertTrue(!b.player.state.value.playing)
                waitFor("B sees A active again") { b.nowPlaying.value.remoteDeviceName == "Mac" }

                // A relaunch shows the playing device from the cache, before the first poll returns.
                b.continuity.value!!.stop()
                val b2 = GrooveCore(storeB, FakeEngine(scope), "android", "Phone", scope)
                val relaunch = waitFor("relaunched B sees A from cache", timeoutMs = 2_000) {
                    b2.nowPlaying.value.remoteDeviceName == "Mac" && b2.nowPlaying.value.current?.id == songs[2].id && b2.nowPlaying.value.queue.size == 3
                }
                assertTrue(relaunch < 300, "relaunch took ${relaunch}ms")

                val left = a.client.value!!.playlists()
                assertTrue(left.none { it.isContinuity }, "mailboxes must be hidden from the library")
            }
        } finally {
            scope.cancel()
            main.close()
        }
    }
}
