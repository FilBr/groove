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
        private var listener: EngineListener? = null
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            val dur = items.getOrNull(startIndex)?.durationMs ?: 0L
            listener?.onStateChanged(EngineState(index = startIndex, positionMs = startPositionMs, durationMs = dur, playing = playWhenReady))
        }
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
        val app = AppState(core, version = "0.5.0-beta.1")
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

    @Test
    fun expressiveFullAppRendersDemoHomeNowPlayingAndSettings() {
        val outDir = System.getenv("GROOVE_SCREENSHOTS_DIR")?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tmpDownloads = java.nio.file.Files.createTempDirectory("groove-expressive-demo").toFile()
        val core = GrooveCore(MemoryStore(), FakeEngine(), "android", "Pixel", scope, null, dev.filippo.groove.library.LibraryDatabase.IN_MEMORY_PATH)
        core.downloads.enable(tmpDownloads.path)
        core.enterDemoMode()
        System.getenv("GROOVE_DEMO_COVERS_DIR")?.takeIf { it.isNotBlank() }?.let { coversPath ->
            java.io.File(coversPath).listFiles()?.filter { it.isFile }?.forEach { file ->
                val stem = file.nameWithoutExtension
                val key = stem.replace("__", ":")
                core.downloads.seedCover(key, null, file.readBytes())
            }
        }
        // Play Currents -> Let It Happen at 1:32 so WavySeekBar + morphing Pause squircle + synced lyrics show cleanly.
        core.player.load(dev.filippo.groove.demo.DemoFixtures.defaultQueueSongs(), startIndex = 0, positionMs = 92_000L, play = true)
        val app = AppState(core, version = "0.5.0-beta.1")
        app.prefs.materialExpressive = true
        app.prefs.dynamicColor = false

        val width = if (outDir != null) 1236 else 412
        val height = if (outDir != null) 2676 else 892
        val density = Density(if (outDir != null) 3f else 1f)
        val scene = ImageComposeScene(width = width, height = height, density = density) {
            App(app, expressiveOverride = true)
        }
        fun pump(frames: Int = 18): org.jetbrains.skia.Image {
            var img: org.jetbrains.skia.Image? = null
            var t = 0L
            repeat(frames) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                img = scene.render(t)
                t += 16_000_000L
                Thread.sleep(25)
            }
            return img!!
        }
        fun savePng(name: String, img: org.jetbrains.skia.Image) {
            if (outDir == null) return
            outDir.mkdirs()
            val data = img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG) ?: return
            java.io.File(outDir, "$name.png").writeBytes(data.bytes)
        }
        try {
            // 1. Home
            val homeImg = pump(24)
            savePng("android-expressive-home", homeImg)

            // 2. Now Playing (WavySeekBar + morphing Pause squircle + synced lyrics)
            app.playerOpen = true
            val npImg = pump(24)
            savePng("android-expressive-now-playing", npImg)

            // 3. Settings (Android 16 segmented tiles)
            app.playerOpen = false
            app.select(Tab.Settings)
            val settingsImg = pump(20)
            savePng("android-expressive-settings", settingsImg)

            val labels = mutableListOf<String>()
            scene.semanticsOwners.forEach { collectLabels(it.unmergedRootSemanticsNode, labels) }
            assertTrue("Settings" in labels, "Expected Settings screen in semantics: $labels")
        } finally {
            scene.close()
            scope.cancel()
            tmpDownloads.deleteRecursively()
        }
    }
}
