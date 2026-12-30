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
import dev.filippo.groove.subsonic.Lyrics
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val STEP = 2

/** What the media session shows: the session on whichever device is playing, controlled through [GrooveCore]. */
@UnstableApi
class ConnectPlayer(
    private val core: GrooveCore,
    private val scope: CoroutineScope,
    private val readPref: (String) -> String?,
    private val writePref: (String, String) -> Unit,
    private val routingControllerId: () -> String?,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var items: List<MediaItemData> = emptyList()
    private var itemsKey: Any? = null

    /** Whether live synced lyrics replace the subtitle line on Android Auto Now Playing (never on the phone lock screen). */
    var lyricsEnabled: Boolean = BuildConfig.CAR_LYRICS_ENABLED && readPref("carLyrics") == "1"
        private set

    private var androidAutoConnected: Boolean = false
    private val lyricsActive: Boolean get() = BuildConfig.CAR_LYRICS_ENABLED && lyricsEnabled && androidAutoConnected

    private var lyricsSongId: String? = null
    private var loadedLyrics: Lyrics? = null
    private var activeLyricLine: String? = null
    private var nextLyricLine: String? = null
    private var lyricsLoadJob: Job? = null
    private var lyricsTickJob: Job? = null

    fun setAndroidAutoConnected(connected: Boolean) {
        if (androidAutoConnected == connected) return
        androidAutoConnected = connected
        refreshLyricsState()
    }

    fun toggleLyrics(): Boolean {
        if (!BuildConfig.CAR_LYRICS_ENABLED) return false
        lyricsEnabled = !lyricsEnabled
        writePref("carLyrics", if (lyricsEnabled) "1" else "0")
        refreshLyricsState()
        return lyricsEnabled
    }

    private fun refreshLyricsState() {
        if (!lyricsActive) {
            lyricsTickJob?.cancel()
            activeLyricLine = null
            nextLyricLine = null
            invalidateState()
        } else {
            val n = core.nowPlaying.value
            val song = n.current
            if (song != null && (lyricsSongId != song.id || loadedLyrics == null)) {
                loadLyricsFor(song)
            } else {
                syncLyricsTicker(n)
                invalidateState()
            }
        }
    }

    /** Where the music is playing, when it isn't this phone: a speaker, or another Groove device. */
    private fun device(n: NowPlaying): String? = core.cast.active.value?.name ?: n.remoteDeviceName
    private var lastKey: Any? = null
    private var lastPosition = 0L
    private var lastAt = 0L
    private val job: Job = scope.launch {
        core.nowPlaying.collect { n ->
            val currentSong = n.current
            if (currentSong?.id != lyricsSongId) {
                lyricsSongId = currentSong?.id
                loadedLyrics = null
                activeLyricLine = null
                nextLyricLine = null
                lyricsLoadJob?.cancel()
                lyricsTickJob?.cancel()
                if (currentSong != null && lyricsActive) {
                    loadLyricsFor(currentSong)
                }
            }
            val key = listOf(n.queue, n.index, n.playing, n.remoteDeviceName, n.durationMs, n.shuffle, n.repeat)
            val expected = if (n.playing) lastPosition + System.currentTimeMillis() - lastAt else lastPosition
            if (key != lastKey || abs(n.positionMs - expected) > 1_500) {
                lastKey = key
                lastPosition = n.positionMs
                lastAt = System.currentTimeMillis()
                if (lyricsActive) syncLyricsTicker(n)
                invalidateState()
            }
        }
    }

    private fun loadLyricsFor(song: Song) {
        lyricsSongId = song.id
        lyricsLoadJob?.cancel()
        lyricsLoadJob = scope.launch {
            val fetched = runCatching { core.lyrics(song) }.getOrNull()
            if (lyricsSongId == song.id) {
                loadedLyrics = fetched
                syncLyricsTicker(core.nowPlaying.value)
            }
        }
    }

    private fun syncLyricsTicker(n: NowPlaying) {
        lyricsTickJob?.cancel()
        val song = n.current
        val lyrics = loadedLyrics
        if (!lyricsActive || song == null || song.id != lyricsSongId) return
        if (lyrics == null || !lyrics.synced || lyrics.lines.isEmpty()) {
            if (activeLyricLine != null || nextLyricLine != null) {
                activeLyricLine = null
                nextLyricLine = null
                invalidateState()
            }
            return
        }
        val lines = lyrics.lines
        fun updateAt(posMs: Long): Long? {
            val idx = lines.indexOfLast { it.start <= posMs }
            val active = if (idx >= 0) lines[idx].value.trim().ifEmpty { null } else null
            val nextIdx = (idx + 1).coerceAtLeast(0)
            val next = lines.drop(nextIdx).firstOrNull { it.value.isNotBlank() }?.value?.trim()
            if (active != activeLyricLine || next != nextLyricLine) {
                activeLyricLine = active
                nextLyricLine = next
                invalidateState()
            }
            return lines.getOrNull(idx + 1)?.start
        }
        val pos = n.remote?.positionNow() ?: core.player.positionNow()
        val nextAt = updateAt(pos)
        if (!n.playing || nextAt == null) return
        lyricsTickJob = scope.launch {
            while (true) {
                val nowPos = core.nowPlaying.value.let { it.remote?.positionNow() ?: core.player.positionNow() }
                val upcoming = updateAt(nowPos) ?: break
                val wait = (upcoming - nowPos).coerceIn(50L, 2_000L)
                delay(wait)
            }
        }
    }
    /** Re-reads the system output session, e.g. after a switch in the output picker. */
    fun refreshDevice() = invalidateState()

    private val speakerJob: Job = scope.launch {
        combine(core.cast.active, core.cast.volume, core.remoteVolume) { target, volume, remoteVol ->
            Triple(target, volume, remoteVol)
        }.collect { invalidateState() }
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

    /** Remote/speaker volume in steps of [STEP] percent, so each volume-key press is a noticeable change. */
    private fun remoteSteps(): Int? = when {
        core.cast.active.value != null -> core.cast.volume.value?.let { it / STEP }
        core.nowPlaying.value.remote != null -> core.remoteVolume.value?.let { it / STEP }
        else -> null
    }

    private fun setActiveRemoteVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        when {
            core.cast.active.value != null -> core.cast.setVolume(clamped)
            core.nowPlaying.value.remote != null -> core.setRemoteVolume(clamped)
        }
    }

    override fun getState(): State {
        val n = core.nowPlaying.value
        val steps = remoteSteps()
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
        val showLyrics = lyricsActive
        val lyricLine = if (showLyrics) activeLyricLine else null
        val upcomingLine = if (showLyrics) nextLyricLine else null
        val key = listOf(n.queue, device, n.index, showLyrics, lyricLine, upcomingLine)
        if (key != itemsKey) {
            itemsKey = key
            items = n.queue.mapIndexed { i, song ->
                val normalArtist = listOfNotNull(song.artist, device?.let { "On $it" }).joinToString(" · ")
                val artistLine = if (i == n.index && showLyrics) {
                    when {
                        lyricLine != null -> {
                            val current = "♪ $lyricLine"
                            if (current.length <= 42) "$current\n${upcomingLine ?: "\u00A0"}" else current
                        }
                        upcomingLine != null -> "♪ · · ·\n$upcomingLine"
                        else -> "$normalArtist\n\u00A0"
                    }
                } else {
                    normalArtist
                }
                val albumLine = if (i == n.index && showLyrics && (lyricLine != null || upcomingLine != null)) {
                    upcomingLine ?: normalArtist
                } else {
                    song.album
                }
                val cleanMeta = MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(normalArtist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(CarCoverUri.uri(song.coverArt?.let { core.coverCacheKey(it, core.serverIdOf(song.id)) }))
                    .build()
                val item = MediaItem.Builder()
                    .setMediaId(song.id)
                    .setMediaMetadata(cleanMeta)
                    .build()
                val builder = MediaItemData.Builder("$i:${song.id}")
                    .setMediaItem(item)
                    .setDurationUs(song.duration * 1_000_000L)
                if (i == n.index && showLyrics) {
                    // Put live lyrics only on MediaItemData.mediaMetadata (Now Playing) so Queue rows keep the real artist name.
                    builder.setMediaMetadata(
                        cleanMeta.buildUpon()
                            .setArtist(artistLine)
                            .setAlbumTitle(albumLine)
                            .setDisplayTitle(song.title)
                            .setSubtitle(artistLine)
                            .setDescription(albumLine)
                            .build(),
                    )
                }
                builder.build()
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
        setActiveRemoteVolume(deviceVolume * STEP)
        return Futures.immediateVoidFuture()
    }

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        remoteSteps()?.let { setActiveRemoteVolume((it + 1) * STEP) }
        return Futures.immediateVoidFuture()
    }

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        remoteSteps()?.let { setActiveRemoteVolume((it - 1) * STEP) }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        lyricsLoadJob?.cancel()
        lyricsTickJob?.cancel()
        speakerJob.cancel()
        job.cancel()
        return Futures.immediateVoidFuture()
    }
}
