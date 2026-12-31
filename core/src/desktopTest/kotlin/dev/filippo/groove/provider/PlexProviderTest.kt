package dev.filippo.groove.provider

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.library.AlbumSort
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.LibraryRepository
import dev.filippo.groove.library.LibrarySync
import dev.filippo.groove.library.SourceFilter
import dev.filippo.groove.library.SyncStatus
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlexProviderTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private fun textHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString())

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
    fun pinCreationPollingResourcesAndUrlSelection() = runBlocking {
        var pollCount = 0
        val capturedHeaders = mutableListOf<Map<String, String>>()
        val http = HttpClient(
            MockEngine { request ->
                capturedHeaders += mapOf(
                    "Accept" to request.headers[HttpHeaders.Accept].orEmpty(),
                    "X-Plex-Product" to request.headers["X-Plex-Product"].orEmpty(),
                    "X-Plex-Version" to request.headers["X-Plex-Version"].orEmpty(),
                    "X-Plex-Client-Identifier" to request.headers["X-Plex-Client-Identifier"].orEmpty(),
                    "X-Plex-Token" to request.headers["X-Plex-Token"].orEmpty(),
                )
                val path = request.url.encodedPath
                when {
                    request.method == HttpMethod.Post && path == "/api/v2/pins" -> {
                        assertEquals("true", request.url.parameters["strong"])
                        respond("""{"id":98765,"code":"ABCD1234"}""", headers = jsonHeaders())
                    }
                    request.method == HttpMethod.Get && path == "/api/v2/pins/98765" -> {
                        assertEquals("ABCD1234", request.url.parameters["code"])
                        pollCount++
                        val tokenJson = if (pollCount == 1) "null" else "\"plex-auth-token-xyz\""
                        respond("""{"id":98765,"code":"ABCD1234","authToken":$tokenJson}""", headers = jsonHeaders())
                    }
                    request.method == HttpMethod.Get && path == "/api/v2/resources" -> {
                        assertEquals("1", request.url.parameters["includeHttps"])
                        assertEquals("1", request.url.parameters["includeRelay"])
                        assertEquals("plex-auth-token-xyz", request.headers["X-Plex-Token"])
                        respond(
                            """[
                                {
                                    "name":"Living Room Apple TV",
                                    "clientIdentifier":"atv-1",
                                    "provides":"player,controller",
                                    "connections":[{"uri":"http://192.168.1.50:32500","local":true,"relay":false}]
                                },
                                {
                                    "name":"Home Plex",
                                    "clientIdentifier":"server-1",
                                    "accessToken":"server-token-1",
                                    "provides":"server",
                                    "connections":[
                                        {"uri":"http://192.168.1.10:32400","local":true,"relay":false},
                                        {"uri":"https://192-168-1-10.abc.plex.direct:32400/","local":true,"relay":false},
                                        {"uri":"https://relay.plex.direct:8443","local":false,"relay":true},
                                        {"uri":"https://203-0-113-5.abc.plex.direct:32400/","local":false,"relay":false}
                                    ]
                                },
                                {
                                    "name":"Cabin Plex",
                                    "clientIdentifier":"server-2",
                                    "accessToken":null,
                                    "provides":"server,media",
                                    "connections":[
                                        {"uri":"http://10.0.0.5:32400","local":true,"relay":false}
                                    ]
                                }
                            ]""",
                            headers = jsonHeaders(),
                        )
                    }
                    request.method == HttpMethod.Get && path == "/api/v2/user" -> {
                        assertEquals("plex-auth-token-xyz", request.headers["X-Plex-Token"])
                        respond("""{"username":"filippo","title":"Filippo"}""", headers = jsonHeaders())
                    }
                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        )

        val account = PlexAccountClient(http, "dev-client-42")
        val pin = account.createPin()
        assertEquals(98765L, pin.id)
        assertEquals("ABCD1234", pin.code)
        assertEquals(
            "https://app.plex.tv/auth#?clientID=dev-client-42&code=ABCD1234&context[device][product]=Groove",
            pin.authUrl,
        )

        assertNull(account.pollPin(pin.id, pin.code))
        val token = account.pollPin(pin.id, pin.code)
        assertEquals("plex-auth-token-xyz", token)

        assertEquals("filippo", account.username(token!!))

        val resources = account.resources(token)
        assertEquals(listOf("Home Plex", "Cabin Plex"), resources.map { it.name })
        assertEquals("server-token-1", resources[0].accessToken)
        assertEquals("plex-auth-token-xyz", resources[1].accessToken)

        val (remote0, local0) = account.pickUrls(resources[0].connections)
        assertEquals("https://203-0-113-5.abc.plex.direct:32400", remote0)
        assertEquals("https://192-168-1-10.abc.plex.direct:32400", local0)

        val (remote1, local1) = account.pickUrls(resources[1].connections)
        assertEquals("http://10.0.0.5:32400", remote1)
        assertEquals("", local1)

        val (relayRemote, relayLocal) = account.pickUrls(
            listOf(
                PlexConnection("https://relay.plex.direct:443", local = false, relay = true),
                PlexConnection("http://192.168.1.20:32400", local = true, relay = false),
            ),
        )
        assertEquals("https://relay.plex.direct:443", relayRemote)
        assertEquals("http://192.168.1.20:32400", relayLocal)
        assertEquals("" to "", account.pickUrls(emptyList()))

        assertTrue(capturedHeaders.all { it["Accept"] == "application/json" && it["X-Plex-Product"] == "Groove" && it["X-Plex-Version"] == "0.5.0-beta.2" && it["X-Plex-Client-Identifier"] == "dev-client-42" })
    }

    @Test
    fun fullSyncMergesWithOpenSubsonicInUnifiedLibrary() = runBlocking {
        val plexHttp = HttpClient(
            MockEngine { request ->
                assertEquals("plex-tok-1", request.headers["X-Plex-Token"])
                val path = request.url.encodedPath
                val type = request.url.parameters["type"]
                val start = request.url.parameters["X-Plex-Container-Start"]?.toIntOrNull() ?: 0
                val json = when {
                    path == "/" -> """{"MediaContainer":{"machineIdentifier":"plex-machine-99","version":"1.41.0.8994"}}"""
                    path == "/library/sections" -> """{"MediaContainer":{"Directory":[
                        {"key":"1","type":"movie","title":"Movies"},
                        {"key":"2","type":"artist","title":"Music"},
                        {"key":"3","type":"artist","title":"Live Recordings"}
                    ]}}"""
                    path == "/library/sections/2/all" && type == "8" -> when (start) {
                        0 -> """{"MediaContainer":{"totalSize":2,"Metadata":[
                            {"ratingKey":"10","title":"Radiohead","childCount":1,"thumb":"/library/metadata/10/thumb/100","Guid":[{"id":"mbid://a74b1b7f-71a5-4011-9441-d0b5e4122711"}]},
                            {"ratingKey":"11","title":"Boards of Canada","childCount":1,"thumb":"/library/metadata/11/thumb/101"}
                        ]}}"""
                        else -> """{"MediaContainer":{"totalSize":2,"Metadata":[]}}"""
                    }
                    path == "/library/sections/2/all" && type == "9" -> when (start) {
                        0 -> """{"MediaContainer":{"totalSize":2,"Metadata":[
                            {"ratingKey":"20","title":"In Rainbows","parentTitle":"Radiohead","parentRatingKey":"10","thumb":"/library/metadata/20/thumb/200","year":2007,"leafCount":2,"duration":450000,"viewCount":12,"userRating":9.0,"Genre":[{"tag":"Alternative"}],"Guid":[{"id":"mbid://alb-in-rainbows"}]},
                            {"ratingKey":"21","title":"Geogaddi","parentTitle":"Boards of Canada","parentRatingKey":"11","thumb":"/library/metadata/21/thumb/201","year":2002,"leafCount":1,"duration":250000,"userRating":6.0,"Genre":[{"tag":"Electronic"}]}
                        ]}}"""
                        else -> """{"MediaContainer":{"totalSize":2,"Metadata":[]}}"""
                    }
                    path == "/library/sections/2/all" && type == "10" -> when (start) {
                        0 -> """{"MediaContainer":{"totalSize":3,"Metadata":[
                            {
                                "ratingKey":"30","title":"15 Step","grandparentTitle":"Radiohead","grandparentRatingKey":"10",
                                "parentTitle":"In Rainbows","parentRatingKey":"20","thumb":"/library/metadata/20/thumb/200",
                                "duration":237000,"index":1,"parentIndex":1,"year":2007,"viewCount":7,"userRating":10.0,
                                "lastViewedAt":1700000000,"lastRatedAt":1700000100,
                                "Genre":[{"tag":"Alternative"}],
                                "Guid":[{"id":"mbid://rec-15-step"}],
                                "Media":[{"bitrate":980,"audioCodec":"flac","container":"flac","Part":[{"key":"/library/parts/300/1700000000/file.flac","size":28000000,"container":"flac","Stream":[{"streamType":2,"samplingRate":44100,"bitDepth":16}]}]}]
                            },
                            {
                                "ratingKey":"31","title":"Weird Fishes","grandparentTitle":"Radiohead","grandparentRatingKey":"10",
                                "parentTitle":"In Rainbows","parentRatingKey":"20","parentThumb":"/library/metadata/20/thumb/200",
                                "duration":318000,"index":4,"parentIndex":1,"year":2007,"userRating":8.0,
                                "Media":[{"bitrate":320,"container":"mp3","Part":[{"key":"/library/parts/301/1700000000/file.mp3","size":12000000,"container":"mp3"}]}]
                            }
                        ]}}"""
                        2 -> """{"MediaContainer":{"totalSize":3,"Metadata":[
                            {
                                "ratingKey":"32","title":"Music Is Math","grandparentTitle":"Boards of Canada","grandparentRatingKey":"11",
                                "parentTitle":"Geogaddi","parentRatingKey":"21","thumb":"/library/metadata/21/thumb/201",
                                "duration":321000,"index":2,"parentIndex":2,"year":2002,"userRating":5.0,
                                "Media":[{"bitrate":900,"container":"flac","Part":[{"key":"/library/parts/302/1700000000/file.flac","container":"flac"}]}]
                            }
                        ]}}"""
                        else -> """{"MediaContainer":{"totalSize":3,"Metadata":[]}}"""
                    }
                    path == "/library/sections/3/all" && type == "8" -> """{"MediaContainer":{"totalSize":1,"Metadata":[
                        {"ratingKey":"12","title":"Bonobo","thumb":"/library/metadata/12/thumb/102"}
                    ]}}"""
                    path == "/library/sections/3/all" && type == "9" -> """{"MediaContainer":{"totalSize":1,"Metadata":[
                        {"ratingKey":"22","title":"Live at Royal Albert Hall","parentTitle":"Bonobo","parentRatingKey":"12","year":2022,"leafCount":1}
                    ]}}"""
                    path == "/library/sections/3/all" && type == "10" -> """{"MediaContainer":{"totalSize":1,"Metadata":[
                        {"ratingKey":"33","title":"Cirrus (Live)","grandparentTitle":"Bonobo","grandparentRatingKey":"12","parentTitle":"Live at Royal Albert Hall","parentRatingKey":"22","duration":350000,"index":1,"parentIndex":1,"Media":[{"bitrate":320,"container":"mp3","Part":[{"key":"/library/parts/303/file.mp3","container":"mp3"}]}]}
                    ]}}"""
                    path == "/playlists" -> {
                        assertEquals("audio", request.url.parameters["playlistType"])
                        """{"MediaContainer":{"Metadata":[
                            {"ratingKey":"500","title":"Late Night","leafCount":2,"composite":"/playlists/500/composite/1"}
                        ]}}"""
                    }
                    path == "/playlists/500/items" -> """{"MediaContainer":{"Metadata":[
                        {"ratingKey":"32","playlistItemID":9001,"title":"Music Is Math","duration":321000},
                        {"ratingKey":"30","playlistItemID":9002,"title":"15 Step","duration":237000}
                    ]}}"""
                    else -> """{"MediaContainer":{}}"""
                }
                respond(json, headers = jsonHeaders())
            },
        )

        val subsonicHttp = HttpClient(
            MockEngine { request ->
                val ep = request.url.encodedPath.substringAfterLast('/')
                val json = when (ep) {
                    "getArtists" -> """{"subsonic-response":{"status":"ok","artists":{"index":[{"name":"R","artist":[{"id":"ar-rh","name":"Radiohead","albumCount":1,"musicBrainzId":"a74b1b7f-71a5-4011-9441-d0b5e4122711"}]}]}}}"""
                    "getAlbumList2" -> """{"subsonic-response":{"status":"ok","albumList2":{"album":[{"id":"al-okc","name":"OK Computer","artist":"Radiohead","artistId":"ar-rh","year":1997,"songCount":1}]}}}"""
                    "getAlbum" -> """{"subsonic-response":{"status":"ok","album":{"id":"al-okc","name":"OK Computer","artist":"Radiohead","artistId":"ar-rh","year":1997,"song":[{"id":"s-airbag","title":"Airbag","artist":"Radiohead","artistId":"ar-rh","album":"OK Computer","albumId":"al-okc","duration":284,"track":1}]}}}"""
                    "getPlaylists" -> """{"subsonic-response":{"status":"ok","playlists":{"playlist":[]}}}"""
                    else -> """{"subsonic-response":{"status":"ok"}}"""
                }
                respond(json, headers = jsonHeaders())
            },
        )

        val plexConfig = ServerConfig("plex-1", "Home Plex", ProviderType.PLEX, "https://plex.example.test:32400")
        val plex = PlexProvider(
            http = plexHttp,
            config = plexConfig,
            auth = ServerAuth.AccessToken("plex-tok-1", clientId = "groove-test"),
            pageSize = 2,
        )
        val naviConfig = ServerConfig("navi-1", "Home Navidrome", ProviderType.OPENSUBSONIC, "https://navi.example.test", username = "u")
        val navi = OpenSubsonicProvider(subsonicHttp, naviConfig, ServerAuth.ApiKey("nds_key"))

        assertEquals("Plex 1.41.0.8994", plex.serverVersion())

        val sync = LibrarySync(db, providers = { mapOf("plex-1" to plex, "navi-1" to navi) }, clockMs = { 77_000L })
        sync.syncAll()

        assertEquals(SyncStatus.Synced(77_000L), sync.status.value["plex-1"])
        assertEquals(SyncStatus.Synced(77_000L), sync.status.value["navi-1"])

        // Radiohead merges across OpenSubsonic + Plex by MusicBrainz ID.
        val unifiedArtists = repo.artists()
        assertEquals(3, unifiedArtists.size)
        val radiohead = unifiedArtists.first { it.name == "Radiohead" }
        assertEquals("a74b1b7f-71a5-4011-9441-d0b5e4122711", radiohead.musicBrainzId)
        assertEquals(2, radiohead.albumCount)

        val radioheadDetail = repo.unifiedArtistDetail(radiohead.key)
        assertNotNull(radioheadDetail)
        assertEquals(setOf("In Rainbows", "OK Computer"), radioheadDetail.albums.map { it.name }.toSet())

        // Verify Plex track metadata mapping (duration ms -> s, ratings 0-10 -> 0-5, starred, disc, MBID, audio details).
        val step15 = repo.song(CanonicalId("plex-1", "30").encode())
        assertNotNull(step15)
        assertEquals("15 Step", step15.title)
        assertEquals(237, step15.duration)
        assertEquals(1, step15.track)
        assertEquals(1, step15.discNumber)
        assertEquals(5, step15.userRating)
        assertNotNull(step15.starred)
        assertEquals(7, step15.playCount)
        assertEquals("2023-11-14T22:13:20Z", step15.played)
        assertEquals("rec-15-step", step15.musicBrainzId)
        assertEquals("flac", step15.suffix)
        assertEquals(44100, step15.samplingRate)
        assertEquals(16, step15.bitDepth)
        assertEquals(28_000_000L, step15.size)

        val weirdFishes = repo.song(CanonicalId("plex-1", "31").encode())!!
        assertEquals(4, weirdFishes.userRating)
        assertNotNull(weirdFishes.starred)

        val musicIsMath = repo.song(CanonicalId("plex-1", "32").encode())!!
        assertEquals(3, musicIsMath.userRating)
        assertNull(musicIsMath.starred)
        assertEquals(2, musicIsMath.discNumber)

        // Playlists and FTS5 search work across both music sections.
        val playlist = repo.playlistDetail(CanonicalId("plex-1", "500").encode())
        assertNotNull(playlist)
        assertEquals(listOf("Music Is Math", "15 Step"), playlist.entry.map { it.title })

        val searchHits = repo.search("Cirrus")
        assertEquals(listOf("Cirrus (Live)"), searchHits.songs.map { it.title })

        val plexOnlyAlbums = repo.albums(AlbumSort.ALPHABETICAL_BY_NAME, filter = SourceFilter(setOf("plex-1")))
        assertEquals(listOf("Geogaddi", "In Rainbows", "Live at Royal Albert Hall"), plexOnlyAlbums.map { it.name })

        // Stream, transcode, offset, download, and cover URLs after sync.
        val directUrl = plex.streamUrl("30")
        assertTrue(directUrl.startsWith("https://plex.example.test:32400/library/parts/300/1700000000/file.flac?"), directUrl)
        assertTrue("X-Plex-Token=plex-tok-1" in directUrl, directUrl)

        val transcodedUrl = plex.streamUrl("30", maxBitRate = 192, format = "opus")
        assertTrue(transcodedUrl.startsWith("https://plex.example.test:32400/music/:/transcode/universal/start.opus?"), transcodedUrl)
        assertTrue("path=%2Flibrary%2Fmetadata%2F30" in transcodedUrl, transcodedUrl)
        assertTrue("maxAudioBitrate=192" in transcodedUrl, transcodedUrl)
        assertTrue("X-Plex-Token=plex-tok-1" in transcodedUrl, transcodedUrl)

        val fallbackUrl = plex.streamUrl("999")
        assertTrue(fallbackUrl.startsWith("https://plex.example.test:32400/music/:/transcode/universal/start.mp3?"), fallbackUrl)
        assertTrue("path=%2Flibrary%2Fmetadata%2F999" in fallbackUrl, fallbackUrl)

        val offsetUrl = plex.streamUrlFrom("30", offsetSeconds = 45, format = "mp3", maxBitRate = 320)
        assertTrue(offsetUrl.startsWith("https://plex.example.test:32400/music/:/transcode/universal/start.mp3?"), offsetUrl)
        assertTrue("offset=45" in offsetUrl, offsetUrl)
        assertTrue("maxAudioBitrate=320" in offsetUrl, offsetUrl)
        assertTrue("X-Plex-Token=plex-tok-1" in offsetUrl, offsetUrl)

        val downloadDirect = plex.downloadUrl("30")
        assertTrue(downloadDirect.startsWith("https://plex.example.test:32400/library/parts/300/1700000000/file.flac?"), downloadDirect)
        assertTrue("download=1" in downloadDirect, downloadDirect)
        assertTrue("X-Plex-Token=plex-tok-1" in downloadDirect, downloadDirect)

        val cover = plex.coverUrl("/library/metadata/20/thumb/200", size = 400)
        assertNotNull(cover)
        assertTrue(cover.startsWith("https://plex.example.test:32400/photo/:/transcode?"), cover)
        assertTrue("width=400" in cover && "height=400" in cover && "minSize=1" in cover && "upscale=1" in cover, cover)
        assertTrue("url=%2Flibrary%2Fmetadata%2F20%2Fthumb%2F200" in cover, cover)
        assertTrue("X-Plex-Token=plex-tok-1" in cover, cover)
    }

    @Test
    fun lyricsRatingScrobbleSonicSimilarArtistInfoTopSongsAndPlaylistCrud() = runBlocking {
        val calls = mutableListOf<String>()
        var sonicEnabled = true
        val http = HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                val query = request.url.parameters.entries()
                    .sortedBy { it.key }
                    .joinToString("&") { (k, vals) -> vals.joinToString("&") { "$k=$it" } }
                calls += "${request.method.value} $path${if (query.isNotEmpty()) "?$query" else ""}"
                when {
                    path == "/" -> respond("""{"MediaContainer":{"machineIdentifier":"machine-abc","version":"1.40.2"}}""", headers = jsonHeaders())
                    path == "/library/metadata/30" -> respond(
                        """{"MediaContainer":{"Metadata":[{
                            "ratingKey":"30","title":"15 Step",
                            "Media":[{"Part":[{"key":"/library/parts/30/file.flac","Stream":[
                                {"streamType":2,"samplingRate":44100},
                                {"streamType":4,"key":"/library/streams/777","format":"lrc"}
                            ]}]}]
                        }]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/library/streams/777" -> respond(
                        """
                        [ti:15 Step]
                        [offset:500]
                        [00:01.00]How come I end up where I started
                        [00:05.25][00:20.00]Fifteen steps
                        """.trimIndent(),
                        headers = textHeaders(),
                    )
                    path == "/library/metadata/31" -> respond(
                        """{"MediaContainer":{"Metadata":[{
                            "ratingKey":"31","title":"Plain Track",
                            "Media":[{"Part":[{"key":"/library/parts/31/file.mp3","Stream":[
                                {"streamType":4,"key":"/library/streams/778","format":"txt"}
                            ]}]}]
                        }]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/library/streams/778" -> respond("First line\nSecond line\n", headers = textHeaders())
                    path == "/library/metadata/32" -> respond(
                        """{"MediaContainer":{"Metadata":[{"ratingKey":"32","title":"Instrumental","Media":[]}]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/:/rate" && request.method == HttpMethod.Put -> respond("", status = HttpStatusCode.OK)
                    path == "/:/timeline" || path == "/:/scrobble" -> respond("", status = HttpStatusCode.OK)
                    path == "/library/metadata/30/nearest" -> {
                        if (!sonicEnabled) {
                            respondError(HttpStatusCode.NotFound)
                        } else {
                            respond(
                                """{"MediaContainer":{"Metadata":[
                                    {"ratingKey":"40","title":"Bodysnatchers","grandparentTitle":"Radiohead","grandparentRatingKey":"10","parentTitle":"In Rainbows","parentRatingKey":"20","duration":242000,"Media":[{"Part":[{"key":"/library/parts/40/file.flac"}]}]}
                                ]}}""",
                                headers = jsonHeaders(),
                            )
                        }
                    }
                    path == "/library/metadata/10" -> respond(
                        """{"MediaContainer":{"Metadata":[{
                            "ratingKey":"10","title":"Radiohead",
                            "summary":"English rock band formed in Abingdon.",
                            "thumb":"/library/metadata/10/thumb/1",
                            "Guid":[{"id":"mbid://a74b1b7f-71a5-4011-9441-d0b5e4122711"}],
                            "Similar":[{"id":1,"tag":"Thom Yorke"},{"id":2,"tag":"Portishead"}]
                        }]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/library/sections" -> respond(
                        """{"MediaContainer":{"Directory":[{"key":"2","type":"artist","title":"Music"}]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/library/sections/2/all" && request.url.parameters["type"] == "8" -> respond(
                        """{"MediaContainer":{"Metadata":[{"ratingKey":"10","title":"Radiohead"}]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/library/metadata/10/popularLeaves" -> respond(
                        """{"MediaContainer":{"Metadata":[
                            {"ratingKey":"30","title":"15 Step","grandparentTitle":"Radiohead","duration":237000}
                        ]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/playlists" && request.method == HttpMethod.Post -> respond(
                        """{"MediaContainer":{"Metadata":[{"ratingKey":"800","title":"Road Trip"}]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/playlists/800/items" && request.method == HttpMethod.Put -> respond("", status = HttpStatusCode.OK)
                    path == "/playlists/800/items" && request.method == HttpMethod.Get -> respond(
                        """{"MediaContainer":{"Metadata":[
                            {"ratingKey":"30","playlistItemID":501,"title":"15 Step"},
                            {"ratingKey":"31","playlistItemID":502,"title":"Weird Fishes"},
                            {"ratingKey":"32","playlistItemID":503,"title":"Music Is Math"}
                        ]}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/playlists/800/items/502" && request.method == HttpMethod.Delete -> respond("", status = HttpStatusCode.OK)
                    path == "/playlists/800/items" && request.method == HttpMethod.Delete -> respond("", status = HttpStatusCode.OK)
                    path == "/playlists/800" && request.method == HttpMethod.Delete -> respond("", status = HttpStatusCode.OK)
                    else -> respondError(HttpStatusCode.NotFound, "Unhandled $path")
                }
            },
        )

        val config = ServerConfig("plex-1", "Plex", ProviderType.PLEX, "https://plex.test:32400")
        val provider = PlexProvider(http, config, ServerAuth.AccessToken("secret-plex-token", clientId = "cid-1"))

        // Synced LRC lyrics with offset & multi-timestamp expansion.
        val synced = provider.lyrics(Song(id = CanonicalId("plex-1", "30").encode(), title = "15 Step"))
        assertNotNull(synced)
        assertTrue(synced.synced)
        assertEquals(3, synced.lines.size)
        assertEquals(1500L, synced.lines[0].start)
        assertEquals("How come I end up where I started", synced.lines[0].value)
        assertEquals(5750L, synced.lines[1].start)
        assertEquals("Fifteen steps", synced.lines[1].value)
        assertEquals(20500L, synced.lines[2].start)

        // Plain text lyrics & missing lyrics.
        val plain = provider.lyrics(Song(id = "31", title = "Plain Track"))
        assertNotNull(plain)
        assertFalse(plain.synced)
        assertEquals(listOf("First line", "Second line"), plain.lines.map { it.value })
        assertNull(provider.lyrics(Song(id = "32", title = "Instrumental")))

        // Rating (0-5 -> 0-10, 0 -> -1) and starred (10 / -1).
        provider.setRating("30", 4)
        provider.setRating("30", 0)
        provider.setStarred("30", true)
        provider.setStarred("30", false)
        assertTrue(calls.contains("PUT /:/rate?identifier=com.plexapp.plugins.library&key=30&rating=8"), calls.toString())
        assertTrue(calls.contains("PUT /:/rate?identifier=com.plexapp.plugins.library&key=30&rating=-1"), calls.toString())
        assertTrue(calls.contains("PUT /:/rate?identifier=com.plexapp.plugins.library&key=30&rating=10"), calls.toString())

        // Scrobble: now playing vs submission.
        provider.scrobble("30", submission = false, timeMs = 10_000L)
        provider.scrobble("30", submission = true, timeMs = 200_000L)
        assertTrue(calls.any { it.startsWith("GET /:/timeline?") && "ratingKey=30" in it && "state=playing" in it }, calls.toString())
        assertTrue(calls.any { it.startsWith("GET /:/timeline?") && "ratingKey=30" in it && "state=stopped" in it }, calls.toString())
        assertTrue(calls.contains("GET /:/scrobble?identifier=com.plexapp.plugins.library&key=30"), calls.toString())

        // Sonic Analysis similarSongs + graceful fallback when unavailable.
        val similar = provider.similarSongs("30", 10)
        assertEquals(listOf("Bodysnatchers"), similar.map { it.title })
        assertTrue(provider.streamUrl("40").contains("/library/parts/40/file.flac"))
        sonicEnabled = false
        assertEquals(emptyList(), provider.similarSongs("30", 10))

        // Artist info & top songs.
        val info = provider.artistInfo("10")
        assertEquals("English rock band formed in Abingdon.", info.biography)
        assertEquals("a74b1b7f-71a5-4011-9441-d0b5e4122711", info.musicBrainzId)
        assertEquals(listOf("Thom Yorke", "Portishead"), info.similarArtist.map { it.name })
        assertTrue(info.largeImageUrl!!.contains("/photo/:/transcode?"))

        val top = provider.topSongs("Radiohead", 5)
        assertEquals(listOf("15 Step"), top.map { it.title })

        // Playlist CRUD.
        val playlistId = provider.makePlaylist("Road Trip", listOf("30", "31"))
        assertEquals("800", playlistId)
        assertTrue(
            calls.any {
                it.startsWith("POST /playlists?") &&
                    "title=Road Trip" in it &&
                    "type=audio" in it &&
                    "smart=0" in it &&
                    "uri=server://machine-abc/com.plexapp.plugins.library/library/metadata/30,31" in it
            },
            calls.toString(),
        )

        provider.addToPlaylist("800", listOf("32"))
        assertTrue(
            calls.contains("PUT /playlists/800/items?uri=server://machine-abc/com.plexapp.plugins.library/library/metadata/32"),
            calls.toString(),
        )

        provider.removeFromPlaylist("800", listOf(1))
        assertTrue(calls.contains("DELETE /playlists/800/items/502"), calls.toString())

        provider.setPlaylistSongs("800", listOf("31", "30"))
        assertTrue(calls.contains("DELETE /playlists/800/items"), calls.toString())
        assertTrue(
            calls.contains("PUT /playlists/800/items?uri=server://machine-abc/com.plexapp.plugins.library/library/metadata/31,30"),
            calls.toString(),
        )

        provider.deletePlaylist("800")
        assertTrue(calls.contains("DELETE /playlists/800"), calls.toString())
    }

    @Test
    fun redactMasksPlexTokensAndGrooveCoreResolvesLocalUrlAtHome() = runBlocking {
        val raw = "Failed GET https://plex.test:32400/library/parts/1/file.flac?download=1&X-Plex-Token=superSecret123&foo=bar"
        val masked = redact(raw)
        assertEquals(
            "Failed GET https://plex.test:32400/library/parts/1/file.flac?download=1&X-Plex-Token=…&foo=bar",
            masked,
        )
        assertEquals("X-Plex-Token=…", redact("X-Plex-Token=topSecret"))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val hostsHit = mutableListOf<String>()
        val http = HttpClient(
            MockEngine { request ->
                hostsHit += request.url.host
                when (request.url.encodedPath) {
                    "/api/v2/user" -> respond("""{"username":"filippo"}""", headers = jsonHeaders())
                    "/" -> respond("""{"MediaContainer":{"machineIdentifier":"m1","version":"1.41.0"}}""", headers = jsonHeaders())
                    else -> respond("""{"MediaContainer":{}}""", headers = jsonHeaders())
                }
            },
        )
        try {
            val core = GrooveCore(MemoryStore(), NoopEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            core.saveHomeWifi(listOf("HomeWiFi"))
            core.wifiChanged("HomeWiFi")

            val saved = core.connectPlexServer(
                name = "Home Plex",
                url = "https://remote.plex.test:32400",
                localUrl = "http://192.168.1.10:32400",
                token = "plex-secret-token",
            )
            assertEquals(ProviderType.PLEX, saved.type)
            assertEquals("filippo", saved.username)
            assertEquals("http://192.168.1.10:32400", core.serverManager.provider(saved.id)?.baseUrl)

            // Leaving home Wi-Fi switches the Plex provider to its public URL.
            core.wifiChanged("CafeWiFi")
            assertEquals("https://remote.plex.test:32400", core.serverManager.provider(saved.id)?.baseUrl)
            assertTrue("192.168.1.10" in hostsHit)
        } finally {
            scope.cancel()
        }
    }
}
