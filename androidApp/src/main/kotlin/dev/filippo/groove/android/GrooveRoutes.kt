package dev.filippo.groove.android

import android.content.Context
import android.content.IntentFilter
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.mediarouter.media.MediaRouteDescriptor
import androidx.mediarouter.media.MediaRouteProvider.DynamicGroupRouteController.DynamicRouteDescriptor
import androidx.mediarouter.media.MediaRouteDiscoveryRequest
import androidx.mediarouter.media.MediaRouteProvider
import androidx.mediarouter.media.MediaRouteProviderDescriptor
import androidx.mediarouter.media.MediaRouteProviderService
import androidx.mediarouter.media.MediaRouter
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.cast.CastTarget
import dev.filippo.groove.continuity.DeviceInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** Route ids and the category the app's own router asks for, so the system output switcher lists Groove's devices. */
object GrooveRoutes {
    const val CATEGORY = "dev.filippo.groove.category.DEVICE"
    private const val SPEAKER = "speaker-"
    private const val DEVICE = "device-"

    /** When a device was last picked in the system output switcher; the app leaves the session alone meanwhile. */
    var pickedAt = 0L

    fun speaker(id: String) = SPEAKER + id
    fun device(id: String) = DEVICE + id

    internal fun platformDescription(platform: String): String = when (platform) {
        "android" -> "Groove on Android"
        "ios" -> "Groove on iPhone"
        "ipados" -> "Groove on iPad"
        "macos" -> "Groove on Mac"
        "windows" -> "Groove on Windows"
        "linux" -> "Groove on Linux"
        else -> "Groove"
    }

    internal fun platformDeviceType(platform: String): Int = when (platform) {
        "android", "ios" -> MediaRouter.RouteInfo.DEVICE_TYPE_SMARTPHONE
        "ipados" -> MediaRouter.RouteInfo.DEVICE_TYPE_TABLET
        else -> MediaRouter.RouteInfo.DEVICE_TYPE_COMPUTER
    }

    /** The route that should be selected for what's playing now, or null for this phone. */
    fun current(core: GrooveCore): String? {
        core.cast.active.value?.let { return speaker(it.id) }
        val active = core.continuity.value?.activeDeviceId?.value
        return if (active != null && active != core.deviceId) device(active) else null
    }

    fun isActive(core: GrooveCore, routeId: String) = current(core) == routeId

    fun select(core: GrooveCore, routeId: String) {
        if (isActive(core, routeId)) return
        when {
            routeId.startsWith(SPEAKER) -> {
                val id = routeId.removePrefix(SPEAKER)
                core.cast.targets.value.firstOrNull { it.id == id }?.let { core.cast.castTo(it) }
            }
            routeId.startsWith(DEVICE) -> core.playOn(routeId.removePrefix(DEVICE))
        }
    }

    /** Back to this phone, unless playback has already moved somewhere else. */
    fun unselect(core: GrooveCore, routeId: String) {
        if (!isActive(core, routeId)) return
        if (routeId.startsWith(SPEAKER)) core.cast.stopCasting() else core.playOn(core.deviceId)
    }
}

class GrooveRouteService : MediaRouteProviderService() {
    override fun onCreateMediaRouteProvider(): MediaRouteProvider =
        GrooveRouteProvider(this, (application as GrooveApplication).app.core)
}

@OptIn(ExperimentalCoroutinesApi::class)
private class GrooveRouteProvider(context: Context, private val core: GrooveCore) : MediaRouteProvider(context) {
    private val scope = MainScope()
    /** Live system sessions per route: a re-selected route gets its new session before the old one is released. */
    private val sessions = mutableMapOf<String, Int>()
    private val live = mutableSetOf<Session>()

