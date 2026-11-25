package dev.filippo.groove.hub

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import kotlin.time.Duration.Companion.seconds

fun main() {
    val token = System.getenv("HUB_TOKEN")?.takeIf { it.isNotBlank() }
        ?: error("HUB_TOKEN must be set")
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8090
    embeddedServer(Netty, port = port) { hubModule(Hub(token)) }.start(wait = true)
}

fun Application.hubModule(hub: Hub) {
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 30.seconds
    }
    routing {
        get("/health") { call.respondText("ok") }
        webSocket("/ws") { hub.handle(this) }
    }
}
