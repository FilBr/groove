package dev.filippo.groove.cast

import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CastTest {
    private fun item(id: String) = EngineItem(id, "https://nd/rest/stream?id=$id", "Song $id", "Artist", "Album", null, 200_000, "flac")

    @Test
    fun homeAssistantEngineDrivesTheSpeaker() = runBlocking {
        val calls = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            assertEquals("Bearer t", request.headers["Authorization"])
            val json = when {
                path == "/api/states/media_player.living_room" ->
                    """{"entity_id":"media_player.living_room","state":"playing","attributes":{"volume_level":0.4,"media_position":12,"media_duration":200,"mass_player_type":"player"}}"""
                path == "/api/services/music_assistant/get_queue" ->
                    """{"changed_states":[],"service_response":{"media_player.living_room":{"current_index":1,"elapsed_time":12,"current_item":{"media_item":{"uri":"opensubsonic://track/c"}}}}}"""
                path == "/api/states" ->
                    """[{"entity_id":"media_player.living_room","state":"idle","attributes":{"friendly_name":"Living Room","mass_player_type":"player"}},{"entity_id":"media_player.tv","state":"off","attributes":{"friendly_name":"TV"}}]"""
                else -> {
                    val body = (request.body as TextContent).text
                    synchronized(calls) { calls += "${path.removePrefix("/api/services/")} ${JsonObject(Json.parseToJsonElement(body).jsonObject.filterKeys { it != "entity_id" })}" }
                    "[]"
                }
            }
            respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val api = HomeAssistantApi(http, HomeAssistantSettings("https://ha.example.com/", "t"))
        assertEquals(listOf("Living Room"), api.players().map { it.name })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val target = CastTarget("media_player.living_room", "Living Room", CastTarget.KIND_HOME_ASSISTANT, "")
        val engine = HomeAssistantEngine(api, target, "opensubsonic", scope) {}
        val states = mutableListOf<EngineState>()
        engine.setListener(object : EngineListener { override fun onStateChanged(state: EngineState) { synchronized(states) { states += state } } })

        engine.setQueue(listOf(item("a"), item("b"), item("c")), 1, 0, true)
        engine.replaceQueue(listOf(item("a"), item("b"), item("x")), 1)
        engine.setVolume(50)
        delay(4_000)
        scope.cancel()

        assertEquals(
            listOf(
                "media_player/shuffle_set {\"shuffle\":false}",
                // The speaker gets the queue from the current song on.
                "music_assistant/play_media {\"media_id\":[\"opensubsonic://track/b\",\"opensubsonic://track/c\"],\"media_type\":\"track\",\"enqueue\":\"replace\"}",
                "music_assistant/play_media {\"media_id\":[\"opensubsonic://track/x\"],\"media_type\":\"track\",\"enqueue\":\"replace_next\"}",
            ),
            calls.filter { "volume_set" !in it },
        )
        val last = synchronized(states) { states.last() }
        // Speaker index 1 is our index 2, since its queue starts at our index 1.
        assertEquals(2, last.index)
        assertTrue(last.playing && last.positionMs >= 12_000, "state from HA: $last")
        assertTrue("media_player/volume_set {\"volume_level\":0.5}" in calls, calls.toString())
    }

    /** A Music Assistant speaker: `add` loads without playing, seek restarts the stream there, a new stream drops the mute. */
    private class FakeSpeaker(val seekNeedsPlaying: Boolean) {
        val calls = mutableListOf<String>()
        var playing = false
        var muted = false
        var loaded = false
        var elapsed = 0
        /** The receiver's input, as its own (MusicCast) entity reports it. */
        var input = "AirPlay"
        /** The receiver's own mute, which a new stream doesn't drop. */
        var receiverMuted = false
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val json = when (path) {
                "/api/states/media_player.living_room" ->
                    """{"state":"${if (playing) "playing" else "idle"}","attributes":{"supported_features":8,"is_volume_muted":$muted,"media_duration":200,"mass_player_type":"player"}}"""
                "/api/services/music_assistant/get_queue" ->
                    """{"service_response":{"media_player.living_room":{"current_index":0,"elapsed_time":$elapsed}}}"""
                "/api/template" -> """[{"id":"media_player.yamaha_amp","source":"$input","sources":["SERVER","AirPlay","TV"],"muted":$receiverMuted}]"""
                else -> {
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    val name = path.removePrefix("/api/services/")
                    val receiver = body["entity_id"]?.jsonPrimitive?.content == "media_player.yamaha_amp"
                    synchronized(calls) { calls += "${if (receiver) "receiver " else ""}$name ${JsonObject(body.filterKeys { it == "is_volume_muted" || it == "enqueue" || it == "source" })}" }
                    if (receiver) {
                        when (name) {
                            "media_player/select_source" -> input = body["source"]!!.jsonPrimitive.content
                            "media_player/volume_mute" -> receiverMuted = body["is_volume_muted"]!!.jsonPrimitive.content.toBoolean()
                        }
                        return@MockEngine respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                    when (name) {
                        "media_player/clear_playlist" -> { playing = false; loaded = false; elapsed = 0 }
                        "music_assistant/play_media" -> {
                            loaded = true
                            if (body["enqueue"]?.jsonPrimitive?.content == "replace") { playing = true; elapsed = 0; muted = false }
                        }
                        "media_player/media_seek" -> {
                            if (!loaded || (seekNeedsPlaying && !playing)) return@MockEngine respond("""{"message":"not playing"}""", HttpStatusCode.InternalServerError)
                            elapsed = body["seek_position"]!!.jsonPrimitive.content.toInt()
                            playing = true
                            muted = false
                        }
                        "media_player/volume_mute" -> muted = body["is_volume_muted"]!!.jsonPrimitive.content.toBoolean()
                    }
                    "[]"
                }
            }
            respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })

        /** Starts at 1:30 and returns the positions Groove showed. */
        fun startMidSong(takeSpeaker: Boolean = false): List<Long> = runBlocking {
            val api = HomeAssistantApi(http, HomeAssistantSettings("https://ha.example.com/", "t"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val engine = HomeAssistantEngine(api, CastTarget("media_player.living_room", "Living Room", CastTarget.KIND_HOME_ASSISTANT, ""), "opensubsonic", scope, takeSpeaker) {}
            val positions = mutableListOf<Long>()
            engine.setListener(object : EngineListener { override fun onStateChanged(state: EngineState) { synchronized(positions) { positions += state.positionMs } } })
            engine.setQueue(listOf(EngineItem("a", "u", "A", null, null, null, 200_000), EngineItem("b", "u", "B", null, null, null, 200_000)), 0, 90_000, true)
            delay(6_000)
            scope.cancel()
            positions
        }
    }

    @Test
    fun homeAssistantTakesASpeakerBusyWithDlnaByMovingItsInputFirst() {
        INPUT_SWITCH_MS = 100
        val speaker = FakeSpeaker(seekNeedsPlaying = false).apply { input = "SERVER" }
        speaker.startMidSong(takeSpeaker = true)
        assertEquals(
            listOf(
                "receiver media_player/select_source {\"source\":\"AirPlay\"}",
                "receiver media_player/volume_mute {\"is_volume_muted\":true}",
                "media_player/clear_playlist {}",
                "music_assistant/play_media {\"enqueue\":\"add\"}",
                "media_player/media_seek {}",
                "receiver media_player/volume_mute {\"is_volume_muted\":false}",
            ),
            speaker.calls.filter { "shuffle_set" !in it },
        )
        assertEquals(false, speaker.receiverMuted)
        // Already on AirPlay: nothing to switch or mute.
        val already = FakeSpeaker(seekNeedsPlaying = false)
        already.startMidSong(takeSpeaker = true)
        assertEquals("media_player/clear_playlist {}", already.calls.filter { "shuffle_set" !in it }.firstOrNull(), already.calls.toString())
    }

    @Test
    fun homeAssistantStartsMidSongByLoadingThenSeeking() {
        val speaker = FakeSpeaker(seekNeedsPlaying = false)
        val positions = speaker.startMidSong()
        assertEquals(
            listOf(
                "media_player/clear_playlist {}",
                "music_assistant/play_media {\"enqueue\":\"add\"}",
                "media_player/media_seek {}",
            ),
            speaker.calls.filter { "shuffle_set" !in it },
        )
        assertTrue(positions.isNotEmpty() && positions.all { it >= 90_000 }, positions.toString())
    }

    @Test
    fun homeAssistantFallsBackToAMutedStartWhenSeekNeedsPlayback() {
        val speaker = FakeSpeaker(seekNeedsPlaying = true)
        val positions = speaker.startMidSong()
        assertEquals(
            listOf(
                "media_player/clear_playlist {}",
                "music_assistant/play_media {\"enqueue\":\"add\"}",
                "media_player/media_seek {}",
                "media_player/volume_mute {\"is_volume_muted\":true}",
                "music_assistant/play_media {\"enqueue\":\"replace\"}",
                "media_player/volume_mute {\"is_volume_muted\":true}",
                "media_player/media_seek {}",
                "media_player/volume_mute {\"is_volume_muted\":false}",
            ),
            speaker.calls.filter { "shuffle_set" !in it },
        )
        assertTrue(positions.isNotEmpty() && positions.all { it >= 90_000 }, positions.toString())
    }

    @Test
    fun upnpHelpers() {
        assertEquals("1:02:03", upnpTime(3_723_400))
        assertEquals(3_723_500L, parseUpnpTime("1:02:03.500"))
        assertEquals(null, parseUpnpTime("NOT_IMPLEMENTED"))
        assertEquals("a&b", tag("<s:Body><u:X><Name attr=\"1\">a&amp;b</Name></u:X>", "Name"))
        assertEquals("abc", songIdOf("http://nd:4533/rest/stream?u=me&amp;id=abc&amp;v=1"))
        assertEquals("abc", songIdOf("http://192.168.0.149:47870/song/abc.flac"))
        val meta = didl(EngineItem("1", "http://nd/rest/stream?id=1&u=me", "R&B <Live>", "A", null, null, 61_000, "flac"))
        assertTrue("R&amp;B &lt;Live&gt;" in meta && "audio/flac:DLNA.ORG_OP=01" in meta && "id=1&amp;u=me" in meta && "0:01:01.000" in meta)
        assertTrue("albumArtURI" !in meta)
        val relayed = didl(EngineItem("1", "unused", "T", null, null, "al-9_x", 1_000), "http://192.168.0.5:47870/song/1.flac")
        assertTrue("<upnp:albumArtURI>http://192.168.0.5:47870/cover/al-9_x.jpg</upnp:albumArtURI>" in relayed, relayed)
    }

    @Test
    fun dlnaStartsMidSongFromAnOffsetStream() = runBlocking {
        val actions = mutableListOf<String>()
        var transport = "STOPPED"
        val http = HttpClient(MockEngine { request ->
            val action = request.headers["SOAPACTION"].orEmpty().substringAfter('#').trim('"')
            actions += action
            when (action) {
                "Play" -> transport = "PLAYING"
                // Like the Yamaha: Pause on a paused stream resumes it.
                "Pause" -> transport = if (transport == "PAUSED_PLAYBACK") "PLAYING" else "PAUSED_PLAYBACK"
            }
            val body = when (action) {
                "GetTransportInfo" -> "<CurrentTransportState>$transport</CurrentTransportState>"
                "GetPositionInfo" -> "<RelTime>0:00:05</RelTime><TrackDuration>0:01:30</TrackDuration><TrackURI>http://relay/song/1.mp3?t=90</TrackURI>"
                "GetVolume" -> "<CurrentVolume>30</CurrentVolume>"
                else -> ""
            }
            respond("<s:Envelope><s:Body>$body</s:Body></s:Envelope>", HttpStatusCode.OK)
        })
        val renderer = DlnaRenderer("http://r/desc.xml", "uuid:1", "Living Room", "Yamaha", "http://r/av", "http://r/rc")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = DlnaEngine(DlnaControl(http, renderer), { item, offset -> "http://relay/song/${item.id}.mp3?t=$offset" }, CastTarget("dlna:uuid:1", "Living Room", CastTarget.KIND_DLNA, ""), scope) { error(it) }
        val items = listOf("1", "2").map { EngineItem(it, "http://nd/rest/stream?id=$it", "Song $it", null, null, null, 180_000) }
        engine.setQueue(items, 0, 90_000, playWhenReady = true)
        delay(1_500)
        assertEquals(listOf("SetAVTransportURI", "Play", "SetNextAVTransportURI"), actions.take(3))
        assertEquals(95_000L, engine.stop())
        // Switching away pauses the old engine again; that must not wake the speaker.
        engine.pause()
        engine.seekTo(100_000)
        delay(500)
        assertEquals(1, actions.count { it == "Pause" })
        assertEquals("PAUSED_PLAYBACK", transport)
        engine.release()
        scope.cancel()
    }

    @Test
    fun relayPassesRangesAndAddsDlnaHeaders() = runBlocking {
        val data = ByteArray(1000) { it.toByte() }
        val navidrome = HttpClient(MockEngine { request ->
            val from = request.headers[HttpHeaders.Range]?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull()
            if (from == null) respond(data, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("audio/flac"), HttpHeaders.ContentLength to listOf("1000")))
            else respond(data.copyOfRange(from, 1000), HttpStatusCode.PartialContent, headersOf(
                HttpHeaders.ContentType to listOf("audio/flac"), HttpHeaders.ContentRange to listOf("bytes $from-999/1000"), HttpHeaders.ContentLength to listOf("${1000 - from}")))
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val relay = StreamRelay(navidrome, scope, upstream = { id, _ -> "http://nd/rest/stream?id=$id" to emptyMap() }, coverUpstream = { null }, port = 0)
        val strangerUrl = relay.urlFor("song-1", "flac", "10.9.9.9")
        val stranger = java.net.URI(strangerUrl.replace(Regex("://[^:]+:"), "://127.0.0.1:")).toURL().openConnection() as java.net.HttpURLConnection
        assertEquals(404, stranger.responseCode)
        val url = relay.urlFor("song-1", "flac", "127.0.0.1")
        assertTrue(url.endsWith("/song/song-1.flac"), url)
        val conn = java.net.URI(url.replace(Regex("://[^:]+:"), "://127.0.0.1:")).toURL().openConnection() as java.net.HttpURLConnection
        conn.setRequestProperty("Range", "bytes=600-")
        assertEquals(206, conn.responseCode)
        assertEquals("bytes 600-999/1000", conn.getHeaderField("Content-Range"))
        assertTrue(conn.getHeaderField("contentFeatures.dlna.org").startsWith("DLNA.ORG_OP=01"))
        assertContentEquals(data.copyOfRange(600, 1000), conn.inputStream.readBytes())
        relay.stop()
        scope.cancel()
    }
}
