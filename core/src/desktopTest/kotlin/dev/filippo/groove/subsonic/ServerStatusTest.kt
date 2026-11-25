package dev.filippo.groove.subsonic

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerStatusTest {
    private val creds = Credentials("http://127.0.0.1:1", "u", "t", "s")

    @Test
    fun failureAsksForConfirmation() = runBlocking {
        var failures = 0
        val status = ServerStatus().apply { onFailure = { failures++ } }
        val client = SubsonicClient(HttpClient(), creds, status = status)
        runCatching { client.ping() }
        assertEquals(1, failures)
        assertTrue(status.reachable.value, "one failure alone shouldn't mark the server unreachable")
    }

    @Test
    fun offlineModeMakesNoRequest() = runBlocking {
        val status = ServerStatus().apply { offlineOnly.value = true }
        val client = SubsonicClient(HttpClient(), creds, status = status)
        assertFailsWith<OfflineException> { client.ping() }
        assertTrue(status.reachable.value, "offline mode shouldn't count as unreachable")
    }
}
