package dev.filippo.navi.cast

import dev.filippo.navi.player.EngineItem
import dev.filippo.navi.player.EngineListener
import dev.filippo.navi.player.EngineState
import dev.filippo.navi.subsonic.Credentials
import dev.filippo.navi.subsonic.SubsonicClient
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

    @Test
    fun upnpHelpers() {
        assertEquals("1:02:03", upnpTime(3_723_400))
        assertEquals(3_723_500L, parseUpnpTime("1:02:03.500"))
        assertEquals(null, parseUpnpTime("NOT_IMPLEMENTED"))
        assertEquals("a&b", tag("<s:Body><u:X><Name attr=\"1\">a&amp;b</Name></u:X>", "Name"))
        assertEquals("abc", songIdOf("http://nd:4533/rest/stream?u=me&amp;id=abc&amp;v=1"))
        val meta = didl(EngineItem("1", "http://nd/rest/stream?id=1&u=me", "R&B <Live>", "A", null, null, 61_000, "flac"))
        assertTrue("R&amp;B &lt;Live&gt;" in meta && "audio/flac:DLNA.ORG_OP=01" in meta && "id=1&amp;u=me" in meta && "0:01:01.000" in meta)
    }

    @Test
    fun dlnaStartsMidSongWithSeekBeforePlay() = runBlocking {
        val actions = mutableListOf<String>()
        var transport = "STOPPED"
        val http = HttpClient(MockEngine { request ->
            val action = request.headers["SOAPACTION"].orEmpty().substringAfter('#').trim('"')
            actions += action
            when (action) {
                "Play" -> transport = "PLAYING"
                "Pause" -> transport = "PAUSED_PLAYBACK"
            }
            val body = when (action) {
                "GetTransportInfo" -> "<CurrentTransportState>$transport</CurrentTransportState>"
                "GetPositionInfo" -> "<RelTime>0:01:30</RelTime><TrackDuration>0:03:00</TrackDuration><TrackURI>http://nd/rest/stream?id=1</TrackURI>"
                "GetVolume" -> "<CurrentVolume>30</CurrentVolume>"
                else -> ""
            }
            respond("<s:Envelope><s:Body>$body</s:Body></s:Envelope>", HttpStatusCode.OK)
        })
        val renderer = DlnaRenderer("http://r/desc.xml", "uuid:1", "Living Room", "Yamaha", "http://r/av", "http://r/rc")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = DlnaEngine(DlnaControl(http, renderer), CastTarget("dlna:uuid:1", "Living Room", CastTarget.KIND_DLNA, ""), scope) { error(it) }
        val items = listOf("1", "2").map { EngineItem(it, "http://nd/rest/stream?id=$it", "Song $it", null, null, null, 180_000) }
        engine.setQueue(items, 0, 90_000, playWhenReady = true)
        delay(1_500)
        assertEquals(listOf("SetAVTransportURI", "Seek", "Play", "GetPositionInfo", "SetNextAVTransportURI"), actions.take(5))
        assertEquals(90_000L, engine.stop())
        engine.release()
        scope.cancel()
    }
}
