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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

    @Test
    fun pairingQrEncodeAndParseRoundTrip() {
        val full = PairingQr("123456", "192.168.0.15", 47823)
        val encoded = full.encode()
        assertEquals("groove-pair://v1?code=123456&host=192.168.0.15&port=47823", encoded)
        assertEquals(full, PairingQr.parse(encoded))

        val noHostOrPort = PairingQr("654321", "   ", 0)
        assertEquals("groove-pair://v1?code=654321", noHostOrPort.encode())
        assertEquals(PairingQr("654321"), PairingQr.parse(noHostOrPort.encode()))

        assertEquals(PairingQr("123456"), PairingQr.parse("123456"))
        assertEquals(PairingQr("123456"), PairingQr.parse(" 123 456 "))
        assertEquals(PairingQr("123456"), PairingQr.parse("123-456"))

        assertNull(PairingQr.parse("12345"))
        assertNull(PairingQr.parse("https://example.com/123456"))
        assertNull(PairingQr.parse("groove-pair://v1?code=12"))
    }

    @Test
    fun otpRotatesAutomaticallyAndStaysOpen() = runTest(timeout = kotlin.time.Duration.parse("30s")) {
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val host = SettingsSync(
                    SyncedStore(Memory()), "A", { "Mac" }, scope, { true },
                    port = TEST_PORT + 1,
                    codeWindowMs = 500L,
                    graceWindowMs = 300L,
                ) {}
                host.startPairing()
                val firstCode = host.state.value.code
                val firstQr = host.state.value.qrPayload
                assertNotNull(firstCode)
                assertNotNull(firstQr)
                assertEquals(firstCode, PairingQr.parse(firstQr)?.code)

                var waited = 0
                while (host.state.value.code == firstCode && waited < 3_000) {
                    delay(50)
                    waited += 50
                }
                val secondCode = host.state.value.code
                val secondQr = host.state.value.qrPayload
                assertNotNull(secondCode, "Pairing mode must remain open after OTP rotation")
                assertNotEquals(firstCode, secondCode)
                assertNotNull(secondQr)
                assertEquals(secondCode, PairingQr.parse(secondQr)?.code)

                host.stopPairing()
                assertNull(host.state.value.code)
                assertNull(host.state.value.qrPayload)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun graceWindowAcceptsPreviousCodeAndClearsOnExpiryOrWrongGuess() = runTest(timeout = kotlin.time.Duration.parse("60s")) {
        withContext(Dispatchers.Default) {
            suspend fun waitPort(sync: SettingsSync): Int {
                var waited = 0
                while (PairingQr.parse(sync.state.value.qrPayload ?: "")?.port == null && waited < 3_000) {
                    delay(50)
                    waited += 50
                }
                return PairingQr.parse(sync.state.value.qrPayload!!)!!.port!!
            }

            // 1. Just-expired code still pairs during graceWindowMs.
            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val a = SyncedStore(Memory()).apply { write("server", "https://grace.example") }
                val b = SyncedStore(Memory())
                val host = SettingsSync(a, "A1", { "Mac" }, scope1, { true }, TEST_PORT + 2, codeWindowMs = 2_000L, graceWindowMs = 1_500L) {}
                val joiner = SettingsSync(b, "B1", { "Phone" }, scope1, { true }, TEST_PORT + 2) {}
                host.startPairing()
                val boundPort = waitPort(host)
                val oldCode = host.state.value.code!!
                var waited = 0
                while (host.state.value.code == oldCode && waited < 4_000) { delay(25); waited += 25 }
                assertNotEquals(oldCode, host.state.value.code)
                val login = joiner.join(PairingQr(oldCode, "127.0.0.1", boundPort).encode())
                assertEquals("https://grace.example", login["server"])
            } finally {
                scope1.cancel()
            }

            // 2. Previous code fails after graceWindowMs expires.
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val host = SettingsSync(SyncedStore(Memory()), "A2", { "Mac" }, scope2, { true }, TEST_PORT + 3, codeWindowMs = 600L, graceWindowMs = 150L) {}
                val joiner = SettingsSync(SyncedStore(Memory()), "B2", { "Phone" }, scope2, { true }, TEST_PORT + 3) {}
                host.startPairing()
                val boundPort = waitPort(host)
                val oldCode = host.state.value.code!!
                var waited = 0
                while (host.state.value.code == oldCode && waited < 3_000) { delay(25); waited += 25 }
                delay(250)
                assertFailsWith<Exception> { joiner.join(PairingQr(oldCode, "127.0.0.1", boundPort).encode()) }
            } finally {
                scope2.cancel()
            }

            // 3. A wrong guess clears previousCode immediately even inside graceWindowMs.
            val scope3 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val host = SettingsSync(SyncedStore(Memory()), "A3", { "Mac" }, scope3, { true }, TEST_PORT + 4, codeWindowMs = 2_000L, graceWindowMs = 1_800L) {}
                val joiner = SettingsSync(SyncedStore(Memory()), "B3", { "Phone" }, scope3, { true }, TEST_PORT + 4) {}
                host.startPairing()
                val boundPort = waitPort(host)
                val oldCode = host.state.value.code!!
                var waited = 0
                while (host.state.value.code == oldCode && waited < 4_000) { delay(25); waited += 25 }
                val currentCode = host.state.value.code!!
                val wrong = (0..9).map { "$it".repeat(6) }.first { it != oldCode && it != currentCode }
                assertFailsWith<Exception> { joiner.join(PairingQr(wrong, "127.0.0.1", boundPort).encode()) }
                assertFailsWith<Exception> { joiner.join(PairingQr(oldCode, "127.0.0.1", boundPort).encode()) }
            } finally {
                scope3.cancel()
            }
        }
    }

    @Test
    fun directQrJoinPairsDirectlyToHostPort() = runTest(timeout = kotlin.time.Duration.parse("30s")) {
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val a = SyncedStore(Memory()).apply {
                    write("server", "https://qr.example")
                    write("youtubeApiKey", "qr-yt")
                }
                val b = SyncedStore(Memory())
                // Use distinct UDP ports so UDP discovery cannot find host; pairing must use direct host:port from the QR URI.
                val host = SettingsSync(a, "AH", { "HostMac" }, scope, { true }, port = TEST_PORT + 5) {}
                val joiner = SettingsSync(b, "AJ", { "JoinPhone" }, scope, { true }, port = TEST_PORT + 6) {}
                host.startPairing()
                var waited = 0
                while (PairingQr.parse(host.state.value.qrPayload ?: "")?.port == null && waited < 3_000) {
                    delay(50)
                    waited += 50
                }
                val parsed = PairingQr.parse(host.state.value.qrPayload!!)!!
                assertNotNull(parsed.port)
                val directUri = PairingQr(parsed.code, "127.0.0.1", parsed.port).encode()
                val login = joiner.join(directUri)
                assertEquals("https://qr.example", login["server"])
                assertEquals("qr-yt", b.read("youtubeApiKey"))
            } finally {
                scope.cancel()
            }
        }
    }
}

// Not the real port, so a running Groove app can't answer the test.
private const val TEST_PORT = 47923
