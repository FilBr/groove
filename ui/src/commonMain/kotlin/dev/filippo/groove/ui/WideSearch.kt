package dev.filippo.groove.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.search.RecentKind
import dev.filippo.groove.search.RecentSearch
import dev.filippo.groove.search.SearchRanking
import dev.filippo.groove.search.SearchSuggestion
import dev.filippo.groove.subsonic.SearchResult
import kotlinx.coroutines.delay

/** A row of the wide search dropdown. */
internal class SearchEntry(
    val id: String,
    val title: String,
    val detail: String,
    val coverArt: String? = null,
    val serverId: String? = null,
    val round: Boolean = false,
    val showAll: Boolean = false,
    val recent: RecentSearch? = null,
    val action: () -> Unit,
)

/** Recents before typing; while typing, a few of each kind and a last row for the full results page. */
@Composable
internal fun searchEntries(app: AppState, active: Boolean): List<SearchEntry> {
    val client = LocalClient.current
    val history = app.core.searchHistory
    val recents by history.items.collectAsState()
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    val query = app.searchText.trim()
    LaunchedEffect(active && query.isEmpty()) { if (active && query.isEmpty()) runCatching { history.refresh() } }
    val result by produceState<SearchResult?>(null, active, query, app.offline, unified, sourceFilter, libRev) {
        if (!active || query.isEmpty()) return@produceState
        delay(150)
        value = runCatching {
            when {
                app.offline -> app.core.downloads.search(query)
                unified -> app.core.librarySearch(query, sourceFilter, limit = 20)
                else -> client.search(query)
            }
        }.getOrNull() ?: value
    }
    val loaded by load(client, app.libraryVersion, unified, sourceFilter, if (unified) libRev else 0L, cached = {
        if (unified) app.core.libraryPlaylists(sourceFilter) else client.cachedPlaylists()
    }) { if (unified) app.core.libraryPlaylists(sourceFilter) else client.playlists() }
    if (!active) return emptyList()

    if (query.isEmpty()) return recents.map { item ->
        SearchEntry(
            "recent-${item.kind.name}-${item.id}", item.title, listOfNotNull(item.kind.label, item.subtitle).joinToString(" · "),
            item.coverArt, serverId = app.core.serverIdOf(item.id), round = item.kind == RecentKind.ARTIST, recent = item,
        ) { app.closeSearch(); openRecent(app, item) }
    }
    val playlists = when {
        app.offline -> app.core.downloads.playlists().filter { it.name.contains(query, ignoreCase = true) }
        unified -> app.core.librarySearchPlaylists(query, sourceFilter, limit = 10)
        else -> (loaded as? Load.Ok)?.value.orEmpty().filter { it.name.contains(query, ignoreCase = true) }
    }
    val ranked = SearchRanking.suggestions(query, result ?: SearchResult(), playlists, limit = 8)
    val entries = ranked.map { hit ->
        when (hit) {
            is SearchSuggestion.ArtistHit -> {
                val a = hit.artist
                SearchEntry("artist-${a.id}", a.name, "Artist", a.coverArt, serverId = app.core.serverIdOf(a.id), round = true) {
                    history.addArtist(a); app.closeSearch(); app.navigate(Screen.Artist(a.id))
                }
            }
            is SearchSuggestion.AlbumHit -> {
                val a = hit.album
                SearchEntry("album-${a.id}", a.name, listOfNotNull("Album", a.artist).joinToString(" · "), a.coverArt, serverId = app.core.serverIdOf(a.id)) {
                    history.addAlbum(a); app.closeSearch(); app.navigate(Screen.Album(a.id))
                }
            }
            is SearchSuggestion.SongHit -> {
                val s = hit.song
                SearchEntry("song-${s.id}", s.title, listOfNotNull("Song", s.artist).joinToString(" · "), s.coverArt, serverId = app.core.serverIdOf(s.id)) {
                    history.addSong(s); app.closeSearch(); app.activateSingleSong(s)
                }
            }
            is SearchSuggestion.PlaylistHit -> {
                val p = hit.playlist
                SearchEntry("playlist-${p.id}", p.name, "Playlist", p.coverArt, serverId = app.core.serverIdOf(p.id)) {
                    history.addPlaylist(p); app.closeSearch(); app.navigate(Screen.Playlist(p.id))
                }
            }
        }
    } + SearchEntry("all", "Show all results for “$query”", "", showAll = true) { showAllResults(app) }
    return entries
}

private fun showAllResults(app: AppState) {
    val q = app.searchText.trim()
    if (q.isEmpty()) return
    app.search(q)
    app.closeSearch()
}

