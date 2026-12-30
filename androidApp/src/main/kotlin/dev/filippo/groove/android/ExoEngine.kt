package dev.filippo.groove.android

import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import dev.filippo.groove.player.Crossfade
import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/** ExoPlayer-backed engine with optional dual-deck equal-power crossfade. */
class ExoEngine(private val context: Context, headers: () -> Map<String, String>) : AudioEngine {
    private val itemHeaders = ConcurrentHashMap<String, Map<String, String>>()
    private val audioManager = context.getSystemService(AudioManager::class.java)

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

    private val exoAudioAttrs = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private fun buildPlayer(): ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(exoAudioAttrs, false)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // DefaultDataSource reads downloaded and cached file:// songs directly and streams the rest.
        .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory)))
        .build()

    private var duckFactor = 1f
    private var hasFocus = false
    private var resumeOnFocusGain = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                hasFocus = false
                cancelCrossfade()
                player.pause()
                update()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = player.playWhenReady
                cancelCrossfade()
                player.pause()
                update()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                duckFactor = 0.25f
                if (outgoing == null) player.volume = duckFactor
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                duckFactor = 1f
                if (outgoing == null) player.volume = duckFactor
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    player.play()
                }
            }
        }
    }

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            PlatformAudioAttributes.Builder()
                .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        .setOnAudioFocusChangeListener(focusListener, Handler(Looper.getMainLooper()))
        .build()

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val granted = audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasFocus = granted
        return granted
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        audioManager?.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    var player: ExoPlayer = buildPlayer()
        private set
    private var outgoing: ExoPlayer? = null
    private var items: List<EngineItem> = emptyList()
    private var repeatMode: Int = RepeatMode.OFF
    private var crossfadeMs: Long = 0L
    private var fadeTriggeredAtMs: Long = 0L
    private var fadeStartedAtMs: Long = 0L
    private var fadeDurationMs: Long = 0L

    private val _state = MutableStateFlow(EngineState())
    private var listener: EngineListener? = null

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (player === this@ExoEngine.player) update()
        }
    }

    override fun setListener(listener: EngineListener) {
        this.listener = listener
        listener.onStateChanged(_state.value)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            checkCrossfadeTrigger()
            update()
            val fast = crossfadeMs > 0L && player.playWhenReady && player.playbackState == Player.STATE_READY
            handler.postDelayed(this, if (fast) 200L else 500L)
        }
    }

    private val fadeTick = object : Runnable {
        override fun run() {
            val out = outgoing ?: return
            val now = SystemClock.elapsedRealtime()
            if (fadeStartedAtMs == 0L) {
                val ready = player.playbackState == Player.STATE_READY && player.playWhenReady
                if (ready || now - fadeTriggeredAtMs >= 1_200L) {
                    fadeStartedAtMs = now
                } else {
                    handler.postDelayed(this, 33L)
                    return
                }
            }
            val progress = ((now - fadeStartedAtMs).toFloat() / fadeDurationMs.coerceAtLeast(500L)).coerceIn(0f, 1f)
            if (progress >= 1f) {
                cancelCrossfade()
                return
            }
            out.volume = duckFactor * Crossfade.outgoingGain(progress)
            player.volume = duckFactor * Crossfade.incomingGain(progress)
            handler.postDelayed(this, 33L)
        }
    }

    init {
        player.addListener(playerListener)
        handler.post(poll)
    }

    override fun setCrossfadeMs(durationMs: Long) {
        handler.post {
            crossfadeMs = durationMs.coerceAtLeast(0L)
            if (crossfadeMs == 0L) cancelCrossfade()
        }
    }

    private fun checkCrossfadeTrigger() {
        if (crossfadeMs <= 0L || outgoing != null) return
        if (!player.playWhenReady || player.playbackState != Player.STATE_READY) return
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val idx = player.currentMediaItemIndex
        if (!Crossfade.shouldTrigger(pos, dur, crossfadeMs, idx, items.size, repeatMode)) return
        val nextIdx = Crossfade.nextIndex(idx, items.size, repeatMode)
        val effective = Crossfade.effectiveMs(crossfadeMs, dur)
        if (nextIdx >= 0 && effective > 0L) {
            startCrossfade(nextIdx, minOf(effective, (dur - pos).coerceAtLeast(500L)))
        }
    }

    private fun startCrossfade(nextIndex: Int, durationMs: Long) {
        cancelCrossfade()
        val prev = player
        prev.removeListener(playerListener)
        outgoing = prev
        val next = buildPlayer().apply {
            addListener(playerListener)
            repeatMode = toExoRepeat(this@ExoEngine.repeatMode)
            volume = 0f
            setMediaItems(items.map(::mediaItem), nextIndex, 0L)
            prepare()
            playWhenReady = true
        }
        player = next
        fadeDurationMs = durationMs.coerceAtLeast(500L)
        fadeTriggeredAtMs = SystemClock.elapsedRealtime()
        fadeStartedAtMs = 0L
        handler.post(fadeTick)
        update()
    }

    private fun cancelCrossfade() {
        handler.removeCallbacks(fadeTick)
        fadeTriggeredAtMs = 0L
        fadeStartedAtMs = 0L
        outgoing?.let { out ->
            runCatching {
                out.stop()
                out.release()
            }
            outgoing = null
        }
        player.volume = duckFactor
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
        cancelCrossfade()
        this.items = items
        if (playWhenReady) requestFocus()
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
        this.items = this.items + items
        val ended = player.playbackState == Player.STATE_ENDED
        player.addMediaItems(items.map(::mediaItem))
        if (ended) {
            requestFocus()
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
        this.items = items
        val current = player.currentMediaItemIndex
        if (player.mediaItemCount == 0 || index !in items.indices) return
        if (current + 1 < player.mediaItemCount) player.removeMediaItems(current + 1, player.mediaItemCount)
        if (current > 0) player.removeMediaItems(0, current)
        player.addMediaItems(0, items.subList(0, index).map(::mediaItem))
        player.addMediaItems(items.subList(index + 1, items.size).map(::mediaItem))
        update()
    }

    private fun toExoRepeat(mode: Int): Int = when (mode) {
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    }

    override fun setRepeat(mode: Int) {
        repeatMode = mode
        player.repeatMode = toExoRepeat(mode)
    }

    override fun play() {
        requestFocus()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(player.currentMediaItemIndex, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    override fun pause() {
        resumeOnFocusGain = false
        cancelCrossfade()
        player.pause()
        abandonFocus()
    }

    override fun seekTo(positionMs: Long) {
        cancelCrossfade()
        player.seekTo(positionMs)
    }

    override fun skipTo(index: Int) {
        cancelCrossfade()
        requestFocus()
        player.seekTo(index, 0)
        player.play()
    }
}
