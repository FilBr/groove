package dev.filippo.groove.hub

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HubTest {
    private suspend fun DefaultClientWebSocketSession.hello(id: String, token: String = "secret") =
        send(Frame.Text("""{"type":"hello","deviceId":"$id","name":"$id","platform":"test","token":"$token"}"""))

    private suspend fun DefaultClientWebSocketSession.next(type: String): JsonObject = withTimeout(5000) {
        while (true) {
            val msg = Json.parseToJsonElement((incoming.receive() as Frame.Text).readText()).jsonObject
            if (msg["type"]?.jsonPrimitive?.content == type) return@withTimeout msg
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private fun state(device: String, position: Long, playing: Boolean) =
        """{"type":"state","state":{"deviceId":"$device","queue":[{"id":"t1"}],"index":0,"positionMs":$position,"playing":$playing}}"""

    @Test
    fun `transfer hands the queue over at the released position`() = testApplication {
        application { hubModule(Hub("secret")) }
        val client = createClient { install(WebSockets) }

        coroutineScope {
            val mac = async {
                client.webSocket("/ws") {
                    hello("mac")
                    send(Frame.Text(state("mac", 1000, playing = true)))
                    val release = next("release")
                    assertTrue(release["handoff"]!!.jsonPrimitive.boolean)
                    send(Frame.Text(state("mac", 42_000, playing = false)))
                    val devices = next("devices").let {
                        while (it["activeDeviceId"]?.jsonPrimitive?.content != "phone") return@let next("devices")
                        it
                    }
                    assertEquals("phone", devices["activeDeviceId"]!!.jsonPrimitive.content)
                }
            }
            client.webSocket("/ws") {
                hello("phone")
                while (true) {
                    val s = next("session")["state"]
                    if (s is JsonObject && s["playing"]?.jsonPrimitive?.boolean == true) break
                }
                send(Frame.Text("""{"type":"transfer","to":"phone"}"""))
                val takeover = next("takeover")["state"]!!.jsonObject
                assertEquals(42_000, takeover["positionMs"]!!.jsonPrimitive.long)
                assertEquals("phone", takeover["deviceId"]!!.jsonPrimitive.content)
                assertTrue(takeover["playing"]!!.jsonPrimitive.boolean)
            }
            mac.await()
        }
    }

    @Test
    fun `wrong token is rejected`() = testApplication {
        application { hubModule(Hub("secret")) }
        val client = createClient { install(WebSockets) }
        client.webSocket("/ws") {
            hello("mac", token = "nope")
            assertTrue(incoming.receiveCatching().isClosed || closeReason.await() != null)
        }
    }
}
