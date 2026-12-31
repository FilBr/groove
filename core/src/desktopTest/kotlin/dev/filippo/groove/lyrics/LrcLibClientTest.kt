package dev.filippo.groove.lyrics

import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.subsonic.Song
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LrcLibClientTest {
    private class MemoryCache : ResponseCache {
        private val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, body: String) { map[key] = body }
        override fun clear() { map.clear() }
    }

    @Test
    fun parsesStandardMultiTagAndOffsetLrc() {
        val raw = """
            [ti:Test Song]
            [offset:500]
            [00:01.50]First line
            [00:05.250][00:15.0]Repeated chorus
            [01:02.00]Later verse
        """.trimIndent()
        val lines = LrcLibClient.parseLrc(raw)
        assertEquals(4, lines.size)
        assertEquals(1_000L to "First line", lines[0].start to lines[0].value)
        assertEquals(4_750L to "Repeated chorus", lines[1].start to lines[1].value)
        assertEquals(14_500L to "Repeated chorus", lines[2].start to lines[2].value)
        assertEquals(61_500L to "Later verse", lines[3].start to lines[3].value)
    }

    @Test
    fun fetchesExactSyncedFallsBackToSearchAndCachesNegatives() = runBlocking {
        var hits = 0
        val http = HttpClient(MockEngine { req ->
            hits++
            val track = req.url.parameters["track_name"].orEmpty()
            when {
                req.url.encodedPath == "/api/get" && track == "Synced Track" -> respond(
                    """{"id":1,"trackName":"Synced Track","artistName":"Artist","duration":200,"syncedLyrics":"[00:02.00]Hello\n[00:05.50]World"}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                req.url.encodedPath == "/api/get" && track == "Plain Track" -> respond(
                    """{"id":2,"trackName":"Plain Track","artistName":"Artist","plainLyrics":"Line one\nLine two"}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                req.url.encodedPath == "/api/get" && track == "Instrumental" -> respond(
                    """{"id":3,"trackName":"Instrumental","artistName":"Artist","instrumental":true}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                req.url.encodedPath == "/api/search" && track == "Search Only" -> respond(
                    """[{"id":4,"trackName":"Search Only","artistName":"Artist","duration":182,"syncedLyrics":"[00:10.00]Found via search"}]""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        })
        try {
            val cache = MemoryCache()
            val client = LrcLibClient(http, cache, baseUrl = "https://lrclib.test")

            val syncedSong = Song("s1", "Synced Track", artist = "Artist", album = "Album", duration = 200)
            val synced = assertNotNull(client.fetch(syncedSong))
            assertTrue(synced.synced)
            assertEquals(listOf("Hello", "World"), synced.lines.map { it.value })
            assertEquals(2_000L, synced.lines[0].start)

            // Second lookup hits cache with no extra network request.
            val before = hits
            assertEquals(synced, client.fetch(syncedSong))
            assertEquals(synced, client.peek(syncedSong))
            assertEquals(before, hits)

            // Plain lyrics fallback.
            val plain = assertNotNull(client.fetch(Song("s2", "Plain Track", artist = "Artist", duration = 120)))
            assertFalse(plain.synced)
            assertEquals(listOf("Line one", "Line two"), plain.lines.map { it.value })

            // Instrumental returns empty lines list so UI renders "Instrumental".
            val inst = assertNotNull(client.fetch(Song("s3", "Instrumental", artist = "Artist", duration = 100)))
            assertTrue(inst.lines.isEmpty())

            // Falls back to /api/search when /api/get returns 404.
            val searched = assertNotNull(client.fetch(Song("s4", "Search Only", artist = "Artist", duration = 180)))
            assertTrue(searched.synced)
            assertEquals("Found via search", searched.lines.single().value)

            // Missing tracks are negatively cached (no repeat HTTP calls).
            val missing = Song("s5", "Unknown Song", artist = "Nobody", duration = 90)
            assertNull(client.fetch(missing))
            val afterMiss = hits
            assertNull(client.fetch(missing))
            assertEquals(afterMiss, hits)
        } finally {
            http.close()
        }
    }
}
