package dev.filippo.groove.downloads

import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SongCacheTest {
    @Test
    fun rejectsSubsonicJsonErrorsPurgesPoisonedCacheAndInfersExtension(): Unit = runBlocking {
        val dir = Files.createTempDirectory("groove-song-cache-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = HttpClient(MockEngine { req ->
            when (req.url.parameters["id"]) {
                "bad-song" -> respond(
                    """{"subsonic-response":{"status":"failed","error":{"code":70,"message":"Song not found"}}}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "no-suffix-song" -> respond(
                    byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "audio/mpeg"),
                )
                else -> respond(ByteArray(0), HttpStatusCode.NotFound)
            }
        })
        try {
            // Seed a poisoned JSON .audio file from an older build into index.json.
            File(dir, "poisoned.audio").writeText("""{"subsonic-response":{"status":"failed"}}""")
            File(dir, "index.json").writeText(
                """{"songs":{"poisoned":{"file":"poisoned.audio","size":42,"used":1,"song":{"id":"poisoned","title":"Poison"}}}}""",
            )
            val client = SubsonicClient(http, Credentials("https://navi.test", "alice", "tok", "salt"))
            val cache = SongCache(http, scope, { client }, downloaded = { false }, changed = { _, _ -> })
            cache.limit = 50L * 1024 * 1024
            cache.enable(Path(dir.path))

            // Poisoned JSON .audio file must be purged immediately on enable().
            assertFalse(cache.has("poisoned"))
            assertNull(cache.localUrl("poisoned"))
            assertFalse(File(dir, "poisoned.audio").exists())

            // Follow both an error-returning song and a valid song missing suffix.
            val bad = Song(id = "bad-song", title = "Missing", suffix = null)
            val ok = Song(id = "no-suffix-song", title = "Valid MP3", suffix = null)
            cache.follow(listOf(bad, ok), skipFirst = false)
            delay(500)

            // HTTP 200 JSON error must NEVER be saved to cache.
            assertFalse(cache.has("bad-song"))
            assertNull(cache.localUrl("bad-song"))

            // Valid MP3 without Song.suffix must infer .mp3 from Content-Type so AVFoundation can open it.
            assertTrue(cache.has("no-suffix-song"))
            val url = cache.localUrl("no-suffix-song")
            assertNotNull(url)
            assertTrue(url.endsWith(".mp3"), "Expected .mp3 extension inferred from Content-Type, got $url")
        } finally {
            scope.cancel()
            http.close()
            dir.deleteRecursively()
        }
    }
}
