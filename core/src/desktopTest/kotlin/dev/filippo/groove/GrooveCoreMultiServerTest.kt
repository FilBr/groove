package dev.filippo.groove

import dev.filippo.groove.cast.musicAssistantTrackUri
import dev.filippo.groove.library.LibraryDatabase
import dev.filippo.groove.library.SourceFilter
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.LibrarySnapshot
import dev.filippo.groove.provider.ProviderType
import dev.filippo.groove.provider.ServerAuth
import dev.filippo.groove.provider.ServerConfig
import dev.filippo.groove.provider.ServerManager
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.AlbumDetail
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.ScrobbleQueue
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.sync.SyncedStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GrooveCoreMultiServerTest {
    private class MemoryStore : KeyValueStore {
        val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class RecordingEngine : AudioEngine {
        private var listener: EngineListener? = null
        var items: List<EngineItem> = emptyList()
        var index: Int = -1
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items
            this.index = startIndex
            listener?.onStateChanged(EngineState(index = startIndex, playing = playWhenReady))
        }
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {
            this.index = index
            listener?.onStateChanged(EngineState(index = index, playing = true))
        }
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) {
            this.items = items
            this.index = index
            listener?.onStateChanged(EngineState(index = index))
        }
        override fun setRepeat(mode: Int) {}
    }

    private val srv1 = ServerConfig(
        id = "srv1",
        name = "Home Navidrome",
        type = ProviderType.OPENSUBSONIC,
        url = "https://srv1.example.test",
        username = "alice",
        headers = mapOf("X-Server" to "one"),
    )

    private val srv2 = ServerConfig(
        id = "srv2",
        name = "Studio Navidrome",
        type = ProviderType.OPENSUBSONIC,
        url = "https://srv2.example.test",
        username = "bob",
        headers = mapOf("X-Server" to "two"),
    )

    private fun subsonicOk(body: String = "") =
        """{"subsonic-response":{"status":"ok","version":"1.16.1"$body}}"""

    private fun param(request: HttpRequestData, name: String): String? =
        request.url.parameters[name] ?: (request.body as? FormDataContent)?.formData?.get(name)

    @Test
    fun mixedServerQueueRoutesStreamUrlsHeadersAndCoversPerServer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = RecordingEngine()
        val http = HttpClient(MockEngine { respond(subsonicOk(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) })
        try {
            val core = GrooveCore(MemoryStore(), engine, "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            core.addServer(srv1, ServerAuth.SubsonicToken("tok1", "salt1"))
            core.addServer(srv2, ServerAuth.SubsonicToken("tok2", "salt2"))

            val song1 = Song(id = CanonicalId("srv1", "track-1").encode(), title = "Alpha", artist = "A", coverArt = "al-1", duration = 180, suffix = "flac")
            val song2 = Song(id = CanonicalId("srv2", "track-2").encode(), title = "Beta", artist = "B", coverArt = "al-1", duration = 200, suffix = "mp3")

            core.playSongs(listOf(song1, song2))

            assertEquals(2, engine.items.size)
            assertTrue(engine.items[0].url.startsWith("https://srv1.example.test/rest/stream?"), engine.items[0].url)
            assertTrue("id=track-1" in engine.items[0].url, engine.items[0].url)
            assertEquals(mapOf("X-Server" to "one"), engine.items[0].headers)

            assertTrue(engine.items[1].url.startsWith("https://srv2.example.test/rest/stream?"), engine.items[1].url)
            assertTrue("id=track-2" in engine.items[1].url, engine.items[1].url)
            assertEquals(mapOf("X-Server" to "two"), engine.items[1].headers)

            // Same remote cover ID on two servers gets isolated cache keys and distinct cover URLs.
            val key1 = core.coverCacheKey("al-1", "srv1")
            val key2 = core.coverCacheKey("al-1", "srv2")
            assertNotEquals(key1, key2)
            assertEquals("srv1:al-1", key1)
            assertEquals("srv2:al-1", key2)

            val cover1 = core.coverUrl("al-1", 300, "srv1")
            val cover2 = core.coverUrl("al-1", 300, "srv2")
            assertNotNull(cover1)
            assertNotNull(cover2)
            assertTrue(cover1.startsWith("https://srv1.example.test/rest/getCoverArt?"), cover1)
            assertTrue(cover2.startsWith("https://srv2.example.test/rest/getCoverArt?"), cover2)
            assertTrue("id=al-1" in cover1 && "id=al-1" in cover2)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun offlineScrobbleQueueFlushesEachTrackToItsOriginatingServer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scrobbleHits = mutableListOf<Triple<String, String, String>>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            if (path.endsWith("/rest/scrobble")) {
                synchronized(scrobbleHits) {
                    scrobbleHits += Triple(
                        request.url.host,
                        param(request, "id").orEmpty(),
                        request.headers["X-Server"].orEmpty(),
                    )
                }
            }
            respond(subsonicOk(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val store = MemoryStore().apply { write("offlineOnly", "1") }
            val core = GrooveCore(store, RecordingEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            core.addServer(srv1, ServerAuth.SubsonicToken("tok1", "salt1"))
            core.addServer(srv2, ServerAuth.SubsonicToken("tok2", "salt2"))

            core.scrobbles.add(ScrobbleQueue.Play(CanonicalId("srv1", "s-10").encode(), 1_700_000_000_000L, "srv1"))
            core.scrobbles.add(ScrobbleQueue.Play(CanonicalId("srv2", "s-20").encode(), 1_700_000_060_000L, "srv2"))
            assertEquals(2, core.scrobbles.pending.size)

            core.setOfflineOnly(false)
            core.flushScrobbles()

            assertTrue(core.scrobbles.pending.isEmpty())
            assertEquals(
                listOf(
                    Triple("srv1.example.test", "s-10", "one"),
                    Triple("srv2.example.test", "s-20", "two"),
                ),
                scrobbleHits,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun downloadsUseFilesystemSafeNonCollidingNamesForCanonicalIds() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = Files.createTempDirectory("groove-multi-dl").toFile()
        val bytes1 = "audio-from-server-one".encodeToByteArray()
        val bytes2 = "audio-from-server-two".encodeToByteArray()
        val http = HttpClient(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/rest/stream") && request.url.parameters["format"] == "raw" && request.url.host == "srv1.example.test" -> {
                    assertEquals("same-id", request.url.parameters["id"])
                    assertEquals("one", request.headers["X-Server"])
                    respond(bytes1, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, bytes1.size.toString()))
                }
                request.url.encodedPath.endsWith("/rest/stream") && request.url.parameters["format"] == "raw" && request.url.host == "srv2.example.test" -> {
                    assertEquals("same-id", request.url.parameters["id"])
                    assertEquals("two", request.headers["X-Server"])
                    respond(bytes2, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, bytes2.size.toString()))
                }
                else -> respond(subsonicOk(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        try {
            val core = GrooveCore(MemoryStore(), RecordingEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            core.addServer(srv1, ServerAuth.SubsonicToken("tok1", "salt1"))
            core.addServer(srv2, ServerAuth.SubsonicToken("tok2", "salt2"))
            core.downloads.enable(dir.path)

            val cid1 = CanonicalId("srv1", "same-id").encode()
            val cid2 = CanonicalId("srv2", "same-id").encode()
            val album1 = AlbumDetail(
                id = CanonicalId("srv1", "al-1").encode(),
                name = "Album 1",
                song = listOf(Song(id = cid1, title = "Track", duration = 120, suffix = "flac")),
            )
            val album2 = AlbumDetail(
                id = CanonicalId("srv2", "al-1").encode(),
                name = "Album 2",
                song = listOf(Song(id = cid2, title = "Track", duration = 120, suffix = "flac")),
            )

            core.downloads.saveAlbum(album1)
            core.downloads.saveAlbum(album2)

            val done = withTimeout(10_000) {
                core.downloads.state.first { it.hasSong(cid1) && it.hasSong(cid2) }
            }
            assertTrue(cid1 in done.songIds)
            assertTrue(cid2 in done.songIds)

            val file1 = File(URI(core.downloads.localUrl(cid1)!!))
            val file2 = File(URI(core.downloads.localUrl(cid2)!!))
            assertFalse(':' in file1.name, "filename must not contain ':' -> ${file1.name}")
            assertFalse(':' in file2.name, "filename must not contain ':' -> ${file2.name}")
            assertNotEquals(file1.name, file2.name)
            assertContentEquals(bytes1, file1.readBytes())
            assertContentEquals(bytes2, file2.readBytes())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun actionsSourceFilterServerRemovalAndMusicAssistantUriMapping() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val requests = mutableListOf<Pair<String, String?>>()
        val http = HttpClient(MockEngine { request ->
            synchronized(requests) { requests += request.url.host to "${request.url.encodedPath}?id=${param(request, "id")}" }
            respond(subsonicOk(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val store = MemoryStore()
            val core = GrooveCore(store, RecordingEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            core.addServer(srv1, ServerAuth.SubsonicToken("tok1", "salt1"))
            core.addServer(srv2, ServerAuth.SubsonicToken("tok2", "salt2"))

            core.setStarred(CanonicalId("srv2", "s-9").encode(), true)
            core.setRating(CanonicalId("srv1", "s-8").encode(), 5)
            assertTrue(requests.any { it.first == "srv2.example.test" && it.second == "/rest/star?id=s-9" }, requests.toString())
            assertTrue(requests.any { it.first == "srv1.example.test" && it.second == "/rest/setRating?id=s-8" }, requests.toString())

            core.libraryDb.replaceServerLibrary(
                "srv2",
                LibrarySnapshot(albums = listOf(Album(id = "al-9", name = "Only on Srv2"))),
            )
            core.setSourceFilter(SourceFilter(setOf("srv2")))
            assertEquals(SourceFilter(setOf("srv2")), core.sourceFilter.value)
            assertEquals(1, core.library.albums(filter = core.sourceFilter.value).size)

            core.removeServer("srv2")
            assertNull(core.serverManager.get("srv2"))
            assertEquals(SourceFilter.ALL, core.sourceFilter.value)
            assertTrue(core.library.albums().isEmpty())

            // Music Assistant URI mapping by provider type strips canonical server prefix.
            val types = mapOf("s1" to ProviderType.OPENSUBSONIC, "jf" to ProviderType.JELLYFIN, "px" to ProviderType.PLEX)
            assertEquals("opensubsonic://track/t1", musicAssistantTrackUri("s1:t1", types::get))
            assertEquals("jellyfin://track/abc-99", musicAssistantTrackUri("jf:abc-99", types::get))
            assertEquals("plex://track/4242", musicAssistantTrackUri("px:4242", types::get))
            assertEquals("opensubsonic://track/legacy", musicAssistantTrackUri("legacy", types::get))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun settingsSyncSharesRemoteServersAndKeepsLocalServersDeviceLocal() {
        val rawA = MemoryStore()
        val rawB = MemoryStore()
        val storeA = SyncedStore(rawA)
        val storeB = SyncedStore(rawB)
        val mgrA = ServerManager(storeA)
        val mgrB = ServerManager(storeB)

        val localA = ServerConfig(id = "local-mac", name = "Mac Disk", type = ProviderType.LOCAL, url = "/Users/a/Music")
        val localB = ServerConfig(id = "local-phone", name = "Phone Disk", type = ProviderType.LOCAL, url = "/storage/Music")
        mgrA.upsert(srv1, ServerAuth.SubsonicToken("tok1", "salt1"))
        mgrA.upsert(localA, ServerAuth.None)
        mgrB.upsert(localB, ServerAuth.None)

        val exported = storeA.entries()
        assertTrue(ServerManager.SERVERS_KEY in exported)
        assertTrue(ServerManager.authKey("srv1") in exported)
        assertTrue(ServerManager.headersKey("srv1") in exported)
        assertFalse(ServerManager.authKey("local-mac") in exported)
        assertFalse("local-mac" in (exported[ServerManager.SERVERS_KEY]?.v.orEmpty()))

        val changed = storeB.merge(exported, preferRemote = true)
        assertTrue(ServerManager.SERVERS_KEY in changed)
        mgrB.reload()

        val idsOnB = mgrB.list().map { it.id }.toSet()
        assertEquals(setOf("srv1", "local-phone"), idsOnB)
        assertEquals(ServerAuth.SubsonicToken("tok1", "salt1"), mgrB.auth("srv1"))
        assertEquals(mapOf("X-Server" to "one"), mgrB.get("srv1")?.headers)
    }

    @Test
    fun unifiedLibraryHelpersRouteCoversArtistsAndSourceFilter() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val http = HttpClient(MockEngine { respond(subsonicOk(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) })
        try {
            val core = GrooveCore(MemoryStore(), RecordingEngine(), "test", "Test", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            val primary = srv1.copy(id = ServerManager.PRIMARY_SERVER_ID)
            core.addServer(primary, ServerAuth.SubsonicToken("tok1", "salt1"))
            assertFalse(core.useUnifiedLibrary())

            core.addServer(srv2, ServerAuth.SubsonicToken("tok2", "salt2"))
            assertTrue(core.useUnifiedLibrary())

            core.libraryDb.replaceServerLibrary(
                ServerManager.PRIMARY_SERVER_ID,
                LibrarySnapshot(
                    artists = listOf(Artist(id = "ar-1", name = "Queen", coverArt = "ar-1", albumCount = 1)),
                    albums = listOf(Album(id = "al-1", name = "News of the World", artist = "Queen", artistId = "ar-1", coverArt = "al-1", year = 1977)),
                    songs = listOf(Song(id = "s-1", title = "We Will Rock You", artist = "Queen", artistId = "ar-1", album = "News of the World", albumId = "al-1", duration = 122)),
                ),
            )
            core.libraryDb.replaceServerLibrary(
                "srv2",
                LibrarySnapshot(
                    artists = listOf(Artist(id = "ar-9", name = "Queen", coverArt = "ar-9", albumCount = 1)),
                    albums = listOf(Album(id = "al-9", name = "Jazz", artist = "Queen", artistId = "ar-9", coverArt = "al-9", year = 1978)),
                    songs = listOf(Song(id = "s-9", title = "Don't Stop Me Now", artist = "Queen", artistId = "ar-9", album = "Jazz", albumId = "al-9", duration = 209)),
                ),
            )

            assertEquals("srv2", core.serverIdOf("srv2:al-9"))
            assertNull(core.serverIdOf("name:queen"))
            assertNull(core.serverIdOf("bare-id"))
            assertEquals(mapOf("X-Server" to "two"), core.coverAuthHeaders("al-9", "srv2"))
            assertEquals(mapOf("X-Server" to "two"), core.coverAuthHeaders("srv2:ar-9"))
            assertEquals("srv2:ar-9", core.coverCacheKey("srv2:ar-9", "srv2"))

            val artists = core.libraryArtists()
            assertEquals(1, artists.size)
            val merged = artists.single()
            assertEquals(2, merged.albumCount)

            val byKey = core.cachedUnifiedArtist(merged.id)
            val byCanonical = core.cachedUnifiedArtist(CanonicalId("srv2", "ar-9").encode())
            assertNotNull(byKey)
            assertNotNull(byCanonical)
            assertEquals(2, byKey.album.size)
            assertEquals(byKey.album.map { it.id }, byCanonical.album.map { it.id })

            core.setSourceFilter(SourceFilter(setOf("srv2")))
            assertEquals(listOf("Jazz"), core.libraryAlbums("alphabeticalByName").map { it.name })
            assertEquals(listOf("Don't Stop Me Now"), core.librarySearch("stop").song.map { it.title })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun backgroundSyncSkipsSinglePrimaryNavidromeAndMeteredMobileData() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var syncRequests = 0
        val http = HttpClient(MockEngine { req ->
            if (req.url.encodedPath.contains("/rest/getAlbumList2") || req.url.encodedPath.contains("/rest/getArtists")) {
                syncRequests += 1
            }
            respond(subsonicOk(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val core = GrooveCore(MemoryStore(), RecordingEngine(), "android", "Phone", scope, null, LibraryDatabase.IN_MEMORY_PATH, http)
            core.addServer(srv1.copy(id = ServerManager.PRIMARY_SERVER_ID), ServerAuth.SubsonicToken("tok1", "salt1"))
            core.startBackgroundSync()
            kotlinx.coroutines.delay(150)
            // Single primary OpenSubsonic server uses live queries; no background crawl should fire.
            assertEquals(0, syncRequests)

            // Even with a second server added, metered mobile data suppresses automatic background crawls.
            core.meteredChanged(true)
            core.addServer(srv2, ServerAuth.SubsonicToken("tok2", "salt2"))
            kotlinx.coroutines.delay(150)
            assertEquals(0, syncRequests)

            // Switching to unmetered Wi-Fi lets multi-server background sync run.
            core.meteredChanged(false)
            withTimeout(5_000) {
                while (syncRequests == 0) kotlinx.coroutines.delay(25)
            }
            assertTrue(syncRequests > 0)
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun singlePrimaryNavidromeIgnoresStaleUnifiedRowsAndClearsMetadataCache() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cachedResponses = mutableMapOf("stale-key" to """{"cached":true}""")
        val responseCache = object : dev.filippo.groove.platform.ResponseCache {
            override fun read(key: String) = cachedResponses[key]
            override fun write(key: String, body: String) { cachedResponses[key] = body }
            override fun clear() { cachedResponses.clear() }
        }
        val dbFile = java.io.File.createTempFile("groove-stale-lib-", ".db").apply { delete() }
        // Pre-seed stale primary server rows on disk (as left over from pre-0.3.0 builds before single-Navidrome skipped sync).
        LibraryDatabase(dbFile.path).use { seedDb ->
            seedDb.replaceServerLibrary(
                ServerManager.PRIMARY_SERVER_ID,
                LibrarySnapshot(
                    artists = listOf(Artist("ar-1", "Arctic Monkeys", albumCount = 1)),
                    albums = listOf(Album("al-purged", "Suck It and See", "Arctic Monkeys", "ar-1", "al-purged_old", songCount = 1)),
                    songs = listOf(Song("s-1", "Suck It and See", "Arctic Monkeys", "Suck It and See", "al-purged", "ar-1", duration = 226)),
                ),
            )
        }
        try {
            val core = GrooveCore(MemoryStore(), RecordingEngine(), "macos", "Mac", scope, responseCache, dbFile.path)
            core.addServer(srv1.copy(id = ServerManager.PRIMARY_SERVER_ID), ServerAuth.SubsonicToken("tok1", "salt1"))
            assertFalse(core.useUnifiedLibrary())
            // Raw single-Navidrome artist IDs must bypass frozen library.db rows so live getArtist is queried.
            assertNull(core.cachedUnifiedArtist("ar-1"))

            core.clearMetadataCache()
            assertTrue(cachedResponses.isEmpty())
            assertFalse(core.library.hasSyncedData())
        } finally {
            scope.cancel()
            dbFile.delete()
            java.io.File("${dbFile.path}-wal").delete()
            java.io.File("${dbFile.path}-shm").delete()
        }
    }

    @Test
    fun probeDiscoverMarksBackendUnavailableEvenWhenCachedPageExists() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var aurralOnline = false
        val http = HttpClient(MockEngine { req ->
            if (!aurralOnline) {
                respond("<html>502 Bad Gateway</html>", HttpStatusCode.BadGateway, headersOf(HttpHeaders.ContentType, "text/html"))
            } else if (req.url.encodedPath == "/api/health") {
                respond("""{"version":"1.0.0"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond("""{"ok":true}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        // Pre-populate disk cache with a saved Aurral mixes list from an earlier online session.
        val cacheKey = dev.filippo.groove.platform.md5Hex("aurral|/api/discover/playlists/made-for-you")
        val savedCache = mutableMapOf(
            cacheKey to """{"mixes":[{"id":"m1","provider":"mix","name":"Daily Mix 1","description":"Saved","trackCount":20}]}""",
        )
        val responseCache = object : dev.filippo.groove.platform.ResponseCache {
            override fun read(key: String) = savedCache[key]
            override fun write(key: String, body: String) { savedCache[key] = body }
            override fun clear() { savedCache.clear() }
        }
        val store = MemoryStore().apply {
            write("aurralUrl", "https://aurral.test")
            write("aurralKey", "secret-key")
        }
        try {
            val core = GrooveCore(store, RecordingEngine(), "macos", "Mac", scope, responseCache, LibraryDatabase.IN_MEMORY_PATH, http)
            withTimeout(5_000) {
                while (!core.soulSyncUnavailable.value) kotlinx.coroutines.delay(25)
            }
            // Even though cachedPage loaded from disk, unreachable Aurral must set soulSyncUnavailable = true and persist it.
            assertTrue(core.soulSyncUnavailable.value)
            assertEquals("1", store.read("discoverUnavailable"))

            // A relaunch while still down starts unavailable immediately (no flash of cached mixes).
            val relaunched = GrooveCore(store, RecordingEngine(), "macos", "Mac", scope, responseCache, LibraryDatabase.IN_MEMORY_PATH, http)
            assertTrue(relaunched.soulSyncUnavailable.value)

            // When Aurral recovers and refresh/recheck runs, soulSyncUnavailable flips back to false and clears persisted flag.
            aurralOnline = true
            core.clearMetadataCache()
            withTimeout(5_000) {
                while (core.soulSyncUnavailable.value) kotlinx.coroutines.delay(25)
            }
            assertFalse(core.soulSyncUnavailable.value)
            assertNull(store.read("discoverUnavailable"))
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun playInOrderTurnsOffPriorShuffleAndPreservesTrackOrder() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val engine = RecordingEngine()
        val core = GrooveCore(MemoryStore(), engine, "macos", "Mac", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        val tracks = (1..8).map { i ->
            Song(id = "s-$i", title = "Track $i", artist = "Artist", album = "Mix", duration = 200)
        }
        try {
            core.addServer(srv1.copy(id = ServerManager.PRIMARY_SERVER_ID), ServerAuth.SubsonicToken("tok1", "salt1"))
            core.playSongs(tracks, startIndex = 0, shuffle = true)
            assertTrue(core.nowPlaying.value.shuffle)

            // Hitting Play (shuffle = false) on a playlist must turn shuffle off and play in exact order.
            core.playSongs(tracks, startIndex = 0, shuffle = false)
            assertFalse(core.nowPlaying.value.shuffle)
            assertEquals(tracks.map { it.id }, core.nowPlaying.value.queue.map { it.id })
            assertEquals(0, core.nowPlaying.value.index)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun featuredOnlyArtistLoadsAppearsOnAlbumsAndTopSongs() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val core = GrooveCore(MemoryStore(), RecordingEngine(), "macos", "Mac", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        try {
            core.addServer(srv1, ServerAuth.SubsonicToken("tok1", "salt1"))
            core.addServer(srv2, ServerAuth.ApiKey("jf-tok"))
            core.libraryDb.replaceServerLibrary(
                srv1.id,
                LibrarySnapshot(
                    artists = listOf(
                        Artist(id = "ar-main", name = "Daft Punk", albumCount = 1),
                        Artist(id = "ar-feat", name = "Pharrell Williams", albumCount = 0),
                    ),
                    albums = listOf(
                        Album(id = "al-ram", name = "Random Access Memories", artist = "Daft Punk", artistId = "ar-main", coverArt = "al-ram", songCount = 1, year = 2013),
                    ),
                    songs = listOf(
                        Song(
                            id = "s-lucky",
                            title = "Get Lucky",
                            artist = "Daft Punk feat. Pharrell Williams",
                            album = "Random Access Memories",
                            albumId = "al-ram",
                            artistId = "ar-main",
                            coverArt = "al-ram",
                            duration = 369,
                            year = 2013,
                            playCount = 42,
                            artists = listOf(
                                dev.filippo.groove.subsonic.ArtistRef("ar-main", "Daft Punk"),
                                dev.filippo.groove.subsonic.ArtistRef("ar-feat", "Pharrell Williams"),
                            ),
                        ),
                    ),
                    playlists = emptyList(),
                ),
            )
            val featuredArtist = dev.filippo.groove.subsonic.ArtistDetail(id = "name:pharrell williams", name = "Pharrell Williams", albumCount = 0, album = emptyList())
            val appearsOn = core.loadArtistAppearsOn(featuredArtist)
            assertEquals(1, appearsOn.size)
            assertEquals("Random Access Memories", appearsOn.first().name)
            val top = core.loadArtistTopSongs(featuredArtist)
            assertEquals(listOf("Get Lucky"), top.map { it.title })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clientUpdatesSynchronouslyOnDemoModeAndSavedCredentials() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = MemoryStore()
        val core = GrooveCore(store, RecordingEngine(), "linux", "Linux", scope, null, LibraryDatabase.IN_MEMORY_PATH)
        try {
            assertNull(core.client.value)
            core.enterDemoMode()
            // Must be immediately non-null on the same call stack so Desktop never flashes LoginScreen on frame 0.
            assertNotNull(core.client.value)
            assertTrue(core.setupDone.value)
        } finally {
            scope.cancel()
        }
    }
}
