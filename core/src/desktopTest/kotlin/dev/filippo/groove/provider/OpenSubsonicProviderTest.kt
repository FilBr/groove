package dev.filippo.groove.provider

import dev.filippo.groove.library.AlbumSort
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.LibraryRepository
import dev.filippo.groove.library.LibrarySync
import dev.filippo.groove.library.SourceFilter
import dev.filippo.groove.library.SyncStatus
import dev.filippo.groove.subsonic.Song
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OpenSubsonicProviderTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun requestParams(body: Any, urlParams: Parameters): Parameters =
        (body as? FormDataContent)?.formData ?: urlParams

    private fun mockSubsonicHttp(): HttpClient = HttpClient(
        MockEngine { request ->
            val endpoint = request.url.encodedPath.substringAfterLast('/')
            val params = requestParams(request.body, request.url.parameters)
            val json = when (endpoint) {
                "ping" -> """{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","serverVersion":"0.65.0"}}"""
                "getArtists" -> """{
                    "subsonic-response":{
                        "status":"ok",
                        "artists":{
                            "index":[
                                {"name":"A","artist":[{"id":"ar1","name":"Artist One","albumCount":2,"coverArt":"ar-cov-1","musicBrainzId":"mbid-ar1"}]},
                                {"name":"B","artist":[{"id":"ar2","name":"Artist Two","albumCount":1}]}
                            ]
                        }
                    }
                }"""
                "getAlbumList2" -> {
                    val offset = params["offset"]?.toIntOrNull() ?: 0
                    val albumsJson = when (offset) {
                        0 -> """[
                            {"id":"al1","name":"Alpha","artist":"Artist One","artistId":"ar1","songCount":2,"year":2020},
                            {"id":"al2","name":"Beta","artist":"Artist One","artistId":"ar1","songCount":1,"year":2022}
                        ]"""
                        2 -> """[
                            {"id":"al3","name":"Gamma","artist":"Artist Two","artistId":"ar2","songCount":1,"year":2024}
                        ]"""
                        else -> "[]"
                    }
                    """{"subsonic-response":{"status":"ok","albumList2":{"album":$albumsJson}}}"""
                }
                "getAlbum" -> when (params["id"]) {
                    "al1" -> """{"subsonic-response":{"status":"ok","album":{"id":"al1","name":"Alpha","artist":"Artist One","artistId":"ar1","year":2020,"song":[
                        {"id":"s1","title":"First Light","artist":"Artist One","artistId":"ar1","album":"Alpha","albumId":"al1","duration":200,"track":1},
                        {"id":"s2","title":"Second Dawn","artist":"Artist One","artistId":"ar1","album":"Alpha","albumId":"al1","duration":210,"track":2}
                    ]}}}"""
                    "al2" -> """{"subsonic-response":{"status":"ok","album":{"id":"al2","name":"Beta","artist":"Artist One","artistId":"ar1","year":2022,"song":[
                        {"id":"s3","title":"Bright Star","artist":"Artist One","artistId":"ar1","album":"Beta","albumId":"al2","duration":180,"track":1}
                    ]}}}"""
                    "al3" -> """{"subsonic-response":{"status":"ok","album":{"id":"al3","name":"Gamma","artist":"Artist Two","artistId":"ar2","year":2024,"song":[
                        {"id":"s4","title":"Final Echo","artist":"Artist Two","artistId":"ar2","album":"Gamma","albumId":"al3","duration":240,"track":1}
                    ]}}}"""
                    else -> """{"subsonic-response":{"status":"failed","error":{"code":70,"message":"Album not found"}}}"""
                }
                "getPlaylists" -> """{"subsonic-response":{"status":"ok","playlists":{"playlist":[
                    {"id":"pl1","name":"Favorites","songCount":2,"owner":"filippo"}
                ]}}}"""
                "getPlaylist" -> """{"subsonic-response":{"status":"ok","playlist":{"id":"pl1","name":"Favorites","entry":[
                    {"id":"s4","title":"Final Echo","artist":"Artist Two","artistId":"ar2","album":"Gamma","albumId":"al3","duration":240},
                    {"id":"s1","title":"First Light","artist":"Artist One","artistId":"ar1","album":"Alpha","albumId":"al1","duration":200}
                ]}}}"""
                "getLyricsBySongId" -> """{"subsonic-response":{"status":"ok","lyricsList":{"structuredLyrics":[
                    {"synced":true,"offset":0,"line":[{"start":1000,"value":"Hello world"}]}
                ]}}}"""
                "star", "unstar", "setRating", "scrobble" -> """{"subsonic-response":{"status":"ok"}}"""
                else -> """{"subsonic-response":{"status":"failed","error":{"code":0,"message":"Unknown endpoint $endpoint"}}}"""
            }
            respond(json, headers = jsonHeaders())
        },
    )

    @Test
    fun syncsPaginatedOpenSubsonicServerEndToEndIntoLibraryDatabase() = runBlocking {
        val config = ServerConfig(
            id = "navi-1",
            name = "Home Navidrome",
            type = ProviderType.OPENSUBSONIC,
            url = "https://navi.test",
            username = "filippo",
        )
        // Small pageSize=2 forces multi-page getAlbumList2 paging across 3 albums.
        val provider = OpenSubsonicProvider(
            http = mockSubsonicHttp(),
            config = config,
            auth = ServerAuth.ApiKey("nds_test_key"),
            pageSize = 2,
            concurrency = 2,
        )

        val sync = LibrarySync(db, providers = { mapOf(config.id to provider) }, clockMs = { 42_000L })
        sync.syncAll()

        assertEquals(SyncStatus.Synced(42_000L), sync.status.value["navi-1"])
        assertEquals(42_000L, db.serverLastSyncedMs("navi-1"))

        assertEquals(listOf("Alpha", "Beta", "Gamma"), repo.albums(AlbumSort.ALPHABETICAL_BY_NAME).map { it.name })
        assertEquals(2, repo.artists().size)

        val album1 = repo.albumDetail(CanonicalId("navi-1", "al1").encode())
        assertNotNull(album1)
        assertEquals(listOf("First Light", "Second Dawn"), album1.song.map { it.title })

        val pl1 = repo.playlistDetail(CanonicalId("navi-1", "pl1").encode())
        assertNotNull(pl1)
        assertEquals(listOf("Final Echo", "First Light"), pl1.entry.map { it.title })

        // FTS5 search finds synced songs right away.
        assertEquals(listOf("Bright Star"), repo.search("Bright").songs.map { it.title })

        // Provider helper URLs and lyrics work with canonical song IDs too.
        assertTrue(provider.streamUrl("s1").contains("id=s1"))
        assertTrue(provider.streamUrlFrom("s1", 30).contains("timeOffset=30"))
        assertTrue(provider.downloadUrl("s1").contains("format=raw"))
        assertTrue(provider.coverUrl("ar-cov-1", 500)!!.contains("size=500"))

        val canonicalSong = repo.song(CanonicalId("navi-1", "s1").encode())!!
        val lyrics = provider.lyrics(canonicalSong)
        assertNotNull(lyrics)
        assertTrue(lyrics.synced)
        assertEquals("Hello world", lyrics.lines.single().value)
    }

    @Test
    fun failedSyncIsolatesErrorAndPreservesExistingLibraryData() = runBlocking {
        val goodConfig = ServerConfig("good", "Good", ProviderType.OPENSUBSONIC, "https://good.test", username = "u")
        val badConfig = ServerConfig("bad", "Bad", ProviderType.OPENSUBSONIC, "https://bad.test", username = "u")

        val goodProvider = OpenSubsonicProvider(mockSubsonicHttp(), goodConfig, ServerAuth.ApiKey("nds_good"), pageSize = 2)
        val failingHttp = HttpClient(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) })
        val badProvider = OpenSubsonicProvider(failingHttp, badConfig, ServerAuth.ApiKey("nds_bad"))

        // Seed initial data for "bad" so we can verify failed sync does not wipe it.
        db.upsertServer(badConfig)
        db.replaceServerLibrary(
            "bad",
            LibrarySnapshot(songs = listOf(Song("keep-1", "Survivor"))),
            syncedAtMs = 10_000L,
        )

        val sync = LibrarySync(
            database = db,
            providers = { mapOf("good" to goodProvider, "bad" to badProvider) },
            clockMs = { 50_000L },
        )
        sync.syncAll()

        assertEquals(SyncStatus.Synced(50_000L), sync.status.value["good"])
        assertIs<SyncStatus.Failed>(sync.status.value["bad"])

        // Good server synced; bad server's previous track stayed intact.
        assertEquals(3, repo.albums(filter = SourceFilter(setOf("good"))).size)
        assertEquals("Survivor", repo.song(CanonicalId("bad", "keep-1").encode())?.title)
    }

    @Test
    fun syncSerializesSameServerAndParallelizesDifferentServers() = runBlocking {
        var inFlightA = 0
        var maxInFlightA = 0
        val bothRunning = CompletableDeferred<Unit>()
        var activeDifferent = 0

        fun fakeProvider(id: String, onEnter: suspend () -> Unit): MusicProvider {
            val cfg = ServerConfig(id, id, ProviderType.OPENSUBSONIC, "https://$id.test")
            val delegate = OpenSubsonicProvider(mockSubsonicHttp(), cfg, ServerAuth.ApiKey("nds_$id"))
            return object : MusicProvider by delegate {
                override suspend fun syncSnapshot(cursor: String?, onProgress: (SyncProgress) -> Unit): LibrarySnapshot {
                    onEnter()
                    return LibrarySnapshot(songs = listOf(Song("s-$id", "Track $id")))
                }
            }
        }

        val providerA = fakeProvider("a") {
            inFlightA++
            if (inFlightA > maxInFlightA) maxInFlightA = inFlightA
            activeDifferent++
            if (activeDifferent >= 2) bothRunning.complete(Unit)
            delay(50)
            activeDifferent--
            inFlightA--
        }
        val providerB = fakeProvider("b") {
            activeDifferent++
            if (activeDifferent >= 2) bothRunning.complete(Unit)
            delay(50)
            activeDifferent--
        }

        val sync = LibrarySync(db, providers = { mapOf("a" to providerA, "b" to providerB) })

        // Two overlapping syncs on "a" plus one on "b".
        listOf(
            async { sync.syncServer("a") },
            async { sync.syncServer("a") },
            async { sync.syncServer("b") },
        ).awaitAll()

        assertEquals(1, maxInFlightA, "Concurrent syncs for the same server must serialize")
        assertTrue(bothRunning.isCompleted, "Syncs for different servers must run concurrently")
    }
}
