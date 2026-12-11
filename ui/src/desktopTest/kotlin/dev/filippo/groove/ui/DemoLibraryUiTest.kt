package dev.filippo.groove.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.demo.DemoFixtures
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.SourceFilter
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.provider.CanonicalId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertTrue

class DemoLibraryUiTest {
    private class MemoryStore : KeyValueStore {
        private val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class SilentEngine : AudioEngine {
        private var listener: EngineListener? = null
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            listener?.onStateChanged(EngineState(index = startIndex, playing = playWhenReady))
        }
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {}
        override fun addItems(items: List<EngineItem>) {}
        override fun replaceQueue(items: List<EngineItem>, index: Int) {}
        override fun setRepeat(mode: Int) {}
    }

    private fun ImageComposeScene.pumpFrames(startNs: Long = 0L, count: Int = 5): Long {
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
    fun libraryScreenRendersMergedDemoServersAndFiltersBySource() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = GrooveCore(MemoryStore(), SilentEngine(), "android", "Demo Phone", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        core.enterDemoMode()
        val app = AppState(core, "0.3.0")
        val client = requireNotNull(core.client.value)
        val scene = ImageComposeScene(width = 420, height = 900, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                LibraryScreen()
            }
        }
        try {
            var t = scene.pumpFrames()
            val all = scene.allTexts()
            // Shows albums from both Navidrome and Jellyfin together.
            assertTrue("American Idiot" in all, "Expected Jellyfin album in unified Library: $all")
            assertTrue("The Ultimate Collection" in all, "Expected Navidrome album in unified Library: $all")

            // Filtering to Jellyfin only hides Navidrome-only albums.
            core.setSourceFilter(SourceFilter(setOf(DemoFixtures.JELLYFIN_ID)))
            t = scene.pumpFrames(t)
            val filtered = scene.allTexts()
            assertTrue("American Idiot" in filtered, "Expected Jellyfin album after filter: $filtered")
            assertTrue("The Ultimate Collection" !in filtered, "Navidrome album should be filtered out: $filtered")
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test
    fun albumPlaylistAndSearchScreensRenderDemoContentCleanly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = GrooveCore(MemoryStore(), SilentEngine(), "android", "Demo Phone", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        core.enterDemoMode()
        val app = AppState(core, "0.3.0")
        val client = requireNotNull(core.client.value)
        try {
            val albumId = CanonicalId(DemoFixtures.NAVIDROME_ID, "al-white").encode()
            ImageComposeScene(width = 480, height = 900, density = Density(1f)) {
                CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                    AlbumScreen(albumId)
                }
            }.let { scene ->
                try {
                    scene.pumpFrames()
                    val texts = scene.allTexts()
                    assertTrue("This Is for the White in Your Eyes" in texts, "Expected album title: $texts")
                    assertTrue("Hollow Talk" in texts, "Expected track in AlbumScreen: $texts")
                } finally {
                    scene.close()
                }
            }

            val playlistId = CanonicalId(DemoFixtures.NAVIDROME_ID, "pl-focus").encode()
            ImageComposeScene(width = 480, height = 900, density = Density(1f)) {
                CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                    PlaylistScreen(playlistId)
                }
            }.let { scene ->
                try {
                    scene.pumpFrames()
                    val texts = scene.allTexts()
                    assertTrue("Late Night Focus" in texts, "Expected playlist title: $texts")
                    assertTrue("Smooth Operator" in texts, "Expected playlist track: $texts")
                } finally {
                    scene.close()
                }
            }

            ImageComposeScene(width = 480, height = 900, density = Density(1f)) {
                CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                    SearchScreen()
                }
            }.let { scene ->
                try {
                    scene.pumpFrames()
                    assertTrue(scene.allTexts().isNotEmpty())
                } finally {
                    scene.close()
                }
            }
        } finally {
            scope.cancel()
        }
    }
}
