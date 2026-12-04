package dev.filippo.groove.hub

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SidecarTest {
    // "pw-<user>" is that user's password, as Navidrome would check it.
    private val verifier = Verifier { auth -> auth.username?.takeIf { auth.token == "pw-$it" } }

    private suspend fun HttpClient.connect(user: String, device: String, password: String = "pw-$user") =
        webSocketSession("/groove/ws") {
            header("X-Groove-User", user)
            header("X-Groove-Token", password)
            header("X-Groove-Salt", "salt")
            header("X-Groove-Device", device)
        }

    private suspend fun DefaultClientWebSocketSession.next(type: String, within: Long = 5_000): Wire? = withTimeoutOrNull(within) {
        while (true) {
            val wire = Json.decodeFromString(Wire.serializer(), (incoming.receive() as Frame.Text).readText())
            if (wire.t == type) return@withTimeoutOrNull wire
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    private suspend fun DefaultClientWebSocketSession.say(wire: Wire) =
        send(Frame.Text(Json.encodeToString(Wire.serializer(), wire)))

    @Test
    fun relaysOnlyBetweenTheSameUsersDevices() = testApplication {
        application { sidecarModule(Sidecar(MemoryDocStore()), verifier) }
        val http = createClient { install(WebSockets) }
        listOf("/health", "/groove/health").forEach {
            assertEquals(HEALTH, http.get(it).bodyAsText(), it)
        }

        val mac = http.connect("filippo", "mac")
        assertEquals("filippo", mac.next("ok")!!.user)
        mac.next("ready")
        mac.say(Wire("msg", kind = "continuity", body = "mac status"))

        val phone = http.connect("Filippo", "phone")
        // A device that connects gets the others' latest status straight away.
        assertEquals(Wire("msg", from = "mac", kind = "continuity", body = "mac status"), phone.next("msg"))
        phone.next("ready")
        val guest = http.connect("guest", "tablet")
        guest.next("ready")

        phone.say(Wire("msg", kind = "continuity", body = "phone status"))
        assertEquals("phone status", mac.next("msg")!!.body)
        assertNull(guest.next("msg", within = 500))

        guest.say(Wire("msg", kind = "continuity", body = "guest status"))
        mac.say(Wire("msg", kind = "unknown", body = "ignored"))
        assertNull(phone.next("msg", within = 500))
        listOf(mac, phone, guest).forEach { it.close() }
    }

    @Test
    fun keepsEncryptedSearchHistoryPerUserAndRefusesPlaintext() = testApplication {
        val docs = MemoryDocStore()
        application { sidecarModule(Sidecar(docs), verifier) }
        val http = createClient { install(WebSockets) }
        val sealed = "e2e1:0123456789abcdef:c2VhbGVk"

        val mac = http.connect("filippo", "mac")
        mac.next("ready")
        mac.say(Wire("doc", name = "searchHistory", body = "{\"items\":[\"secret\"]}"))
        mac.say(Wire("doc", name = "searchHistory", body = sealed))
        mac.say(Wire("doc", name = "settings", body = sealed))
        withTimeout(5_000) { while (docs.read("filippo", "searchHistory") == null) kotlinx.coroutines.delay(50) }
        assertEquals(sealed, docs.read("filippo", "searchHistory"))

        val phone = http.connect("filippo", "phone")
        assertEquals(sealed, phone.next("doc")!!.body)
        val guest = http.connect("guest", "tablet")
        assertNull(guest.next("doc", within = 500))
        assertNull(docs.read("filippo", "settings"))
        listOf(mac, phone, guest).forEach { it.close() }
    }

    @Test
    fun refusesUnverifiedConnections() = testApplication {
        application { sidecarModule(Sidecar(MemoryDocStore()), verifier) }
        val http = createClient { install(WebSockets) }
        assertTrue(runCatching { http.connect("filippo", "mac", password = "wrong") }.isFailure)
        val handshake = createClient {}.get("/groove/ws") {
            header("X-Groove-User", "filippo"); header("X-Groove-Token", "wrong"); header("X-Groove-Salt", "s"); header("X-Groove-Device", "mac")
        }
        assertEquals(HttpStatusCode.Unauthorized, handshake.status)
    }
}
