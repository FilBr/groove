package dev.filippo.navi.android

import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.filippo.navi.NaviCore
import dev.filippo.navi.NowPlaying
import dev.filippo.navi.player.RepeatMode
import dev.filippo.navi.subsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What the media session shows: the session on whichever device is playing, controlled through [NaviCore]. */
@UnstableApi
class ConnectPlayer(private val core: NaviCore, scope: CoroutineScope) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var items: List<MediaItemData> = emptyList()
    private var itemsKey: Pair<List<Song>, String?>? = null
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

    private val commands = Player.Commands.Builder().addAll(
        COMMAND_PLAY_PAUSE, COMMAND_STOP,
        COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM,
        COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA,
        COMMAND_SET_SHUFFLE_MODE, COMMAND_SET_REPEAT_MODE,
    ).build()

    override fun getState(): State {
        val n = core.nowPlaying.value
        val builder = State.Builder().setAvailableCommands(commands)
        if (n.queue.isEmpty() || n.index !in n.queue.indices) return builder.setPlaybackState(STATE_IDLE).build()
        return builder
            .setPlaylist(playlist(n))
            .setCurrentMediaItemIndex(n.index)
            .setContentPositionMs(
                if (n.playing) PositionSupplier.getExtrapolating(n.positionMs, 1f) else PositionSupplier.getConstant(n.positionMs),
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
        val key = n.queue to n.remoteDeviceName
        if (key != itemsKey) {
            itemsKey = key
            val client = core.client.value
            items = n.queue.mapIndexed { i, song ->
                val artist = listOfNotNull(song.artist, n.remoteDeviceName?.let { "On $it" }).joinToString(" · ")
                val item = MediaItem.Builder()
                    .setMediaId(song.id)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(song.title)
                            .setArtist(artist)
                            .setAlbumTitle(song.album)
                            .setArtworkUri(client?.coverUrl(song.coverArt, 600)?.let(Uri::parse))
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

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady != core.nowPlaying.value.playing) core.toggle()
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
        if (core.nowPlaying.value.playing) core.toggle()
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

    override fun handleRelease(): ListenableFuture<*> {
        job.cancel()
        return Futures.immediateVoidFuture()
    }
}
