package dev.filippo.groove.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import dev.filippo.groove.subsonic.Album
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen() {
    val app = LocalApp.current
    when (app.librarySection) {
        LibrarySection.Albums -> AlbumsGrid()
        LibrarySection.Artists -> ArtistsGrid()
        LibrarySection.Playlists -> PlaylistsGrid()
        LibrarySection.Favourites -> FavouritesScreen()
        LibrarySection.Genres -> GenresScreen()
        LibrarySection.Years -> YearsScreen()
        LibrarySection.History -> HistoryScreen()
    }
}

/** Grid with the page header and section chips spanning the full width. */
@Composable
private fun LibraryGrid(layout: LibraryLayout, countLabel: String? = null, content: LazyGridScope.() -> Unit) {
    val app = LocalApp.current
    val wide = LocalWide.current
    var sortOpen by remember { mutableStateOf(false) }
    var layoutOpen by remember { mutableStateOf(false) }
    val kicker = when {
        app.showDownloaded -> "Library · Downloaded"
        wide && countLabel != null -> "Library · $countLabel"
        wide -> "Library"
        else -> "Your collection"
    }
    val heading = if (wide) app.librarySection.label else "Library"
    TileGrid(
        layout = layout,
        header = {
            androidx.compose.foundation.layout.Column {
                PageHeader(kicker, heading, Modifier.padding(top = 24.dp))
                Row(Modifier.fillMaxWidth().padding(top = 20.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!wide) {
                        LibrarySection.entries.forEach { s ->
                            FilterChip(s.label, app.librarySection == s) { app.librarySection = s }
                        }
                    }
                    // Offline it stays on: nothing else can play.
                    FilterChip("Downloaded", app.showDownloaded) { if (!app.offline) app.downloadedOnly = !app.downloadedOnly }
                    FilterChip("View: ${layout.label}", false) { layoutOpen = true }
                    if (app.librarySection == LibrarySection.Albums && !app.showDownloaded) {
                        FilterChip("Sort: ${app.prefs.albumSort.label}", false) { sortOpen = true }
                    }
                }
                if (!app.showDownloaded) SourceFilterRow(Modifier.padding(top = 10.dp))
            }
        },
        content = content,
    )
    if (layoutOpen) ChoiceDialog(
        "${app.librarySection.label} layout", "", { layoutOpen = false },
        *LibraryLayout.entries.map { l ->
            Choice(l.label, if (l == layout) Icons.Default.Check else null, primary = l == layout) {
                app.prefs.setLibraryLayout(app.librarySection, l)
            }
        }.toTypedArray(),
    )
    if (sortOpen) ChoiceDialog(
        "Sort albums by", "", { sortOpen = false },
        *AlbumSort.entries.map { s ->
            Choice(s.label, if (s == app.prefs.albumSort) Icons.Default.Check else null, primary = s == app.prefs.albumSort) {
                app.prefs.albumSort = s
            }
        }.toTypedArray(),
    )
}

/** Adaptive tile grid inside the page insets, with a full-width header. */
@Composable
fun TileGrid(header: @Composable () -> Unit, layout: LibraryLayout = LibraryLayout.Grid, content: LazyGridScope.() -> Unit) {
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    val listRows = layout == LibraryLayout.List
    val tileWidth = if (layout == LibraryLayout.Compact) 124.dp else Metrics.tile
    val hSpace = if (layout == LibraryLayout.Compact) 12.dp else 16.dp
    val vSpace = when (layout) {
        LibraryLayout.List -> 6.dp
        LibraryLayout.Compact -> 16.dp
        LibraryLayout.Grid -> 22.dp
    }
    val app = LocalApp.current
    AndroidPullToRefresh(enabled = !app.offline, onRefresh = { app.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            if (listRows) GridCells.Fixed(1) else GridCells.Adaptive(tileWidth),
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + Metrics.page,
                end = pad.calculateEndPadding(dir) + Metrics.page,
                top = pad.calculateTopPadding(),
                bottom = pad.calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(hSpace),
            verticalArrangement = Arrangement.spacedBy(vSpace),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { header() }
            content()
        }
    }
}

