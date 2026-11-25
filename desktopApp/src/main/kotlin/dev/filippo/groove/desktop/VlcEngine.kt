package dev.filippo.groove.desktop

import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import java.util.concurrent.Executors

/** Plays the queue through libVLC. All VLC calls run on one dedicated thread, never from VLC callbacks. */
class VlcEngine : AudioEngine {
    private val vlcThread = Executors.newSingleThreadExecutor { Thread(it, "vlc").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + vlcThread.asCoroutineDispatcher())

    private val factory: MediaPlayerFactory
    private val mp: MediaPlayer

    private var items: List<EngineItem> = emptyList()
    private var repeat = RepeatMode.OFF
    private val _state = MutableStateFlow(EngineState())
    override fun setListener(listener: EngineListener) {
        scope.launch { _state.collect { listener.onStateChanged(it) } }
    }

    init {
        NativeDiscovery().discover()
        factory = MediaPlayerFactory("--no-video", "--quiet")
        mp = factory.mediaPlayers().newMediaPlayer()
        mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun finished(mediaPlayer: MediaPlayer) { scope.launch { advance() } }
            override fun error(mediaPlayer: MediaPlayer) { scope.launch { advance() } }
            override fun playing(mediaPlayer: MediaPlayer) { _state.update { it.copy(playing = true, buffering = false) } }
            override fun paused(mediaPlayer: MediaPlayer) { _state.update { it.copy(playing = false) } }
            override fun stopped(mediaPlayer: MediaPlayer) { _state.update { it.copy(playing = false) } }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) {
                _state.update { it.copy(buffering = newCache < 100f) }
            }
        })
        scope.launch {
            while (true) {
                delay(500)
                if (_state.value.index >= 0) {
                    val length = mp.status().length()
                    _state.update { it.copy(positionMs = mp.status().time().coerceAtLeast(0), durationMs = if (length > 0) length else it.durationMs) }
                }
            }
        }
    }

    private fun start(index: Int, positionMs: Long, play: Boolean) {
        val item = items.getOrNull(index) ?: return
        _state.value = EngineState(index = index, positionMs = positionMs, durationMs = item.durationMs, playing = false, buffering = true)
        val options = if (positionMs > 0) arrayOf(":start-time=${positionMs / 1000.0}") else emptyArray()
        if (play) mp.media().play(item.url, *options) else mp.media().prepare(item.url, *options)
    }

    private fun advance() {
        val next = _state.value.index + 1
        if (repeat == RepeatMode.ONE) start(_state.value.index, 0, play = true)
        else if (next < items.size) start(next, 0, play = true)
        else if (repeat == RepeatMode.ALL && items.isNotEmpty()) start(0, 0, play = true)
        else _state.update { it.copy(playing = false, positionMs = it.durationMs) }
    }

    override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        scope.launch {
            this@VlcEngine.items = items
            start(startIndex, startPositionMs, playWhenReady)
        }
    }

    override fun play() {
        scope.launch {
            val s = _state.value
            when {
                s.index < 0 -> Unit
                !mp.status().isPlayable || s.positionMs >= s.durationMs && s.durationMs > 0 && !mp.status().isPlaying ->
                    start(s.index, if (s.positionMs >= s.durationMs) 0 else s.positionMs, play = true)
                else -> mp.controls().play()
            }
        }
    }

    override fun pause() { scope.launch { mp.controls().setPause(true) } }

    override fun seekTo(positionMs: Long) {
        scope.launch {
            mp.controls().setTime(positionMs)
            _state.update { it.copy(positionMs = positionMs) }
        }
    }

    override fun skipTo(index: Int) { scope.launch { start(index, 0, play = true) } }

    override fun addItems(items: List<EngineItem>) {
        scope.launch {
            val s = _state.value
            val ended = s.index == this@VlcEngine.items.lastIndex && !s.playing && s.durationMs > 0 && s.positionMs >= s.durationMs
            this@VlcEngine.items = this@VlcEngine.items + items
            if (ended) start(s.index + 1, 0, play = true)
        }
    }

    override fun replaceQueue(items: List<EngineItem>, index: Int) {
        scope.launch {
            this@VlcEngine.items = items
            _state.update { it.copy(index = index) }
        }
    }

    override fun setRepeat(mode: Int) { scope.launch { repeat = mode } }

    fun release() {
        runCatching { mp.controls().stop(); mp.release(); factory.release() }
    }
}
