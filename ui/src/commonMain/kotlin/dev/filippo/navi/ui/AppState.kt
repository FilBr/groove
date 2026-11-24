package dev.filippo.navi.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.filippo.navi.NaviCore
import kotlinx.coroutines.launch

enum class Tab(val label: String) { Home("Home"), Search("Search"), Library("Library"), Settings("Settings") }

enum class LibrarySection(val label: String) { Albums("Albums"), Artists("Artists"), Playlists("Playlists") }

sealed interface Screen {
    data class Root(val tab: Tab) : Screen
    data class Album(val id: String) : Screen
    data class Artist(val id: String) : Screen
    data class Playlist(val id: String) : Screen
    data class Shelf(val type: String, val title: String) : Screen
}

/** Compose-side navigation and UI state around the shared core. */
class AppState(val core: NaviCore) {
    private val stacks: Map<Tab, SnapshotStateList<Screen>> = Tab.entries.associateWith { mutableStateListOf<Screen>(Screen.Root(it)) }

    var tab by mutableStateOf(Tab.Home)
        private set
    var librarySection by mutableStateOf(LibrarySection.Albums)
    var searchQuery by mutableStateOf("")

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
    val canGoBack: Boolean get() = playerOpen || stack.size > 1 || tab != Tab.Home

    fun select(tab: Tab) {
        if (this.tab == tab) stacks.getValue(tab).let { while (it.size > 1) it.removeAt(it.lastIndex) }
        this.tab = tab
        playerOpen = false
    }

    fun navigate(screen: Screen) {
        stacks.getValue(tab).add(screen)
        playerOpen = false
    }

    fun back() {
        val s = stacks.getValue(tab)
        when {
            playerOpen -> playerOpen = false
            s.size > 1 -> s.removeAt(s.lastIndex)
            tab != Tab.Home -> tab = Tab.Home
        }
    }

    fun refresh() { libraryVersion++ }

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
