package dev.filippo.groove.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.filippo.groove.platform.KeyValueStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class MainThreadSendTest {
    private class Memory : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    @Test
    fun messagesSentFromTheMainThreadArrive() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = SettingsSync(SyncedStore(Memory()), "host", { "host" }, scope, { true }, PORT) {}
            val guest = SettingsSync(SyncedStore(Memory()), "guest", { "guest" }, scope, { true }, PORT) {}
            host.startPairing()
            delay(500)
            guest.join(host.state.value.code!!)
            val received = CompletableDeferred<String>()
            host.onMessage = { _, kind, body -> if (kind == "test") received.complete(body) }

            withContext(Dispatchers.Main) { guest.sendToPeers("test", "hello") }
            assertEquals("hello", withTimeout(5_000) { received.await() })
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        const val PORT = 47927
    }
}
