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

/** Endless playback: near the end of the queue, appends a consistent batch of similar songs. */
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

    /** Immediately seeds endless playback from [song], turning autoplay on and cancelling any prior fetch. */
    fun startFrom(song: Song) {
        fetch?.cancel()
        seededFrom = null
        if (!enabled) {
            enabled = true
        }
        extendIfNeeded(forceSeed = song)
    }

    init {
        scope.launch {
            player.state.map { it.index to it.queue.size }.distinctUntilChanged().collect { extendIfNeeded() }
        }
    }

    private fun extendIfNeeded(forceSeed: Song? = null) {
        val s = player.state.value
        val song = forceSeed ?: s.current ?: return
        if (seededFrom != null && seededFrom != song.id) seededFrom = null
        val remaining = s.queue.size - 1 - s.index
        if (!enabled) return
        if (forceSeed == null && (s.repeat != RepeatMode.OFF || remaining > TRIGGER_REMAINING || song.id == seededFrom || fetch?.isActive == true)) return

        val initialQueue = if (forceSeed != null && s.queue.none { it.id == forceSeed.id }) listOf(forceSeed) else s.queue
        val initialIndex = if (forceSeed != null) initialQueue.indexOfFirst { it.id == forceSeed.id }.coerceAtLeast(0) else s.index

        val target = resolveTarget?.invoke(song.id)
        if (target != null) {
            if (!target.provider.capabilities.similarSongs) return
            val canonical = CanonicalId.parse(song.id) != null
            val norm: (Song) -> Song = { if (canonical) canonicalize(target.serverId, it) else it }
            val os = target.provider as? OpenSubsonicProvider
            val remoteArtistId = song.artistId?.let { CanonicalId.parse(it)?.remoteId ?: it }
            launchFetch(
                seed = song,
                initialQueue = initialQueue,
                initialIndex = initialIndex,
                similarForSong = { id, count ->
                    val remoteId = CanonicalId.parse(id)?.remoteId ?: id
                    runCatching { target.provider.similarSongs(remoteId, count) }.getOrDefault(emptyList()).map(norm)
                },
                similarForArtist = { count ->
                    if (os != null && remoteArtistId != null) {
                        runCatching { os.client.similarArtistSongs(remoteArtistId, count) }.getOrNull().orEmpty().map(norm)
                    } else {
                        emptyList()
                    }
                },
            )
            return
        }

        val c = client() ?: return
        launchFetch(
            seed = song,
            initialQueue = initialQueue,
            initialIndex = initialIndex,
            similarForSong = { id, count -> runCatching { c.similarSongs(id, count) }.getOrDefault(emptyList()) },
            similarForArtist = { count -> song.artistId?.let { runCatching { c.similarArtistSongs(it, count) }.getOrNull() }.orEmpty() },
        )
    }

    private fun launchFetch(
        seed: Song,
        initialQueue: List<Song>,
        initialIndex: Int,
        similarForSong: suspend (id: String, count: Int) -> List<Song>,
        similarForArtist: suspend (count: Int) -> List<Song>,
    ) {
        seededFrom = seed.id
        fetch = scope.launch {
            val blocked = blockedIds(initialQueue, initialIndex)
            val skip = excluded()
            val picks = ArrayList<Song>(TARGET_BATCH)
            val pickedIds = HashSet<String>(blocked)

            fun addCandidates(candidates: List<Song>) {
                val filtered = candidates.filter { it.id !in pickedIds }.distinctBy { it.id }.withoutVariants(skip)
                for (candidate in filtered) {
                    if (picks.size >= TARGET_BATCH) break
                    if (pickedIds.add(candidate.id)) picks += candidate
                }
            }

            // 1. Track-level similarity (e.g. AudioMuse-AI / Last.fm / InstantMix / Sonic Analysis).
            addCandidates(similarForSong(seed.id, FETCH_COUNT))

            // 2. Top up from artist-level similarity whenever the track pool came up short.
            if (picks.size < TARGET_BATCH) {
                addCandidates(similarForArtist(FETCH_COUNT))
            }

            // 3. One-hop sonic walk from the last pick if we're still under target.
            if (picks.size < TARGET_BATCH && picks.isNotEmpty()) {
                addCandidates(similarForSong(picks.last().id, FETCH_COUNT))
            }

            val latest = player.state.value
            if (latest.current?.id != seed.id) {
                if (seededFrom == seed.id) seededFrom = null
                return@launch
            }
            val latestBlocked = blockedIds(latest.queue, latest.index)
            val finalPicks = picks.filter { it.id !in latestBlocked }.take(TARGET_BATCH)
            if (finalPicks.isNotEmpty()) {
                player.append(finalPicks, fromRadio = true)
            }
        }
    }

    /** Blocks all upcoming tracks, the current track, and a recent history window so long sessions don't starve. */
    private fun blockedIds(queue: List<Song>, index: Int): Set<String> {
        if (queue.isEmpty()) return emptySet()
        val from = (index - RECENT_HISTORY_WINDOW).coerceAtLeast(0)
        val out = HashSet<String>(queue.size - from)
        for (i in from until queue.size) out += queue[i].id
        return out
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

    internal companion object {
        const val KEY = "autoplay"
        const val TARGET_BATCH = 20
        const val FETCH_COUNT = 60
        const val TRIGGER_REMAINING = 3
        const val RECENT_HISTORY_WINDOW = 60
    }
}
