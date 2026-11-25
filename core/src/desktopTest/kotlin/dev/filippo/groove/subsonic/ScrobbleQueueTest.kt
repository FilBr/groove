package dev.filippo.groove.subsonic

import dev.filippo.groove.platform.KeyValueStore
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScrobbleQueueTest {
    private class MemoryStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String) = values[key]
        override fun write(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
    }

    @Test
    fun keepsPlaysUntilSent() = runBlocking {
        val store = MemoryStore()
        val queue = ScrobbleQueue(store)
        queue.add(ScrobbleQueue.Play("a", 1))
        queue.add(ScrobbleQueue.Play("b", 2))
        queue.add(ScrobbleQueue.Play("c", 3))
        assertEquals(3, ScrobbleQueue(store).pending.size)

        // A failure stops the flush and keeps that play and the ones after it, in order.
        val sent = mutableListOf<String>()
        queue.flush { if (it.songId == "b") error("offline") else sent += it.songId }
        assertEquals(listOf("a"), sent)
        assertEquals(listOf(ScrobbleQueue.Play("b", 2), ScrobbleQueue.Play("c", 3)), queue.pending)

        queue.flush { sent += it.songId }
        assertEquals(listOf("a", "b", "c"), sent)
        assertNull(store.values["pendingScrobbles"])
    }
}
