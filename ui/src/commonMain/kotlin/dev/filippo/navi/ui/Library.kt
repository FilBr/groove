package dev.filippo.navi.ui

import androidx.compose.foundation.layout.Spacer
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
import dev.filippo.navi.subsonic.Album
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen() {
    val app = LocalApp.current
    when (app.librarySection) {
        LibrarySection.Albums -> AlbumsGrid()
        LibrarySection.Artists -> ArtistsGrid()
        LibrarySection.Playlists -> PlaylistsGrid()
    }
}

/** Grid with the page header and section chips spanning the full width. */
@Composable
private fun LibraryGrid(content: LazyGridScope.() -> Unit) {
    val app = LocalApp.current
    TileGrid(header = {
        androidx.compose.foundation.layout.Column {
            PageHeader("Your collection", "Library", Modifier.padding(top = 24.dp))
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibrarySection.entries.forEach { s ->
                    FilterChip(s.label, app.librarySection == s) { app.librarySection = s }
                }
                Spacer(Modifier.weight(1f))
                // Offline it stays on: nothing else can play.
                FilterChip("Downloaded", app.showDownloaded) { if (!app.offline) app.downloadedOnly = !app.downloadedOnly }
            }
        }
    }, content = content)
}

/** Adaptive tile grid inside the page insets, with a full-width header. */
@Composable
fun TileGrid(header: @Composable () -> Unit, content: LazyGridScope.() -> Unit) {
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    LazyVerticalGrid(
        GridCells.Adaptive(Metrics.tile),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = pad.calculateStartPadding(dir) + Metrics.page,
            end = pad.calculateEndPadding(dir) + Metrics.page,
            top = pad.calculateTopPadding(),
            bottom = pad.calculateBottomPadding(),
        ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        content()
    }
}

@Composable
private fun AlbumsGrid() {
    val app = LocalApp.current
    if (app.showDownloaded) {
        val albums = rememberDownloaded { albums() }
        return LibraryGrid {
            if (albums.isEmpty()) noDownloads("albums")
            items(albums, key = { it.id }) { AlbumTile(it) }
        }
    }
    val albums = rememberPagedAlbums("alphabeticalByName")
    LibraryGrid { pagedAlbumItems(albums) }
}

/** Recomputed from the downloads index whenever a song is saved or removed. */
@Composable
private fun <T> rememberDownloaded(pick: dev.filippo.navi.downloads.Downloads.() -> List<T>): List<T> {
    val app = LocalApp.current
    return remember(app.downloads.songIds, app.downloads.collections) { app.core.downloads.pick() }
}

private fun LazyGridScope.noDownloads(what: String) = item(span = { GridItemSpan(maxLineSpan) }) {
    EmptyState("No downloaded $what", "Use the download button on an album or playlist to listen without a connection.")
}

/** All albums of a home shelf (Recently Added, Most Played, ...) as a paged grid. */
@Composable
fun ShelfScreen(type: String, title: String) {
    val albums = rememberPagedAlbums(type, pageSize = if (type == "random") 60 else 120, maxPages = if (type == "random") 1 else Int.MAX_VALUE)
    TileGrid(header = { PageHeader("Home", title, Modifier.padding(top = 24.dp)) }) { pagedAlbumItems(albums) }
}

class PagedAlbums(val albums: List<Album>, val loadMore: () -> Unit)

/** Album list of a given type, loaded page by page as the grid nears its end. */
@Composable
fun rememberPagedAlbums(type: String, pageSize: Int = 120, maxPages: Int = Int.MAX_VALUE): PagedAlbums {
    val app = LocalApp.current
    val client = LocalClient.current
    val albums = remember(client, type) { mutableStateListOf<Album>().apply { addAll(client.cachedAlbumList(type, pageSize).orEmpty()) } }
    var done by remember(client, type) { mutableStateOf(false) }
    var loading by remember(client, type) { mutableStateOf(false) }
    var pages by remember(client, type) { mutableStateOf(1) }
    val scope = rememberCoroutineScope()

    fun loadMore() {
        if (loading || done || pages >= maxPages) return
        loading = true
        scope.launch {
            runCatching { client.albumList(type, pageSize, albums.size) }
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
    LaunchedEffect(client, type, app.libraryVersion) {
        runCatching { client.albumList(type, pageSize, 0) }.onSuccess { first ->
            if (first != albums.take(first.size)) { albums.clear(); albums.addAll(first); pages = 1; done = first.size < pageSize }
        }
    }
    return PagedAlbums(albums, ::loadMore)
}

fun LazyGridScope.pagedAlbumItems(paged: PagedAlbums) {
    val albums = paged.albums
    if (albums.isEmpty()) items(8) { TileSkeleton(Modifier.shimmer()) }
    itemsIndexed(albums, key = { _, a -> a.id }) { i, album ->
        if (i >= albums.size - 30) LaunchedEffect(albums.size) { paged.loadMore() }
        AlbumTile(album)
    }
}

@Composable
private fun ArtistsGrid() {
    val app = LocalApp.current
    val client = LocalClient.current
    if (app.showDownloaded) {
        // Real artist pictures when the full list was saved before.
        val pictures = remember(client) { client.cachedArtists().orEmpty().associate { it.id to it.coverArt } }
        val artists = rememberDownloaded { artists() }.map { it.copy(coverArt = pictures[it.id]) }
        return LibraryGrid {
            if (artists.isEmpty()) noDownloads("artists")
            items(artists, key = { it.id }) { ArtistTile(it) }
        }
    }
    val artists by load(client, app.libraryVersion, cached = { client.cachedArtists() }) { client.artists() }
    LibraryGrid {
        when (val a = artists) {
            is Load.Ok -> items(a.value, key = { it.id }) { ArtistTile(it) }
            is Load.Failed -> item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("Couldn't load", a.message) }
            Load.Loading -> items(8) { TileSkeleton(Modifier.shimmer()) }
        }
    }
}


@Composable
private fun PlaylistsGrid() {
    val app = LocalApp.current
    val client = LocalClient.current
    if (app.showDownloaded) {
        val playlists = rememberDownloaded { playlists() }
        return LibraryGrid {
            if (playlists.isEmpty()) noDownloads("playlists")
            items(playlists, key = { it.id }) { PlaylistTile(it) }
        }
    }
    val playlists by load(client, app.libraryVersion, cached = { client.cachedPlaylists() }) { client.playlists() }
    LibraryGrid {
        when (val p = playlists) {
            is Load.Ok -> {
                if (p.value.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("No playlists yet", "Playlists you make in Navidrome show up here.") }
                items(p.value, key = { it.id }) { PlaylistTile(it) }
            }
            is Load.Failed -> item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("Couldn't load", p.message) }
            Load.Loading -> items(8) { TileSkeleton(Modifier.shimmer()) }
        }
    }
}
