package dev.filippo.groove.demo

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DemoFixturesTest {
    private class MemoryStore : KeyValueStore {
        private val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class SilentEngine : AudioEngine {
        private var listener: EngineListener? = null
        var items: List<EngineItem> = emptyList()
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items
            listener?.onStateChanged(EngineState(index = startIndex, playing = playWhenReady))
        }
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {}
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) { this.items = items }
        override fun setRepeat(mode: Int) {}
    }

    @Test
    fun enterDemoModeSeedsTwoServersMergedArtistsPlaylistsQueueAndSyncedLyrics() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val engine = SilentEngine()
        try {
            val core = GrooveCore(MemoryStore(), engine, "test", "Demo", scope, null, LibraryDatabase.IN_MEMORY_PATH)
            core.enterDemoMode()

            assertTrue(core.demoMode)
            assertTrue(core.setupDone.value)
            assertNotNull(core.client.value)
            assertEquals(2, core.servers.value.size)

            // 5 total albums across Navidrome (3) and Jellyfin (2).
            val albums = core.library.albums()
            assertEquals(5, albums.size)

            // Choir of Young Believers appears on both servers with same MBID and merges into 1 UnifiedArtist with 2 albums.
            val artists = core.library.artists()
            assertEquals(4, artists.size)
            val choir = artists.first { it.name == "Choir of Young Believers" }
            assertEquals(2, choir.sourceIds.size)
            assertEquals(2, choir.albumCount)

            // FTS5 search finds tracks across both servers.
            val search = core.library.search("Hollow")
            assertEquals(1, search.songs.size)
            assertEquals("Hollow Talk", search.songs.first().title)

            // Queue and synced lyrics are ready offline.
            assertEquals(6, engine.items.size)
            val lyrics = core.lyrics(DemoFixtures.defaultQueueSongs().first())
            assertNotNull(lyrics)
            assertTrue(lyrics.synced)
            assertTrue(lyrics.lines.size >= 4)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun demoCoversRenderValidPngsAndResolveLocally() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tmpDir = File.createTempFile("groove-demo-covers-", "").apply { delete(); mkdirs() }
        try {
            val core = GrooveCore(MemoryStore(), SilentEngine(), "test", "Demo", scope, null, LibraryDatabase.IN_MEMORY_PATH)
            core.downloads.enable(tmpDir.absolutePath)
            core.enterDemoMode()

            val albums = core.library.albums()
            assertTrue(albums.all { !it.coverArt.isNullOrBlank() })
            for (album in albums) {
                val sid = core.serverIdOf(album.id)
                val path = core.downloads.coverPath(album.coverArt, sid)
                assertNotNull(path, "Expected seeded local cover for ${album.name}")
                val img = ImageIO.read(ByteArrayInputStream(File(path).readBytes()))
                assertNotNull(img, "Expected valid PNG for ${album.name}")
                assertEquals(128, img.width)
                assertEquals(128, img.height)
            }
        } finally {
            scope.cancel()
            tmpDir.deleteRecursively()
        }
    }
}
