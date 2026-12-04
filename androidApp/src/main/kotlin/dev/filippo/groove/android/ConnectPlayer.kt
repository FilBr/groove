package dev.filippo.groove.android

import android.os.Looper
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val STEP = 2

/** What the media session shows: the session on whichever device is playing, controlled through [GrooveCore]. */
@UnstableApi
class ConnectPlayer(
    private val core: GrooveCore,
    scope: CoroutineScope,
    private val routingControllerId: () -> String?,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var items: List<MediaItemData> = emptyList()
    private var itemsKey: Pair<List<Song>, String?>? = null

    /** Where the music is playing, when it isn't this phone: a speaker, or another Groove device. */
    private fun device(n: NowPlaying): String? = core.cast.active.value?.name ?: n.remoteDeviceName
    private var lastKey: Any? = null
    private var lastPosition = 0L
    private var lastAt = 0L
    private val job: Job = scope.launch {
        core.nowPlaying.collect { n ->
            val key = listOf(n.queue, n.index, n.playing, n.remoteDeviceName, n.durationMs, n.shuffle, n.repeat)
            val expected = if (n.playing) lastPosition + System.currentTimeMillis() - lastAt else lastPosition
            if (key != lastKey || abs(n.positionMs - expected) > 1_500) {
                lastKey = key
                lastPosition = n.positionMs
                lastAt = System.currentTimeMillis()
                invalidateState()
            }
        }
    }
    /** Re-reads the system output session, e.g. after a switch in the output picker. */
    fun refreshDevice() = invalidateState()

    private val speakerJob: Job = scope.launch {
        combine(core.cast.active, core.cast.volume) { target, volume -> target to volume }.collect { invalidateState() }
    }

    private val commands = Player.Commands.Builder().addAll(
        COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP,
        COMMAND_SET_MEDIA_ITEM, COMMAND_CHANGE_MEDIA_ITEMS,
        COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM,
        COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA,
        COMMAND_SET_SHUFFLE_MODE, COMMAND_SET_REPEAT_MODE,
    ).build()

    private val speakerCommands = commands.buildUpon().addAll(
        COMMAND_GET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
    ).build()

    /** Speaker volume in steps of [STEP] percent, so each volume-key press is a noticeable change. */
    private fun speakerSteps(): Int? = core.cast.volume.value?.takeIf { core.cast.active.value != null }?.let { it / STEP }

    override fun getState(): State {
        val n = core.nowPlaying.value
        val steps = speakerSteps()
        val builder = State.Builder().setAvailableCommands(if (steps != null) speakerCommands else commands)
        if (device(n) != null) {
            // Remote, tied to the system output session, so the output chip names the speaker or device.
            val info = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setRoutingControllerId(routingControllerId())
            if (steps != null) info.setMinVolume(0).setMaxVolume(100 / STEP)
            builder.setDeviceInfo(info.build())
            if (steps != null) builder.setDeviceVolume(steps)
        }
        if (n.queue.isEmpty() || n.index !in n.queue.indices) return builder.setPlaybackState(STATE_IDLE).build()
        // n.positionMs is from the last emission, which can be a heartbeat (30 s) old.
        val position = n.remote?.positionNow() ?: core.player.positionNow()
        return builder
            .setPlaylist(playlist(n))
            .setCurrentMediaItemIndex(n.index)
            .setContentPositionMs(
                if (n.playing && (n.remote != null || !core.player.state.value.buffering)) PositionSupplier.getExtrapolating(position, 1f)
                else PositionSupplier.getConstant(position),
            )
            .setPlayWhenReady(n.playing, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(STATE_READY)
            .setShuffleModeEnabled(n.shuffle)
            .setRepeatMode(
                when (n.repeat) {
                    RepeatMode.ALL -> REPEAT_MODE_ALL
                    RepeatMode.ONE -> REPEAT_MODE_ONE
                    else -> REPEAT_MODE_OFF
                },
            )
            .build()
    }

    private fun playlist(n: NowPlaying): List<MediaItemData> {
        val device = device(n)
        val key = n.queue to device
        if (key != itemsKey) {
            itemsKey = key
            items = n.queue.mapIndexed { i, song ->
                val artist = listOfNotNull(song.artist, device?.let { "On $it" }).joinToString(" · ")
                val item = MediaItem.Builder()
                    .setMediaId(song.id)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(song.title)
                            .setArtist(artist)
                            .setAlbumTitle(song.album)
                            .setArtworkUri(CarCoverUri.uri(song.coverArt?.let { core.coverCacheKey(it, core.serverIdOf(song.id)) }))
                            .build(),
                    )
                    .build()
                MediaItemData.Builder("$i:${song.id}")
                    .setMediaItem(item)
                    .setDurationUs(song.duration * 1_000_000L)
                    .build()
            }
        }
        return items
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        // CarBrowser.onSetMediaItems already loaded the resolved queue into GrooveCore.
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val n = core.nowPlaying.value
        if (n.remote != null) {
            if (playWhenReady != n.playing) core.toggle()
        } else {
            if (playWhenReady) core.player.play() else core.player.pause()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        if (shuffleModeEnabled != core.nowPlaying.value.shuffle) core.toggleShuffle()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        val target = when (repeatMode) {
            REPEAT_MODE_ALL -> RepeatMode.ALL
            REPEAT_MODE_ONE -> RepeatMode.ONE
            else -> RepeatMode.OFF
        }
        // Repeat only cycles, so step until the target mode is reached.
        repeat(3) { if (core.nowPlaying.value.repeat != target) core.cycleRepeat() }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        val n = core.nowPlaying.value
        if (n.remote != null) {
            if (n.playing) core.toggle()
        } else {
            core.player.pause()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val n = core.nowPlaying.value
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> core.next()
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> core.previous()
            else -> if (mediaItemIndex != n.index && mediaItemIndex >= 0) core.skipTo(mediaItemIndex) else core.seekTo(positionMs.coerceAtLeast(0))
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> {
        core.cast.setVolume(deviceVolume * STEP)
        return Futures.immediateVoidFuture()
    }

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        speakerSteps()?.let { core.cast.setVolume((it + 1) * STEP) }
        return Futures.immediateVoidFuture()
    }

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        speakerSteps()?.let { core.cast.setVolume((it - 1) * STEP) }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        speakerJob.cancel()
        job.cancel()
        return Futures.immediateVoidFuture()
    }
}
