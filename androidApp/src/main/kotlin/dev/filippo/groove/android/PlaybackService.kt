package dev.filippo.groove.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import androidx.mediarouter.media.MediaRouterParams
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.car.CarNodeId
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = MainScope()
    private var router: MediaRouter? = null
    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoute()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = syncRoute()
    }
    private var routeSync: Job? = null
    private var systemRoutes: SystemRoutes? = null
    private var player: ConnectPlayer? = null
    private var androidAutoConnected: Boolean = false

    override fun onCreate() {
        super.onCreate()
        val core = (application as GrooveApplication).app.core
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val prefs = getSharedPreferences("groove_car", MODE_PRIVATE)
        val player = ConnectPlayer(
            core = core,
            scope = scope,
            readPref = { key -> prefs.getString(key, null) },
            writePref = { key, value -> prefs.edit().putString(key, value).apply() },
            routingControllerId = { systemRoutes?.controllerId() },
        ).also { this.player = it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) systemRoutes = SystemRoutes(this) { player.refreshDevice() }
        val callback = CarBrowser(
            core = core,
            scope = scope,
            buttons = { forAuto -> buttons(core, core.nowPlaying.value, forAuto) },
            onStarToggled = { session?.setMediaButtonPreferences(buttons(core, core.nowPlaying.value, androidAutoConnected)) },
            onToggleLyrics = {
                player.toggleLyrics()
                session?.setMediaButtonPreferences(buttons(core, core.nowPlaying.value, androidAutoConnected))
            },
            onAndroidAutoChanged = { connected ->
                androidAutoConnected = connected
                player.setAndroidAutoConnected(connected)
                session?.setMediaButtonPreferences(buttons(core, core.nowPlaying.value, connected))
            },
            packageName = packageName,
            coverAuthority = "$packageName.covers",
        )
        session = MediaLibrarySession.Builder(this, player, callback)
            .setSessionActivity(openApp)
            .setBitmapLoader(CoverLoader(this, core, scope))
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
            combine(core.nowPlaying, core.carLibrary.starredOverrides) { n, _ ->
                Triple(n.shuffle, n.repeat, n.current?.let { it.id to core.carLibrary.isStarred(it) })
            }.distinctUntilChanged().drop(1).collect {
                session?.setMediaButtonPreferences(buttons(core, core.nowPlaying.value, androidAutoConnected))
            }
        }
        scope.launch {
            core.offline.drop(1).collect { off ->
                session?.notifyChildrenChanged(CarNodeId.Root.encode(), if (off) 2 else 4, null)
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

    private fun buttons(core: GrooveCore, n: NowPlaying, forAndroidAuto: Boolean): List<CommandButton> {
        val starred = n.current?.let { core.carLibrary.isStarred(it) } == true
        val showLyricsButton = BuildConfig.CAR_LYRICS_ENABLED && forAndroidAuto
        val lyricsOn = showLyricsButton && player?.lyricsEnabled == true
        return buildList {
            if (showLyricsButton) {
                add(
                    CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                        .setCustomIconResId(if (lyricsOn) R.drawable.ic_car_lyrics_on else R.drawable.ic_car_lyrics_off)
                        .setDisplayName(if (lyricsOn) "Hide lyrics" else "Show lyrics")
                        .setSessionCommand(CarBrowser.LYRICS)
                        .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
                        .build(),
                )
            }
            add(
                CommandButton.Builder(if (starred) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                    .setDisplayName(if (starred) "Remove favorite" else "Favorite")
                    .setSessionCommand(CarBrowser.STAR)
                    .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
                    .build(),
            )
            add(
                CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                    .setCustomIconResId(R.drawable.ic_car_radio)
                    .setDisplayName("Start radio")
                    .setSessionCommand(CarBrowser.RADIO)
                    .setSlots(CommandButton.SLOT_OVERFLOW)
                    .build(),
            )
            add(
                CommandButton.Builder(if (n.shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
                    .setDisplayName(if (n.shuffle) "Shuffle on" else "Shuffle off")
                    .setSessionCommand(CarBrowser.SHUFFLE)
                    .setSlots(
                        *(if (showLyricsButton) intArrayOf(CommandButton.SLOT_OVERFLOW)
                        else intArrayOf(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)),
                    )
                    .build(),
            )
            add(
                CommandButton.Builder(if (n.repeat == RepeatMode.OFF) CommandButton.ICON_REPEAT_OFF else if (n.repeat == RepeatMode.ONE) CommandButton.ICON_REPEAT_ONE else CommandButton.ICON_REPEAT_ALL)
                    .setDisplayName(when (n.repeat) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat one"; else -> "Repeat off" })
                    .setSessionCommand(CarBrowser.REPEAT)
                    .setSlots(CommandButton.SLOT_OVERFLOW)
                    .build(),
            )
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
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