@Composable
private fun AlbumsGrid() {
    val app = LocalApp.current
    val layout = app.prefs.libraryLayout(LibrarySection.Albums)
    val asList = layout == LibraryLayout.List
    if (app.showDownloaded) {
        val albums = rememberDownloaded { albums() }
        return LibraryGrid(layout = layout) {
            if (albums.isEmpty()) noDownloads("albums")
            items(albums, key = { it.id }) { if (asList) AlbumListRow(it) else AlbumTile(it) }
        }
    }
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    if (unified) {
        val sortId = app.prefs.albumSort.id
        val albums = remember(sortId, sourceFilter, libRev) {
            app.core.libraryAlbums(sortId, sourceFilter, limit = 5_000, offset = 0)
        }
        return LibraryGrid(layout = layout) {
            if (albums.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState("No albums yet", "Sync your music sources in Settings to browse the unified library.")
            }
            items(albums, key = { it.id }) { if (asList) AlbumListRow(it) else AlbumTile(it) }
        }
    }
    val albums = rememberPagedAlbums(app.prefs.albumSort.id)
    LibraryGrid(layout = layout) { pagedAlbumItems(albums, listRows = asList) }
}

/** Recomputed from the downloads index whenever a song is saved or removed. */
@Composable
private fun <T> rememberDownloaded(pick: dev.filippo.groove.downloads.Downloads.() -> List<T>): List<T> {
    val app = LocalApp.current
    return remember(app.downloads.songIds, app.downloads.collections) { app.core.downloads.pick() }
}

private fun LazyGridScope.noDownloads(what: String) = item(span = { GridItemSpan(maxLineSpan) }) {
    EmptyState("No downloaded $what", "Use the download button on an album or playlist to listen without a connection.")
}

/** All albums of a home shelf (Recently Added, Most Played, ...) as a paged grid. */
@Composable
fun ShelfScreen(type: String, title: String) {
    val app = LocalApp.current
    val layout = app.prefs.libraryLayout(LibrarySection.Albums)
    var layoutOpen by remember { mutableStateOf(false) }
    val albums = rememberPagedAlbums(type, pageSize = if (type == "random") 60 else 120, maxPages = if (type == "random") 1 else Int.MAX_VALUE)
    TileGrid(
        header = {
            PageHeader("Home", title, Modifier.padding(top = 24.dp)) {
                FilterChip("View: ${layout.label}", false) { layoutOpen = true }
            }
        },
        layout = layout,
    ) {
        pagedAlbumItems(albums, listRows = layout == LibraryLayout.List)
    }
    if (layoutOpen) ChoiceDialog(
        "Album layout", "", { layoutOpen = false },
        *LibraryLayout.entries.map { l ->
            Choice(l.label, if (l == layout) Icons.Default.Check else null, primary = l == layout) {
                app.prefs.setLibraryLayout(LibrarySection.Albums, l)
            }
        }.toTypedArray(),
    )
}

class PagedAlbums(val albums: List<Album>, val loadMore: () -> Unit)

/** Album list of a given type, loaded page by page as the grid nears its end. */
@Composable
fun rememberPagedAlbums(type: String, pageSize: Int = 120, maxPages: Int = Int.MAX_VALUE): PagedAlbums {
    val app = LocalApp.current
    val client = LocalClient.current
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    val albums = remember(client, type, unified, sourceFilter, libRev) {
        mutableStateListOf<Album>().apply {
            val initial = if (unified) app.core.libraryAlbums(type, sourceFilter, limit = pageSize, offset = 0)
            else client.cachedAlbumList(type, pageSize).orEmpty()
            addAll(initial)
        }
    }
    var done by remember(client, type, unified, sourceFilter, libRev) { mutableStateOf(unified && albums.size < pageSize) }
    var loading by remember(client, type, unified, sourceFilter, libRev) { mutableStateOf(false) }
    var pages by remember(client, type, unified, sourceFilter, libRev) { mutableStateOf(1) }
    val scope = rememberCoroutineScope()

    fun loadMore() {
        if (loading || done || pages >= maxPages) return
        loading = true
        scope.launch {
            runCatching {
                if (unified) app.core.libraryAlbums(type, sourceFilter, limit = pageSize, offset = albums.size)
                else client.albumList(type, pageSize, albums.size)
            }
                .onSuccess { page ->
                    val fresh = page.filter { a -> albums.none { it.id == a.id } }
                    albums.addAll(fresh)
                    pages++
                    if (page.size < pageSize || fresh.isEmpty()) done = true
                }
                .onFailure { done = true }
            loading = false
        }
    }
    LaunchedEffect(client, type, unified, sourceFilter, libRev, app.libraryVersion) {
        if (unified) return@LaunchedEffect
        runCatching { client.albumList(type, pageSize, 0) }.onSuccess { first ->
            if (first != albums.take(first.size)) { albums.clear(); albums.addAll(first); pages = 1; done = first.size < pageSize }
        }
    }
    return PagedAlbums(albums, ::loadMore)
}

