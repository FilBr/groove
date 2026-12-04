package dev.filippo.groove.hub

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.util.AttributeKey
import kotlinx.coroutines.delay
import java.io.File
import kotlin.time.Duration.Companion.seconds

fun main() {
    val navidrome = System.getenv("NAVIDROME_URL")?.takeIf { it.isNotBlank() } ?: error("NAVIDROME_URL must be set")
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8090
    val data = File(System.getenv("DATA_DIR")?.takeIf { it.isNotBlank() } ?: "/data")
    val http = HttpClient(OkHttp) { install(HttpTimeout) { requestTimeoutMillis = 10_000 } }
    embeddedServer(Netty, port = port) {
        sidecarModule(Sidecar(FileDocStore(data)), NavidromeVerifier(http, navidrome))
    }.start(wait = true)
}

private val Verified = AttributeKey<Pair<String, String>>("verified")

fun Application.sidecarModule(sidecar: Sidecar, verifier: Verifier) {
    install(WebSockets) {
        pingPeriod = 20.seconds
        timeout = 45.seconds
        maxFrameSize = 1L shl 20
    }
    routing {
        get("/health") { call.respondText(HEALTH) }
        // Lets the apps find the sidecar through the reverse proxy, which forwards /groove/* unchanged.
        get("/groove/health") { call.respondText(HEALTH) }
        listOf("", "/groove").forEach { prefix -> route("$prefix/ws") { verified(verifier, sidecar) } }
    }
}

/** Checks the credentials before the WebSocket upgrade, so a refusal is a plain 401 the proxy (and CrowdSec) can see. */
private fun Route.verified(verifier: Verifier, sidecar: Sidecar) {
    install(
        createRouteScopedPlugin("Verify") {
            onCall { call ->
                val auth = Auth(
                    call.request.header("X-Groove-User"),
                    call.request.header("X-Groove-Token"),
                    call.request.header("X-Groove-Salt"),
                    call.request.header("X-Groove-Key"),
                )
                val device = call.request.header("X-Groove-Device")?.takeIf { it.isNotBlank() && it.length <= 128 }
                val user = if (device != null) verifier.username(auth) else null
                if (user == null) {
                    delay(500)
                    call.respond(HttpStatusCode.Unauthorized)
                } else {
                    call.attributes.put(Verified, user to device!!)
                }
            }
        },
    )
    webSocket {
        val (user, device) = call.attributes[Verified]
        sidecar.handle(this, user, device)
    }
    // Plain requests get the same check, so probing without credentials is refused too.
    get { call.respond(HttpStatusCode.UpgradeRequired) }
}

internal const val HEALTH = "groove-sidecar"
