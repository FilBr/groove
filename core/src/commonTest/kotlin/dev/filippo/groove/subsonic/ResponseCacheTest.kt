package dev.filippo.groove.subsonic

import dev.filippo.groove.platform.ResponseCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResponseCacheTest {
    private class MemoryCache : ResponseCache {
        val entries = mutableMapOf<String, String>()
        override fun read(key: String) = entries[key]
        override fun write(key: String, body: String) { entries[key] = body }
    }

    private val body = """{"subsonic-response":{"status":"ok","albumList2":{"album":[{"id":"a1","name":"Evolve"}]}}}"""
    private val creds = Credentials("https://music.test", "me", "token", "salt")

    @Test
    fun storesAndReturnsAlbumLists() = runTest {
        val cache = MemoryCache()
        val client = SubsonicClient(HttpClient(MockEngine { respond(body) }), creds, cache)

        assertNull(client.cachedAlbumList("newest", 24, 0))
        client.albumList("newest", 24, 0)

        assertEquals(listOf("Evolve"), client.cachedAlbumList("newest", 24, 0)?.map { it.name })
        assertNull(client.cachedAlbumList("recent", 24, 0))
        val otherUser = SubsonicClient(HttpClient(MockEngine { respond(body) }), creds.copy(username = "you"), cache)
        assertNull(otherUser.cachedAlbumList("newest", 24, 0))
    }

    @Test
    fun ignoresUnreadableEntries() = runTest {
        val cache = MemoryCache()
        val client = SubsonicClient(HttpClient(MockEngine { respond(body) }), creds, cache)
        client.albumList("newest", 24, 0)
        assertEquals(1, cache.entries.size)
        cache.entries.keys.toList().forEach { cache.entries[it] = "garbage" }
        assertNull(client.cachedAlbumList("newest", 24, 0))
    }
}
