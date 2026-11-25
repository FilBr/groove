package dev.filippo.navi.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.filippo.navi.NaviCore
import dev.filippo.navi.subsonic.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Tab(val label: String) { Home("Home"), Search("Search"), Library("Library"), Settings("Settings") }

enum class LibrarySection(val label: String) { Albums("Albums"), Artists("Artists"), Playlists("Playlists") }

sealed interface Screen {
    data class Root(val tab: Tab) : Screen
    data class Album(val id: String) : Screen
    data class Artist(val id: String) : Screen
    data class Playlist(val id: String) : Screen
    data class Shelf(val type: String, val title: String) : Screen
    data class SettingsPage(val section: SettingsSection) : Screen
}

/** On-disk cache of streamed songs, where the platform engine has one. */
interface StreamCache {
    val maxBytes: Long
    fun usedBytes(): Long
    suspend fun clear()
}

/** Compose-side navigation and UI state around the shared core. */
class AppState(val core: NaviCore, val streamCache: StreamCache? = null) {
    /** Asks for the permission needed to read the Wi-Fi name (Android); null where it isn't available. */
    var requestWifiName: (() -> Unit)? = null
    private val stacks: Map<Tab, SnapshotStateList<Screen>> = Tab.entries.associateWith { mutableStateListOf<Screen>(Screen.Root(it)) }

    var tab by mutableStateOf(Tab.Home)
        private set
    var librarySection by mutableStateOf(LibrarySection.Albums)
    var searchQuery by mutableStateOf("")

    /** Offline copies, as Compose state so rows can derive just their own song's status. */
    var downloads by mutableStateOf(core.downloads.state.value)
        private set

    /** Offline mode is on or the server can't be reached; only downloaded songs play. */
    var offline by mutableStateOf(core.offline.value)
        private set

    init {
        core.scope.launch { core.downloads.state.collect { downloads = it } }
        core.scope.launch {
            core.offline.collect { off ->
                // Back online: pages showing saved copies load fresh.
                if (offline && !off) libraryVersion++
                offline = off
            }
        }
    }

    /** Library shows only downloaded albums, artists and playlists; always on while offline. */
    var downloadedOnly by mutableStateOf(false)

    val showDownloaded: Boolean get() = downloadedOnly || offline

    fun openDownloads() {
        select(Tab.Library)
        downloadedOnly = true
    }

    /** False while the screen is off or the app is hidden; pauses UI tickers such as the ambient drift. */
    var visible by mutableStateOf(true)

    /** Full-screen now playing (phone) or the lyrics/queue panel (desktop). */
    var playerOpen by mutableStateOf(false)
    var playerPage by mutableStateOf(PlayerPage.Cover)

    /** Bumped to make visible pages reload from the server. */
    var libraryVersion by mutableIntStateOf(0)
        private set

    /** Palette of the page being viewed (album, artist); tints the backdrop instead of the playing song. */
    var pagePalette by mutableStateOf<Palette?>(null)
        private set
    private var paletteOwner: Any? = null

    val stack: List<Screen> get() = stacks.getValue(tab)
    val screen: Screen get() = stack.last()
    val canGoBack: Boolean get() = selection.isNotEmpty() || playerOpen || stack.size > 1 || tab != Tab.Home

    /** Tracks picked in a list; while non-empty, tapping a row toggles it instead of playing. */
    val selection = mutableStateListOf<Song>()

    /** Songs waiting for a playlist choice; non-null shows the picker. */
    var playlistTarget by mutableStateOf<List<Song>?>(null)

    var message by mutableStateOf<String?>(null)
        private set
    private var messageJob: Job? = null

    fun showMessage(text: String) {
        message = text
        messageJob?.cancel()
        messageJob = core.scope.launch { delay(3_500); message = null }
    }

    fun toggleSelected(song: Song) {
        val i = selection.indexOfFirst { it.id == song.id }
        if (i >= 0) selection.removeAt(i) else selection.add(song)
    }

