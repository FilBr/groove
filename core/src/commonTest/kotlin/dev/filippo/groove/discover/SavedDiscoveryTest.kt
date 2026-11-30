package dev.filippo.groove.discover

import dev.filippo.groove.platform.ResponseCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SavedDiscoveryTest {
    private class MemoryCache : ResponseCache {
        val entries = mutableMapOf<String, String>()
        override fun read(key: String) = entries[key]
        override fun write(key: String, body: String) { entries[key] = body }
    }

    private val mixes = """{"sections":[{"id":"made","label":"Made for you","playlists":[
        {"key":"flow","name":"Flow","blurb":"Your songs, nonstop"},
        {"key":"daily-1","name":"Daily Mix 1","track_count":2,"cover_tiles":["/api/navidrome/cover/al-1?size=300","https://cdn.test/a.jpg"]}]}]}"""
    private val mix = """{"playlist":{"key":"daily-1","name":"Daily Mix 1","track_count":1,"songs":[
        {"position":0,"title":"Song","artist":"Artist","album":"Album","track_id":"t1","image_url":"/api/navidrome/cover/al-1"}]}}"""

    @Test
    fun usesSavedCopyWhenSoulSyncIsUnreachable() = runTest {
        val cache = MemoryCache()
        var up = true
        val http = HttpClient(MockEngine { request ->
            when {
                !up -> respond("<html>Sign in</html>", HttpStatusCode.OK)
                request.url.encodedPath.endsWith("/daily-1") -> respond(mix)
                request.url.encodedPath.endsWith("/discover-playlists") -> respond(mixes)
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        })
        val settings = SoulSyncSettings("https://soulsync.test", "key")
        val online = SoulSyncClient(http, settings, cache)
        assertEquals(listOf("Flow", "Daily Mix 1"), online.discovery.page(false).made.map { it.name })
        online.discovery.mix("daily-1")

        up = false
        val offline = SoulSyncClient(http, settings.copy(url = "http://192.168.0.5:8008"), cache)
        offline.discovery.loadSaved()
        val saved = offline.discovery.cachedPage!!.made
        assertTrue(saved.first().generated)
        assertEquals("al-1", offline.discovery.coverArtOf(saved[1].covers.first()))
        assertEquals("soulsync:/api/x.jpg", offline.discovery.imageKey("http://192.168.0.5:8008/api/x.jpg"))
        assertEquals(listOf("Song"), offline.discovery.mix("daily-1").tracks.map { it.title })
        assertEquals(2, offline.discovery.page(true).made.size)
    }
}
