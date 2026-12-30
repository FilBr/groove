package dev.filippo.groove.player

data class EngineItem(
    val id: String,
    val url: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val coverArt: String?,
    val durationMs: Long,
    val suffix: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

data class EngineState(
    val index: Int = -1,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
)

object RepeatMode {
    const val OFF = 0
    const val ALL = 1
    const val ONE = 2
}

interface EngineListener {
    fun onStateChanged(state: EngineState)
}

/** Platform audio backend. Owns the play queue so lock-screen and media-key controls keep working. */
interface AudioEngine {
    fun setListener(listener: EngineListener)
    fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun skipTo(index: Int)

    /** Appends to the queue without interrupting playback; resumes if playback had stopped at the end. */
    fun addItems(items: List<EngineItem>)

    /** Replaces the queue around the current item without interrupting it; [index] is its position in [items]. */
    fun replaceQueue(items: List<EngineItem>, index: Int)

    /** One of [RepeatMode]. */
    fun setRepeat(mode: Int)

    /** Crossfade overlap between consecutive tracks in milliseconds; 0 disables crossfade (gapless). */
    fun setCrossfadeMs(durationMs: Long) {}
}
