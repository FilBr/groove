package dev.filippo.groove.player

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HandOverTest {
    private class Memory : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun read(key: String) = map[key]
        override fun write(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class Engine : AudioEngine {
        private var listener: EngineListener? = null
        private var index = -1
        private var playing = false
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) { index = startIndex; playing = playWhenReady; emit() }
        override fun play() { playing = true; emit() }
        override fun pause() { playing = false; emit() }
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) {}
        override fun addItems(items: List<EngineItem>) {}
        override fun replaceQueue(items: List<EngineItem>, index: Int) {}
        override fun setRepeat(mode: Int) {}
        private fun emit() = listener?.onStateChanged(EngineState(index, 42_000, 180_000, playing, false))
    }

    @Test
    fun noSaveAfterHandingOverUntilPlaybackResumesHere() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val saves = java.util.concurrent.CopyOnWriteArrayList<String>()
        val ok = """{"subsonic-response":{"status":"ok","version":"1.16.1"}}"""
        val http = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.contains("savePlayQueue")) saves += request.url.encodedPath
            respond(ok, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val client = SubsonicClient(http, Credentials("https://music.test", "me", "t", "s"))
        val player = PlayerController(Engine(), { client }, scope)
        val memory = QueueMemory(Memory(), player, { client }, scope)
        memory.restore()
        player.load(listOf(Song("a", "A", duration = 180)))
        delay(500)

        player.pause()
        memory.handOver(42_000)
        delay(500)
        val afterHandOver = saves.size
        player.seekTo(10_000)
        delay(500)
        assertEquals(afterHandOver, saves.size)

        player.play()
        delay(500)
        assertTrue(saves.size > afterHandOver)
        scope.cancel()
    }
}