@Composable
internal fun TopSearchField(app: AppState, entries: List<SearchEntry>, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val inputToken = remember { Any() }
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { app.setTextInputFocused(inputToken, false) } }
    val fill by animateColorAsState(Color.White.copy(alpha = if (focused) 0.14f else 0.08f), tween(150))
    val stroke by animateColorAsState(Color.White.copy(alpha = if (focused) 0.45f else 0.12f), tween(150))
    LaunchedEffect(app.focusSearch, app.searchFocusNonce) {
        if (app.focusSearch) {
            app.openSearch()
            delay(16)
            runCatching { focus.requestFocus() }
            app.focusSearch = false
        }
    }
    LaunchedEffect(app.searchOpen) { if (!app.searchOpen) focusManager.clearFocus() }
    // Follows the results page (back, forward, sidebar) while the field isn't in use.
    LaunchedEffect(app.tab, app.searchQuery) { if (!app.searchOpen) app.searchText = if (app.tab == Tab.Search) app.searchQuery else "" }

    fun submit() {
        val h = app.searchHighlight
        if (h != null && h in entries.indices) entries[h].action() else showAllResults(app)
    }
    fun move(step: Int) {
        if (entries.isEmpty()) return
        val next = (app.searchHighlight ?: if (step > 0) -1 else entries.size) + step
        app.searchHighlight = next.takeIf { it in entries.indices }
    }

    val text = app.searchText
    Row(
        modifier.height(34.dp).clip(CircleShape).background(fill).border(1.dp, stroke, CircleShape)
            .tap { runCatching { focus.requestFocus() }; if (!app.searchOpen) app.openSearch() }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Default.Search, null, Modifier.size(16.dp), tint = Color.White.copy(alpha = if (focused) 0.9f else 0.5f))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text("What do you want to play?", style = body(13.sp, color = Color.White.copy(alpha = 0.4f)), maxLines = 1)
            BasicTextField(
                text,
                { value ->
                    app.searchText = value
                    app.searchHighlight = null
                    // On the results page, typing updates the page itself.
                    if (app.onSearchResults && value.isNotBlank()) app.searchQuery = value.trim()
                    if (!app.searchOpen) app.openSearch()
                },
                Modifier.fillMaxWidth().focusRequester(focus)
                    .onFocusChanged {
                        if (it.isFocused && !focused && !app.searchOpen) app.openSearch()
                        focused = it.isFocused
                        app.setTextInputFocused(inputToken, it.isFocused)
                    }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Escape -> { app.closeSearch(); true }
                            Key.DirectionDown -> { move(1); true }
                            Key.DirectionUp -> { move(-1); true }
                            Key.Enter, Key.NumPadEnter -> { submit(); true }
                            else -> false
                        }
                    },
                singleLine = true,
                textStyle = body(13.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
            )
        }
        when {
            text.isNotEmpty() -> Icon(
                Icons.Default.Close, "Clear", Modifier.size(14.dp).tap {
                    app.searchText = ""
                    app.searchHighlight = null
                    runCatching { focus.requestFocus() }
                    if (!app.searchOpen) app.openSearch()
                },
                tint = Color.White.copy(alpha = 0.5f),
            )
            !focused -> app.searchShortcut?.let { Text(it, style = body(10.sp, FontWeight.SemiBold, Color.White.copy(alpha = 0.3f))) }
        }
    }
}

/** Spotify-style dropdown under the search field: recent searches before typing, the best few matches while typing. */
@Composable
internal fun SearchDropdown(app: AppState, entries: List<SearchEntry>) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
            .clip(shape).background(Color(0xF21C1A22)).border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            // Swallows clicks between rows so they don't reach the page behind.
            .tap { }
            .padding(6.dp),
    ) {
        if (app.searchText.isBlank()) {
            if (entries.isEmpty()) {
                Text(
                    "Artists, albums, songs and playlists you open from search show up here.",
                    Modifier.padding(14.dp), style = body(12.sp, color = Ink.secondary),
                )
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Kicker("Recent searches", Modifier.weight(1f), size = 9.sp, color = Ink.secondary)
                    Text(
                        "Clear", Modifier.clip(CircleShape).tap { app.core.searchHistory.clear() }.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = body(12.sp, FontWeight.Medium, Ink.secondary),
                    )
                }
            }
        }
        entries.forEachIndexed { i, entry -> SearchRow(app, entry, app.searchHighlight == i) }
    }
}

@Composable
private fun SearchRow(app: AppState, entry: SearchEntry, highlighted: Boolean) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val on = highlighted || hovered
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = if (on) 0.1f else 0f))
            .hoverable(hover).tap(onClick = entry.action).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (entry.showAll) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Search, null, Modifier.size(16.dp), tint = Ink.secondary)
            }
        } else {
            Cover(entry.coverArt, Modifier.size(36.dp), size = 120, corner = if (entry.round) 999.dp else 5.dp, serverId = entry.serverId)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.title, style = body(13.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.detail.isNotEmpty()) Text(entry.detail, style = body(11.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        entry.recent?.let { recent ->
            Icon(
                Icons.Default.Close, "Remove from recent searches",
                Modifier.size(24.dp).alpha(if (on) 1f else 0.5f).clip(CircleShape).tap { app.core.searchHistory.remove(recent) }.padding(6.dp),
                tint = Ink.secondary,
            )
        }
    }
}
