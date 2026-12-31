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
import dev.filippo.groove.subsonic.ArtistRef
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.redact
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.content.TextContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JellyfinProviderTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun bodyText(request: HttpRequestData): String = (request.body as? TextContent)?.text.orEmpty()

    private class MemoryStore : KeyValueStore {
        val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class NoOpEngine : AudioEngine {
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
    fun passwordAndApiKeyAuthHandleJellyfinAndEmbyDialects() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        val http = HttpClient(
            MockEngine { request ->
                captured += request
                val path = request.url.encodedPath
                when {
                    path == "/Users/AuthenticateByName" && request.method == HttpMethod.Post -> {
                        val payload = Json.parseToJsonElement(bodyText(request)).jsonObject
                        assertEquals("filippo", payload["Username"]?.jsonPrimitive?.content)
                        assertEquals("s3cret", payload["Pw"]?.jsonPrimitive?.content)
                        respond(
                            """{"AccessToken":"tok-pw-123","User":{"Id":"u-42","Name":"filippo"}}""",
                            headers = jsonHeaders(),
                        )
                    }
                    path == "/Users/Me" && request.url.host == "jf.test" -> respond(
                        """{"Id":"u-me-1","Name":"alice"}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Users/Me" && request.url.host == "emby.test" -> respondError(HttpStatusCode.BadRequest)
                    path == "/Users" && request.url.host == "emby.test" -> respond(
                        """[{"Id":"u-emby-1","Name":"admin"},{"Id":"u-emby-2","Name":"filippo"}]""",
                        headers = jsonHeaders(),
                    )
                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        )

        val jfAuth = JellyfinProvider.authenticateByName(
            http = http,
            baseUrl = "https://jf.test/",
            username = "filippo",
            password = "s3cret",
            deviceId = "dev-jf-1",
            dialect = JellyfinDialect.JELLYFIN,
            deviceName = "MacBook",
            headers = mapOf("X-Proxy" to "ok"),
        )
        assertEquals(ServerAuth.AccessToken(token = "tok-pw-123", userId = "u-42", clientId = "dev-jf-1"), jfAuth)
        val jfReq = captured.last()
        val jfHeader = jfReq.headers["Authorization"].orEmpty()
        assertTrue(jfHeader.startsWith("MediaBrowser "), jfHeader)
        assertTrue("""Client="Groove"""" in jfHeader, jfHeader)
        assertTrue("""Device="MacBook"""" in jfHeader, jfHeader)
        assertTrue("""DeviceId="dev-jf-1"""" in jfHeader, jfHeader)
        assertTrue("""Version="0.5.0-beta.1"""" in jfHeader, jfHeader)
        assertEquals("ok", jfReq.headers["X-Proxy"])
        assertNull(jfReq.headers["X-Emby-Token"])

        val embyAuth = JellyfinProvider.authenticateByName(
            http = http,
            baseUrl = "https://emby.test",
            username = "filippo",
            password = "s3cret",
            deviceId = "dev-emby-1",
            dialect = JellyfinDialect.EMBY,
            deviceName = "Pixel",
        )
        assertEquals(ServerAuth.AccessToken(token = "tok-pw-123", userId = "u-42", clientId = "dev-emby-1"), embyAuth)
        val embyReq = captured.last()
        assertTrue(embyReq.headers["X-Emby-Authorization"].orEmpty().startsWith("MediaBrowser "))

        val (jfKeyAuth, jfKeyUser) = JellyfinProvider.authenticateApiKey(
            http = http,
            baseUrl = "https://jf.test",
            apiKey = "jf-api-key-99",
            deviceId = "dev-jf-2",
            dialect = JellyfinDialect.JELLYFIN,
        )
        assertEquals(ServerAuth.AccessToken(token = "jf-api-key-99", userId = "u-me-1", clientId = "dev-jf-2"), jfKeyAuth)
        assertEquals("alice", jfKeyUser)
        val meReq = captured.last()
        assertTrue("""Token="jf-api-key-99"""" in meReq.headers["Authorization"].orEmpty())

        // Emby server API key falls back to /Users and matches requested username.
        val (embyKeyAuth, embyKeyUser) = JellyfinProvider.authenticateApiKey(
            http = http,
            baseUrl = "https://emby.test",
            apiKey = "emby-api-key-77",
            username = "filippo",
            deviceId = "dev-emby-2",
            dialect = JellyfinDialect.EMBY,
        )
        assertEquals(ServerAuth.AccessToken(token = "emby-api-key-77", userId = "u-emby-2", clientId = "dev-emby-2"), embyKeyAuth)
        assertEquals("filippo", embyKeyUser)
        val usersReq = captured.last()
        assertEquals("emby-api-key-77", usersReq.headers["X-Emby-Token"])
        assertTrue("""Token="emby-api-key-77"""" in usersReq.headers["X-Emby-Authorization"].orEmpty())
    }

    @Test
    fun pingAndServerVersionHandleAdminNonAdminAndBothDialects() {
        runBlocking {
        val http = HttpClient(
            MockEngine { request ->
                when (request.url.host to request.url.encodedPath) {
                    "jf.test" to "/System/Info" -> respondError(HttpStatusCode.Forbidden)
                    "jf.test" to "/Users/u-1" -> respond("""{"Id":"u-1","Name":"listener"}""", headers = jsonHeaders())
                    "jf.test" to "/System/Info/Public" -> respond(
                        """{"ProductName":"Jellyfin Server","Version":"10.10.6","ServerName":"Home JF"}""",
                        headers = jsonHeaders(),
                    )
                    "emby.test" to "/System/Info" -> respond(
                        """{"ProductName":"Emby Server","Version":"4.8.10"}""",
                        headers = jsonHeaders(),
                    )
                    "emby.test" to "/System/Info/Public" -> respond(
                        """{"ProductName":"Emby Server","Version":"4.8.10"}""",
                        headers = jsonHeaders(),
                    )
                    "bad.test" to "/System/Info" -> respondError(HttpStatusCode.Unauthorized)
                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        )

        val jf = JellyfinProvider(
            http = http,
            config = ServerConfig("jf", "JF", ProviderType.JELLYFIN, "https://jf.test"),
            auth = ServerAuth.AccessToken("tok-jf", userId = "u-1", clientId = "dev-1"),
        )
        jf.ping()
        assertEquals("Jellyfin 10.10.6", jf.serverVersion())

        val emby = JellyfinProvider(
            http = http,
            config = ServerConfig("emby", "Emby", ProviderType.EMBY, "https://emby.test"),
            auth = ServerAuth.AccessToken("tok-emby", userId = "u-2", clientId = "dev-2"),
        )
        emby.ping()
        assertEquals("Emby 4.8.10", emby.serverVersion())

        val bad = JellyfinProvider(
            http = http,
            config = ServerConfig("bad", "Bad", ProviderType.JELLYFIN, "https://bad.test"),
            auth = ServerAuth.AccessToken("bad-tok", userId = "u-3"),
        )
        assertFailsWith<JellyfinException> { bad.ping() }
        }
    }

    @Test
    fun syncSnapshotIngestsAndMergesWithOpenSubsonicInUnifiedLibrary() = runBlocking {
        val minDateParams = mutableListOf<String?>()
        val jfHttp = HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                val params = request.url.parameters
                assertTrue("""Token="jf-tok"""" in request.headers["Authorization"].orEmpty())
                when (path) {
                    "/Users/u-1/Items" -> {
                        val minDate = params["MinDateLastSaved"]
                        minDateParams += minDate
                        val start = params["StartIndex"]?.toIntOrNull() ?: 0
                        val type = params["IncludeItemTypes"]
                        if (minDate != null) {
                            // Incremental sync returns one newly saved audio track.
                            val body = if (type == "Audio") {
                                """{"TotalRecordCount":1,"Items":[{
                                    "Id":"jf-s3","Name":"Encore","Type":"Audio",
                                    "Album":"Discovery","AlbumId":"jf-al1",
                                    "AlbumArtist":"Daft Punk",
                                    "Artists":["Daft Punk"],
                                    "ArtistItems":[{"Id":"jf-ar1","Name":"Daft Punk"}],
                                    "RunTimeTicks":1950000000,
                                    "IndexNumber":3,"ParentIndexNumber":1,"ProductionYear":2001,
                                    "Genres":["Electronic"],
                                    "DateLastSaved":"2026-06-02T12:00:00Z",
                                    "MediaSources":[{"Bitrate":320000,"Container":"flac","Size":15000000}]
                                }]}"""
                            } else {
                                """{"TotalRecordCount":0,"Items":[]}"""
                            }
                            respond(body, headers = jsonHeaders())
                        } else {
                            val body = when (type) {
                                "MusicArtist" -> """{"TotalRecordCount":2,"Items":[
                                    {"Id":"jf-ar1","Name":"Daft Punk","ProviderIds":{"MusicBrainzArtist":"mbid-daft"},"ImageTags":{"Primary":"img-ar1"},"DateLastSaved":"2026-06-01T10:00:00Z"},
                                    {"Id":"jf-ar2","Name":"Romanthony","ProviderIds":{"MusicBrainzArtist":"mbid-roman"},"DateLastSaved":"2026-06-01T09:00:00Z"}
                                ]}"""
                                "MusicAlbum" -> """{"TotalRecordCount":1,"Items":[
                                    {"Id":"jf-al1","Name":"Discovery","AlbumArtist":"Daft Punk","AlbumArtists":[{"Id":"jf-ar1","Name":"Daft Punk"}],"ProductionYear":2001,"Genres":["Electronic"],"ProviderIds":{"MusicBrainzAlbum":"mbid-disc"},"ImageTags":{"Primary":"img-al1"},"UserData":{"PlayCount":12,"LastPlayedDate":"2026-05-30T10:00:00Z"},"DateLastSaved":"2026-06-01T10:05:00Z"}
                                ]}"""
                                "Audio" -> if (start == 0) {
                                    // pageSize=1 forces multi-page paging across 2 tracks.
                                    """{"TotalRecordCount":2,"Items":[{
                                        "Id":"jf-s1","Name":"One More Time","Type":"Audio",
                                        "Album":"Discovery","AlbumId":"jf-al1","AlbumPrimaryImageTag":"img-al1",
                                        "AlbumArtist":"Daft Punk",
                                        "Artists":["Daft Punk","Romanthony"],
                                        "ArtistItems":[{"Id":"jf-ar1","Name":"Daft Punk"},{"Id":"jf-ar2","Name":"Romanthony"}],
                                        "RunTimeTicks":3205000000,
                                        "IndexNumber":1,"ParentIndexNumber":1,"ProductionYear":2001,
                                        "Genres":["Electronic","French House"],
                                        "UserData":{"IsFavorite":true,"PlayCount":42,"LastPlayedDate":"2026-05-31T20:00:00Z"},
                                        "ProviderIds":{"MusicBrainzTrack":"mbid-omt"},
                                        "MediaSources":[{"Bitrate":1411000,"Container":"flac","Size":52000000,"MediaStreams":[{"Type":"Audio","SampleRate":44100,"BitDepth":16}]}],
                                        "DateLastSaved":"2026-06-01T10:10:00Z"
                                    }]}"""
                                } else {
                                    """{"TotalRecordCount":2,"Items":[{
                                        "Id":"jf-s2","Name":"Aerodynamic","Type":"Audio",
                                        "Album":"Discovery","AlbumId":"jf-al1",
                                        "AlbumArtist":"Daft Punk",
                                        "Artists":["Daft Punk"],
                                        "ArtistItems":[{"Id":"jf-ar1","Name":"Daft Punk"}],
                                        "RunTimeTicks":2120000000,
                                        "IndexNumber":2,"ParentIndexNumber":2,"ProductionYear":2001,
                                        "Genres":["Electronic"],
                                        "UserData":{"IsFavorite":false,"PlayCount":7},
                                        "ProviderIds":{"MusicBrainzTrack":"mbid-aero"},
                                        "MediaSources":[{"Bitrate":320000,"Container":"mp3","Size":8500000}],
                                        "DateLastSaved":"2026-06-01T10:15:00Z"
                                    }]}"""
                                }
                                "Playlist" -> """{"TotalRecordCount":1,"Items":[
                                    {"Id":"jf-pl1","Name":"Club Classics","ImageTags":{"Primary":"img-pl1"},"DateLastSaved":"2026-06-01T10:20:00Z"}
                                ]}"""
                                else -> """{"TotalRecordCount":0,"Items":[]}"""
                            }
                            respond(body, headers = jsonHeaders())
                        }
                    }
                    "/Playlists/jf-pl1/Items" -> respond(
                        """{"TotalRecordCount":2,"Items":[
                            {"Id":"jf-s2","Name":"Aerodynamic","Type":"Audio","PlaylistItemId":"entry-1"},
                            {"Id":"jf-s1","Name":"One More Time","Type":"Audio","PlaylistItemId":"entry-2"}
                        ]}""",
                        headers = jsonHeaders(),
                    )
                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        )

        val subsonicHttp = HttpClient(
            MockEngine { request ->
                val endpoint = request.url.encodedPath.substringAfterLast('/')
                val params = (request.body as? FormDataContent)?.formData ?: request.url.parameters
                val body = when (endpoint) {
                    "getArtists" -> """{"subsonic-response":{"status":"ok","artists":{"index":[{"name":"D","artist":[
                        {"id":"sub-ar1","name":"Daft Punk","albumCount":1,"musicBrainzId":"mbid-daft"}
                    ]}]}}}"""
                    "getAlbumList2" -> if ((params["offset"]?.toIntOrNull() ?: 0) == 0) {
                        """{"subsonic-response":{"status":"ok","albumList2":{"album":[
                            {"id":"sub-al1","name":"Homework","artist":"Daft Punk","artistId":"sub-ar1","songCount":1,"year":1997}
                        ]}}}"""
                    } else {
                        """{"subsonic-response":{"status":"ok","albumList2":{"album":[]}}}"""
                    }
                    "getAlbum" -> """{"subsonic-response":{"status":"ok","album":{"id":"sub-al1","name":"Homework","artist":"Daft Punk","artistId":"sub-ar1","year":1997,"song":[
                        {"id":"sub-s1","title":"Around the World","artist":"Daft Punk","artistId":"sub-ar1","album":"Homework","albumId":"sub-al1","duration":429,"track":7}
                    ]}}}"""
                    "getPlaylists" -> """{"subsonic-response":{"status":"ok","playlists":{"playlist":[]}}}"""
                    else -> """{"subsonic-response":{"status":"ok"}}"""
                }
                respond(body, headers = jsonHeaders())
            },
        )

        val jfConfig = ServerConfig("jf-1", "Home Jellyfin", ProviderType.JELLYFIN, "https://jf.test", username = "filippo")
        val subConfig = ServerConfig("navi-1", "Home Navidrome", ProviderType.OPENSUBSONIC, "https://navi.test", username = "filippo")

        val progressEvents = mutableListOf<SyncProgress>()
        val jfProvider = JellyfinProvider(
            http = jfHttp,
            config = jfConfig,
            auth = ServerAuth.AccessToken("jf-tok", userId = "u-1", clientId = "dev-1"),
            pageSize = 1,
        )
        val subProvider = OpenSubsonicProvider(subsonicHttp, subConfig, ServerAuth.ApiKey("nds_test"))

        val trackingJf = object : MusicProvider by jfProvider {
            override suspend fun syncSnapshot(cursor: String?, onProgress: (SyncProgress) -> Unit): LibrarySnapshot =
                jfProvider.syncSnapshot(cursor) { progress ->
                    progressEvents += progress
                    onProgress(progress)
                }
        }

        val sync = LibrarySync(
            database = db,
            providers = { mapOf(jfConfig.id to trackingJf, subConfig.id to subProvider) },
            clockMs = { 100_000L },
        )
        sync.syncAll()

        assertEquals(SyncStatus.Synced(100_000L), sync.status.value["jf-1"])
        assertEquals(SyncStatus.Synced(100_000L), sync.status.value["navi-1"])
        assertTrue(progressEvents.size >= 3)
        assertEquals("2026-06-01T10:20:00Z", db.serverSyncCursor("jf-1"))

        // Daft Punk is merged across Jellyfin and OpenSubsonic by MusicBrainz ID.
        val unifiedArtists = repo.artists()
        val daftPunk = unifiedArtists.firstOrNull { it.name == "Daft Punk" }
        assertNotNull(daftPunk)
        assertEquals("mbid-daft", daftPunk.musicBrainzId)
        assertEquals(2, daftPunk.albumCount)

        val daftDetail = repo.unifiedArtistDetail(daftPunk.key)
        assertNotNull(daftDetail)
        assertEquals(setOf("Discovery", "Homework"), daftDetail.albums.map { it.name }.toSet())

        // Verify mapped Jellyfin song metadata (ticks->seconds, multi-artist, favourite, bitrate, sampling, MBID).
        val omt = repo.song(CanonicalId("jf-1", "jf-s1").encode())
        assertNotNull(omt)
        assertEquals(320, omt.duration)
        assertEquals(1, omt.track)
        assertEquals(1, omt.discNumber)
        assertEquals(2001, omt.year)
        assertEquals("Electronic", omt.genre)
        assertEquals(42, omt.playCount)
        assertNotNull(omt.starred)
        assertEquals("flac", omt.suffix)
        assertEquals(1411, omt.bitRate)
        assertEquals(44100, omt.samplingRate)
        assertEquals(16, omt.bitDepth)
        assertEquals(52_000_000L, omt.size)
        assertEquals("mbid-omt", omt.musicBrainzId)
        assertEquals(
            listOf(
                ArtistRef(CanonicalId("jf-1", "jf-ar1").encode(), "Daft Punk"),
                ArtistRef(CanonicalId("jf-1", "jf-ar2").encode(), "Romanthony"),
            ),
            omt.artists,
        )

        val aero = repo.song(CanonicalId("jf-1", "jf-s2").encode())
        assertNotNull(aero)
        assertEquals(212, aero.duration)
        assertEquals(2, aero.discNumber)
        assertEquals("jf-al1", aero.coverArt) // Inherited from album primary image.
        assertNull(aero.starred)

        // Playlist entries preserve server order.
        val pl = repo.playlistDetail(CanonicalId("jf-1", "jf-pl1").encode())
        assertNotNull(pl)
        assertEquals(listOf("Aerodynamic", "One More Time"), pl.entry.map { it.title })

        // Source filter and FTS5 search span both servers cleanly.
        assertEquals(listOf("Discovery", "Homework"), repo.albums(AlbumSort.ALPHABETICAL_BY_NAME).map { it.name })
        assertEquals(listOf("Discovery"), repo.albums(filter = SourceFilter(setOf("jf-1"))).map { it.name })
        assertEquals(setOf("One More Time", "Around the World"), repo.search("One").songs.map { it.title }.toSet() + repo.search("Around").songs.map { it.title }.toSet())

        // Second sync uses stored cursor via MinDateLastSaved and merges new track without losing existing ones.
        sync.syncServer("jf-1")
        assertTrue("2026-06-01T10:20:00Z" in minDateParams)
        assertEquals("2026-06-02T12:00:00Z", db.serverSyncCursor("jf-1"))
        val updatedAlbum = repo.albumDetail(CanonicalId("jf-1", "jf-al1").encode())
        assertNotNull(updatedAlbum)
        // Sorted by (discNumber, track): Disc 1 (#1, #3) then Disc 2 (#2).
        assertEquals(listOf("One More Time", "Encore", "Aerodynamic"), updatedAlbum.song.map { it.title })
    }

    @Test
    fun streamDownloadCoverUrlsAuthHeadersAndRedaction() {
        val http = HttpClient(MockEngine { respondError(HttpStatusCode.OK) })
        val jfConfig = ServerConfig(
            id = "jf-1",
            name = "JF",
            type = ProviderType.JELLYFIN,
            url = "https://jf.example.com",
            headers = mapOf("CF-Access-Client-Id" to "cf-123"),
        )
        val jf = JellyfinProvider(
            http = http,
            config = jfConfig,
            auth = ServerAuth.AccessToken("secret-jf-token", userId = "u-9", clientId = "dev-9"),
            deviceName = "StudioMac",
        )

        // Original universal stream URL (no token in query string, bitrate omitted).
        val origUrl = Url(jf.streamUrl("track-1"))
        assertEquals("/Audio/track-1/universal", origUrl.encodedPath)
        assertEquals("u-9", origUrl.parameters["UserId"])
        assertEquals("dev-9", origUrl.parameters["DeviceId"])
        assertEquals(JellyfinProvider.UNIVERSAL_CONTAINERS, origUrl.parameters["Container"])
        assertEquals("mp3", origUrl.parameters["TranscodingContainer"])
        assertEquals("http", origUrl.parameters["TranscodingProtocol"])
        assertNull(origUrl.parameters["MaxStreamingBitrate"])
        assertNull(origUrl.parameters["api_key"])
        assertFalse("secret-jf-token" in origUrl.toString())

        // Transcoded stream URL applies maxBitRate * 1000 and custom format.
        val transUrl = Url(jf.streamUrl("track-1", maxBitRate = 192, format = "opus"))
        assertEquals("opus", transUrl.parameters["TranscodingContainer"])
        assertEquals("192000", transUrl.parameters["MaxStreamingBitrate"])
        assertEquals("192000", transUrl.parameters["AudioBitRate"])

        // Offset stream URL for DLNA mid-song seek converts seconds -> 10_000_000 ticks.
        val offsetUrl = Url(jf.streamUrlFrom("track-1", offsetSeconds = 45, format = "mp3", maxBitRate = 320))
        assertEquals("/Audio/track-1/stream.mp3", offsetUrl.encodedPath)
        assertEquals("450000000", offsetUrl.parameters["StartTimeTicks"])
        assertEquals("320000", offsetUrl.parameters["AudioBitRate"])
        assertEquals("false", offsetUrl.parameters["Static"])

        // Download & cover URLs.
        assertEquals("https://jf.example.com/Items/track-1/Download", jf.downloadUrl("track-1"))
        val coverUrl = Url(jf.coverUrl("al-1", size = 500)!!)
        assertEquals("/Items/al-1/Images/Primary", coverUrl.encodedPath)
        assertEquals("500", coverUrl.parameters["maxWidth"])
        assertEquals("90", coverUrl.parameters["quality"])
        assertNull(jf.coverUrl(null))
        assertNull(jf.coverUrl(""))

        // Jellyfin headers vs Emby headers.
        val jfHeaders = jf.authHeaders()
        assertEquals("cf-123", jfHeaders["CF-Access-Client-Id"])
        assertTrue("""Token="secret-jf-token"""" in jfHeaders["Authorization"].orEmpty())
        assertNull(jfHeaders["X-Emby-Token"])

        val emby = JellyfinProvider(
            http = http,
            config = jfConfig.copy(type = ProviderType.EMBY),
            auth = ServerAuth.AccessToken("secret-emby-token", userId = "u-9", clientId = "dev-9"),
        )
        val embyHeaders = emby.authHeaders()
        assertEquals("secret-emby-token", embyHeaders["X-Emby-Token"])
        assertTrue("""Token="secret-emby-token"""" in embyHeaders["X-Emby-Authorization"].orEmpty())

        // Redact masks api_key=, X-Emby-Token, and MediaBrowser Token="...".
        assertEquals(
            "GET https://jf.test/Audio/1/stream?api_key=…&x=1 failed",
            redact("GET https://jf.test/Audio/1/stream?api_key=topsecret123&x=1 failed"),
        )
        assertEquals(
            "Header X-Emby-Token: … rejected",
            redact("Header X-Emby-Token: embysupersecret rejected"),
        )
        assertEquals(
            """MediaBrowser Client="Groove", Token="…"""",
            redact("""MediaBrowser Client="Groove", Token="jfsupersecret""""),
        )
        assertEquals(200, ticksToSeconds(2_000_000_000L))
        assertEquals(0, ticksToSeconds(null))
    }

    @Test
    fun lyricsStarredScrobbleSimilarArtistInfoTopSongsAndPlaylistCrud() = runBlocking {
        val calls = mutableListOf<Triple<HttpMethod, String, String>>()
        val http = HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                val query = request.url.encodedQuery
                val full = if (query.isEmpty()) path else "$path?$query"
                calls += Triple(request.method, full, bodyText(request))
                when {
                    path == "/Audio/s-synced/Lyrics" -> respond(
                        """{"Metadata":{"IsSynced":true},"Lyrics":[{"Text":"First line","Start":15000000},{"Text":"Second line","Start":32500000}]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Audio/s-plain/Lyrics" -> respond(
                        """{"Metadata":{"IsSynced":false},"Lyrics":[{"Text":""},{"Text":"Verse one"},{"Text":"Verse two"},{"Text":""}]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Audio/s-none/Lyrics" -> respondError(HttpStatusCode.NotFound)
                    path == "/Users/u-1/FavoriteItems/s-1" -> respond("{}", headers = jsonHeaders())
                    path == "/Sessions/Playing" || path == "/Sessions/Playing/Stopped" -> respond("", HttpStatusCode.NoContent)
                    path == "/Users/u-1/PlayedItems/s-1" -> respond("{}", headers = jsonHeaders())
                    path == "/Items/s-1/Similar" -> respond(
                        """{"TotalRecordCount":1,"Items":[{"Id":"s-sim-1","Name":"Digital Love","RunTimeTicks":2980000000}]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Users/u-1/Items/ar-1" -> respond(
                        """{"Id":"ar-1","Name":"Daft Punk","Overview":"French electronic duo.","ProviderIds":{"MusicBrainzArtist":"mbid-daft"},"ImageTags":{"Primary":"p1"}}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Artists/ar-1/Similar" -> respond(
                        """{"TotalRecordCount":1,"Items":[{"Id":"ar-2","Name":"Justice","ProviderIds":{"MusicBrainzArtist":"mbid-justice"}}]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Users/u-1/Items" && request.url.parameters["IncludeItemTypes"] == "MusicArtist" -> respond(
                        """{"TotalRecordCount":1,"Items":[{"Id":"ar-1","Name":"Daft Punk"}]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Users/u-1/Items" && request.url.parameters["ArtistIds"] == "ar-1" -> respond(
                        """{"TotalRecordCount":1,"Items":[{"Id":"s-top-1","Name":"Harder Better Faster Stronger","RunTimeTicks":2240000000}]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Playlists" && request.method == HttpMethod.Post -> respond(
                        """{"Id":"pl-new-1"}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Playlists/pl-new-1/Items" && request.method == HttpMethod.Post -> respond("", HttpStatusCode.NoContent)
                    path == "/Playlists/pl-new-1/Items" && request.method == HttpMethod.Get -> respond(
                        """{"TotalRecordCount":2,"Items":[
                            {"Id":"s-1","Name":"Track 1","PlaylistItemId":"pi-10"},
                            {"Id":"s-2","Name":"Track 2","PlaylistItemId":"pi-20"}
                        ]}""",
                        headers = jsonHeaders(),
                    )
                    path == "/Playlists/pl-new-1/Items" && request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                    path == "/Items/pl-new-1" && request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        )

        val provider = JellyfinProvider(
            http = http,
            config = ServerConfig("jf-1", "Home JF", ProviderType.JELLYFIN, "https://jf.test"),
            auth = ServerAuth.AccessToken("tok-1", userId = "u-1", clientId = "dev-1"),
        )

        // Capabilities.
        assertFalse(provider.capabilities.ratings)
        assertTrue(provider.capabilities.favourites)
        assertTrue(provider.capabilities.playlistWrite)
        assertTrue(provider.capabilities.lyrics)
        assertTrue(provider.capabilities.similarSongs)
        assertTrue(provider.capabilities.transcodeOffset)
        assertTrue(provider.capabilities.scrobble)
        assertTrue(provider.capabilities.localUrl)
        assertTrue(provider.capabilities.sidecar)

        // Synced lyrics (15_000_000 ticks -> 1500 ms) with canonical ID unwrapping.
        val synced = provider.lyrics(Song(id = CanonicalId("jf-1", "s-synced").encode(), title = "Synced"))
        assertNotNull(synced)
        assertTrue(synced.synced)
        assertEquals(listOf(1500L, 3250L), synced.lines.map { it.start })
        assertEquals(listOf("First line", "Second line"), synced.lines.map { it.value })

        // Plain lyrics trim leading/trailing blank lines.
        val plain = provider.lyrics(Song(id = "s-plain", title = "Plain"))
        assertNotNull(plain)
        assertFalse(plain.synced)
        assertEquals(listOf("Verse one", "Verse two"), plain.lines.map { it.value })

        // 404 lyrics return null cleanly.
        assertNull(provider.lyrics(Song(id = "s-none", title = "None")))

        // Favourites POST & DELETE.
        provider.setStarred("s-1", true)
        provider.setStarred("s-1", false)
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second == "/Users/u-1/FavoriteItems/s-1" })
        assertTrue(calls.any { it.first == HttpMethod.Delete && it.second == "/Users/u-1/FavoriteItems/s-1" })

        // Scrobble: now playing + finished submission.
        provider.scrobble("s-1", submission = false)
        provider.scrobble("s-1", submission = true, timeMs = 1_700_000_000_000L)
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second == "/Sessions/Playing" && "\"ItemId\":\"s-1\"" in it.third })
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second == "/Sessions/Playing/Stopped" && "\"ItemId\":\"s-1\"" in it.third })
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second.startsWith("/Users/u-1/PlayedItems/s-1?datePlayed=") })

        // Similar songs, artist info, top songs.
        val similar = provider.similarSongs("s-1", 5)
        assertEquals(listOf("Digital Love"), similar.map { it.title })

        val info = provider.artistInfo("ar-1")
        assertEquals("French electronic duo.", info.biography)
        assertEquals("mbid-daft", info.musicBrainzId)
        assertTrue(info.largeImageUrl.orEmpty().contains("/Items/ar-1/Images/Primary"))
        assertEquals(listOf("Justice"), info.similarArtist.map { it.name })

        val top = provider.topSongs("Daft Punk", 10)
        assertEquals(listOf("Harder Better Faster Stronger"), top.map { it.title })
        assertTrue(calls.any { it.first == HttpMethod.Get && "ArtistIds=ar-1" in it.second && "SortBy=PlayCount" in it.second })

        // Playlist CRUD.
        val plId = provider.makePlaylist("Workout", listOf("s-1", "s-2"))
        assertEquals("pl-new-1", plId)
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second == "/Playlists" && "\"Name\":\"Workout\"" in it.third })

        provider.addToPlaylist("pl-new-1", listOf("s-3"))
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second == "/Playlists/pl-new-1/Items?ids=s-3&userId=u-1" })

        provider.removeFromPlaylist("pl-new-1", listOf(1))
        assertTrue(calls.any { it.first == HttpMethod.Delete && it.second == "/Playlists/pl-new-1/Items?entryIds=pi-20" })

        provider.setPlaylistSongs("pl-new-1", listOf("s-9"))
        assertTrue(calls.any { it.first == HttpMethod.Delete && "entryIds=pi-10" in it.second })
        assertTrue(calls.any { it.first == HttpMethod.Post && it.second == "/Playlists/pl-new-1/Items?ids=s-9&userId=u-1" })

        provider.deletePlaylist("pl-new-1")
        assertTrue(calls.any { it.first == HttpMethod.Delete && it.second == "/Items/pl-new-1" })
    }

    @Test
    fun grooveCoreRegistersJellyfinAndEmbyFactoriesWithLocalUrlAndAuthenticateHelper() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = HttpClient(
            MockEngine { request ->
                when (request.url.encodedPath) {
                    "/Users/AuthenticateByName" -> respond(
                        """{"AccessToken":"core-tok-1","User":{"Id":"core-u1","Name":"filippo"}}""",
                        headers = jsonHeaders(),
                    )
                    "/System/Info" -> respond("""{"ProductName":"Jellyfin Server","Version":"10.10.6"}""", headers = jsonHeaders())
                    "/System/Info/Public" -> respond("""{"ProductName":"Jellyfin Server","Version":"10.10.6"}""", headers = jsonHeaders())
                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        )
        try {
            val core = GrooveCore(MemoryStore(), NoOpEngine(), "test", "TestDevice", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)

            val (config, auth) = core.authenticateJellyfin(
                type = ProviderType.JELLYFIN,
                serverUrl = "jf.example.com",
                username = "filippo",
                password = "pw",
            )
            assertEquals(ProviderType.JELLYFIN, config.type)
            assertEquals("https://jf.example.com", config.url)
            assertEquals("filippo", config.username)
            assertEquals(ServerAuth.AccessToken("core-tok-1", "core-u1", core.deviceId), auth)

            // Adding with a localUrl routes to localUrl when atHome() and falls back to public URL off home Wi-Fi.
            val withLocal = config.copy(localUrl = "http://192.168.1.50:8096")
            core.addServer(withLocal, auth)
            core.saveHomeWifi(listOf("HomeNet"))
            core.wifiChanged("HomeNet")
            assertEquals("http://192.168.1.50:8096", core.serverManager.provider(withLocal.id)?.baseUrl)

            core.wifiChanged("CoffeeShop")
            assertEquals("https://jf.example.com", core.serverManager.provider(withLocal.id)?.baseUrl)

            // Emby factory is registered too.
            val embyCfg = ServerConfig("emby-1", "Home Emby", ProviderType.EMBY, "https://emby.example.com")
            core.addServer(embyCfg, ServerAuth.AccessToken("emby-tok", "eu-1", core.deviceId))
            val embyProvider = core.serverManager.provider("emby-1")
            assertNotNull(embyProvider)
            assertEquals("emby-tok", embyProvider.authHeaders()["X-Emby-Token"])
        } finally {
            scope.cancel()
        }
    }
}
