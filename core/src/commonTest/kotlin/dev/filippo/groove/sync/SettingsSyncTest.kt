package dev.filippo.groove.sync

import dev.filippo.groove.platform.KeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SettingsSyncTest {
    private class Memory : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    @Test
    fun setUpThenSync() = runTest(timeout = kotlin.time.Duration.parse("60s")) { withContext(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val a = SyncedStore(Memory())
        val b = SyncedStore(Memory())
        a.write("youtubeApiKey", "yt-key")
        a.write("server", "https://music.example")
        a.write("token", "tok")
        val hostApplied = mutableListOf<Set<String>>()
        val host = SettingsSync(a, "A", { "Mac" }, scope, { true }, TEST_PORT) { hostApplied += it }
        val joiner = SettingsSync(b, "B", { "Phone" }, scope, { true }, TEST_PORT) {}
        var hostDoc = "mac-search"
        var joinerDoc = ""
        host.share("doc", { hostDoc }, { hostDoc = maxOf(hostDoc, it) })
        joiner.share("doc", { joinerDoc }, { joinerDoc = maxOf(joinerDoc, it) })
        host.startPairing()
        delay(500)
        val code = host.state.value.code!!
        val wrong = code.map { ((it - '0' + 1) % 10).digitToChar() }.joinToString("")
        assertFailsWith<Exception> { joiner.join(wrong) }
        val fresh = host.state.value.code!!
        assertTrue(fresh != code)
        val login = joiner.join(fresh)
        assertEquals("https://music.example", login["server"])
        assertEquals("yt-key", b.read("youtubeApiKey"))
        assertEquals("mac-search", joinerDoc)
        assertEquals(listOf("Mac"), joiner.state.value.peers.map { it.name })
        delay(300)
        assertEquals(listOf("Phone"), host.state.value.peers.map { it.name })

        delay(10)
        b.write("castHidden", "uuid\tKitchen")
        joiner.syncNow()
        var waited = 0
        while (a.read("castHidden") == null && waited < 8000) { delay(100); waited += 100 }
        assertEquals("uuid\tKitchen", a.read("castHidden"))
        assertTrue(hostApplied.any { "castHidden" in it })
        joinerDoc = "phone-search"
        joiner.syncNow()
        waited = 0
        while (hostDoc != "phone-search" && waited < 8000) { delay(100); waited += 100 }
        assertEquals("phone-search", hostDoc)
        scope.cancel()
    } }
}

// Not the real port, so a running Groove app can't answer the test.
private const val TEST_PORT = 47923
