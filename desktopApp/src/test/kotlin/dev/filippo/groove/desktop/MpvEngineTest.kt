package dev.filippo.groove.desktop

import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Needs libmpv installed; generates pure-Kotlin WAV sine tones and plays to silent output (`ao=null`). */
class MpvEngineTest {
    private lateinit var engine: MpvEngine
    private val states = CopyOnWriteArrayList<EngineState>()
    private val dir = File(System.getProperty("java.io.tmpdir"), "groove-mpv-test").apply { mkdirs() }

    private fun tone(name: String, seconds: Int, hz: Int): EngineItem {
        val f = File(dir, "$name.wav")
        if (!f.exists()) writeWavTone(f, seconds, hz)
        return EngineItem(name, f.path, name, null, null, null, seconds * 1000L)
    }

    private fun writeWavTone(file: File, seconds: Int, hz: Int) {
        val sampleRate = 8000
        val sampleCount = sampleRate * seconds
        val dataBytes = sampleCount * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataBytes)
        val step = 2.0 * PI * hz / sampleRate
        for (i in 0 until sampleCount) {
            buf.putShort((sin(i * step) * 8000.0).toInt().toShort())
        }
        file.writeBytes(buf.array())
    }

    private val last get() = states.lastOrNull() ?: EngineState()

    private fun waitFor(timeoutMs: Long = 8_000, what: String, check: (EngineState) -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check(last)) return
            Thread.sleep(50)
        }
        error("Timed out waiting for $what; last state $last")
    }

    @BeforeTest
    fun setUp() {
        engine = MpvEngine(mapOf("ao" to "null"))
        engine.setListener(object : EngineListener { override fun onStateChanged(state: EngineState) { states += state } })
    }

    @AfterTest
    fun tearDown() = engine.release()

    @Test
    fun playsThroughTheQueueAndStopsAtTheEnd() {
        val items = listOf(tone("a", 2, 440), tone("b", 2, 550), tone("c", 2, 660))
        engine.setQueue(items, 0, 0, true)
        waitFor(what = "playing a") { it.index == 0 && it.playing && !it.buffering }
        waitFor(what = "advance to b") { it.index == 1 }
        waitFor(what = "advance to c") { it.index == 2 }
        waitFor(what = "end") { it.index == 2 && !it.playing && it.positionMs == it.durationMs }
        engine.play()
        waitFor(what = "replay c") { it.index == 2 && it.playing }
    }

    @Test
    fun seeksPausesAndSkips() {
        val items = listOf(tone("long1", 20, 300), tone("long2", 20, 350))
        engine.setQueue(items, 0, 5_000, false)
        waitFor(what = "loaded paused") { it.index == 0 && !it.buffering && !it.playing }
        engine.play()
        waitFor(what = "position past start") { it.playing && it.positionMs >= 5_000 }
        engine.seekTo(15_000)
        waitFor(what = "seek") { it.positionMs in 15_000..17_000 }
        engine.pause()
        waitFor(what = "paused") { !it.playing }
        engine.skipTo(1)
        waitFor(what = "skip") { it.index == 1 && it.playing && it.positionMs < 3_000 }
    }

    @Test
    fun followsQueueEditsAndRepeat() {
        val a = tone("a", 2, 440)
        val b = tone("b", 2, 550)
        val c = tone("c", 2, 660)
        engine.setQueue(listOf(a, b), 0, 0, true)
        waitFor(what = "playing a") { it.index == 0 && it.playing }
        engine.replaceQueue(listOf(a, c, b), 0)
        waitFor(what = "c next") { it.index == 1 }
        assertEquals(1, last.index)
        engine.setRepeat(RepeatMode.ONE)
        Thread.sleep(2_600)
        assertEquals(1, last.index, "repeat one stays on c")
        assertTrue(last.playing)
        engine.setRepeat(RepeatMode.OFF)
        waitFor(what = "b after c") { it.index == 2 }
        engine.addItems(listOf(a))
        waitFor(what = "added a") { it.index == 3 }
        waitFor(what = "end") { !it.playing && it.positionMs == it.durationMs }
        assertFalse(last.playing)
    }

    @Test
    fun sendsPerItemHttpHeadersAcrossMixedQueue() {
        val fileA = File(tone("hdr-a", 1, 440).url)
        val fileB = File(tone("hdr-b", 1, 550).url)
        val seen = java.util.concurrent.ConcurrentHashMap<String, String>()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/a") { ex ->
            seen["a"] = ex.requestHeaders.getFirst("X-Server").orEmpty() + "|" + ex.requestHeaders.getFirst("X-Extra").orEmpty()
            val bytes = fileA.readBytes()
            ex.responseHeaders.add("Content-Type", "audio/flac")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/b") { ex ->
            seen["b"] = ex.requestHeaders.getFirst("X-Server").orEmpty() + "|" + ex.requestHeaders.getFirst("X-Extra").orEmpty()
            val bytes = fileB.readBytes()
            ex.responseHeaders.add("Content-Type", "audio/flac")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val items = listOf(
                EngineItem("s1:a", "$base/a", "A", null, null, null, 1000L, headers = mapOf("X-Server" to "one", "X-Extra" to "alpha,beta")),
                EngineItem("s2:b", "$base/b", "B", null, null, null, 1000L, headers = mapOf("X-Server" to "two")),
            )
            engine.setQueue(items, 0, 0, true)
            waitFor(what = "advance to b") { it.index == 1 }
            waitFor(what = "end") { it.index == 1 && !it.playing && it.positionMs == it.durationMs }
            assertEquals("one|alpha,beta", seen["a"])
            assertEquals("two|", seen["b"])
        } finally {
            server.stop(0)
        }
    }
}
