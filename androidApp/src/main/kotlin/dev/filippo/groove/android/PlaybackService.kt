package dev.filippo.groove.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import androidx.media3.session.MediaSessionService

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        val core = (application as GrooveApplication).app.core
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, ConnectPlayer(core, scope))
            .setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo) =
                    MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(
                            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SHUFFLE).add(REPEAT).build(),
                        )
                        .setMediaButtonPreferences(buttons(core.nowPlaying.value))
                        .build()

                override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        SHUFFLE.customAction -> core.toggleShuffle()
                        REPEAT.customAction -> core.cycleRepeat()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .build()
        scope.launch {
            core.nowPlaying.map { it.shuffle to it.repeat }.distinctUntilChanged().drop(1).collect {
                session?.setMediaButtonPreferences(buttons(core.nowPlaying.value))
            }
        }
    }

    private fun buttons(n: NowPlaying) = listOf(
        CommandButton.Builder(if (n.repeat == RepeatMode.OFF) CommandButton.ICON_REPEAT_OFF else if (n.repeat == RepeatMode.ONE) CommandButton.ICON_REPEAT_ONE else CommandButton.ICON_REPEAT_ALL)
            .setDisplayName(when (n.repeat) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat one"; else -> "Repeat off" })
            .setSessionCommand(REPEAT)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(if (n.shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setDisplayName(if (n.shuffle) "Shuffle on" else "Shuffle off")
            .setSessionCommand(SHUFFLE)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
    )

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    private companion object {
        val SHUFFLE = SessionCommand("groove.shuffle", Bundle.EMPTY)
        val REPEAT = SessionCommand("groove.repeat", Bundle.EMPTY)
    }

    override fun onDestroy() {
        session?.player?.release()
        session?.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