    init {
        val devices = core.continuity.flatMapLatest { c ->
            if (c == null) flowOf(emptyList<DeviceInfo>() to null)
            else combine(c.devices, c.activeDeviceId) { d, a -> d to a }
        }
        scope.launch {
            combine(core.cast.targets, core.cast.active, core.cast.volume, core.remoteVolume, devices) { targets, active, volume, remoteVol, (list, activeDevice) ->
                val speakers = (targets + listOfNotNull(active)).distinctBy { it.id }
                speakers.map { speakerRoute(it, it.id == active?.id, volume) } +
                    list.filter { it.id != core.deviceId }
                        .map { deviceRoute(it, active == null && it.id == activeDevice, remoteVol) }
            }.collect { routes ->
                descriptor = MediaRouteProviderDescriptor.Builder().addRoutes(routes).setSupportsDynamicGroupRoute(true).build()
                live.toList().forEach { it.publish() }
            }
        }
    }

    private val filters = listOf(IntentFilter().apply { addCategory(GrooveRoutes.CATEGORY) })

    private fun speakerRoute(t: CastTarget, on: Boolean, volume: Int?) =
        MediaRouteDescriptor.Builder(GrooveRoutes.speaker(t.id), t.name)
            .setDescription(t.detail.ifBlank { "Speaker" })
            .addControlFilters(filters)
            .setPlaybackType(MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE)
            .setDeviceType(MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER)
            .setVolumeHandling(if (on && volume != null) MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE else MediaRouter.RouteInfo.PLAYBACK_VOLUME_FIXED)
            .setVolumeMax(100)
            .setVolume(if (on) volume ?: 0 else 0)
            .setConnectionState(if (on) MediaRouter.RouteInfo.CONNECTION_STATE_CONNECTED else MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED)
            .build()

    private fun deviceRoute(d: DeviceInfo, on: Boolean, volume: Int?) =
        MediaRouteDescriptor.Builder(GrooveRoutes.device(d.id), d.name)
            .setDescription(GrooveRoutes.platformDescription(d.platform))
            .addControlFilters(filters)
            .setPlaybackType(MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE)
            .setDeviceType(GrooveRoutes.platformDeviceType(d.platform))
            .setVolumeHandling(if (on && volume != null) MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE else MediaRouter.RouteInfo.PLAYBACK_VOLUME_FIXED)
            .setVolumeMax(100)
            .setVolume(if (on) volume ?: 0 else 0)
            .setConnectionState(if (on) MediaRouter.RouteInfo.CONNECTION_STATE_CONNECTED else MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED)
            .build()

    override fun onDiscoveryRequestChanged(request: MediaRouteDiscoveryRequest?) {
        val open = request?.isActiveScan == true
        if (open) core.cast.refresh()
        core.outputPicker(open)
    }

    override fun onCreateDynamicGroupRouteController(initialMemberRouteId: String): DynamicGroupRouteController =
        Session(initialMemberRouteId).also { live += it }

    override fun onCreateRouteController(routeId: String): RouteController = Member(routeId)

    override fun onCreateRouteController(routeId: String, routeGroupId: String): RouteController = Member(routeId)

    private fun setVolume(routeId: String, volume: Int) {
        if (!GrooveRoutes.isActive(core, routeId)) return
        val clamped = volume.coerceIn(0, 100)
        if (core.cast.active.value != null) core.cast.setVolume(clamped)
        else core.setRemoteVolume(clamped)
    }

    private fun adjustVolume(routeId: String, delta: Int) {
        val current = if (core.cast.active.value != null) core.cast.volume.value else core.remoteVolume.value
        current?.let { setVolume(routeId, it + delta) }
    }

    /** A route inside a system session: switching is done by [Session], this only forwards volume. */
    private inner class Member(private val routeId: String) : RouteController() {
        override fun onSetVolume(volume: Int) = setVolume(routeId, volume)
        override fun onUpdateVolume(delta: Int) = adjustVolume(routeId, delta)
    }

