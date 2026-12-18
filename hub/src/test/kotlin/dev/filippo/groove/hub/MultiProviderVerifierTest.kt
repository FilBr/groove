package dev.filippo.groove.hub

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MultiProviderVerifierTest {
    @Test
    fun jellyfinVerifierAcceptsValidTokenAndIgnoresClientUsername() = runBlocking {
        var calls = 0
        val http = HttpClient(MockEngine { request ->
            calls++
            assertEquals("/Users/Me", request.url.encodedPath)
            val token = request.headers["X-Emby-Token"]
            if (token == "jf-valid-token") {
                respond("""{"Name":"alice","Id":"user-1"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val verifier = JellyfinVerifier(http, "https://jf.example.test")

        // Server-verified username is returned even when client supplies a different username.
        assertEquals("alice", verifier.username(Auth(username = "spoofed", provider = "jellyfin", accessToken = "jf-valid-token")))
        // Cached on second call.
        assertEquals("alice", verifier.username(Auth(provider = "jellyfin", accessToken = "jf-valid-token")))
        assertEquals(1, calls)

        // Invalid token and wrong provider are rejected.
        assertNull(verifier.username(Auth(username = "alice", provider = "jellyfin", accessToken = "bad-token")))
        assertNull(verifier.username(Auth(provider = "plex", accessToken = "jf-valid-token")))
        assertNull(verifier.username(Auth(username = "alice", token = "sub", salt = "s")))
    }

    @Test
    fun plexVerifierAcceptsValidTokenAndIgnoresClientUsername() = runBlocking {
        var calls = 0
        val http = HttpClient(MockEngine { request ->
            calls++
            assertEquals("https://plex.tv/api/v2/user", request.url.toString())
            val token = request.headers["X-Plex-Token"]
            if (token == "plex-valid-token") {
                respond("""{"id":42,"username":"bob","email":"bob@example.test"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond("""{"errors":[{"code":1001,"message":"Invalid token"}]}""", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val verifier = PlexVerifier(http)

        assertEquals("bob", verifier.username(Auth(username = "attacker", provider = "plex", accessToken = "plex-valid-token")))
        assertEquals("bob", verifier.username(Auth(provider = "plex", accessToken = "plex-valid-token")))
        assertEquals(1, calls)

        assertNull(verifier.username(Auth(username = "bob", provider = "plex", accessToken = "wrong")))
        assertNull(verifier.username(Auth(provider = "jellyfin", accessToken = "plex-valid-token")))
    }

    @Test
    fun compositeVerifierAndSidecarRouteJellyfinAndPlexHeaders() = testApplication {
        val mockHttp = HttpClient(MockEngine { request ->
            when {
                request.url.host == "jf.example.test" && request.headers["X-Emby-Token"] == "jf-ok" ->
                    respond("""{"Name":"alice"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                request.url.host == "plex.tv" && request.headers["X-Plex-Token"] == "px-ok" ->
                    respond("""{"username":"bob"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                else ->
                    respond("""{"error":"denied"}""", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val verifier = CompositeVerifier.fromEnv(mockHttp) { key ->
            when (key) {
                "GROOVE_JELLYFIN_URL" -> "https://jf.example.test"
                "GROOVE_PLEX_ENABLED" -> "true"
                else -> null
            }
        }
        application { sidecarModule(Sidecar(MemoryDocStore()), verifier) }

        val wsClient = createClient { install(WebSockets) }
        val jfSession = wsClient.webSocketSession("/groove/ws") {
            header("X-Emby-Token", "jf-ok")
            header("X-Groove-User", "spoofed")
            header("X-Groove-Device", "mac-1")
        }
        val jfOk = Json.decodeFromString(Wire.serializer(), (jfSession.incoming.receive() as Frame.Text).readText())
        assertEquals("ok", jfOk.t)
        assertEquals("alice", jfOk.user)
        jfSession.close()

        val pxSession = wsClient.webSocketSession("/groove/ws") {
            header("X-Plex-Token", "px-ok")
            header("X-Groove-Device", "phone-1")
        }
        val pxOk = Json.decodeFromString(Wire.serializer(), (pxSession.incoming.receive() as Frame.Text).readText())
        assertEquals("ok", pxOk.t)
        assertEquals("bob", pxOk.user)
        pxSession.close()

        val bad = createClient {}.get("/groove/ws") {
            header("X-Emby-Token", "jf-bad")
            header("X-Groove-Device", "mac-1")
        }
        assertEquals(HttpStatusCode.Unauthorized, bad.status)

        assertFailsWith<IllegalStateException> {
            CompositeVerifier.fromEnv(mockHttp) { null }
        }
    }

    @Test
    fun webDavLmsAndEmbyVerifiersAuthenticateAgainstTheirServers() = runBlocking {
        val http = HttpClient(MockEngine { request ->
            when {
                request.url.host == "webdav.test" -> {
                    val auth = request.headers[HttpHeaders.Authorization]
                    if (auth == "Basic YWxpY2U6c2VjcmV0") respond("", HttpStatusCode.OK)
                    else respond("", HttpStatusCode.Unauthorized)
                }
                request.url.host == "lms.test" && request.url.encodedPath == "/jsonrpc.js" -> {
                    respond("""{"id":1,"result":{"version":"9.0.0"}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                request.url.host == "emby.test" && request.url.encodedPath == "/Users/Me" -> {
                    if (request.headers["X-Emby-Token"] == "emby-tok") {
                        respond("""{"Name":"carol","Id":"u-3"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    } else {
                        respond("", HttpStatusCode.Unauthorized)
                    }
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        })
        val env = mapOf(
            "GROOVE_EMBY_URL" to "https://emby.test",
            "GROOVE_WEBDAV_URL" to "https://webdav.test/music",
            "GROOVE_LMS_URL" to "http://lms.test:9000",
        )
        val verifier = CompositeVerifier.fromEnv(http) { env[it] }

        assertEquals("carol", verifier.username(Auth(provider = "emby", accessToken = "emby-tok")))
        assertNull(verifier.username(Auth(provider = "jellyfin", accessToken = "emby-tok")))
        assertEquals("alice", verifier.username(Auth(provider = "webdav", authorization = "Basic YWxpY2U6c2VjcmV0")))
        assertNull(verifier.username(Auth(provider = "webdav", authorization = "Basic YmFkOmJhZA==")))
        assertEquals("lms", verifier.username(Auth(provider = "lms")))
        assertEquals("filippo", verifier.username(Auth(provider = "lms", username = "filippo")))
    }
}
