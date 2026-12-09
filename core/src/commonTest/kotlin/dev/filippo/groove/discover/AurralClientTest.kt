package dev.filippo.groove.discover

import dev.filippo.groove.platform.ResponseCache
import dev.filippo.groove.platform.SecretKeys
import dev.filippo.groove.sync.SYNCED_KEYS
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AurralClientTest {
    private class MemoryCache : ResponseCache {
        val entries = mutableMapOf<String, String>()
        override fun read(key: String) = entries[key]
        override fun write(key: String, body: String) { entries[key] = body }
    }

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun checkVerifiesAuthAndReturnsAppVersion() = runTest {
        val seenKeys = mutableListOf<String?>()
        val client = AurralClient(
            HttpClient(MockEngine { req ->
                seenKeys += req.headers["X-Api-Key"]
                when (req.url.encodedPath) {
                    "/api/health" -> respond("""{"status":"ok","appVersion":"3.3.1-nightly"}""", HttpStatusCode.OK, jsonHeaders)
                    "/api/discover/status" -> respond("""{"ready":true}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                }
            }),
            AurralSettings("http://aurral.test", "secret-key"),
        )

        assertEquals("3.3.1-nightly", client.check())
        assertEquals(listOf<String?>("secret-key", "secret-key"), seenKeys)
    }

    @Test
    fun checkThrowsOnUnauthorized() = runTest {
        val client = AurralClient(
            HttpClient(MockEngine { req ->
                when (req.url.encodedPath) {
                    "/api/health" -> respond("""{"status":"ok","appVersion":"3.3.1"}""", HttpStatusCode.OK, jsonHeaders)
                    "/api/discover/status" -> respond("""{"error":"Unauthorized"}""", HttpStatusCode.Unauthorized, jsonHeaders)
                    else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                }
            }),
            AurralSettings("http://aurral.test", "bad-key"),
        )

        val err = assertFailsWith<AurralException> { client.check() }
        assertTrue(err.message!!.contains("API key"))
    }

    @Test
    fun searchDiscographyAlbumAndSelectiveVsFullRequest() = runTest {
        val posted = mutableListOf<Pair<String, JsonObject>>()
        val artistMbid = "11111111-1111-4111-8111-111111111111"
        val albumMbid = "22222222-2222-4222-8222-222222222222"
        val releaseMbid = "33333333-3333-4333-8333-333333333333"
        val trackMbid1 = "44444444-4444-4444-8444-444444444444"
        val trackMbid2 = "55555555-5555-4555-8555-555555555555"

        val client = AurralClient(
            HttpClient(MockEngine { req ->
                if (req.method == HttpMethod.Post) {
                    val bodyText = (req.body as TextContent).text
                    posted += req.url.encodedPath to (Json.parseToJsonElement(bodyText) as JsonObject)
                }
                when (req.url.encodedPath) {
                    "/api/search/unified" -> respond(
                        """{
                            "artists":[{"id":"$artistMbid","name":"Boards of Canada","image":"/api/image-proxy?u=artist"}],
                            "albums":[{"id":"$albumMbid","title":"Geogaddi","artistName":"Boards of Canada","artistMbid":"$artistMbid","coverUrl":"/api/image-proxy?u=album","releaseDate":"2002-02-18","primaryType":"Album","secondaryTypes":[]}],
                            "tracks":[{"id":"$trackMbid1","trackMbid":"$trackMbid1","title":"Music Is Math","artistName":"Boards of Canada","artistMbid":"$artistMbid","albumTitle":"Geogaddi","albumMbid":"$albumMbid","coverUrl":"/api/image-proxy?u=album","durationMs":321000,"releaseYear":"2002"}]
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/artists/$artistMbid" -> respond(
                        """{
                            "id":"$artistMbid",
                            "name":"Boards of Canada",
                            "release-groups":[
                                {"id":"$albumMbid","title":"Geogaddi","first-release-date":"2002-02-18","primary-type":"Album","secondary-types":[],"coverUrl":"/api/image-proxy?u=geo"},
                                {"id":"ep-1","title":"In a Beautiful Place Out in the Country","first-release-date":"2000-11-27","primary-type":"EP","secondary-types":[]}
                            ]
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/artists/release-group/$albumMbid" -> respond(
                        """{
                            "id":"$albumMbid",
                            "title":"Geogaddi",
                            "first-release-date":"2002-02-18",
                            "primary-type":"Album",
                            "secondary-types":[],
                            "coverUrl":"/api/image-proxy?u=geo",
                            "artist-credit":[{"name":"Boards of Canada","artist":{"id":"$artistMbid","name":"Boards of Canada"}}]
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/artists/release-group/$albumMbid/tracks" -> respond(
                        """[
                            {"id":"$trackMbid1","mbid":"$trackMbid1","title":"Music Is Math","trackNumber":2,"discNumber":1,"length":321000,"releaseMbid":"$releaseMbid","credits":[{"name":"Boards of Canada"}]},
                            {"id":"$trackMbid2","mbid":"$trackMbid2","title":"Gyroscope","trackNumber":4,"discNumber":1,"length":214000,"releaseMbid":"$releaseMbid","credits":[{"name":"Boards of Canada"}]}
                        ]""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/library/downloads/track" -> respond("""{"success":true,"jobId":"job-track-1"}""", HttpStatusCode.Accepted, jsonHeaders)
                    "/api/library/albums/request" -> respond("""{"queued":true,"jobIds":["job-a1","job-a2"]}""", HttpStatusCode.Created, jsonHeaders)
                    else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                }
            }),
            AurralSettings("http://aurral.test/", "key-1"),
        )

        val search = client.search("Boards of Canada")
        assertEquals(1, search.artists.size)
        assertEquals("http://aurral.test/api/image-proxy?u=artist", search.artists[0].imageUrl)
        assertEquals(1, search.albums.size)
        assertEquals(1, search.tracks.size)

        val discog = client.discography(artistMbid, "Boards of Canada")
        assertEquals(listOf("Geogaddi", "In a Beautiful Place Out in the Country"), discog.map { it.title })
        assertEquals("ep", discog[1].albumType)

        val detail = client.album(discog[0])
        assertEquals(2, detail.tracks.size)
        assertEquals("Music Is Math", detail.tracks[0].title)

        // Single-track request from album must use /api/library/downloads/track, NOT /api/library/albums/request
        val singleAdded = client.request(detail.album, listOf(trackMbid1))
        assertEquals(1, singleAdded)
        assertEquals("/api/library/downloads/track", posted.last().first)
        assertEquals("Music Is Math", posted.last().second["trackName"]?.jsonPrimitive?.content)
        assertEquals(albumMbid, posted.last().second["albumMbid"]?.jsonPrimitive?.content)
        assertEquals(releaseMbid, posted.last().second["releaseMbid"]?.jsonPrimitive?.content)

        // Direct search track request must also hit /api/library/downloads/track
        val directAdded = client.requestTrack(search.tracks[0])
        assertEquals(1, directAdded)
        assertEquals("/api/library/downloads/track", posted.last().first)

        // Full album request (empty trackIds) uses /api/library/albums/request
        val fullAdded = client.request(detail.album, emptyList())
        assertEquals(2, fullAdded)
        assertEquals("/api/library/albums/request", posted.last().first)
        assertEquals(albumMbid, posted.last().second["albumMbid"]?.jsonPrimitive?.content)
        assertEquals(artistMbid, posted.last().second["artistMbid"]?.jsonPrimitive?.content)
    }

    @Test
    fun stateParsingAndCancelJobs() = runTest {
        val cancelled = mutableListOf<String>()
        val client = AurralClient(
            HttpClient(MockEngine { req ->
                when {
                    req.url.encodedPath == "/api/requests" -> respond(
                        """[
                            {"id":"r1","kind":"track_download","jobId":"job-1","status":"processing","statusLabel":"Downloading","inQueue":true,"trackName":"Music Is Math","artistName":"Boards of Canada","albumName":"Geogaddi","albumMbid":"alb-1"},
                            {"id":"r2","kind":"track_download","jobId":"job-2","status":"pending","statusLabel":"Queued","inQueue":true,"trackName":"Gyroscope","artistName":"Boards of Canada","albumName":"Geogaddi","albumMbid":"alb-1","albumGrab":{"memberJobIds":["job-1","job-2"]}},
                            {"id":"r3","kind":"track_download","jobId":"job-3","status":"completed","statusLabel":"Completed","inQueue":false,"trackName":"Roygbiv","artistName":"Boards of Canada","albumName":"Music Has the Right to Children","albumMbid":"alb-2"},
                            {"id":"r4","kind":"track_download","jobId":"job-4","status":"cancelled","statusLabel":"Cancelled","inQueue":false,"trackName":"Ignored","artistName":"Boards of Canada","albumName":"Geogaddi","albumMbid":"alb-1"}
                        ]""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.url.encodedPath.startsWith("/api/playlists/jobs/") && req.url.encodedPath.endsWith("/cancel") -> {
                        cancelled += req.url.encodedPath.removePrefix("/api/playlists/jobs/").removeSuffix("/cancel")
                        respond("""{"cancelled":true}""", HttpStatusCode.OK, jsonHeaders)
                    }
                    else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                }
            }),
            AurralSettings("http://aurral.test", "key-1"),
        )

        val state = client.state()
        assertEquals(2, state.wishlist.size)
        assertEquals(3, state.downloads.size)
        assertTrue(state.busy)
        assertEquals(setOf("job-3"), state.completedIds)

        val track = RemoteTrack("t1", "Music Is Math", listOf("Boards of Canada"), "alb-1", "Geogaddi", null, 0, 1, 1)
        val trackStatus = state.track(track)
        assertNotNull(trackStatus)
        assertEquals(AcquireState.DOWNLOADING, trackStatus.state)
        assertEquals("job-1", trackStatus.wishlistId)

        val album = RemoteAlbum("alb-1", "Geogaddi", "Boards of Canada", null, "2002", "album", 2, "musicbrainz")
        val albumStatus = state.album(album)
        assertEquals(2, albumStatus.wishlisted)
        assertEquals(2, albumStatus.active)

        client.removeAlbum(album)
        assertEquals(listOf("job-1", "job-2"), cancelled)
    }

    @Test
    fun discoveryLoadsCachesAndFallsBackOffline() = runTest {
        val cache = MemoryCache()
        var online = true
        val requested = mutableListOf<String>()

        val client = AurralClient(
            HttpClient(MockEngine { req ->
                if (!online) return@MockEngine respond("down", HttpStatusCode.BadGateway)
                when (req.url.encodedPath) {
                    "/api/discover/home" -> respond(
                        """{
                            "recentReleases":[{"releaseGroupMbid":"rel-1","title":"New Record","artistName":"Artist A","artistMbid":"art-1","coverUrl":"/api/image-proxy?u=r1","releaseDate":"2026-05-01","albumType":"Album"}],
                            "discover":{"recommendations":[{"id":"art-2","name":"Artist B","image":"/api/image-proxy?u=b","supportingSeeds":[{"artistName":"Artist A"}]}]}
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/discover/playlists/made-for-you" -> respond(
                        """{
                            "mixes":[{"id":"daily-1","provider":"mix","name":"Daily Mix 1","description":"Based on your library","trackCount":2,"artworkUrl":"/api/discover/playlists/mix/daily-1/cover"}],
                            "discovery":[{"id":"weekly","provider":"discovery","name":"Discover Weekly","description":"Fresh picks","trackCount":1}]
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/discover/playlists" -> respond(
                        """{
                            "forYou":[{"id":"pl-1","provider":"deezer","name":"Ambient Focus","curator":"Deezer","trackCount":10,"artworkUrl":"https://cdn.example/pl1.jpg"}],
                            "categories":[]
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/discover/playlists/mix/daily-1" -> respond(
                        """{
                            "name":"Daily Mix 1",
                            "description":"Based on your library",
                            "artworkUrl":"/api/discover/playlists/mix/daily-1/cover",
                            "tracks":[
                                {"trackName":"Owned Song","artistName":"Artist A","albumName":"Album A","durationMs":200000,"owned":{"mbid":"mb-owned","albumCoverUrl":"/api/image-proxy?u=o"}},
                                {"trackName":"Missing Song","artistName":"Artist B","albumName":"Album B","artistMbid":"art-2","albumMbid":"alb-2","trackMbid":"mb-miss","durationMs":180000,"owned":null}
                            ]
                        }""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/library/downloads/track" -> {
                        val body = Json.parseToJsonElement((req.body as TextContent).text) as JsonObject
                        requested += body["trackName"]?.jsonPrimitive?.content.orEmpty()
                        respond("""{"success":true}""", HttpStatusCode.Accepted, jsonHeaders)
                    }
                    else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                }
            }),
            AurralSettings("http://aurral.test", "api-key-99"),
            cache,
        )

        val page = client.discovery.page(refresh = false)
        assertEquals(1, page.made.size)
        assertEquals("mix:daily-1", page.made[0].key)
        assertEquals(1, page.fresh.size)
        assertEquals(1, page.releases.size)
        assertEquals(1, page.artists.size)
        assertEquals("Because you have Artist A", page.artists[0].reason)
        assertEquals(1, page.editorial.size)
        assertEquals(mapOf("X-Api-Key" to "api-key-99"), client.discovery.imageHeaders("http://aurral.test/api/discover/playlists/mix/daily-1/cover"))
        assertEquals(emptyMap(), client.discovery.imageHeaders("https://cdn.example/pl1.jpg"))
        assertEquals("aurral:/api/image-proxy?u=r1", client.discovery.imageKey("http://aurral.test/api/image-proxy?u=r1"))

        val mix = client.discovery.mix("mix:daily-1")
        assertEquals(2, mix.tracks.size)
        assertTrue(mix.tracks[0].owned)
        assertTrue(!mix.tracks[1].owned)

        val added = client.discovery.request(listOf(mix.tracks[1]))
        assertEquals(1, added)
        assertEquals(listOf("Missing Song"), requested)

        // Offline fallback using saved ResponseCache
        online = false
        val offlineClient = AurralClient(
            HttpClient(MockEngine { respond("down", HttpStatusCode.BadGateway) }),
            AurralSettings("http://aurral.test", "api-key-99"),
            cache,
        )
        offlineClient.discovery.loadSaved()
        assertNotNull(offlineClient.discovery.cachedPage)
        assertEquals(1, offlineClient.discovery.cachedPage!!.made.size)
        assertEquals(1, offlineClient.discovery.cachedPage!!.releases.size)
    }

    @Test
    fun backendEnumAndSettingsKeys() {
        assertEquals(AcquireBackend.AURRAL, AcquireBackend.fromId("aurral"))
        assertEquals(AcquireBackend.SOULSYNC, AcquireBackend.fromId("SOULSYNC"))
        assertEquals(null, AcquireBackend.fromId("unknown"))
        assertTrue(SecretKeys.isSecret("aurralKey"))
        assertTrue(SecretKeys.isSecret("soulsyncKey"))
        assertTrue("aurralUrl" in SYNCED_KEYS)
        assertTrue("aurralKey" in SYNCED_KEYS)
        assertTrue("aurralLocalUrl" in SYNCED_KEYS)
        assertTrue("acquireBackend" in SYNCED_KEYS)
    }

    @Test
    fun findAlbumFallsBackToDiscographyAndParsesWrappedTracks() = runTest {
        val artistMbid = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val albumMbid = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val client = AurralClient(
            HttpClient(MockEngine { req ->
                when (req.url.encodedPath) {
                    "/api/search/unified" -> {
                        val q = req.url.parameters["q"].orEmpty()
                        if (q.equals("Queen", ignoreCase = true)) {
                            respond("""{"artists":[{"id":"$artistMbid","name":"Queen"}],"albums":[],"tracks":[]}""", HttpStatusCode.OK, jsonHeaders)
                        } else {
                            // Simulates MusicBrainz unified search missing the album for combined "Queen A Night at the Opera".
                            respond("""{"artists":[],"albums":[],"tracks":[]}""", HttpStatusCode.OK, jsonHeaders)
                        }
                    }
                    "/api/artists/$artistMbid" -> respond(
                        """{"id":"$artistMbid","name":"Queen","release-groups":[{"id":"$albumMbid","title":"A Night at the Opera","first-release-date":"1975-11-21","primary-type":"Album","secondary-types":[]}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/artists/release-group/$albumMbid" -> respond(
                        """{"id":"$albumMbid","title":"A Night at the Opera","first-release-date":"1975-11-21","primary-type":"Album","secondary-types":[],"artist-credit":[{"name":"Queen","artist":{"id":"$artistMbid","name":"Queen"}}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/artists/release-group/$albumMbid/tracks" -> respond(
                        """{"media":[{"position":1,"tracks":[{"position":1,"title":"Death on Two Legs","recording":{"id":"rec-1","title":"Death on Two Legs","length":223000}},{"position":11,"title":"Bohemian Rhapsody","recording":{"id":"rec-11","title":"Bohemian Rhapsody","length":354000}}]}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                }
            }),
            AurralSettings("http://aurral.test", "secret-key"),
        )

        val matched = client.findAlbum("Queen", "A Night at the Opera")
        assertNotNull(matched)
        assertEquals(albumMbid, matched.id)

        val detail = client.album(matched)
        assertEquals(listOf("Death on Two Legs", "Bohemian Rhapsody"), detail.tracks.map { it.title })
        assertEquals(listOf(1, 11), detail.tracks.map { it.number })
    }
}
