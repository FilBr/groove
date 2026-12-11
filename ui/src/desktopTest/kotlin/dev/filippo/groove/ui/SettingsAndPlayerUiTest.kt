package dev.filippo.groove.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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
import dev.filippo.groove.sync.PairingQr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsAndPlayerUiTest {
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

    private fun testFixture(scope: CoroutineScope): Triple<GrooveCore, AppState, SubsonicClient> {
        val core = GrooveCore(MemoryStore(), FakeEngine(), "linux", "Test Desktop", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        core.addServer(
            ServerConfig(id = "srv1", name = "Home Navidrome", type = ProviderType.OPENSUBSONIC, url = "https://navi.test", username = "alice"),
            ServerAuth.SubsonicToken("tok", "salt"),
        )
        core.addServer(
            ServerConfig(id = "srv2", name = "Living Room Jellyfin", type = ProviderType.JELLYFIN, url = "https://jf.test", username = "alice"),
            ServerAuth.ApiKey("jf-token"),
        )
        core.addServer(
            ServerConfig(id = "srv3", name = "Local FLACs", type = ProviderType.LOCAL, url = "/music", username = "local"),
            ServerAuth.None,
        )
        val songs = listOf(
            Song(
                id = CanonicalId("srv1", "s0").encode(),
                title = "Hollow Talk",
                artist = "Choir of Young Believers",
                album = "This Is for the White in Your Eyes",
                duration = 318,
                suffix = "flac",
                bitDepth = 24,
                samplingRate = 96000,
            ),
            Song(
                id = CanonicalId("srv2", "s1").encode(),
                title = "Too Much Too Soon",
                artist = "Green Day",
                album = "American Idiot",
                duration = 212,
                suffix = "mp3",
                bitRate = 320,
            ),
            Song(
                id = CanonicalId("srv3", "s2").encode(),
                title = "Burning In The Skies",
                artist = "Linkin Park",
                album = "A Thousand Suns",
                duration = 253,
                suffix = "flac",
            ),
        )
        core.playSongs(songs)
        val app = AppState(core, "0.3.0")
        val client = SubsonicClient(core.http, Credentials("https://navi.test", "alice", "tok", "salt"))
        return Triple(core, app, client)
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
    fun compactNowPlayingDisplaysQualityBadgeAndTogglesFavourite() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val (core, app, client) = testFixture(scope)
        val song = requireNotNull(core.nowPlaying.value.current)
        val scene = ImageComposeScene(width = 390, height = 844, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                NowPlayingScreen(Modifier.fillMaxSize())
            }
        }
        try {
            var t = scene.pumpFrames()
            val texts = scene.allTexts()
            assertTrue("Hollow Talk" in texts, "Expected track title: $texts")
            assertTrue("FLAC · 24-bit/96kHz" in texts, "Expected quality badge: $texts")

            assertFalse(app.isStarred(song))
            app.toggleStar(song)
            t = scene.pumpFrames(t)
            assertTrue(app.isStarred(song))

            app.toggleStar(song)
            scene.pumpFrames(t)
            assertFalse(app.isStarred(song))
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test
    fun wideLayoutSupportsTwoColumnAndThreeColumnNowPlayingSimultaneously() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val (_, app, client) = testFixture(scope)
        val scene = ImageComposeScene(width = 1280, height = 800, density = Density(1f)) {
            CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                WideLayout(app)
            }
        }
        try {
            var t = scene.pumpFrames()
            assertTrue("Hollow Talk" in scene.allTexts())

            // Open full-window 2-column Now Playing (Player + Lyrics).
            app.lyricsOpen = true
            t = scene.pumpFrames(t, count = 6)
            val twoCol = scene.allTexts()
            assertTrue("Hollow Talk" in twoCol)
            assertTrue("FLAC · 24-bit/96kHz" in twoCol, "Expected quality badge in full-window Now Playing: $twoCol")

            // Open Up Next simultaneously for 3-column Now Playing (Player + Lyrics + Queue).
            app.queueOpen = true
            t = scene.pumpFrames(t, count = 6)
            val threeCol = scene.allTexts()
            assertTrue("Hollow Talk" in threeCol)
            assertTrue("Too Much Too Soon" in threeCol, "Expected Up Next queue alongside Lyrics in 3-column view: $threeCol")

            // Close back to main library view.
            app.lyricsOpen = false
            scene.pumpFrames(t, count = 6)
            assertTrue("Hollow Talk" in scene.allTexts())
        } finally {
            scene.close()
            scope.cancel()
        }
    }

    @Test
    fun allSettingsPagesAndMultiServerSourcesRenderCleanly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val (_, app, client) = testFixture(scope)
        try {
            // Root Settings menu.
            ImageComposeScene(width = 420, height = 844, density = Density(1f)) {
                CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                    SettingsScreen()
                }
            }.use { scene ->
                scene.pumpFrames()
                val texts = scene.allTexts()
                assertTrue("Account" in texts || "Playback" in texts, "Expected settings sections: $texts")
            }

            // Every individual Settings page renders without crashing.
            for (section in SettingsSection.entries) {
                ImageComposeScene(width = 640, height = 900, density = Density(1f)) {
                    CompositionLocalProvider(LocalApp provides app, LocalClient provides client) {
                        SettingsPageScreen(section)
                    }
                }.use { scene ->
                    scene.pumpFrames()
                    val texts = scene.allTexts()
                    assertTrue(texts.isNotEmpty(), "Settings page ${section.name} rendered empty")
                    if (section == SettingsSection.Account) {
                        assertTrue("Home Navidrome" in texts, "Expected Navidrome source: $texts")
                        assertTrue("Living Room Jellyfin" in texts, "Expected Jellyfin source: $texts")
                        assertTrue("Local FLACs" in texts, "Expected Local source: $texts")
                    }
                }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pairingQrViewRendersEncodedOtpPayloadCleanly() {
        val payload = PairingQr(code = "482913", host = "192.168.1.42", port = 49201).encode()
        ImageComposeScene(width = 300, height = 300, density = Density(1f)) {
            PairingQrView(payload = payload)
        }.use { scene ->
            scene.pumpFrames()
            assertTrue(scene.render(32_000_000L).width == 300)
        }
    }

    @Test
    fun songActivateActionSettingSupportsRadioAndLegacyFlagValues() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = MemoryStore()
            store.write("ui.tapPlaysOnlySong", "1")
            val legacyCore = GrooveCore(store, FakeEngine(), "linux", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH)
            val legacyPrefs = Prefs(legacyCore)
            assertTrue(legacyPrefs.tapPlaysOnlySong == SongActivateAction.Song)

            legacyPrefs.tapPlaysOnlySong = SongActivateAction.Radio
            assertTrue(store.read("ui.tapPlaysOnlySong") == "radio")

            val reloaded = Prefs(GrooveCore(store, FakeEngine(), "linux", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH))
            assertTrue(reloaded.tapPlaysOnlySong == SongActivateAction.Radio)
        } finally {
            scope.cancel()
        }
    }
}

private inline fun ImageComposeScene.use(block: (ImageComposeScene) -> Unit) {
    try {
        block(this)
    } finally {
        close()
    }
}
