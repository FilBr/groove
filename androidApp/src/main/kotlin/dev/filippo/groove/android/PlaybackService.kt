package dev.filippo.groove.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import androidx.mediarouter.media.MediaRouterParams
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import androidx.media3.session.MediaSessionService

@OptIn(UnstableApi::class, ExperimentalCoroutinesApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = MainScope()
    private var router: MediaRouter? = null
    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoute()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoute()
    }
    private var routeSync: Job? = null
    private var systemRoutes: SystemRoutes? = null
    private var player: ConnectPlayer? = null

    override fun onCreate() {
        super.onCreate()
        val core = (application as GrooveApplication).app.core
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val player = ConnectPlayer(core, scope) { systemRoutes?.controllerId() }.also { this.player = it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) systemRoutes = SystemRoutes(this) { player.refreshDevice() }
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setBitmapLoader(CoverLoader(this, core, scope))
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
        router = MediaRouter.getInstance(this).also {
            it.setRouterParams(MediaRouterParams.Builder().setOutputSwitcherEnabled(true).setTransferToLocalEnabled(true).build())
            it.addCallback(MediaRouteSelector.Builder().addControlCategory(GrooveRoutes.CATEGORY).build(), routerCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        }
        scope.launch {
            val activeDevice = core.continuity.flatMapLatest { it?.activeDeviceId ?: flowOf(null) }
            combine(core.cast.active, activeDevice) { _, _ -> }.collect { syncRoute() }
        }
        scope.launch {
            core.nowPlaying.map { it.shuffle to it.repeat }.distinctUntilChanged().drop(1).collect {
                session?.setMediaButtonPreferences(buttons(core.nowPlaying.value))
            }
        }
    }

    /** Moves the system session to where music plays now (after switching inside the app); waits out a switch made in the system picker. */
    private fun syncRoute() {
        routeSync?.cancel()
        routeSync = scope.launch {
            delay(maxOf(1_500L, GrooveRoutes.pickedAt + 8_000 - System.currentTimeMillis()))
            val core = (application as GrooveApplication).app.core
            systemRoutes?.select(GrooveRoutes.current(core))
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
        router?.removeCallback(routerCallback)
        systemRoutes?.release()
        session?.player?.release()
        session?.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