    /** One system output session; lists every other device as transferable so the switcher keeps showing them. */
    private inner class Session(private var routeId: String) : DynamicGroupRouteController() {
        private var selected = false

        fun publish() {
            if (!selected) return
            val routes = descriptor?.routes.orEmpty()
            val group = routes.firstOrNull { it.id == routeId } ?: return
            notifyDynamicRoutesChanged(group, routes.map {
                val on = it.id == routeId
                DynamicRouteDescriptor.Builder(it)
                    .setSelectionState(if (on) DynamicRouteDescriptor.SELECTED else DynamicRouteDescriptor.UNSELECTED)
                    .setIsTransferable(!on)
                    .setIsGroupable(false)
                    .setIsUnselectable(false)
                    .build()
            })
        }

        private fun enter(id: String) {
            routeId = id
            GrooveRoutes.pickedAt = System.currentTimeMillis()
            core.outputSwitched()
            sessions[id] = (sessions[id] ?: 0) + 1
            GrooveRoutes.select(core, id)
        }

        /** Whether this was the last session on [id]. */
        private fun leave(id: String): Boolean {
            val left = (sessions[id] ?: 1) - 1
            if (left > 0) sessions[id] = left else sessions.remove(id)
            return left <= 0
        }

        override fun onSelect() {
            if (selected) return
            selected = true
            enter(routeId)
            publish()
        }

        override fun onUnselect(reason: Int) {
            if (!selected) return
            selected = false
            live -= this
            if (leave(routeId) && reason != MediaRouter.UNSELECT_REASON_ROUTE_CHANGED) GrooveRoutes.unselect(core, routeId)
        }

        override fun onUpdateMemberRoutes(routeIds: List<String>?) {
            val next = routeIds?.firstOrNull() ?: return
            if (!selected || next == routeId) return
            leave(routeId)
            enter(next)
            publish()
        }

        override fun onAddMemberRoute(routeId: String) {}

        override fun onRemoveMemberRoute(routeId: String) {}

        override fun onSetVolume(volume: Int) = setVolume(routeId, volume)

        override fun onUpdateVolume(delta: Int) = adjustVolume(routeId, delta)
    }
}

/** Groove's system output session, through the framework router (the androidx one doesn't see the app's own routes). */
@RequiresApi(Build.VERSION_CODES.R)
class SystemRoutes(private val context: Context, private val onChange: () -> Unit) {
    private val router = MediaRouter2.getInstance(context)
    private val controllerCallback = object : MediaRouter2.ControllerCallback() {
        override fun onControllerUpdated(controller: MediaRouter2.RoutingController) = onChange()
    }
    private val transferCallback = object : MediaRouter2.TransferCallback() {
        override fun onTransfer(oldController: MediaRouter2.RoutingController, newController: MediaRouter2.RoutingController) = onChange()
        override fun onTransferFailure(requestedRoute: MediaRoute2Info) = onChange()
        override fun onStop(controller: MediaRouter2.RoutingController) = onChange()
    }

    init {
        router.registerControllerCallback(context.mainExecutor, controllerCallback)
        router.registerTransferCallback(context.mainExecutor, transferCallback)
    }

    private fun ours(route: MediaRoute2Info) = route.id.startsWith(context.packageName + "/")
    private fun routeId(route: MediaRoute2Info) = route.id.substringAfter(':')

    private fun session() = router.controllers.firstOrNull { c -> c != router.systemController && c.selectedRoutes.any(::ours) }

    /** Id of the session SystemUI matches against the media session, so the output chip names the device. */
    fun controllerId(): String? = session()?.id

    /** Moves the system session to [routeId], or back to this phone when null. */
    fun select(routeId: String?) {
        val s = session()
        if (routeId == null) {
            s?.release()
            return
        }
        if (s != null && s.selectedRoutes.any { routeId(it) == routeId }) return
        router.routes.firstOrNull { ours(it) && routeId(it) == routeId }?.let { router.transferTo(it) }
    }

    fun release() {
        router.unregisterControllerCallback(controllerCallback)
        router.unregisterTransferCallback(transferCallback)
    }
}
