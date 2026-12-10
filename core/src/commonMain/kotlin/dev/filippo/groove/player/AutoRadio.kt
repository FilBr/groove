package dev.filippo.groove.player

import dev.filippo.groove.ResolvedTarget
import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.OpenSubsonicProvider
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import dev.filippo.groove.subsonic.redact
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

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

    private var _enabled: Boolean = store.read(KEY) == "1"
    var enabled: Boolean
        get() = _enabled
        set(value) {
            _enabled = value
            store.write(KEY, if (value) "1" else null)
            if (value) extendIfNeeded() else fetch?.cancel()
        }

    /** Immediately seeds endless playback from [song], turning autoplay on without launching a stale duplicate fetch. */
    fun startFrom(song: Song) {
        fetch?.cancel()
        seededFrom = null
        if (!_enabled) {
            _enabled = true
            store.write(KEY, "1")
        }
        launchLocalFetch(song, blocked = setOf(song.id))
    }

    /** Fetches up to [TARGET_BATCH] similar songs seeded from [seed], calling [onBatch] after each step so slow mobile links populate immediately. */
    suspend fun fetchSimilarBatch(
        seed: Song,
        blocked: Set<String> = setOf(seed.id),
        onBatch: (suspend (List<Song>) -> Unit)? = null,
    ): List<Song> {
        val target = resolveTarget?.invoke(seed.id)
        val similarForSong: suspend (String, Int) -> List<Song>
        val similarForArtist: suspend (Int) -> List<Song>

        if (target != null) {
            if (!target.provider.capabilities.similarSongs) return emptyList()
            val canonical = CanonicalId.parse(seed.id) != null
            val norm: (Song) -> Song = { if (canonical) canonicalize(target.serverId, it) else it }
            val os = target.provider as? OpenSubsonicProvider
            val remoteArtistId = seed.artistId?.let { CanonicalId.parse(it)?.remoteId ?: it }
            similarForSong = { id, count ->
                val remoteId = CanonicalId.parse(id)?.remoteId ?: id
                runCatching { target.provider.similarSongs(remoteId, count) }
                    .onFailure { println("GrooveRadio similarSongs failed (${target.provider.config.type}): ${redact(it.message) ?: it::class.simpleName}") }
                    .getOrDefault(emptyList()).map(norm)
            }
            similarForArtist = { count ->
                if (os != null && remoteArtistId != null) {
                    runCatching { os.client.similarArtistSongs(remoteArtistId, count) }
                        .onFailure { println("GrooveRadio similarArtistSongs failed: ${redact(it.message) ?: it::class.simpleName}") }
                        .getOrNull().orEmpty().map(norm)
                } else {
                    emptyList()
                }
            }
        } else {
            val c = client() ?: return emptyList()
            similarForSong = { id, count ->
                runCatching { c.similarSongs(id, count) }
                    .onFailure { println("GrooveRadio similarSongs failed (legacy): ${redact(it.message) ?: it::class.simpleName}") }
                    .getOrDefault(emptyList())
            }
            similarForArtist = { count ->
                seed.artistId?.let {
                    runCatching { c.similarArtistSongs(it, count) }
                        .onFailure { e -> println("GrooveRadio similarArtistSongs failed (legacy): ${redact(e.message) ?: e::class.simpleName}") }
                        .getOrNull()
                }.orEmpty()
            }
        }

        val skip = excluded()
        val picks = ArrayList<Song>(TARGET_BATCH)
        val pickedIds = HashSet<String>(blocked)

        suspend fun addCandidates(candidates: List<Song>) {
            val batch = mutableListOf<Song>()
            val filtered = candidates.filter { it.id !in pickedIds }.distinctBy { it.id }.withoutVariants(skip)
            for (candidate in filtered) {
                if (picks.size >= TARGET_BATCH) break
                if (pickedIds.add(candidate.id)) {
                    picks += candidate
                    batch += candidate
                }
            }
            if (batch.isNotEmpty()) onBatch?.invoke(batch)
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

        return picks
    }

    init {
        scope.launch {
            player.state.map { Triple(it.current?.id, it.index, it.queue.size) }.distinctUntilChanged().collect { extendIfNeeded() }
        }
    }

    private fun extendIfNeeded() {
        val s = player.state.value
        val song = s.current ?: return
        if (seededFrom != null && seededFrom != song.id) {
            fetch?.cancel()
            seededFrom = null
        }
        val remaining = s.queue.size - 1 - s.index
        if (!_enabled || s.repeat != RepeatMode.OFF || remaining > TRIGGER_REMAINING || song.id == seededFrom || fetch?.isActive == true) return
        launchLocalFetch(song, blocked = blockedIds(s.queue, s.index))
    }

    private fun launchLocalFetch(seed: Song, blocked: Set<String>) {
        seededFrom = seed.id
        fetch = scope.launch {
            var appended = 0
            fetchSimilarBatch(seed, blocked) { batch ->
                // Let player.state's combine StateFlow flush on MainScope if the fetch returned synchronously.
                if (player.state.value.current?.id != seed.id) yield()
                val latest = player.state.value
                if (latest.current?.id != seed.id) {
                    if (seededFrom == seed.id) seededFrom = null
                    return@fetchSimilarBatch
                }
                val latestBlocked = blockedIds(latest.queue, latest.index)
                val remainingQuota = (TARGET_BATCH - appended).coerceAtLeast(0)
                val fresh = batch.filter { it.id !in latestBlocked }.take(remainingQuota)
                if (fresh.isNotEmpty()) {
                    player.append(fresh, fromRadio = true)
                    appended += fresh.size
                }
            }
            if (appended == 0 && player.state.value.current?.id != seed.id && seededFrom == seed.id) {
                seededFrom = null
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
