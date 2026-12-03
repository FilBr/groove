package dev.filippo.groove.subsonic

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerVersionTest {
    private fun versionFrom(body: String) = runBlocking {
        val http = HttpClient(MockEngine { respond(body, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())) })
        SubsonicClient(http, Credentials("https://music.test", "me", "t", "s")).serverVersion()
    }

    @Test
    fun navidromeReportsItsNameAndVersionWithoutTheCommit() = assertEquals(
        "Navidrome 0.65.0",
        versionFrom("""{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","serverVersion":"0.65.0 (b2debbb3)","openSubsonic":true}}"""),
    )

    @Test
    fun aPlainSubsonicServerReportsNothing() = assertEquals(
        null,
        versionFrom("""{"subsonic-response":{"status":"ok","version":"1.16.1"}}"""),
    )
}
