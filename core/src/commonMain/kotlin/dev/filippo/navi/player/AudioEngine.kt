package dev.filippo.navi.player

data class EngineItem(
    val id: String,
    val url: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long,
)

data class EngineState(
    val index: Int = -1,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
)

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
}
