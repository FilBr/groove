package dev.filippo.groove.provider

import dev.filippo.groove.library.AlbumSort
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.LibraryRepository
import dev.filippo.groove.library.LibrarySync
import dev.filippo.groove.library.SourceFilter
import dev.filippo.groove.library.SyncStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.content.TextContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LmsProviderTest {
    private val db = LibraryDatabase.inMemory()
    private val repo = LibraryRepository(db)
    private val json = Json { ignoreUnknownKeys = true }

    @AfterTest
    fun tearDown() {
        db.close()
    }

    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun syncsLmsLibraryIntoDatabaseAndMergesWithOpenSubsonic() = runBlocking {
        val seenAuthHeaders = mutableListOf<String?>()
        val seenCommands = mutableListOf<List<String>>()

        val lmsHttp = HttpClient(
            MockEngine { request ->
                assertEquals("/jsonrpc.js", request.url.encodedPath)
                seenAuthHeaders += request.headers[HttpHeaders.Authorization]
                val body = (request.body as TextContent).text
                val root = json.parseToJsonElement(body).jsonObject
                val cmd = root["params"]!!.jsonArray[1].jsonArray.map { it.jsonPrimitive.content }
                seenCommands += cmd

                val result = when {
                    cmd.firstOrNull() == "serverstatus" -> """{"version":"9.0.2","player count":1}"""
                    cmd.firstOrNull() == "artists" -> """{
                        "artists_loop":[
                            {"id":10,"artist":"Radiohead"},
                            {"id":11,"artist":"Portishead"}
                        ]
                    }"""
                    cmd.firstOrNull() == "albums" -> """{
                        "albums_loop":[
                            {"id":100,"album":"In Rainbows","artist":"Radiohead","artist_id":10,"year":2007,"artwork_track_id":"501"},
                            {"id":101,"album":"Dummy","artist":"Portishead","artist_id":11,"year":1994,"coverid":"c-dummy"}
                        ]
                    }"""
                    cmd.firstOrNull() == "titles" -> """{
                        "titles_loop":[
                            {
                                "id":501,"title":"15 Step","artist":"Radiohead","artist_id":10,
                                "album":"In Rainbows","album_id":100,"artwork_track_id":"501",
                                "duration":237.4,"tracknum":1,"disc":1,"year":2007,"genres":"Alternative, Rock",
                                "type":"flc","bitrate":"980kbps VBR","samplerate":44100,"samplesize":16,"filesize":29000000
                            },
                            {
                                "id":502,"title":"Mysterons","artist":"Portishead","artist_id":11,
                                "album":"Dummy","album_id":101,"coverid":"c-dummy",
                                "duration":302.0,"tracknum":1,"disc":1,"year":1994,"genre":"Trip-Hop",
                                "type":"mp3","bitrate":"320kbps CBR","samplerate":44100
                            }
                        ]
                    }"""
                    cmd.firstOrNull() == "playlists" && cmd.getOrNull(1) == "tracks" -> """{
                        "playlisttracks_loop":[
                            {"id":502,"title":"Mysterons","artwork_track_id":"c-dummy"},
                            {"id":501,"title":"15 Step","artwork_track_id":"501"}
                        ]
                    }"""
                    cmd.firstOrNull() == "playlists" && cmd.getOrNull(1) == "new" -> """{"playlist_id":"900"}"""
                    cmd.firstOrNull() == "playlists" && cmd.getOrNull(1) == "edit" -> """{}"""
                    cmd.firstOrNull() == "playlists" && cmd.getOrNull(1) == "delete" -> """{}"""
                    cmd.firstOrNull() == "playlists" -> """{
                        "playlists_loop":[{"id":77,"playlist":"Late Night"}]
                    }"""
                    else -> """{}"""
                }
                respond("""{"id":1,"method":"slim.request","result":$result}""", headers = jsonHeaders())
            },
        )

        val subsonicHttp = HttpClient(
            MockEngine { request ->
                val endpoint = request.url.encodedPath.substringAfterLast('/')
                val payload = when (endpoint) {
                    "getArtists" -> """{"subsonic-response":{"status":"ok","artists":{"index":[{"name":"R","artist":[{"id":"ar-r","name":"Radiohead","albumCount":1}]}]}}}"""
                    "getAlbumList2" -> """{"subsonic-response":{"status":"ok","albumList2":{"album":[{"id":"al-ok","name":"OK Computer","artist":"Radiohead","artistId":"ar-r","songCount":1,"year":1997}]}}}"""
                    "getAlbum" -> """{"subsonic-response":{"status":"ok","album":{"id":"al-ok","name":"OK Computer","artist":"Radiohead","artistId":"ar-r","year":1997,"song":[{"id":"s-ok","title":"Airbag","artist":"Radiohead","artistId":"ar-r","album":"OK Computer","albumId":"al-ok","duration":284,"track":1}]}}}"""
                    "getPlaylists" -> """{"subsonic-response":{"status":"ok","playlists":{"playlist":[]}}}"""
                    else -> """{"subsonic-response":{"status":"ok"}}"""
                }
                respond(payload, headers = jsonHeaders())
            },
        )

        val lmsConfig = ServerConfig("lms-1", "Living Room Lyrion", ProviderType.LMS, "http://lms.local:9000", username = "admin")
        val subConfig = ServerConfig("sub-1", "Home Navidrome", ProviderType.OPENSUBSONIC, "https://navi.local", username = "filippo")

        val lmsProvider = LmsProvider(lmsHttp, lmsConfig, ServerAuth.Basic("admin", "secret"))
        val subProvider = OpenSubsonicProvider(subsonicHttp, subConfig, ServerAuth.ApiKey("nds_test"))

        lmsProvider.ping()
        assertEquals("Lyrion 9.0.2", lmsProvider.serverVersion())
        assertTrue(lmsProvider.authHeaders()[HttpHeaders.Authorization]!!.startsWith("Basic "))
        assertTrue(seenAuthHeaders.all { it == lmsProvider.authHeaders()[HttpHeaders.Authorization] })

        val sync = LibrarySync(
            database = db,
            providers = { mapOf(lmsConfig.id to lmsProvider, subConfig.id to subProvider) },
            clockMs = { 99_000L },
        )
        sync.syncAll()

        assertEquals(SyncStatus.Synced(99_000L), sync.status.value["lms-1"])
        assertEquals(SyncStatus.Synced(99_000L), sync.status.value["sub-1"])

        // Radiohead merges across LMS and OpenSubsonic with albums from both sources.
        val artists = repo.artists()
        assertEquals(listOf("Portishead", "Radiohead"), artists.map { it.name })
        val unifiedRadiohead = repo.unifiedArtistDetail(artists.last().key)
        assertNotNull(unifiedRadiohead)
        assertEquals(listOf("In Rainbows", "OK Computer"), unifiedRadiohead.albums.map { it.name })

        // Verify track metadata parsed from LMS tags.
        val step = repo.song(CanonicalId("lms-1", "501").encode())
        assertNotNull(step)
        assertEquals("15 Step", step.title)
        assertEquals(237, step.duration)
        assertEquals(1, step.track)
        assertEquals(1, step.discNumber)
        assertEquals(2007, step.year)
        assertEquals("Alternative", step.genre)
        assertEquals("flac", step.suffix)
        assertEquals(980, step.bitRate)
        assertEquals(44100, step.samplingRate)
        assertEquals(16, step.bitDepth)

        // Verify playlist sync.
        val pl = repo.playlistDetail(CanonicalId("lms-1", "77").encode())
        assertNotNull(pl)
        assertEquals(listOf("Mysterons", "15 Step"), pl.entry.map { it.title })

        // Verify URLs and capabilities.
        assertEquals("http://lms.local:9000/music/501/download", lmsProvider.streamUrl("501"))
        assertEquals("http://lms.local:9000/music/501/download", lmsProvider.downloadUrl("501"))
        assertEquals("http://lms.local:9000/music/501/cover_300x300_o.jpg", lmsProvider.coverUrl("501", 300))
        assertNull(lmsProvider.streamUrlFrom("501", 30))
        assertTrue(lmsProvider.capabilities.playlistWrite)
        assertTrue(lmsProvider.capabilities.localUrl)

        // Verify playlist write RPCs.
        val newId = lmsProvider.makePlaylist("Roadtrip", listOf("501", "502"))
        assertEquals("900", newId)
        lmsProvider.removeFromPlaylist("900", listOf(0, 1))
        lmsProvider.deletePlaylist("900")
        assertTrue(seenCommands.any { it == listOf("playlists", "new", "name:Roadtrip") })
        assertTrue(seenCommands.any { it == listOf("playlists", "edit", "cmd:add", "playlist_id:900", "track_id:501") })
        assertTrue(seenCommands.any { it == listOf("playlists", "edit", "cmd:delete", "playlist_id:900", "index:1") })
        assertTrue(seenCommands.any { it == listOf("playlists", "delete", "playlist_id:900") })

        // Source filter scopes cleanly to LMS alone.
        assertEquals(
            listOf("Dummy", "In Rainbows"),
            repo.albums(AlbumSort.ALPHABETICAL_BY_NAME, SourceFilter(setOf("lms-1"))).map { it.name },
        )
    }
}
