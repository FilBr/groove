package dev.filippo.groove.cast

import dev.filippo.groove.player.AudioEngine
import dev.filippo.groove.player.EngineItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** A speaker this device can play through: a Music Assistant player and/or a DLNA renderer. */
data class CastTarget(
    val id: String,
    val name: String,
    /** [KIND_HOME_ASSISTANT] (possibly also reachable over DLNA) or [KIND_DLNA]. */
    val kind: String,
    /** Model or provider, shown under the name. */
    val detail: String,
) {
    companion object {
        /** A Music Assistant player, reached through Home Assistant. */
        const val KIND_HOME_ASSISTANT = "ha"
        /** A DLNA renderer only, played directly on the home network. */
        const val KIND_DLNA = "dlna"
    }
}

/** What a DLNA cast does when this device leaves the home network, where the speaker can no longer reach it. */
enum class LeavingHome(val label: String) {
    PAUSE_HERE("Pause and bring it here"),
    /** Through Music Assistant; DLNA-only speakers pause and come back here either way. */
    KEEP_PLAYING("Keep playing on the speaker"),
}

/** An engine that plays on a cast target; released when casting stops or moves elsewhere. */
interface CastEngine : AudioEngine {
    val target: CastTarget
    /** The speaker's volume, 0–100, or null until it's known. */
    val volume: StateFlow<Int?>
    fun setVolume(percent: Int)
    /** Takes over what the speaker is already playing from [items] at [index], without reloading it. */
    fun adopt(items: List<EngineItem>, index: Int, playing: Boolean)
    /** Pauses the speaker and returns where it actually stopped, or null if that can't be read. */
    suspend fun stop(): Long?
    fun release()
}

/** Speaker volume: sends only the latest value while a slider is dragged, and ignores stale reads right after a change. */
internal class SpeakerVolume(scope: CoroutineScope, private val apply: suspend (Int) -> Unit) {
    val value = MutableStateFlow<Int?>(null)
    private val pending = Channel<Int>(Channel.CONFLATED)
    private var changedAt = 0L

    init {
        scope.launch {
            for (percent in pending) {
                runCatching { apply(percent) }
                delay(150)
            }
        }
    }

    fun set(percent: Int) {
        val p = percent.coerceIn(0, 100)
        changedAt = now()
        value.value = p
        pending.trySend(p)
    }

    /** A volume read back from the speaker. */
    fun reported(percent: Int?) {
        if (percent != null && now() - changedAt > 2_000) value.value = percent.coerceIn(0, 100)
    }

    fun close() = pending.close()

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
