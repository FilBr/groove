package dev.filippo.groove.cast

import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode

/** Routes playback to this device's engine or to a cast engine, carrying the queue over on each switch. */
internal class SwitchingEngine(private val local: AudioEngine) : AudioEngine {
    private var listener: EngineListener? = null
    private var active: AudioEngine = local
    private var items: List<EngineItem> = emptyList()
    private var repeat = RepeatMode.OFF

    val cast: CastEngine? get() = active as? CastEngine

    init {
        attach(local)
    }

    private fun attach(engine: AudioEngine) {
        engine.setListener(object : EngineListener {
            override fun onStateChanged(state: EngineState) {
                if (engine === active) listener?.onStateChanged(state)
            }
        })
    }

    /** Moves playback to [engine] (null for this device) at [index]/[positionMs]. */
    fun switchTo(engine: CastEngine?, index: Int, positionMs: Long, playing: Boolean, adopt: Boolean = false, freshItems: List<EngineItem>? = null) {
        val next = engine ?: local
        if (next === active) return
        if (freshItems != null) items = freshItems
        val previous = active
        previous.pause()
        (previous as? CastEngine)?.release()
        active = next
        attach(next)
        next.setRepeat(repeat)
        if (adopt && engine != null && index in items.indices) engine.adopt(items, index, playing)
        else if (items.isNotEmpty() && index in items.indices) next.setQueue(items, index, positionMs, playing)
        else listener?.onStateChanged(EngineState())
    }

    override fun setListener(listener: EngineListener) {
        this.listener = listener
    }

    override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        this.items = items
        active.setQueue(items, startIndex, startPositionMs, playWhenReady)
    }

    override fun play() = active.play()
    override fun pause() = active.pause()
    override fun seekTo(positionMs: Long) = active.seekTo(positionMs)
    override fun skipTo(index: Int) = active.skipTo(index)

    override fun addItems(items: List<EngineItem>) {
        this.items += items
        active.addItems(items)
    }

    override fun replaceQueue(items: List<EngineItem>, index: Int) {
        this.items = items
        active.replaceQueue(items, index)
    }

    override fun setRepeat(mode: Int) {
        repeat = mode
        active.setRepeat(mode)
    }

    override fun setCrossfadeMs(durationMs: Long) {
        local.setCrossfadeMs(durationMs)
    }
}
