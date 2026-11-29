package dev.filippo.groove.player

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Endless playback: near the end of the queue, appends songs similar to the one playing. */
internal class AutoRadio(
    private val store: KeyValueStore,
    private val player: PlayerController,
    private val client: () -> SubsonicClient?,
    private val scope: CoroutineScope,
    private val excluded: () -> Set<TrackVariant>,
) {
    private var fetch: Job? = null
    private var seededFrom: String? = null

    var enabled: Boolean = store.read(KEY) == "1"
        set(value) {
            field = value
            store.write(KEY, if (value) "1" else null)
            if (value) extendIfNeeded() else fetch?.cancel()
        }

    init {
        scope.launch {
            player.state.map { it.index to it.queue.size }.distinctUntilChanged().collect { extendIfNeeded() }
        }
    }

    private fun extendIfNeeded() {
        val s = player.state.value
        val song = s.current ?: return
        if (!enabled || s.repeat != RepeatMode.OFF || s.index < s.queue.size - 2 || song.id == seededFrom || fetch?.isActive == true) return
        val c = client() ?: return
        seededFrom = song.id
        fetch = scope.launch {
            val queued = s.queue.mapTo(HashSet()) { it.id }
            val similar = runCatching { c.similarSongs(song.id, 25) }.getOrDefault(emptyList())
                .ifEmpty { song.artistId?.let { runCatching { c.similarArtistSongs(it, 25) }.getOrNull() }.orEmpty() }
            val picks = similar.filter { it.id !in queued }.distinctBy { it.id }.withoutVariants(excluded()).take(10)
            if (picks.isNotEmpty() && player.state.value.queue == s.queue) player.append(picks, fromRadio = true)
        }
    }

    private companion object {
        const val KEY = "autoplay"
    }
}