    fun addToPlaylist(playlistId: String, name: String, songs: List<Song>) {
        core.scope.launch {
            runCatching { core.client.value?.addToPlaylist(playlistId, songs.map { it.id }) }
                .onSuccess { showMessage("Added ${tracks(songs.size)} to $name"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't add to $name") }
        }
    }

    fun makePlaylist(name: String, songs: List<Song>) {
        core.scope.launch {
            runCatching { core.client.value?.makePlaylist(name, songs.map { it.id }) }
                .onSuccess { showMessage("Created $name with ${tracks(songs.size)}"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't create $name") }
        }
    }

    fun removeFromPlaylist(playlistId: String, name: String, index: Int) {
        core.scope.launch {
            runCatching { core.client.value?.removeFromPlaylist(playlistId, listOf(index)) }
                .onSuccess { showMessage("Removed from $name"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't remove from $name") }
        }
    }

    fun setPlaylistSongs(playlistId: String, name: String, songs: List<Song>) {
        core.scope.launch {
            runCatching { core.client.value?.setPlaylistSongs(playlistId, songs.map { it.id }) }
                .onSuccess { showMessage("Saved the order of $name"); libraryVersion++ }
                .onFailure { showMessage(it.message ?: "Couldn't reorder $name") }
        }
    }

    private fun tracks(n: Int) = if (n == 1) "1 track" else "$n tracks"

    fun select(tab: Tab) {
        selection.clear()
        if (this.tab == tab) stacks.getValue(tab).let { while (it.size > 1) it.removeAt(it.lastIndex) }
        this.tab = tab
        playerOpen = false
    }

    fun navigate(screen: Screen) {
        selection.clear()
        stacks.getValue(tab).add(screen)
        playerOpen = false
    }

    fun back() {
        val s = stacks.getValue(tab)
        when {
            selection.isNotEmpty() -> selection.clear()
            playerOpen -> playerOpen = false
            s.size > 1 -> s.removeAt(s.lastIndex)
            tab != Tab.Home -> tab = Tab.Home
        }
    }

    fun refresh() { libraryVersion++ }

    // Local edits shown until the next reload brings the server's values.
    private val ratings = mutableStateMapOf<String, Int>()
    private val stars = mutableStateMapOf<String, Boolean>()

    fun rating(id: String, server: Int?): Int = ratings[id] ?: server ?: 0

    /** Setting the current rating again clears it. */
    fun setRating(id: String, server: Int?, value: Int) {
        val new = if (rating(id, server) == value) 0 else value
        ratings[id] = new
        core.scope.launch { runCatching { core.client.value?.setRating(id, new) } }
    }

    fun isStarred(song: Song): Boolean = stars[song.id] ?: (song.starred != null)

    fun toggleStar(song: Song) {
        val new = !isStarred(song)
        stars[song.id] = new
        core.scope.launch { runCatching { core.client.value?.setStarred(song.id, new) } }
    }

    fun playAlbum(id: String) {
        core.scope.launch {
            val client = core.client.value ?: return@launch
            runCatching { client.album(id).song }.onSuccess { if (it.isNotEmpty()) core.playSongs(it) }
        }
    }

    fun setPagePalette(palette: Palette?, owner: Any) {
        paletteOwner = owner
        pagePalette = palette
    }

    fun clearPagePalette(owner: Any) {
        if (paletteOwner != owner) return
        paletteOwner = null
        pagePalette = null
    }

    fun logout() {
        core.logout()
        stacks.values.forEach { s -> while (s.size > 1) s.removeAt(s.lastIndex) }
        tab = Tab.Home
        playerOpen = false
    }
}

enum class PlayerPage { Cover, Lyrics, Queue }

/** Tints the backdrop with this page's palette while it's on screen. */
@Composable
fun PagePalette(app: AppState, palette: Palette?) {
    val owner = remember { Any() }
    DisposableEffect(palette) {
        app.setPagePalette(palette, owner)
        onDispose { app.clearPagePalette(owner) }
    }
}
