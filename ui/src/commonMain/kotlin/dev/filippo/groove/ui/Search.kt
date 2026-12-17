package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import dev.filippo.groove.discover.Names
import dev.filippo.groove.subsonic.SearchResult
import dev.filippo.groove.search.RecentKind
import dev.filippo.groove.search.RecentSearch
import dev.filippo.groove.search.SearchRanking
import dev.filippo.groove.search.SearchSectionKind

private enum class SearchFilter(val label: String) { All("All"), Songs("Songs"), Artists("Artists"), Albums("Albums") }

@Composable
fun SearchScreen() {
    val app = LocalApp.current
    val client = LocalClient.current
    var debounced by remember { mutableStateOf(app.searchQuery.trim()) }
    var filter by remember { mutableStateOf(SearchFilter.All) }
    LaunchedEffect(app.searchQuery) {
        if (app.searchQuery.isNotBlank()) delay(300)
        debounced = app.searchQuery.trim()
    }
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    // Offline, search what's downloaded instead; multi-server searches the unified SQLite index.
    val result by load(
        client, debounced, app.libraryVersion, unified, sourceFilter, if (unified) libRev else 0L,
        cached = {
            when {
                debounced.isEmpty() -> null
                app.offline -> app.core.downloads.search(debounced)
                unified -> app.core.librarySearch(debounced, sourceFilter)
                else -> null
            }
        },
    ) {
        when {
            debounced.isEmpty() -> null
            unified && !app.offline -> app.core.librarySearch(debounced, sourceFilter)
            else -> client.search(debounced)
        }
    }
    val pad = LocalPagePadding.current
    val history = app.core.searchHistory

    CompositionLocalProvider(LocalSearchHistory provides history) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(28.dp)) {
            item {
                Column(Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) {
                    if (LocalWide.current) {
                        // The wide layout searches from its top bar.
                        PageHeader("Search", if (debounced.isEmpty()) "Recent searches" else "“$debounced”")
                    } else {
                        PageHeader("Find anything", "Search")
                        val focus = remember { FocusRequester() }
                        val keyboard = LocalSoftwareKeyboardController.current
                        SearchField(app.searchQuery, { app.searchQuery = it }, Modifier.padding(top = 20.dp), focus = focus)
                        LaunchedEffect(app.focusSearch, app.searchFocusNonce) {
                            if (app.focusSearch) {
                                delay(100)
                                runCatching { focus.requestFocus() }
                                keyboard?.show()
                                app.focusSearch = false
                            }
                        }
                    }
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) { SearchFilter.entries.forEach { f -> FilterChip(f.label, filter == f) { filter = f } } }
                    if (!app.offline) SourceFilterRow(Modifier.padding(top = 10.dp))
                }
            }
            val r = (result as? Load.Ok)?.value?.let { SearchRanking.rank(debounced, it) }
            when {
                debounced.isEmpty() -> item { RecentSearches() }
                result is Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { Spinner() } }
                r == null -> {}
                r.artist.isEmpty() && r.album.isEmpty() && r.song.isEmpty() -> item {
                    // With SoulSync, its results follow right below, so keep this to one line.
                    if (app.discoverShown) Text("Nothing in your library matches “$debounced”.", Modifier.padding(horizontal = Metrics.page), style = body(13.sp, color = Ink.secondary))
                    else EmptyState("No results", "Nothing in your ${if (app.offline) "downloads" else "library"} matches “$debounced”.")
                }
                else -> {
                    val order = if (filter == SearchFilter.All) SearchRanking.sectionOrder(debounced, r) else listOf(SearchSectionKind.SONGS, SearchSectionKind.ARTISTS, SearchSectionKind.ALBUMS)
                    order.forEach { kind ->
                        when (kind) {
                            SearchSectionKind.SONGS -> if (filter in setOf(SearchFilter.All, SearchFilter.Songs) && r.song.isNotEmpty()) item {
                                Column(Modifier.padding(horizontal = Metrics.page - 6.dp)) {
                                    SectionHeader("Songs", Modifier.padding(start = 6.dp), size = 22.sp)
                                    val songs = if (filter == SearchFilter.All) r.song.take(5) else r.song
                                    TrackCard(songs, RowStyle.Artwork, Palette.Fallback.accent, Modifier.padding(top = 14.dp)) { i ->
                                        history.addSong(r.song[i])
                                        app.core.playSongs(r.song, i)
                                    }
                                }
                            }
                            SearchSectionKind.ARTISTS -> if (filter in setOf(SearchFilter.All, SearchFilter.Artists) && r.artist.isNotEmpty()) item {
                                Shelf("Artists") { items(r.artist, key = { it.id }) { ArtistTile(it, Modifier.width(124.dp)) } }
                            }
                            SearchSectionKind.ALBUMS -> if (filter in setOf(SearchFilter.All, SearchFilter.Albums) && r.album.isNotEmpty()) item {
                                Shelf("Albums") { items(r.album, key = { it.id }) { AlbumTile(it, Modifier.width(Metrics.tile)) } }
                            }
                        }
                    }
                }
            }
            if (debounced.isNotEmpty() && app.discoverShown) {
                val library = r ?: SearchResult()
                item(key = "soulsync") { RemoteSearchResults(debounced, library, filter.name) }
            }
        }
    }
}

