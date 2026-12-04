package dev.filippo.groove.provider

import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.LibraryRepository
import dev.filippo.groove.library.LibrarySync
import dev.filippo.groove.library.SyncStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WebDavProviderTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)

    @AfterTest
    fun tearDown() {
        db.close()
    }

    @Test
    fun crawlsWebDavTreeReadsFlacRangeTagsAndSyncsIntoLibraryDatabase() = runBlocking {
        val flacHeader = buildTestFlacBytes(
            sampleRate = 48000,
            bitsPerSample = 24,
            durationSec = 264,
            comments = linkedMapOf(
                "TITLE" to "Daydreaming",
                "ARTIST" to "Radiohead",
                "ALBUM" to "A Moon Shaped Pool",
                "TRACKNUMBER" to "2",
                "DATE" to "2016",
                "GENRE" to "Art Rock",
            ),
        )
        val m3uBody = """
            #EXTM3U
            Radiohead/A Moon Shaped Pool/02 - Daydreaming.flac
            Boards of Canada/1998 - Music Has the Right/01 - Wildlife Analysis.mp3
        """.trimIndent()

        val seenRanges = mutableListOf<String?>()
        val seenAuths = mutableListOf<String?>()

        val http = HttpClient(
            MockEngine { request ->
                seenAuths += request.headers[HttpHeaders.Authorization]
                val method = request.method.value
                val path = request.url.encodedPath

                if (method == "PROPFIND") {
                    val xml = when (path) {
                        "/dav/music/" -> """
                            <?xml version="1.0" encoding="utf-8"?>
                            <D:multistatus xmlns:D="DAV:">
                              <D:response>
                                <D:href>/dav/music/</D:href>
                                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
                              </D:response>
                              <D:response>
                                <D:href>/dav/music/Radiohead/</D:href>
                                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
                              </D:response>
                              <D:response>
                                <D:href>/dav/music/Boards%20of%20Canada/</D:href>
                                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
                              </D:response>
                              <D:response>
                                <D:href>/dav/music/Favorites.m3u8</D:href>
                                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>${m3uBody.length}</D:getcontentlength></D:prop></D:propstat>
                              </D:response>
                            </D:multistatus>
                        """.trimIndent()
                        "/dav/music/Radiohead/" -> """
                            <d:multistatus xmlns:d="DAV:">
                              <d:response>
                                <d:href>/dav/music/Radiohead/</d:href>
                                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                              </d:response>
                              <d:response>
                                <d:href>/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/</d:href>
                                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                              </d:response>
                            </d:multistatus>
                        """.trimIndent()
                        "/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/" -> """
                            <d:multistatus xmlns:d="DAV:">
                              <d:response>
                                <d:href>/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/</d:href>
                                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
                              </d:response>
                              <d:response>
                                <d:href>/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/cover.jpg</d:href>
                                <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>4096</D:getcontentlength></d:prop></d:propstat>
                              </d:response>
                              <d:response>
                                <d:href>/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/02%20-%20Daydreaming.flac</d:href>
                                <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>45000000</d:getcontentlength></d:prop></d:propstat>
                              </d:response>
                            </d:multistatus>
                        """.trimIndent()
                        "/dav/music/Boards%20of%20Canada/" -> """
                            <multistatus xmlns="DAV:">
                              <response>
                                <href>/dav/music/Boards%20of%20Canada/</href>
                                <propstat><prop><resourcetype><collection/></resourcetype></prop></propstat>
                              </response>
                              <response>
                                <href>/dav/music/Boards%20of%20Canada/1998%20-%20Music%20Has%20the%20Right/</href>
                                <propstat><prop><resourcetype><collection/></resourcetype></prop></propstat>
                              </response>
                            </multistatus>
                        """.trimIndent()
                        "/dav/music/Boards%20of%20Canada/1998%20-%20Music%20Has%20the%20Right/" -> """
                            <multistatus xmlns="DAV:">
                              <response>
                                <href>/dav/music/Boards%20of%20Canada/1998%20-%20Music%20Has%20the%20Right/</href>
                                <propstat><prop><resourcetype><collection/></resourcetype></prop></propstat>
                              </response>
                              <response>
                                <href>/dav/music/Boards%20of%20Canada/1998%20-%20Music%20Has%20the%20Right/01%20-%20Wildlife%20Analysis.mp3</href>
                                <propstat><prop><resourcetype/><getcontentlength>5000000</getcontentlength></prop></propstat>
                              </response>
                            </multistatus>
                        """.trimIndent()
                        else -> return@MockEngine respondError(HttpStatusCode.NotFound)
                    }
                    respond(
                        content = xml,
                        status = HttpStatusCode.MultiStatus,
                        headers = headersOf(HttpHeaders.Server to listOf("Nextcloud"), HttpHeaders.ContentType to listOf("application/xml")),
                    )
                } else {
                    when (path) {
                        "/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/02%20-%20Daydreaming.flac" -> {
                            seenRanges += request.headers[HttpHeaders.Range]
                            respond(flacHeader, HttpStatusCode.PartialContent)
                        }
                        "/dav/music/Boards%20of%20Canada/1998%20-%20Music%20Has%20the%20Right/01%20-%20Wildlife%20Analysis.mp3" -> {
                            seenRanges += request.headers[HttpHeaders.Range]
                            // Server refuses Range for this file -> provider must fall back to path metadata.
                            respondError(HttpStatusCode.MethodNotAllowed)
                        }
                        "/dav/music/Favorites.m3u8" -> respond(m3uBody, HttpStatusCode.OK)
                        else -> respondError(HttpStatusCode.NotFound)
                    }
                }
            },
        )

        val config = ServerConfig("dav-1", "Nextcloud", ProviderType.WEBDAV, "https://cloud.test/dav/music", username = "alice")
        val provider = WebDavProvider(http, config, ServerAuth.Basic("alice", "s3cr3t"))

        provider.ping()
        assertEquals("WebDAV (Nextcloud)", provider.serverVersion())

        val expectedAuth = provider.authHeaders()[HttpHeaders.Authorization]
        assertNotNull(expectedAuth)
        assertTrue(expectedAuth.startsWith("Basic "))

        val sync = LibrarySync(db, providers = { mapOf(config.id to provider) }, clockMs = { 77_000L })
        sync.syncAll()

        assertEquals(SyncStatus.Synced(77_000L), sync.status.value["dav-1"])
        assertTrue(seenAuths.all { it == expectedAuth })
        assertTrue(seenRanges.all { it == "bytes=0-65535" })

        val flacId = CanonicalId("dav-1", "Radiohead/A Moon Shaped Pool/02 - Daydreaming.flac").encode()
        val flacSong = repo.song(flacId)
        assertNotNull(flacSong)
        assertEquals("Daydreaming", flacSong.title)
        assertEquals("Radiohead", flacSong.artist)
        assertEquals("A Moon Shaped Pool", flacSong.album)
        assertEquals(2016, flacSong.year)
        assertEquals(264, flacSong.duration)
        assertEquals(48000, flacSong.samplingRate)
        assertEquals(24, flacSong.bitDepth)
        assertEquals("Radiohead/A Moon Shaped Pool/cover.jpg", flacSong.coverArt)

        // Fallback path metadata worked when Range failed.
        val mp3Id = CanonicalId("dav-1", "Boards of Canada/1998 - Music Has the Right/01 - Wildlife Analysis.mp3").encode()
        val mp3Song = repo.song(mp3Id)
        assertNotNull(mp3Song)
        assertEquals("Wildlife Analysis", mp3Song.title)
        assertEquals("Boards of Canada", mp3Song.artist)
        assertEquals("Music Has the Right", mp3Song.album)
        assertEquals(1998, mp3Song.year)
        assertEquals(1, mp3Song.track)

        // Folder artwork URL and authenticated stream URL encode spaces cleanly.
        assertEquals(
            "https://cloud.test/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/02%20-%20Daydreaming.flac",
            provider.streamUrl("Radiohead/A Moon Shaped Pool/02 - Daydreaming.flac"),
        )
        assertEquals(
            "https://cloud.test/dav/music/Radiohead/A%20Moon%20Shaped%20Pool/cover.jpg",
            provider.coverUrl("Radiohead/A Moon Shaped Pool/cover.jpg", 300),
        )

        // M3U8 playlist discovered and linked to both tracks.
        val playlist = repo.playlistDetail(CanonicalId("dav-1", "playlist:Favorites.m3u8").encode())
        assertNotNull(playlist)
        assertEquals("Favorites", playlist.name)
        assertEquals(listOf("Daydreaming", "Wildlife Analysis"), playlist.entry.map { it.title })

        // Bearer token auth also produces expected header.
        val bearerProvider = WebDavProvider(http, config, ServerAuth.AccessToken("tok-xyz"))
        assertEquals("Bearer tok-xyz", bearerProvider.authHeaders()[HttpHeaders.Authorization])
    }
}
