package dev.filippo.groove.car

import com.sun.net.httpserver.HttpServer
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.subsonic.AlbumDetail
import dev.filippo.groove.subsonic.PlaylistDetail
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CarLibraryTest {
    private class MemoryStore(vararg entries: Pair<String, String>) : KeyValueStore {
        val map = ConcurrentHashMap<String, String>().apply { putAll(entries) }
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private class FakeEngine : AudioEngine {
        private var listener: EngineListener? = null
        var items: List<EngineItem> = emptyList()
        var index: Int = -1
        var playing: Boolean = false

        override fun setListener(listener: EngineListener) {
            this.listener = listener
        }

        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items
            this.index = startIndex
            this.playing = playWhenReady
            emit()
        }

        override fun play() {
            playing = true
            emit()
        }

        override fun pause() {
            playing = false
            emit()
        }

        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {
            this.index = index
            emit()
        }

        override fun addItems(items: List<EngineItem>) {
            this.items = this.items + items
        }

        override fun replaceQueue(items: List<EngineItem>, index: Int) {
            this.items = items
            this.index = index
            emit()
        }

        override fun setRepeat(mode: Int) {}

        private fun emit() {
            val dur = items.getOrNull(index)?.durationMs ?: 0L
            listener?.onStateChanged(EngineState(index, 0L, dur, playing, false))
        }
    }

    private class MockSubsonicServer {
        val requests = CopyOnWriteArrayList<String>()
        val starredCalls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/rest/") { exchange ->
                val endpoint = exchange.requestURI.path.removePrefix("/rest/")
                val bodyText = exchange.requestBody.readBytes().decodeToString()
                val query = exchange.requestURI.rawQuery.orEmpty()
                val params = parseParams(if (bodyText.isNotBlank()) bodyText else query)
                requests += endpoint
                if (endpoint == "stream") {
                    val audio = ByteArray(128) { 0x42 }
                    exchange.responseHeaders.add("Content-Type", "audio/mpeg")
                    exchange.sendResponseHeaders(200, audio.size.toLong())
                    exchange.responseBody.use { it.write(audio) }
                    return@createContext
                }
                if (endpoint == "getCoverArt") {
                    val img = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
                    exchange.responseHeaders.add("Content-Type", "image/jpeg")
                    exchange.sendResponseHeaders(200, img.size.toLong())
                    exchange.responseBody.use { it.write(img) }
                    return@createContext
                }
                val json = handle(endpoint, params)
                val bytes = json.encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun stop() = server.stop(0)

        private fun parseParams(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            return raw.split('&').mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }.toMap()
        }

        private fun handle(endpoint: String, params: Map<String, String>): String = when (endpoint) {
            "ping" -> ok("")
            "getAlbumList2" -> when (params["type"]) {
                "recent" -> ok(""","albumList2":{"album":[$ALBUM_1_JSON]}""")
                "newest" -> ok(""","albumList2":{"album":[$ALBUM_2_JSON]}""")
                "frequent" -> ok(""","albumList2":{"album":[$ALBUM_1_JSON,$ALBUM_2_JSON]}""")
                else -> ok(""","albumList2":{"album":[$ALBUM_1_JSON,$ALBUM_2_JSON]}""")
            }
            "getAlbum" -> when (params["id"]) {
                "al-1" -> ok(""","album":{"id":"al-1","name":"Discovery","artist":"Daft Punk","artistId":"ar-1","coverArt":"cov-al-1","song":[$SONG_1_JSON,$SONG_2_JSON]}""")
                "al-2" -> ok(""","album":{"id":"al-2","name":"Homework","artist":"Daft Punk","artistId":"ar-1","coverArt":"cov-al-2","song":[$SONG_3_JSON]}""")
                else -> errorJson("Album not found")
            }
            "getPlaylists" -> ok(""","playlists":{"playlist":[$PLAYLIST_1_JSON]}""")
            "getPlaylist" -> when (params["id"]) {
                "pl-1" -> ok(""","playlist":{"id":"pl-1","name":"Road Trip","coverArt":"cov-pl-1","entry":[$SONG_2_JSON,$SONG_3_JSON]}""")
                else -> errorJson("Playlist not found")
            }
            "getArtists" -> ok(""","artists":{"index":[{"name":"D","artist":[$ARTIST_1_JSON]}]}""")
            "getArtist" -> when (params["id"]) {
                "ar-1" -> ok(""","artist":{"id":"ar-1","name":"Daft Punk","coverArt":"cov-ar-1","albumCount":2,"album":[$ALBUM_1_JSON,$ALBUM_2_JSON]}""")
                else -> errorJson("Artist not found")
            }
            "getTopSongs" -> ok(""","topSongs":{"song":[$SONG_1_JSON,$SONG_3_JSON]}""")
            "getSong" -> when (params["id"]) {
                "s-1" -> ok(""","song":$SONG_1_JSON""")
                "s-2" -> ok(""","song":$SONG_2_JSON""")
                "s-3" -> ok(""","song":$SONG_3_JSON""")
                else -> errorJson("Song not found")
            }
            "getRandomSongs" -> ok(""","randomSongs":{"song":[$SONG_3_JSON,$SONG_1_JSON,$SONG_2_JSON]}""")
            "search3" -> {
                val q = params["query"].orEmpty().lowercase()
                val artists = if ("daft" in q) listOf(ARTIST_1_JSON) else emptyList()
                val albums = listOfNotNull(
                    ALBUM_1_JSON.takeIf { "discovery" in q || "daft" in q },
                    ALBUM_2_JSON.takeIf { "homework" in q || "daft" in q },
                )
                val songs = listOfNotNull(
                    SONG_1_JSON.takeIf { "one more" in q || "daft" in q || "discovery" in q },
                    SONG_2_JSON.takeIf { "aerodynamic" in q || "daft" in q || "discovery" in q },
                    SONG_3_JSON.takeIf { "around" in q || "daft" in q || "homework" in q },
                )
                ok(""","searchResult3":{"artist":[${artists.joinToString(",")}],"album":[${albums.joinToString(",")}],"song":[${songs.joinToString(",")}] }""")
            }
            "star" -> {
                params["id"]?.let { starredCalls += it to true }
                ok("")
            }
            "unstar" -> {
                params["id"]?.let { starredCalls += it to false }
                ok("")
            }
            else -> ok("")
        }

        private fun ok(extra: String) = """{"subsonic-response":{"status":"ok","version":"1.16.1"$extra}}"""
        private fun errorJson(msg: String) = """{"subsonic-response":{"status":"failed","version":"1.16.1","error":{"code":70,"message":"$msg"}}}"""
    }

    private fun withTestCore(server: MockSubsonicServer, block: suspend (GrooveCore, FakeEngine) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("groove-car-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        val store = MemoryStore(
            "server" to server.baseUrl,
            "username" to "tester",
            "token" to "tok",
            "salt" to "salt",
            "setupDone" to "1",
        )
        val core = GrooveCore(store, engine, "test", "CarTest", scope)
        core.downloads.enable(dir.path)
        try {
            block(core, engine)
        } finally {
            scope.cancel()
            core.http.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun nodeIdEncodeAndParseRoundTripsSpecialCharacters() {
        val trickyIds = listOf(
            "simple-123",
            "id:with:colons",
            "path/with/slashes?query=1&two=2",
            "spaces and %20 percent signs #hash",
            "unicode-café-🎵",
            "",
        )
        val staticNodes = listOf(
            CarNodeId.Root,
            CarNodeId.HomeTab,
            CarNodeId.LibraryTab,
            CarNodeId.DownloadsTab,
            CarNodeId.Playlists,
            CarNodeId.Albums,
            CarNodeId.Artists,
            CarNodeId.DownloadedAlbums,
            CarNodeId.DownloadedPlaylists,
            CarNodeId.CachedSongs,
            CarNodeId.ShuffleAll,
        ) + CarShelf.entries.map { CarNodeId.Shelf(it) }

        val dynamicNodes = trickyIds.flatMap { id ->
            val albumParent = CarNodeId.Album(id).encode()
            listOf(
                CarNodeId.Album(id),
                CarNodeId.Playlist(id),
                CarNodeId.Artist(id),
                CarNodeId.DiscoverMix(id),
                CarNodeId.Song(id, null),
                CarNodeId.Song(id, albumParent),
            )
        }

        val encodedSet = mutableSetOf<String>()
        for (node in staticNodes + dynamicNodes) {
            val encoded = node.encode()
            assertTrue(encodedSet.add(encoded), "Collision for $node -> $encoded")
            assertEquals(node, CarNodeId.parse(encoded), "Round-trip failed for $node ($encoded)")
        }

        // Malformed inputs must fail cleanly without throwing.
        listOf("", "unknown:1", "tab:bogus", "shelf:NOPE", "album:a:b", "song:a:b:c", "album:%ZZ", "album:%2", "root:extra").forEach { raw ->
            assertNull(CarNodeId.parse(raw), "Expected null for invalid node id: $raw")
        }
    }

    @Test
    fun onlineBrowseTreeServesRootHomeLibraryAndDownloads() {
        val server = MockSubsonicServer()
        try {
            withTestCore(server) { core, _ ->
                val car = core.carLibrary

                val rootTabs = car.children(CarNodeId.Root)
                assertEquals(
                    listOf(CarNodeId.HomeTab, CarNodeId.Playlists, CarNodeId.LibraryTab, CarNodeId.DownloadsTab),
                    rootTabs.map { it.id },
                )
                assertTrue(rootTabs.all { it.browsable && !it.playable })

                val home = car.children(CarNodeId.HomeTab)
                assertTrue(home.any { it.groupTitle == "Recently played" && it.id == CarNodeId.Album("al-1") })
                assertTrue(home.any { it.groupTitle == "Recently added" && it.id == CarNodeId.Album("al-2") })
                assertTrue(home.any { it.groupTitle == "Most played" && it.id == CarNodeId.Album("al-1") })
                assertTrue(home.any { it.groupTitle == "Quick play" && it.id == CarNodeId.ShuffleAll })

                val recent = car.children(CarNodeId.Shelf(CarShelf.RECENTLY_PLAYED))
                assertEquals(listOf(CarNodeId.Album("al-1")), recent.map { it.id })
                assertEquals("Discovery", recent.first().title)

                val newest = car.children(CarNodeId.Shelf(CarShelf.RECENTLY_ADDED))
                assertEquals(listOf(CarNodeId.Album("al-2")), newest.map { it.id })

                val frequent = car.children(CarNodeId.Shelf(CarShelf.MOST_PLAYED))
                assertEquals(listOf(CarNodeId.Album("al-1"), CarNodeId.Album("al-2")), frequent.map { it.id })

                val library = car.children(CarNodeId.LibraryTab)
                assertEquals(
                    listOf(CarNodeId.Albums, CarNodeId.Artists, CarNodeId.Playlists, CarNodeId.ShuffleAll),
                    library.map { it.id },
                )

                val playlists = car.children(CarNodeId.Playlists)
                assertEquals(listOf(CarNodeId.Playlist("pl-1")), playlists.map { it.id })
                assertEquals("Road Trip", playlists.first().title)
                assertTrue(playlists.first().browsable && !playlists.first().playable)

                val playlistChildren = car.children(CarNodeId.Playlist("pl-1"))
                val playlistTracks = playlistChildren.mapNotNull { it.id as? CarNodeId.Song }
                assertEquals(listOf("s-2", "s-3"), playlistTracks.map { it.id })
                assertTrue(playlistTracks.all { it.parentId == CarNodeId.Playlist("pl-1").encode() })
                assertTrue(playlistChildren.first().id is CarNodeId.PlayCollection)

                val albums = car.children(CarNodeId.Albums)
                assertEquals(listOf(CarNodeId.Album("al-1"), CarNodeId.Album("al-2")), albums.map { it.id })
                assertTrue(albums.all { it.browsable && !it.playable })

                val albumChildren = car.children(CarNodeId.Album("al-1"))
                val albumTracks = albumChildren.mapNotNull { it.id as? CarNodeId.Song }
                assertEquals(listOf("s-1", "s-2"), albumTracks.map { it.id })
                assertTrue(albumChildren.first().id is CarNodeId.PlayCollection)

                val artists = car.children(CarNodeId.Artists)
                assertEquals(listOf(CarNodeId.Artist("ar-1")), artists.map { it.id })
                assertTrue(artists.all { it.browsable && !it.playable })

                val artistChildren = car.children(CarNodeId.Artist("ar-1"))
                val artistAlbums = artistChildren.mapNotNull { it.id as? CarNodeId.Album }
                assertEquals(listOf(CarNodeId.Album("al-1"), CarNodeId.Album("al-2")), artistAlbums)
                assertTrue(artistChildren.first().id is CarNodeId.PlayCollection)

                val downloads = car.children(CarNodeId.DownloadsTab)
                assertEquals(listOf(CarNodeId.DownloadedAlbums), downloads.map { it.id })
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun offlineBrowseTreeReturnsDownloadsWithoutHittingNetwork() {
        val server = MockSubsonicServer()
        try {
            withTestCore(server) { core, _ ->
                val song1 = Song("s-1", "One More Time", "Daft Punk", "Discovery", "al-1", "cov-al-1", 320, 1, artistId = "ar-1")
                val song2 = Song("s-2", "Aerodynamic", "Daft Punk", "Discovery", "al-1", "cov-al-1", 212, 2, artistId = "ar-1")
                val song3 = Song("s-3", "Around the World", "Daft Punk", "Homework", "al-2", "cov-al-2", 429, 1, artistId = "ar-1")
                core.downloads.saveAlbum(AlbumDetail("al-1", "Discovery", "Daft Punk", "ar-1", "cov-al-1", song = listOf(song1, song2)))
                core.downloads.savePlaylist(PlaylistDetail("pl-1", "Road Trip", "cov-pl-1", entry = listOf(song2, song3)))
                withTimeout(10_000) {
                    core.downloads.state.first { s ->
                        s.hasSong("s-1") && s.hasSong("s-2") && s.hasSong("s-3") && s.active.isEmpty()
                    }
                }

                core.setOfflineOnly(true)
                withTimeout(5_000) { core.offline.first { it } }
                // Let any in-flight cover fetch from saveAlbum/savePlaylist settle before asserting offline silence.
                kotlinx.coroutines.delay(150)
                server.requests.clear()

                val car = core.carLibrary
                val rootTabs = car.children(CarNodeId.Root)
                assertEquals(listOf(CarNodeId.DownloadsTab, CarNodeId.LibraryTab), rootTabs.map { it.id })

                val dlAlbums = car.children(CarNodeId.DownloadedAlbums)
                assertTrue(dlAlbums.any { it.id == CarNodeId.Album("al-1") })

                val dlPlaylists = car.children(CarNodeId.DownloadedPlaylists)
                assertEquals(listOf(CarNodeId.Playlist("pl-1")), dlPlaylists.map { it.id })

                val libAlbums = car.children(CarNodeId.Albums)
                assertTrue(libAlbums.any { it.id == CarNodeId.Album("al-1") })

                val libPlaylists = car.children(CarNodeId.Playlists)
                assertEquals(listOf(CarNodeId.Playlist("pl-1")), libPlaylists.map { it.id })

                val libArtists = car.children(CarNodeId.Artists)
                assertEquals(listOf(CarNodeId.Artist("ar-1")), libArtists.map { it.id })

                val tracks = car.children(CarNodeId.Album("al-1")).mapNotNull { it.id as? CarNodeId.Song }
                assertEquals(listOf("s-1", "s-2"), tracks.map { it.id })

                val plTracks = car.children(CarNodeId.Playlist("pl-1")).mapNotNull { it.id as? CarNodeId.Song }
                assertEquals(listOf("s-2", "s-3"), plTracks.map { it.id })

                assertTrue(server.requests.isEmpty(), "Expected zero network calls offline, got: ${server.requests}")
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun searchWorksOnlineAndOffline() {
        val server = MockSubsonicServer()
        try {
            withTestCore(server) { core, _ ->
                val car = core.carLibrary

                val onlineSong = car.search("One More Time")
                assertTrue(onlineSong.isNotEmpty())
                assertEquals(CarNodeId.Song("s-1", null), onlineSong.first().id)

                val onlinePlaylist = car.search("Road Trip")
                assertEquals(CarNodeId.Playlist("pl-1"), onlinePlaylist.firstOrNull()?.id)

                val onlineArtist = car.search("Daft Punk")
                assertEquals(CarNodeId.Artist("ar-1"), onlineArtist.firstOrNull()?.id)

                // Save an album and playlist, switch offline, and verify search stays purely local.
                val song1 = Song("s-1", "One More Time", "Daft Punk", "Discovery", "al-1", "cov-al-1", 320, 1, artistId = "ar-1")
                val song2 = Song("s-2", "Aerodynamic", "Daft Punk", "Discovery", "al-1", "cov-al-1", 212, 2, artistId = "ar-1")
                core.downloads.saveAlbum(AlbumDetail("al-1", "Discovery", "Daft Punk", "ar-1", "cov-al-1", song = listOf(song1, song2)))
                core.downloads.savePlaylist(PlaylistDetail("pl-1", "Road Trip", "cov-pl-1", entry = listOf(song2)))
                withTimeout(10_000) { core.downloads.state.first { s -> s.hasSong("s-1") && s.hasSong("s-2") } }

                core.setOfflineOnly(true)
                withTimeout(5_000) { core.offline.first { it } }
                server.requests.clear()

                val offlineSong = car.search("Aerodynamic")
                assertEquals(CarNodeId.Song("s-2", null), offlineSong.firstOrNull()?.id)

                val offlineAlbum = car.search("Discovery")
                assertEquals(CarNodeId.Album("al-1"), offlineAlbum.firstOrNull()?.id)

                val offlinePlaylist = car.search("Road Trip")
                assertEquals(CarNodeId.Playlist("pl-1"), offlinePlaylist.firstOrNull()?.id)

                assertTrue(server.requests.isEmpty(), "Expected zero network calls during offline search, got: ${server.requests}")
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun playLoadsAlbumPlaylistSongContextShuffleAllAndTogglesStar() {
        val server = MockSubsonicServer()
        try {
            withTestCore(server) { core, _ ->
                val car = core.carLibrary

                assertTrue(car.play(CarNodeId.Album("al-1")))
                val albumState = withTimeout(5_000) {
                    core.player.state.first { it.queue.map { s -> s.id } == listOf("s-1", "s-2") && it.index == 0 && it.playing }
                }
                assertEquals(0, albumState.index)
                assertEquals("s-1", albumState.current?.id)

                assertTrue(car.play(CarNodeId.Playlist("pl-1")))
                val plState = withTimeout(5_000) {
                    core.player.state.first { it.queue.map { s -> s.id } == listOf("s-2", "s-3") && it.index == 0 && it.playing }
                }
                assertEquals(0, plState.index)

                // Playing a song with album parent context loads the album starting at that track.
                assertTrue(car.play(CarNodeId.Song("s-2", CarNodeId.Album("al-1").encode())))
                val ctxState = withTimeout(5_000) {
                    core.player.state.first { it.queue.map { s -> s.id } == listOf("s-1", "s-2") && it.index == 1 && it.playing }
                }
                assertEquals("s-2", ctxState.current?.id)

                // Playing a standalone song loads just that track.
                assertTrue(car.play(CarNodeId.Song("s-3", null)))
                val singleState = withTimeout(5_000) {
                    core.player.state.first { it.queue.map { s -> s.id } == listOf("s-3") && it.index == 0 && it.playing }
                }
                assertEquals("s-3", singleState.current?.id)

                // Toggle star on currently playing track calls star then unstar.
                val current = withTimeout(5_000) { core.nowPlaying.first { it.current?.id == "s-3" }.current }
                assertNotNull(current)
                assertFalse(car.isStarred(current))
                assertTrue(car.toggleStarCurrent())
                assertTrue(car.isStarred(current))
                assertTrue(car.toggleStarCurrent())
                assertFalse(car.isStarred(current))
                assertEquals(listOf("s-3" to true, "s-3" to false), server.starredCalls.toList())

                // ShuffleAll loads random songs and enables shuffle mode.
                assertTrue(car.play(CarNodeId.ShuffleAll))
                val shuffleState = withTimeout(5_000) { core.player.state.first { it.queue.size == 3 && it.shuffle && it.playing } }
                assertEquals(setOf("s-1", "s-2", "s-3"), shuffleState.queue.map { it.id }.toSet())
            }
        } finally {
            server.stop()
        }
    }

    private companion object {
        const val ARTIST_1_JSON = """{"id":"ar-1","name":"Daft Punk","albumCount":2,"coverArt":"cov-ar-1"}"""
        const val ALBUM_1_JSON = """{"id":"al-1","name":"Discovery","artist":"Daft Punk","artistId":"ar-1","coverArt":"cov-al-1","songCount":2,"year":2001}"""
        const val ALBUM_2_JSON = """{"id":"al-2","name":"Homework","artist":"Daft Punk","artistId":"ar-1","coverArt":"cov-al-2","songCount":1,"year":1997}"""
        const val PLAYLIST_1_JSON = """{"id":"pl-1","name":"Road Trip","songCount":2,"coverArt":"cov-pl-1"}"""
        const val SONG_1_JSON = """{"id":"s-1","title":"One More Time","artist":"Daft Punk","artistId":"ar-1","album":"Discovery","albumId":"al-1","coverArt":"cov-al-1","duration":320,"track":1}"""
        const val SONG_2_JSON = """{"id":"s-2","title":"Aerodynamic","artist":"Daft Punk","artistId":"ar-1","album":"Discovery","albumId":"al-1","coverArt":"cov-al-1","duration":212,"track":2}"""
        const val SONG_3_JSON = """{"id":"s-3","title":"Around the World","artist":"Daft Punk","artistId":"ar-1","album":"Homework","albumId":"al-2","coverArt":"cov-al-2","duration":429,"track":1}"""
    }
}