/** Shown before typing: what was recently opened from search, newest first. */
@Composable
private fun RecentSearches() {
    val app = LocalApp.current
    val history = app.core.searchHistory
    val items by history.items.collectAsState()
    LaunchedEffect(Unit) { runCatching { history.refresh() } }
    if (items.isEmpty()) {
        EmptyState("What do you want to play?", "Search your library for artists, albums and songs.")
        return
    }
    Column(Modifier.padding(horizontal = Metrics.page - 6.dp)) {
        SectionHeader("Recent searches", Modifier.padding(start = 6.dp), size = 22.sp) {
            Text("Clear", Modifier.clip(CircleShape).tap { history.clear() }.padding(horizontal = 10.dp, vertical = 6.dp), style = body(13.sp, FontWeight.Medium, Ink.secondary))
        }
        Column(Modifier.padding(top = 14.dp).fillMaxWidth().glassCard(radius = 20.dp).padding(6.dp)) {
            items.forEachIndexed { i, item ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Ink.hairline))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).tap { openRecent(app, item) }.padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Cover(item.coverArt, Modifier.size(44.dp), size = 120, corner = if (item.kind == RecentKind.ARTIST) 999.dp else 6.dp, serverId = app.core.serverIdOf(item.id))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = body(15.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(item.kind.label, item.subtitle).joinToString(" · "),
                            style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(Icons.Default.Close, "Remove", Modifier.size(40.dp).clip(CircleShape).tap { history.remove(item) }.padding(11.dp), tint = Ink.secondary)
                }
            }
        }
    }
}

internal fun openRecent(app: AppState, item: RecentSearch) {
    app.core.searchHistory.add(item)
    when (item.kind) {
        RecentKind.SONG -> item.song?.let { app.activateSingleSong(it) }
        RecentKind.ALBUM -> app.navigate(Screen.Album(item.id))
        RecentKind.ARTIST -> app.navigate(Screen.Artist(item.id))
        RecentKind.PLAYLIST -> app.navigate(Screen.Playlist(item.id))
    }
}

/** SoulSync results that aren't in the library. */
@Composable
private fun RemoteSearchResults(query: String, library: SearchResult, filter: String) {
    val app = LocalApp.current
    val ss = app.soulSync ?: return
    val result = (load(ss, query) {
        delay(450)
        ss.search(query).also { app.refreshSoulSync() }
    }.value as? Load.Ok)?.value ?: return
    val artists = result.artists.filter { a -> library.artist.none { Names.sameArtist(it.name, a.name) } }
    val albums = result.albums.filter { !Names.owns(it, library.album, emptyList()) }
    val tracks = result.tracks.filter { t -> library.song.none { Names.sameTrack(it.title, it.artist, t.title, t.artist) } }
    val showSongs = filter == "All" || filter == "Songs"
    val showArtists = filter == "All" || filter == "Artists"
    val showAlbums = filter == "All" || filter == "Albums"
    if ((!showSongs || tracks.isEmpty()) && (!showArtists || artists.isEmpty()) && (!showAlbums || albums.isEmpty())) return
    Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.padding(horizontal = Metrics.page).padding(top = 8.dp)) {
            Kicker("From ${ss.backend.displayName}", size = 9.sp)
            Text("Not in your library", Modifier.padding(top = 4.dp), style = display(26.sp))
        }
        if (showSongs && tracks.isNotEmpty()) {
            Column(Modifier.padding(horizontal = Metrics.page - 6.dp)) {
                SectionHeader("Songs", Modifier.padding(start = 6.dp), size = 22.sp)
                RemoteTrackCard(if (filter == "All") tracks.take(5) else tracks, Modifier.padding(top = 14.dp), artwork = true)
            }
        }
        if (showArtists && artists.isNotEmpty()) Shelf("Artists") { items(artists, key = { "r-" + it.id }) { RemoteArtistTile(it, Modifier.width(124.dp)) } }
        if (showAlbums && albums.isNotEmpty()) Shelf("Albums") {
            items(albums, key = { "r-" + it.id }) { RemoteAlbumTile(it, Modifier.width(Metrics.tile), listOf(it.artist, it.typeLabel).filter { s -> s.isNotEmpty() }.joinToString(" · ")) }
        }
    }
}

@Composable
private fun Shelf(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp)
        LazyRow(Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "What do you want to play?", focus: FocusRequester? = null) {
    val app = LocalApp.current
    val inputToken = remember { Any() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { app.setTextInputFocused(inputToken, false) } }
    val expressive = LocalExpressive.current
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .height(if (expressive) 56.dp else 48.dp)
            .clip(CircleShape)
            .background(if (expressive) scheme.surfaceContainerHigh else Color.Black.copy(alpha = 0.28f))
            .then(if (expressive) Modifier else Modifier.border(1.dp, Ink.stroke, CircleShape))
            .padding(horizontal = if (expressive) 20.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Default.Search, null, Modifier.size(if (expressive) 22.dp else 18.dp), tint = if (expressive) scheme.onSurfaceVariant else Ink.secondary)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = body(if (expressive) 16.sp else 15.sp, color = if (expressive) scheme.onSurfaceVariant else Ink.tertiary))
            BasicTextField(
                value,
                onChange,
                Modifier.fillMaxWidth()
                    .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
                    .onFocusChanged { app.setTextInputFocused(inputToken, it.isFocused) },
                singleLine = true,
                textStyle = body(if (expressive) 16.sp else 15.sp, color = if (expressive) scheme.onSurface else Ink.primary),
                cursorBrush = SolidColor(if (expressive) scheme.primary else Color.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        if (value.isNotEmpty()) Icon(Icons.Default.Close, "Clear", Modifier.size(20.dp).tap { onChange("") }, tint = if (expressive) scheme.onSurfaceVariant else Ink.secondary)
    }
}
