package dev.filippo.groove.search

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.SEARCH_HISTORY_MARKER
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

enum class RecentKind(val label: String) {
    SONG("Song"),
    ALBUM("Album"),
    ARTIST("Artist"),
    PLAYLIST("Playlist"),
}

/** Something opened or played from search results, at [at] (epoch ms). */
@Serializable
data class RecentSearch(
    val kind: RecentKind,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val coverArt: String? = null,
    val song: Song? = null,
    val at: Long = 0,
) {
    internal val key get() = "${kind.name}:$id"
}

/** The history as synced between devices: removals and clears are kept as timestamps so merging doesn't bring items back. */
@Serializable
internal data class SearchHistoryDoc(
    val items: List<RecentSearch> = emptyList(),
    val removed: Map<String, Long> = emptyMap(),
    val clearedAt: Long = 0,
) {
    fun merge(other: SearchHistoryDoc): SearchHistoryDoc {
        val clearedAt = maxOf(clearedAt, other.clearedAt)
        val removed = (removed.keys + other.removed.keys)
            .associateWith { maxOf(removed[it] ?: 0, other.removed[it] ?: 0) }
            .filterValues { it > clearedAt }
            .entries.sortedByDescending { it.value }.take(MAX_REMOVED).associate { it.key to it.value }
        val items = (items + other.items).groupBy { it.key }.values.map { same -> same.maxBy { it.at } }
            .filter { it.at > clearedAt && it.at > (removed[it.key] ?: 0) }
            .sortedByDescending { it.at }.take(MAX_ITEMS)
        return SearchHistoryDoc(items, removed, clearedAt)
    }

    companion object {
        const val MAX_ITEMS = 20
        const val MAX_REMOVED = 50
    }
}

/** Spotify-style recent searches, newest first, kept in step across devices through a hidden playlist on the server. */
class SearchHistory(
    private val store: KeyValueStore,
    private val scope: CoroutineScope,
    private val client: () -> SubsonicClient?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var doc = store.read(KEY)?.let { decode(it) } ?: SearchHistoryDoc()
    private val _items = MutableStateFlow(doc.items)
    val items: StateFlow<List<RecentSearch>> = _items
    private val syncing = Mutex()
    private var push: Job? = null

    fun list(): List<RecentSearch> = _items.value

    fun addSong(song: Song) = add(
        RecentSearch(
            RecentKind.SONG, song.id, song.title, song.artist, song.coverArt,
            Song(song.id, song.title, song.artist, song.album, song.albumId, song.coverArt, song.duration, artistId = song.artistId),
        ),
    )
    fun addAlbum(album: Album) = add(RecentSearch(RecentKind.ALBUM, album.id, album.name, album.artist, album.coverArt))
    fun addArtist(artist: Artist) = add(RecentSearch(RecentKind.ARTIST, artist.id, artist.name, null, artist.coverArt))
    fun addPlaylist(playlist: Playlist) = add(RecentSearch(RecentKind.PLAYLIST, playlist.id, playlist.name, null, playlist.coverArt))

    /** Moves [item] back to the top, e.g. when it's opened from the history itself. */
    fun add(item: RecentSearch) = change(doc.merge(SearchHistoryDoc(listOf(item.copy(at = now())))))

    fun remove(item: RecentSearch) = change(doc.merge(SearchHistoryDoc(removed = mapOf(item.key to now()))))

    fun clear() = change(doc.merge(SearchHistoryDoc(clearedAt = now())))

    /** Brings in changes made on other devices, and shares ours. */
    @Throws(Exception::class)
    suspend fun refresh() {
        val c = client() ?: return
        syncing.withLock {
            val playlists = runCatching { c.allPlaylists() }.getOrNull()?.filter { it.isSearchHistory } ?: return
            val remote = playlists.mapNotNull { p -> p.comment?.removePrefix(SEARCH_HISTORY_MARKER)?.let { decode(it) } }
                .fold(SearchHistoryDoc()) { a, b -> a.merge(b) }
            set(doc.merge(remote))
            val main = playlists.firstOrNull()
            if (main != null && remote == doc && playlists.size == 1) return
            if (main == null && doc == SearchHistoryDoc()) return
            val id = main?.id ?: runCatching { c.createPlaylist(PLAYLIST_NAME) }.getOrNull() ?: return
            runCatching { c.updatePlaylist(id, comment = SEARCH_HISTORY_MARKER + json.encodeToString(SearchHistoryDoc.serializer(), doc)) }
            playlists.drop(1).forEach { runCatching { c.deletePlaylist(it.id) } }
        }
    }

    private fun change(new: SearchHistoryDoc) {
        set(new)
        push?.cancel()
        push = scope.launch {
            delay(PUSH_DELAY_MS)
            runCatching { refresh() }
        }
    }

    private fun set(new: SearchHistoryDoc) {
        doc = new
        _items.value = new.items
        store.write(KEY, json.encodeToString(SearchHistoryDoc.serializer(), new))
    }

    private fun decode(text: String) = runCatching { json.decodeFromString(SearchHistoryDoc.serializer(), text) }.getOrNull()

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private companion object {
        const val KEY = "searchHistory"
        const val PLAYLIST_NAME = "Groove · Search history"
        const val PUSH_DELAY_MS = 2_000L
    }
}
