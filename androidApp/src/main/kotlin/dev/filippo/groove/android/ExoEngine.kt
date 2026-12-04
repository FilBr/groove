package dev.filippo.groove.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/** ExoPlayer-backed engine; the same player instance is exposed to the media session for the notification. */
class ExoEngine(context: Context, headers: () -> Map<String, String>) : AudioEngine {
    private val itemHeaders = ConcurrentHashMap<String, Map<String, String>>()

    private val httpFactory = DataSource.Factory {
        val base = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).createDataSource()
        object : DataSource by base {
            override fun open(dataSpec: DataSpec): Long {
                base.clearAllRequestProperties()
                val reqHeaders = itemHeaders[dataSpec.uri.toString()]?.takeIf { it.isNotEmpty() } ?: headers()
                reqHeaders.forEach { (k, v) -> base.setRequestProperty(k, v) }
                return base.open(dataSpec)
            }
        }
    }

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // DefaultDataSource reads downloaded and cached file:// songs directly and streams the rest.
        .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory)))
        .build()

    private val _state = MutableStateFlow(EngineState())
    private var listener: EngineListener? = null

    override fun setListener(listener: EngineListener) {
        this.listener = listener
        listener.onStateChanged(_state.value)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 500)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = update()
        })
        handler.post(poll)
    }

    private fun update() {
        val ended = player.playbackState == Player.STATE_ENDED
        _state.value = EngineState(
            index = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex,
            positionMs = player.currentPosition,
            durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0,
            playing = player.playWhenReady && !ended && player.playbackState != Player.STATE_IDLE,
            buffering = player.playbackState == Player.STATE_BUFFERING,
        )
        listener?.onStateChanged(_state.value)
    }

    override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        player.setMediaItems(
            items.map(::mediaItem),
            startIndex,
            startPositionMs,
        )
        player.prepare()
        player.playWhenReady = playWhenReady
        update()
    }

    override fun addItems(items: List<EngineItem>) {
        val ended = player.playbackState == Player.STATE_ENDED
        player.addMediaItems(items.map(::mediaItem))
        if (ended) {
            player.seekTo(player.mediaItemCount - items.size, 0)
            player.play()
        }
        update()
    }

    private fun mediaItem(item: EngineItem): MediaItem {
        if (item.headers.isNotEmpty()) itemHeaders[item.url] = item.headers else itemHeaders.remove(item.url)
        return MediaItem.Builder()
            .setMediaId(item.id)
            .setUri(item.url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.title)
                    .setArtist(item.artist)
                    .setAlbumTitle(item.album)
                    .build(),
            )
            .build()
    }

    override fun replaceQueue(items: List<EngineItem>, index: Int) {
        val current = player.currentMediaItemIndex
        if (player.mediaItemCount == 0 || index !in items.indices) return
        if (current + 1 < player.mediaItemCount) player.removeMediaItems(current + 1, player.mediaItemCount)
        if (current > 0) player.removeMediaItems(0, current)
        player.addMediaItems(0, items.subList(0, index).map(::mediaItem))
        player.addMediaItems(items.subList(index + 1, items.size).map(::mediaItem))
        update()
    }

    override fun setRepeat(mode: Int) {
        player.repeatMode = when (mode) {
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    override fun play() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(player.currentMediaItemIndex, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    override fun pause() = player.pause()

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun skipTo(index: Int) {
        player.seekTo(index, 0)
        player.play()
    }
}

