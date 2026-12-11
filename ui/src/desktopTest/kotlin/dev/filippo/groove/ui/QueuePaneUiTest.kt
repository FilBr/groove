package dev.filippo.groove.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueuePaneUiTest {
    private class MemoryStore : KeyValueStore {
        private val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class FakeEngine : AudioEngine {
        private var listener: EngineListener? = null
        var items: List<EngineItem> = emptyList()
        var index: Int = -1
        var playing: Boolean = false
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items
            this.index = startIndex
            this.playing = playWhenReady
            listener?.onStateChanged(EngineState(index = startIndex, playing = playWhenReady))
        }
        override fun play() { playing = true; listener?.onStateChanged(EngineState(index = index, playing = true)) }
        override fun pause() { playing = false; listener?.onStateChanged(EngineState(index = index, playing = false)) }
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) { this.index = index; listener?.onStateChanged(EngineState(index = index, playing = true)) }
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) {
            this.items = items
            this.index = index
            listener?.onStateChanged(EngineState(index = index, playing = playing))
        }
        override fun setRepeat(mode: Int) {}
    }

    private fun testCore(scope: CoroutineScope): GrooveCore {
        val core = GrooveCore(MemoryStore(), FakeEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        core.addServer(
            ServerConfig(id = "srv1", name = "Test", type = ProviderType.OPENSUBSONIC, url = "https://srv.test", username = "u"),
            ServerAuth.SubsonicToken("t", "s"),
        )
        val songs = (0 until 12).map { i ->
            Song(
                id = CanonicalId("srv1", "s$i").encode(),
                title = "Track $i",
                artist = "Artist $i",
                duration = 180,
                suffix = "flac",
            )
        }
        core.playSongs(songs)
        return core
    }

    private fun ImageComposeScene.pumpFrames(startNs: Long = 0L, count: Int = 4): Long {
        var t = startNs
        repeat(count) {
            Snapshot.sendApplyNotifications()
            render(t)
            t += 16_000_000L
        }
        return t
    }

    private fun ImageComposeScene.allTexts(): Set<String> {
        val out = mutableSetOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
            node.children.forEach(::walk)
        }
        semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    @Test
    fun queuePaneSurvivesRemovingMiddleLastAndRapidItems() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = testCore(scope)
        val app = AppState(core, "0.3.0")
        val client = SubsonicClient(core.http, Credentials("https://srv.test", "u", "t", "s"))
        val scene = ImageComposeScene(width = 420, height = 800, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                QueuePane(Modifier.fillMaxSize())
            }
        }
        try {
            var t = scene.pumpFrames()
            assertTrue("Track 0" in scene.allTexts())
            assertTrue("Track 1" in scene.allTexts())

            // Remove middle item, then last item, then several in sequence — directly covers the LazyColumn IndexOutOfBoundsException regression.
            core.removeFromQueue(2)
            t = scene.pumpFrames(t)
            assertEquals(11, core.nowPlaying.value.queue.size)
            assertTrue("Track 2" !in scene.allTexts())

            core.removeFromQueue(core.nowPlaying.value.queue.lastIndex)
            t = scene.pumpFrames(t)
            assertEquals(10, core.nowPlaying.value.queue.size)

            repeat(5) {
                core.removeFromQueue(1)
                t = scene.pumpFrames(t)
            }
            assertEquals(5, core.nowPlaying.value.queue.size)
            assertTrue("Track 0" in scene.allTexts())
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test
    fun queuePaneHandlesMovingUpcomingAheadOfPlayingAndPlayingDown() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = testCore(scope)
        val app = AppState(core, "0.3.0")
        val client = SubsonicClient(core.http, Credentials("https://srv.test", "u", "t", "s"))
        val scene = ImageComposeScene(width = 420, height = 800, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                QueuePane(Modifier.fillMaxSize())
            }
        }
        try {
            var t = scene.pumpFrames()
            core.moveInQueue(3, 0)
            t = scene.pumpFrames(t)
            assertEquals("Track 3", core.nowPlaying.value.current?.title)
            assertEquals(0, core.nowPlaying.value.index)
            assertTrue("Track 3" in scene.allTexts())

            core.moveInQueue(0, 2)
            scene.pumpFrames(t)
            assertEquals("Track 0", core.nowPlaying.value.current?.title)
            assertEquals(0, core.nowPlaying.value.index)
            assertTrue("Track 0" in scene.allTexts())
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    private fun ImageComposeScene.findNodeByText(text: String): SemanticsNode? {
        fun walk(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return node
            for (child in node.children) walk(child)?.let { return it }
            return null
        }
        for (owner in semanticsOwners) walk(owner.unmergedRootSemanticsNode)?.let { return it }
        return null
    }

    @Test
    fun queuePanePointerSwipeLeftRemovesTrackWithoutCrashing() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = testCore(scope)
        val app = AppState(core, "0.3.0")
        val client = SubsonicClient(core.http, Credentials("https://srv.test", "u", "t", "s"))
        val scene = ImageComposeScene(width = 420, height = 800, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                QueuePane(Modifier.fillMaxSize())
            }
        }
        try {
            var t = scene.pumpFrames()
            val row = requireNotNull(scene.findNodeByText("Track 1")) { "Track 1 not found in QueuePane" }
            val y = row.boundsInRoot.center.y
            // Simulate a real touch swipe left past SwipeToAct's 96dp threshold.
            scene.sendPointerEvent(PointerEventType.Press, position = Offset(300f, y), timeMillis = 100L)
            t = scene.pumpFrames(t, count = 2)
            for (step in 1..8) {
                val x = 300f - step * 25f
                scene.sendPointerEvent(PointerEventType.Move, position = Offset(x, y), timeMillis = 100L + step * 16L)
                t = scene.pumpFrames(t, count = 1)
            }
            scene.sendPointerEvent(PointerEventType.Release, position = Offset(100f, y), timeMillis = 260L)
            scene.pumpFrames(t, count = 6)

            assertEquals(11, core.nowPlaying.value.queue.size)
            assertTrue("Track 1" !in scene.allTexts())
            assertTrue("Track 0" in scene.allTexts())
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test
    fun loginScreenApiKeyModeHidesUsernameField() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = GrooveCore(MemoryStore(), FakeEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        val app = AppState(core, "0.3.0")
        val scene = ImageComposeScene(width = 520, height = 900, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app) {
                LoginScreen(app)
            }
        }
        try {
            var t = scene.pumpFrames()
            val initialTexts = scene.allTexts()
            assertTrue("USERNAME" in initialTexts || "Username" in initialTexts, "Expected username label in Password mode: $initialTexts")
            assertTrue("API key" in initialTexts, "Expected API key switcher chip: $initialTexts")

            val apiChip = requireNotNull(scene.findNodeByText("API key"))
            val click = apiChip.config.getOrNull(SemanticsActions.OnClick)?.action
            if (click != null) {
                click.invoke()
            } else {
                val c = apiChip.boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, position = c, timeMillis = 100L)
                scene.sendPointerEvent(PointerEventType.Release, position = c, timeMillis = 120L)
            }
            scene.pumpFrames(t, count = 4)

            val apiKeyTexts = scene.allTexts()
            assertTrue("USERNAME" !in apiKeyTexts && "Username" !in apiKeyTexts, "Username should be hidden in API key mode: $apiKeyTexts")
            assertTrue("API KEY" in apiKeyTexts || "API key" in apiKeyTexts, "Expected API key field: $apiKeyTexts")
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    private fun ImageComposeScene.findNodeByDescription(desc: String): SemanticsNode? {
        fun walk(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == desc } == true) return node
            for (child in node.children) walk(child)?.let { return it }
            return null
        }
        for (owner in semanticsOwners) walk(owner.unmergedRootSemanticsNode)?.let { return it }
        return null
    }

    @Test
    fun queuePaneDesktopHoverRemoveButtonRemovesTrack() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = testCore(scope)
        val app = AppState(core, "0.3.0")
        val client = SubsonicClient(core.http, Credentials("https://srv.test", "u", "t", "s"))
        val scene = ImageComposeScene(width = 420, height = 800, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client, LocalWide provides true) {
                QueuePane(Modifier.fillMaxSize())
            }
        }
        try {
            var t = scene.pumpFrames()
            val row = requireNotNull(scene.findNodeByText("Track 1"))
            val pos = row.boundsInRoot.center
            // Hovering Track 1 reveals the inline desktop remove button.
            scene.sendPointerEvent(PointerEventType.Enter, position = pos, timeMillis = 100L)
            scene.sendPointerEvent(PointerEventType.Move, position = pos, timeMillis = 116L)
            t = scene.pumpFrames(t, count = 4)

            val removeNode = requireNotNull(scene.findNodeByDescription("Remove from queue")) {
                "Expected desktop hover remove button to appear on Track 1"
            }
            val btnCenter = removeNode.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, position = btnCenter, timeMillis = 200L)
            scene.sendPointerEvent(PointerEventType.Release, position = btnCenter, timeMillis = 220L)
            scene.pumpFrames(t, count = 4)

            assertEquals(11, core.nowPlaying.value.queue.size)
            assertTrue("Track 1" !in scene.allTexts())
            assertTrue("Track 0" in scene.allTexts())
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test
    fun audioQualityLabelFormatsLosslessLossyAndEmpty() {
        assertEquals(
            "FLAC · 24-bit/96kHz",
            audioQualityLabel(Song(id = "1", title = "A", suffix = "flac", bitDepth = 24, samplingRate = 96000)),
        )
        assertEquals(
            "FLAC · 16-bit/44.1kHz",
            audioQualityLabel(Song(id = "2", title = "B", suffix = "flac", bitDepth = 16, samplingRate = 44100)),
        )
        assertEquals(
            "MP3 · 320 kbps",
            audioQualityLabel(Song(id = "3", title = "C", suffix = "mp3", bitRate = 320)),
        )
        assertNull(audioQualityLabel(Song(id = "4", title = "D")))
    }
}
