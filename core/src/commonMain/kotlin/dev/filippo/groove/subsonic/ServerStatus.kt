package dev.filippo.groove.subsonic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Shared by every client: whether the server answered lately, and whether offline mode keeps requests from going out. */
class ServerStatus {
    private val _reachable = MutableStateFlow(true)
    val reachable: StateFlow<Boolean> = _reachable.asStateFlow()

    internal val offlineOnly = MutableStateFlow(false)

    /** Called when a request fails; the owner confirms with a ping before declaring the server unreachable. */
    internal var onFailure: () -> Unit = {}

    internal fun reached(ok: Boolean) {
        _reachable.value = ok
    }
}

/** Thrown instead of making a request while offline mode is on. */
class OfflineException : Exception("Offline mode is on")
