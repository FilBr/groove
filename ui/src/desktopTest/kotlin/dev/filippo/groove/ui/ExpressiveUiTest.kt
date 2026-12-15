package dev.filippo.groove.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExpressiveUiTest {
    private class MemoryStore : KeyValueStore {
        private val data = mutableMapOf<String, String>()
        override fun read(key: String) = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class FakeEngine : AudioEngine {
        override fun setListener(listener: EngineListener) {}
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {}
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {}
        override fun addItems(items: List<EngineItem>) {}
        override fun replaceQueue(items: List<EngineItem>, index: Int) {}
        override fun setRepeat(mode: Int) {}
    }

    private fun collectLabels(node: SemanticsNode, out: MutableList<String>) {
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { out += it }
        node.children.forEach { collectLabels(it, out) }
    }

    @Test
    fun expressiveChromeAndControlsRenderCleanly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = GrooveCore(MemoryStore(), FakeEngine(), "android", "Pixel", scope, null, dev.filippo.groove.library.LibraryDatabase.IN_MEMORY_PATH)
        val app = AppState(core, version = "0.4.0")
        assertFalse(app.prefs.materialExpressive)
        app.prefs.materialExpressive = true
        assertTrue(app.prefs.materialExpressive)

        val scene = ImageComposeScene(width = 412, height = 915, density = Density(2f)) {
            val scheme = rememberExpressiveColorScheme(Palette.Fallback, useDynamic = false)
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalApp provides app, LocalExpressive provides true) {
                    Column {
                        ExpressivePlayButton(
                            icon = Icons.Default.Pause,
                            description = "ExpressivePlay",
                            playing = true,
                        ) {}
                        WavySeekBar(
                            fraction = 0.4f,
                            playing = true,
                            dragging = false,
                            onFractionChange = {},
                            onScrubEnd = {},
                            onScrubCancel = {},
                            onTap = {},
                        )
                        ExpressiveFloatingNavBar(app)
                        ExpressiveNavRail(app)
                    }
                }
            }
        }
        try {
            scene.render(0L)
            val labels = mutableListOf<String>()
            scene.semanticsOwners.forEach { collectLabels(it.unmergedRootSemanticsNode, labels) }
            assertTrue("ExpressivePlay" in labels, "Expected ExpressivePlay button in semantics: $labels")
            assertTrue("Home" in labels && "Library" in labels, "Expected nav destinations in semantics: $labels")
        } finally {
            scene.close()
            scope.cancel()
        }
    }
}
