package dev.filippo.groove.search

import dev.filippo.groove.platform.KeyValueStore
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.SEARCH_HISTORY_MARKER
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.subsonic.SubsonicClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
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

/** Spotify-style recent searches, newest first, kept in step with paired devices through settings sync. */
class SearchHistory(
    private val store: KeyValueStore,
    private val client: () -> SubsonicClient?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(store.read(KEY)?.let { decode(it) } ?: SearchHistoryDoc())
    private val _items = MutableStateFlow(state.value.items)
    val items: StateFlow<List<RecentSearch>> = _items
    private var legacyChecked = false

    /** Called after a change made on this device, so it can be shared. */
    internal var onChange: (() -> Unit)? = null

    /** Asks paired devices for their changes. */
    internal var onRefresh: (() -> Unit)? = null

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
    fun add(item: RecentSearch) = change(SearchHistoryDoc(listOf(item.copy(at = now()))))

    fun remove(item: RecentSearch) = change(SearchHistoryDoc(removed = mapOf(item.key to now())))

    fun clear() = change(SearchHistoryDoc(clearedAt = now()))

    /** Brings in changes made on other devices. */
    @Throws(Exception::class)
    suspend fun refresh() {
        onRefresh?.invoke()
        absorbLegacyPlaylists()
    }

    /** Older builds kept the history in a hidden playlist: merge it in once per launch and delete it. */
    private suspend fun absorbLegacyPlaylists() {
        if (legacyChecked) return
        val c = client() ?: return
        val playlists = runCatching { c.allPlaylists() }.getOrNull()?.filter { it.isSearchHistory } ?: return
        legacyChecked = true
        if (playlists.isEmpty()) return
        val remote = playlists.mapNotNull { p -> p.comment?.removePrefix(SEARCH_HISTORY_MARKER)?.let { decode(it) } }
            .fold(SearchHistoryDoc()) { a, b -> a.merge(b) }
        if (mergeIn(remote)) onChange?.invoke()
        playlists.forEach { runCatching { c.deletePlaylist(it.id) } }
    }

    internal fun exportDoc(): String = json.encodeToString(SearchHistoryDoc.serializer(), state.value)

    /** Merges a copy from another device. */
    internal fun importDoc(text: String) {
        decode(text)?.let { mergeIn(it) }
    }

    private fun change(delta: SearchHistoryDoc) {
        mergeIn(delta)
        onChange?.invoke()
    }

    private fun mergeIn(other: SearchHistoryDoc): Boolean {
        val old = state.getAndUpdate { it.merge(other) }
        val new = state.value
        if (new == old) return false
        _items.value = new.items
        store.write(KEY, json.encodeToString(SearchHistoryDoc.serializer(), new))
        return true
    }

    private fun decode(text: String) = runCatching { json.decodeFromString(SearchHistoryDoc.serializer(), text) }.getOrNull()

    private fun now() = Clock.System.now().toEpochMilliseconds()

    private companion object {
        const val KEY = "searchHistory"
    }
}
