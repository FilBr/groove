package dev.filippo.groove.player

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutoRadioTest {
    private class MemoryStore : KeyValueStore {
        private val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }

    private class FakeEngine : AudioEngine {
        private var listener: EngineListener? = null
        var items: List<EngineItem> = emptyList()
        var index = -1
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            this.items = items
            this.index = startIndex
            listener?.onStateChanged(EngineState(index = startIndex, playing = playWhenReady))
        }
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) { this.index = index }
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) { this.items = items; this.index = index }
        override fun setRepeat(mode: Int) {}
    }

    private fun songJson(id: String, title: String = "Song $id", artistId: String = "ar-1") =
        """{"id":"$id","title":"$title","artist":"Artist","artistId":"$artistId","duration":180}"""

    private fun subsonic(body: String) =
        """{"subsonic-response":{"status":"ok","version":"1.16.1",$body}}"""

    @Test
    fun topsUpShortSimilarSongsWithArtistAndOneHopToReachConsistentTargetBatch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        var hopCalls = 0
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath
            val id = req.url.parameters["id"] ?: (req.body as? FormDataContent)?.formData?.get("id").orEmpty()
            val body = when {
                path.endsWith("/getSimilarSongs") && id == "seed-1" -> {
                    // Only 7 usable songs (plus 1 already-queued duplicate and 1 excluded Live variant).
                    val songs = listOf(songJson("seed-1"), songJson("live-1", "Track (Live)")) +
                        (1..7).map { songJson("sim-$it") }
                    subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}""")
                }
                path.endsWith("/getSimilarSongs2") -> {
                    // Adds 8 more artist-similar tracks (total = 15 so far, still under 20).
                    val songs = (1..8).map { songJson("art-$it") }
                    subsonic(""""similarSongs2":{"song":[${songs.joinToString(",")}]}""")
                }
                path.endsWith("/getSimilarSongs") -> {
                    // 1-hop from the last picked track fills the remaining 5 to hit TARGET_BATCH = 20.
                    hopCalls += 1
                    val songs = (1..10).map { songJson("hop-$it") }
                    subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}""")
                }
                else -> subsonic(""""similarSongs":{"song":[]}""")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val client = SubsonicClient(http, Credentials("https://navi.test", "u", "t", "s"))
            val player = PlayerController(engine, { client }, scope)
            val store = MemoryStore()
            val radio = AutoRadio(store, player, { client }, scope, { setOf(TrackVariant.LIVE) })

            player.load(listOf(Song("seed-1", "Seed", "Artist", artistId = "ar-1", duration = 180)), 0, play = true)
            radio.enabled = true

            withTimeout(5_000) {
                while (player.state.value.queue.size < 1 + AutoRadio.TARGET_BATCH) delay(25)
            }
            val added = player.state.value.queue.drop(1)
            assertEquals(AutoRadio.TARGET_BATCH, added.size)
            assertEquals(1, hopCalls)
            assertTrue(added.none { it.id == "live-1" }, "Excluded Live variant should not be added")
            assertEquals(added.size, added.map { it.id }.toSet().size, "All appended songs should be unique")
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun stillAppendsSuggestionsWhenUserEditsQueueWhileFetchIsInFlight() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        val http = HttpClient(MockEngine { req ->
            delay(120)
            val body = if (req.url.encodedPath.endsWith("/getSimilarSongs")) {
                val songs = (1..25).map { songJson("rec-$it") }
                subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}""")
            } else {
                subsonic(""""similarSongs2":{"song":[]}""")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val client = SubsonicClient(http, Credentials("https://navi.test", "u", "t", "s"))
            val player = PlayerController(engine, { client }, scope)
            val radio = AutoRadio(MemoryStore(), player, { client }, scope, { emptySet() })

            player.load(
                listOf(
                    Song("seed-1", "Seed", "Artist", artistId = "ar-1", duration = 180),
                    Song("extra-1", "Extra", "Artist", artistId = "ar-1", duration = 180),
                ),
                0,
                play = true,
            )
            radio.enabled = true
            delay(40)
            // User removes upcoming track while AutoRadio fetch is still in flight.
            player.remove(1)

            withTimeout(5_000) {
                while (player.state.value.queue.size < 1 + AutoRadio.TARGET_BATCH) delay(25)
            }
            assertEquals(1 + AutoRadio.TARGET_BATCH, player.state.value.queue.size)
            assertEquals("seed-1", player.state.value.current?.id)
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun startFromTurnsAutoplayOnAndSeedsImmediatelyEvenWhenPreviouslyOff() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        val http = HttpClient(MockEngine { req ->
            val songs = (1..25).map { songJson("radio-$it") }
            val body = if (req.url.encodedPath.endsWith("/getSimilarSongs")) {
                subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}""")
            } else {
                subsonic(""""similarSongs2":{"song":[]}""")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val client = SubsonicClient(http, Credentials("https://navi.test", "u", "t", "s"))
            val player = PlayerController(engine, { client }, scope)
            val radio = AutoRadio(MemoryStore(), player, { client }, scope, { emptySet() })
            val seed = Song("seed-9", "Chosen Track", "Artist", artistId = "ar-1", duration = 180)

            assertEquals(false, radio.enabled)
            player.load(listOf(seed), 0, play = true)
            radio.startFrom(seed)

            assertTrue(radio.enabled)
            withTimeout(5_000) {
                while (player.state.value.queue.size < 1 + AutoRadio.TARGET_BATCH) delay(25)
            }
            assertEquals("seed-9", player.state.value.current?.id)
            assertEquals(1 + AutoRadio.TARGET_BATCH, player.state.value.queue.size)
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun startFromReplacesPreviousAlbumQueueWithoutDoubleFetching() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        var similarCalls = 0
        val http = HttpClient(MockEngine { req ->
            if (req.url.encodedPath.endsWith("/getSimilarSongs")) {
                similarCalls += 1
                val songs = (1..25).map { songJson("rad-$it") }
                respond(subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}"""), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond(subsonic(""""similarSongs2":{"song":[]}"""), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        try {
            val client = SubsonicClient(http, Credentials("https://navi.test", "u", "t", "s"))
            val player = PlayerController(engine, { client }, scope)
            val radio = AutoRadio(MemoryStore(), player, { client }, scope, { emptySet() })

            val album = (1..10).map { Song("alb-$it", "Album $it", "Artist", artistId = "ar-1", duration = 180) }
            player.load(album, 0, play = true)
            delay(50)

            // User starts Song Radio on a track from the currently playing album while autoplay was off.
            val chosen = album[4]
            player.load(listOf(chosen), 0, play = true)
            radio.startFrom(chosen)

            withTimeout(5_000) {
                while (player.state.value.queue.size < 1 + AutoRadio.TARGET_BATCH) delay(25)
            }
            delay(100)
            assertEquals(1, similarCalls, "Should not launch a duplicate fetch when toggling enabled on")
            assertEquals("alb-5", player.state.value.current?.id)
            assertEquals(1 + AutoRadio.TARGET_BATCH, player.state.value.queue.size)
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun switchingBetweenSingleSongQueuesCancelsStaleFetchAndSeedsNewSong() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        val http = HttpClient(MockEngine { req ->
            val id = req.url.parameters["id"].orEmpty()
            if (id == "seed-a") {
                delay(400)
                respond(subsonic(""""similarSongs":{"song":[]}"""), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else if (req.url.encodedPath.endsWith("/getSimilarSongs")) {
                val songs = (1..22).map { songJson("for-b-$it") }
                respond(subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}"""), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond(subsonic(""""similarSongs2":{"song":[]}"""), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        try {
            val client = SubsonicClient(http, Credentials("https://navi.test", "u", "t", "s"))
            val player = PlayerController(engine, { client }, scope)
            val store = MemoryStore().apply { write(AutoRadio.KEY, "1") }
            val radio = AutoRadio(store, player, { client }, scope, { emptySet() })
            assertTrue(radio.enabled)

            player.load(listOf(Song("seed-a", "Song A", "Artist A", artistId = "ar-a", duration = 180)), 0, play = true)
            delay(50)
            // Switch directly to another 1-song queue (same index=0, size=1) while seed-a is still in flight.
            player.load(listOf(Song("seed-b", "Song B", "Artist B", artistId = "ar-b", duration = 180)), 0, play = true)

            withTimeout(5_000) {
                while (player.state.value.queue.size < 1 + AutoRadio.TARGET_BATCH) delay(25)
            }
            assertEquals("seed-b", player.state.value.current?.id)
            assertEquals(1 + AutoRadio.TARGET_BATCH, player.state.value.queue.size)
            assertTrue(player.state.value.queue.drop(1).all { it.id.startsWith("for-b-") })
        } finally {
            scope.cancel()
            http.close()
        }
    }

    @Test
    fun trimAfterCurrentPreservesHistoryAndPlayingTrackWhileSeedingRadio() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakeEngine()
        val http = HttpClient(MockEngine { req ->
            val body = if (req.url.encodedPath.endsWith("/getSimilarSongs")) {
                val songs = (1..25).map { songJson("np-radio-$it") }
                subsonic(""""similarSongs":{"song":[${songs.joinToString(",")}]}""")
            } else {
                subsonic(""""similarSongs2":{"song":[]}""")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val client = SubsonicClient(http, Credentials("https://navi.test", "u", "t", "s"))
            val player = PlayerController(engine, { client }, scope)
            val radio = AutoRadio(MemoryStore(), player, { client }, scope, { emptySet() })

            val album = (1..5).map { Song("track-$it", "Track $it", "Artist", artistId = "ar-1", duration = 180) }
            player.load(album, 2, play = true)
            withTimeout(2_000) {
                while (player.state.value.current?.id != "track-3") delay(10)
            }

            player.trimAfterCurrent()
            radio.startFrom(album[2])

            withTimeout(5_000) {
                while (player.state.value.queue.size < 3 + AutoRadio.TARGET_BATCH) delay(25)
            }
            assertEquals(2, player.state.value.index)
            assertEquals("track-3", player.state.value.current?.id)
            assertEquals(listOf("track-1", "track-2", "track-3"), player.state.value.queue.take(3).map { it.id })
            assertTrue(player.state.value.queue.drop(3).all { it.id.startsWith("np-radio-") })
        } finally {
            scope.cancel()
            http.close()
        }
    }
}