fun LazyGridScope.pagedAlbumItems(paged: PagedAlbums, listRows: Boolean = false) {
    val albums = paged.albums
    if (albums.isEmpty()) items(8) { TileSkeleton(Modifier.shimmer()) }
    itemsIndexed(albums, key = { _, a -> a.id }) { i, album ->
        if (i >= albums.size - 30) LaunchedEffect(albums.size) { paged.loadMore() }
        if (listRows) AlbumListRow(album) else AlbumTile(album)
    }
}

@Composable
private fun ArtistsGrid() {
    val app = LocalApp.current
    val client = LocalClient.current
    val layout = app.prefs.libraryLayout(LibrarySection.Artists)
    val asList = layout == LibraryLayout.List
    if (app.showDownloaded) {
        val artists = rememberDownloaded { artists() }
        return LibraryGrid(layout = layout) {
            if (artists.isEmpty()) noDownloads("artists")
            items(artists, key = { it.id }) { if (asList) ArtistListRow(it) else ArtistTile(it) }
        }
    }
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    if (unified) {
        val artists = remember(sourceFilter, libRev) { app.core.libraryArtists(sourceFilter) }
        return LibraryGrid(layout = layout) {
            if (artists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState("No artists yet", "Sync your music sources in Settings to browse the unified library.")
            }
            items(artists, key = { it.id }) { if (asList) ArtistListRow(it) else ArtistTile(it) }
        }
    }
    val artists by load(client, app.libraryVersion, cached = { client.cachedArtists() }) { client.artists() }
    LibraryGrid(layout = layout) {
        when (val a = artists) {
            is Load.Ok -> items(a.value, key = { it.id }) { if (asList) ArtistListRow(it) else ArtistTile(it) }
            is Load.Failed -> item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("Couldn't load", a.message) }
            Load.Loading -> items(8) { TileSkeleton(Modifier.shimmer()) }
        }
    }
}


@Composable
private fun PlaylistsGrid() {
    val app = LocalApp.current
    val client = LocalClient.current
    val layout = app.prefs.libraryLayout(LibrarySection.Playlists)
    val asList = layout == LibraryLayout.List
    if (app.showDownloaded) {
        val playlists = rememberDownloaded { playlists() }
        return LibraryGrid(layout = layout) {
            if (playlists.isEmpty()) noDownloads("playlists")
            items(playlists, key = { it.id }) { if (asList) PlaylistListRow(it) else PlaylistTile(it) }
        }
    }
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    if (unified) {
        val playlists = remember(sourceFilter, libRev) { app.core.libraryPlaylists(sourceFilter) }
        return LibraryGrid(layout = layout) {
            if (playlists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState("No playlists yet", "Synced playlists from your music sources show up here.")
            }
            items(playlists, key = { it.id }) { if (asList) PlaylistListRow(it) else PlaylistTile(it) }
        }
    }
    val playlists by load(client, app.libraryVersion, cached = { client.cachedPlaylists() }) { client.playlists() }
    LibraryGrid(layout = layout) {
        when (val p = playlists) {
            is Load.Ok -> {
                if (p.value.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("No playlists yet", "Playlists you make in Navidrome show up here.") }
                items(p.value, key = { it.id }) { if (asList) PlaylistListRow(it) else PlaylistTile(it) }
            }
            is Load.Failed -> item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("Couldn't load", p.message) }
            Load.Loading -> items(8) { TileSkeleton(Modifier.shimmer()) }
        }
    }
}
