package dev.filippo.groove.provider

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.LibraryRepository
import dev.filippo.groove.library.LibrarySync
import dev.filippo.groove.library.SyncStatus
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.URI
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalFilesProviderTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private class MemoryStore : KeyValueStore {
        private val map = mutableMapOf<String, String>()
        override fun read(key: String): String? = map[key]
        override fun write(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private class NoopEngine : AudioEngine {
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

    @Test
    fun scansRealDirectoryWithTaggedFlacMp3CoverAndM3uIntoLibraryDatabase() = runBlocking {
        val root = Files.createTempDirectory("groove-local-lib").toFile()
        try {
            val albumDir = File(root, "Massive Attack/Mezzanine").apply { mkdirs() }
            val flacFile = File(albumDir, "01 - Angel.flac").apply {
                writeBytes(
                    buildTestFlacBytes(
                        sampleRate = 44100,
                        bitsPerSample = 16,
                        durationSec = 379,
                        comments = linkedMapOf(
                            "TITLE" to "Angel",
                            "ARTIST" to "Massive Attack",
                            "ALBUM" to "Mezzanine",
                            "TRACKNUMBER" to "1",
                            "DATE" to "1998",
                            "GENRE" to "Trip-Hop",
                        ),
                    ),
                )
            }
            val mp3File = File(albumDir, "03 - Teardrop.mp3").apply {
                writeBytes(
                    buildTestId3v2Bytes(
                        version = 4,
                        frames = listOf(
                            "TIT2" to "Teardrop",
                            "TPE1" to "Massive Attack",
                            "TALB" to "Mezzanine",
                            "TRCK" to "3",
                            "TDRC" to "1998",
                            "TLEN" to "329000",
                        ),
                    ),
                )
            }
            val coverFile = File(albumDir, "cover.jpg").apply {
                writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            }
            File(root, "Chill Mix.m3u").writeText(
                """
                #EXTM3U
                Massive Attack/Mezzanine/03 - Teardrop.mp3
                Massive Attack/Mezzanine/01 - Angel.flac
                """.trimIndent(),
            )

            val config = ServerConfig("local-1", "My Music", ProviderType.LOCAL, root.absolutePath)
            val provider = LocalFilesProvider(config)

            provider.ping()
            assertEquals("Local folder", provider.serverVersion())
            assertTrue(provider.authHeaders().isEmpty())

            val sync = LibrarySync(db, providers = { mapOf(config.id to provider) }, clockMs = { 55_000L })
            sync.syncAll()

            assertEquals(SyncStatus.Synced(55_000L), sync.status.value["local-1"])

            val search = repo.search("Teardrop")
            assertEquals(listOf("Teardrop"), search.songs.map { it.title })

            val angelCid = CanonicalId("local-1", "Massive Attack/Mezzanine/01 - Angel.flac").encode()
            val angel = repo.song(angelCid)
            assertNotNull(angel)
            assertEquals("Angel", angel.title)
            assertEquals("Massive Attack", angel.artist)
            assertEquals("Mezzanine", angel.album)
            assertEquals(379, angel.duration)
            assertEquals(44100, angel.samplingRate)
            assertEquals(16, angel.bitDepth)
            assertEquals("Massive Attack/Mezzanine/cover.jpg", angel.coverArt)

            // Stream, download, and cover URIs are valid file:// URIs pointing to the real files.
            val streamUri = provider.streamUrl("Massive Attack/Mezzanine/01 - Angel.flac")
            val coverUri = provider.coverUrl("Massive Attack/Mezzanine/cover.jpg", 300)
            assertTrue(streamUri.startsWith("file://"), streamUri)
            assertNotNull(coverUri)
            assertTrue(coverUri.startsWith("file://"), coverUri)
            assertEquals(flacFile.canonicalFile, File(URI(streamUri)).canonicalFile)
            assertEquals(coverFile.canonicalFile, File(URI(coverUri)).canonicalFile)
            assertEquals(mp3File.canonicalFile, File(URI(provider.downloadUrl("Massive Attack/Mezzanine/03 - Teardrop.mp3"))).canonicalFile)

            // M3U playlist resolved both tracks in order.
            val pl = repo.playlistDetail(CanonicalId("local-1", "playlist:Chill Mix.m3u").encode())
            assertNotNull(pl)
            assertEquals("Chill Mix", pl.name)
            assertEquals(listOf("Teardrop", "Angel"), pl.entry.map { it.title })

            // Verify GrooveCore registers and tests LocalFilesProvider end-to-end.
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val core = GrooveCore(
                    MemoryStore(),
                    NoopEngine(),
                    "test",
                    "Test",
                    scope,
                    null,
                    LibraryDatabase.IN_MEMORY_PATH,
                    HttpClient(MockEngine { respond("") }),
                )
                assertEquals("Local folder", core.testServer(config, ServerAuth.None))
                core.addServer(config, ServerAuth.None)
                core.syncLibraries(config.id)
                assertEquals(listOf("Angel"), core.librarySearch("Angel").song.map { it.title })
                assertTrue(core.isLocalOnlySong(angelCid))
            } finally {
                scope.cancel()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun pingRejectsMissingFolder() = runBlocking {
        val provider = LocalFilesProvider(
            ServerConfig("local-missing", "Missing", ProviderType.LOCAL, "/nonexistent/groove/folder/xyz"),
        )
        assertFailsWith<IllegalStateException> { provider.ping() }
        Unit
    }
}
