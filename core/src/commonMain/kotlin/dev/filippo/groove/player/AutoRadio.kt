package dev.filippo.groove.player

import dev.filippo.groove.ResolvedTarget
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.OpenSubsonicProvider
import dev.filippo.groove.subsonic.Song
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
    private val resolveTarget: ((String) -> ResolvedTarget?)? = null,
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
        val target = resolveTarget?.invoke(song.id)
        if (target != null) {
            if (!target.provider.capabilities.similarSongs) return
            val canonical = CanonicalId.parse(song.id) != null
            seededFrom = song.id
            fetch = scope.launch {
                val queued = s.queue.mapTo(HashSet()) { it.id }
                val raw = runCatching { target.provider.similarSongs(target.remoteId, 25) }.getOrDefault(emptyList())
                    .ifEmpty {
                        val os = target.provider as? OpenSubsonicProvider
                        val remoteArtistId = song.artistId?.let { CanonicalId.parse(it)?.remoteId ?: it }
                        if (os != null && remoteArtistId != null) {
                            runCatching { os.client.similarArtistSongs(remoteArtistId, 25) }.getOrNull().orEmpty()
                        } else {
                            emptyList()
                        }
                    }
                val similar = if (canonical) raw.map { canonicalize(target.serverId, it) } else raw
                val picks = similar.filter { it.id !in queued }.distinctBy { it.id }.withoutVariants(excluded()).take(10)
                if (picks.isNotEmpty() && player.state.value.queue == s.queue) player.append(picks, fromRadio = true)
            }
            return
        }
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

    private fun canonicalize(serverId: String, song: Song): Song {
        fun encode(id: String) = if (CanonicalId.parse(id) != null) id else CanonicalId(serverId, id).encode()
        return song.copy(
            id = encode(song.id),
            artistId = song.artistId?.takeIf { it.isNotBlank() }?.let(::encode),
            albumId = song.albumId?.takeIf { it.isNotBlank() }?.let(::encode),
            artists = song.artists.map { ref -> if (ref.id.isNotBlank()) ref.copy(id = encode(ref.id)) else ref },
        )
    }

    private companion object {
        const val KEY = "autoplay"
    }
}
