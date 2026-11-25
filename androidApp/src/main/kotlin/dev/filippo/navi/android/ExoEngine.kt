package dev.filippo.navi.android

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.filippo.navi.ui.StreamCache
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.filippo.navi.player.AudioEngine
import dev.filippo.navi.player.EngineListener
import dev.filippo.navi.player.EngineItem
import dev.filippo.navi.player.EngineState
import dev.filippo.navi.player.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow

/** ExoPlayer-backed engine; the same player instance is exposed to the media session for the notification. */
class ExoEngine(context: Context, headers: () -> Map<String, String>) : AudioEngine {
    private val cache = SimpleCache(
        File(context.cacheDir, "streams"),
        LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
        StandaloneDatabaseProvider(context),
    )

    /** Recently streamed songs, keyed by song id so a changed server address still hits. */
    val streamCache = object : StreamCache {
        override val maxBytes = CACHE_BYTES
        override fun usedBytes() = cache.cacheSpace
        override suspend fun clear() = withContext(Dispatchers.IO) { cache.keys.toList().forEach(cache::removeResource) }
    }

    private val dataSourceFactory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory {
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers())
                .createDataSource()
        }
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // DefaultDataSource reads downloaded file:// songs directly and sends http(s) through the cache.
        .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, dataSourceFactory)))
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

    private fun mediaItem(item: EngineItem) = MediaItem.Builder()
        .setMediaId(item.id)
        .setUri(item.url)
        .setCustomCacheKey(item.id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.artist)
                .setAlbumTitle(item.album)
                .setArtworkUri(item.artworkUrl?.let(Uri::parse))
                .build(),
        )
        .build()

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

private const val CACHE_BYTES = 2L * 1024 * 1024 * 1024
