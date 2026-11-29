package dev.filippo.groove.player

import dev.filippo.groove.subsonic.Credentials
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.Test
import kotlin.test.assertEquals

class QueueEditTest {
    private class Engine : AudioEngine {
        private var listener: EngineListener? = null
        var items = emptyList<EngineItem>()
        var index = -1
        override fun setListener(listener: EngineListener) { this.listener = listener }
        override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) { this.items = items; set(startIndex) }
        override fun play() {}
        override fun pause() {}
        override fun seekTo(positionMs: Long) {}
        override fun skipTo(index: Int) = set(index)
        override fun addItems(items: List<EngineItem>) { this.items += items }
        override fun replaceQueue(items: List<EngineItem>, index: Int) { this.items = items; set(index) }
        override fun setRepeat(mode: Int) {}
        private fun set(i: Int) { index = i; listener?.onStateChanged(EngineState(index = i)) }
    }

    private val client = SubsonicClient(HttpClient(MockEngine { respond("") }), Credentials("https://music.test", "me", "t", "s"))
    private val engine = Engine()
    private val player = PlayerController(engine, { client }, TestScope(UnconfinedTestDispatcher()))

    private fun songs(vararg ids: String) = ids.map { Song(it, it) }
    private fun ids() = player.state.value.queue.map { it.id }

    @Test
    fun addsToTheEndOfAnAlbum() {
        player.load(songs("a", "b", "c"), 0)
        player.enqueue(songs("x"))
        player.enqueue(songs("y"))
        assertEquals(listOf("a", "b", "c", "x", "y"), ids())
        assertEquals(ids(), engine.items.map { it.id })
    }

    @Test
    fun addsBeforeAutoplayPicksInOrder() {
        player.load(songs("a"), 0)
        player.append(songs("r1", "r2"), fromRadio = true)
        player.skipTo(1)
        player.enqueue(songs("x"))
        player.enqueue(songs("y"))
        assertEquals(listOf("a", "r1", "x", "y", "r2"), ids())
        assertEquals(1, player.state.value.index)
    }

    @Test
    fun movesAndRemovesAroundThePlayingSong() {
        player.load(songs("a", "b", "c", "d"), 1)
        player.move(3, 0)
        assertEquals(listOf("d", "a", "b", "c"), ids())
        assertEquals("b", player.state.value.current?.id)
        player.remove(0)
        assertEquals(listOf("a", "b", "c"), ids())
        assertEquals("b", player.state.value.current?.id)
        player.move(2, 1)
        assertEquals(listOf("a", "c", "b"), ids())
        assertEquals("b", player.state.value.current?.id)
    }

    @Test
    fun playNextGoesRightAfterThePlayingSong() {
        player.load(songs("a", "b", "c"), 0)
        player.playNext(songs("x"))
        player.playNext(songs("y"))
        assertEquals(listOf("a", "y", "x", "b", "c"), ids())
    }
}
