package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Song

@Composable
private fun LibraryCollectionChips(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val wide = LocalWide.current
    if (wide) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibrarySection.entries.forEach { s ->
            FilterChip(s.label, app.librarySection == s) { app.librarySection = s }
        }
    }
}

@Composable
internal fun FavouritesScreen() {
    val app = LocalApp.current
    val wide = LocalWide.current
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    var showTopRated by remember { mutableStateOf(false) }

    val loaded by load(app.core, showTopRated, sourceFilter, libRev, app.libraryVersion) {
        if (showTopRated) app.core.topRatedSongs(sourceFilter) else app.core.favouriteSongs(sourceFilter)
    }
    val songs = (loaded as? Load.Ok)?.value.orEmpty()
    val accent = app.prefs.accent.color ?: Palette.Fallback.accent

    AndroidPullToRefresh(enabled = !app.offline, onRefresh = { app.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + Metrics.page,
                end = pad.calculateEndPadding(dir) + Metrics.page,
                top = pad.calculateTopPadding() + 24.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PageHeader(
                        kicker = if (songs.isNotEmpty()) "Library · ${plural(songs.size, "song")}" else "Library",
                        title = if (wide) (if (showTopRated) "Top Rated" else "Favourites") else "Library",
                        trailing = {
                            if (songs.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton("Play", Icons.Default.PlayArrow, filled = true) { app.core.playSongs(songs, 0) }
                                    PillButton("Shuffle", Icons.Default.Shuffle) { app.core.playSongs(songs, shuffle = true) }
                                }
                            }
                        },
                    )
                    LibraryCollectionChips()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip("Favourites", !showTopRated) { showTopRated = false }
                        FilterChip("Top Rated", showTopRated) { showTopRated = true }
                    }
                    SourceFilterRow()
                }
            }
            when (loaded) {
                is Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) { Spinner() } }
                is Load.Failed -> item { EmptyState("Couldn't load", (loaded as Load.Failed).message) }
                is Load.Ok -> if (songs.isEmpty()) {
                    item {
                        EmptyState(
                            if (showTopRated) "No top-rated songs yet" else "No favourite songs yet",
                            if (showTopRated) "Rate songs 4 or 5 stars to see them collected here." else "Tap the heart on any song to add it to Favourites.",
                        )
                    }
                } else {
                    item {
                        TrackCard(songs, RowStyle.Artwork, accent) { i -> app.activateSong(songs, i) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HistoryScreen() {
    val app = LocalApp.current
    val wide = LocalWide.current
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val songs = remember(sourceFilter, libRev, app.libraryVersion) { app.core.recentHistorySongs(sourceFilter) }
    val accent = app.prefs.accent.color ?: Palette.Fallback.accent

    AndroidPullToRefresh(enabled = !app.offline, onRefresh = { app.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + Metrics.page,
                end = pad.calculateEndPadding(dir) + Metrics.page,
                top = pad.calculateTopPadding() + 24.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PageHeader(
                        kicker = if (songs.isNotEmpty()) "Library · ${plural(songs.size, "track")}" else "Library",
                        title = if (wide) "History" else "Library",
                        trailing = {
                            if (songs.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton("Play", Icons.Default.PlayArrow, filled = true) { app.core.playSongs(songs, 0) }
                                    PillButton("Shuffle", Icons.Default.Shuffle) { app.core.playSongs(songs, shuffle = true) }
                                }
                            }
                        },
                    )
                    LibraryCollectionChips()
                    SourceFilterRow()
                }
            }
            if (songs.isEmpty()) {
                item { EmptyState("No listening history yet", "Songs you play appear here in chronological order.") }
            } else {
                item { TrackCard(songs, RowStyle.Artwork, accent) { i -> app.activateSong(songs, i) } }
            }
        }
    }
}

@Composable
internal fun GenresScreen() {
    val app = LocalApp.current
    val wide = LocalWide.current
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val loaded by load(app.core, sourceFilter, libRev, app.libraryVersion) { app.core.libraryGenres(sourceFilter) }
    val genres = (loaded as? Load.Ok)?.value.orEmpty()

    AndroidPullToRefresh(enabled = !app.offline, onRefresh = { app.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(210.dp),
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + Metrics.page,
                end = pad.calculateEndPadding(dir) + Metrics.page,
                top = pad.calculateTopPadding() + 24.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PageHeader(
                        kicker = if (genres.isNotEmpty()) "Library · ${plural(genres.size, "genre")}" else "Library",
                        title = if (wide) "Genres" else "Library",
                    )
                    LibraryCollectionChips()
                    SourceFilterRow()
                }
            }
            when (loaded) {
                is Load.Loading -> item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) { Spinner() } }
                is Load.Failed -> item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("Couldn't load genres", (loaded as Load.Failed).message) }
                is Load.Ok -> if (genres.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("No genres indexed", "Genres appear once your library finishes syncing.") }
                } else {
                    items(genres, key = { it.name }) { g ->
                        CollectionTileCard(
                            title = g.name,
                            subtitle = listOfNotNull(
                                g.albumCount.takeIf { it > 0 }?.let { plural(it, "album") },
                                g.songCount.takeIf { it > 0 }?.let { plural(it, "song") },
                            ).joinToString(" · "),
                            coverArt = g.coverArt,
                            serverId = g.coverArtServerId,
                        ) { app.navigate(Screen.Genre(g.name)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun YearsScreen() {
    val app = LocalApp.current
    val wide = LocalWide.current
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val decades = remember(sourceFilter, libRev, app.libraryVersion) { app.core.libraryDecades(sourceFilter) }

    AndroidPullToRefresh(enabled = !app.offline, onRefresh = { app.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(210.dp),
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + Metrics.page,
                end = pad.calculateEndPadding(dir) + Metrics.page,
                top = pad.calculateTopPadding() + 24.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PageHeader(
                        kicker = if (decades.isNotEmpty()) "Library · ${plural(decades.size, "decade")}" else "Library",
                        title = if (wide) "Years" else "Library",
                    )
                    LibraryCollectionChips()
                    SourceFilterRow()
                }
            }
            if (decades.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("No release years indexed", "Decades appear once your library finishes syncing.") }
            } else {
                items(decades, key = { it.decade }) { d ->
                    CollectionTileCard(
                        title = d.label,
                        subtitle = listOfNotNull(
                            d.albumCount.takeIf { it > 0 }?.let { plural(it, "album") },
                            d.songCount.takeIf { it > 0 }?.let { plural(it, "song") },
                        ).joinToString(" · "),
                        coverArt = d.coverArt,
                        serverId = d.coverArtServerId,
                    ) { app.navigate(Screen.Decade(d.decade)) }
                }
            }
        }
    }
}

@Composable
internal fun GenreScreen(name: String) {
    val app = LocalApp.current
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val loaded by load(app.core, name, sourceFilter, libRev) {
        val songs = app.core.genreSongs(name, sourceFilter)
        val albums = app.core.genreAlbums(name, sourceFilter)
        albums to songs
    }
    CollectionDetailPage("Genre", name, loaded)
}

@Composable
internal fun DecadeScreen(decade: Int) {
    val app = LocalApp.current
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val data = remember(decade, sourceFilter, libRev) {
        Load.Ok(app.core.decadeAlbums(decade, sourceFilter) to app.core.decadeSongs(decade, sourceFilter))
    }
    CollectionDetailPage("Decade", "${decade}s", data)
}

@Composable
private fun CollectionDetailPage(kicker: String, title: String, loaded: Load<Pair<List<Album>, List<Song>>>) {
    val app = LocalApp.current
    val pad = LocalPagePadding.current
    val dir = LocalLayoutDirection.current
    val pair = (loaded as? Load.Ok)?.value
    val albums = pair?.first.orEmpty()
    val songs = pair?.second.orEmpty()
    val accent = app.prefs.accent.color ?: Palette.Fallback.accent

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = pad.calculateStartPadding(dir) + Metrics.page,
            end = pad.calculateEndPadding(dir) + Metrics.page,
            top = pad.calculateTopPadding() + 24.dp,
            bottom = pad.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item {
            PageHeader(
                kicker = if (songs.isNotEmpty()) "$kicker · ${plural(songs.size, "song")}" else kicker,
                title = title,
                trailing = {
                    if (songs.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Play", Icons.Default.PlayArrow, filled = true) { app.core.playSongs(songs, 0) }
                            PillButton("Shuffle", Icons.Default.Shuffle) { app.core.playSongs(songs, shuffle = true) }
                        }
                    }
                },
            )
        }
        when (loaded) {
            is Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) { Spinner() } }
            is Load.Failed -> item { EmptyState("Couldn't load $title", loaded.message) }
            is Load.Ok -> {
                if (albums.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionHeader("Albums")
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(albums, key = { it.id }) { album ->
                                    AlbumTile(album, Modifier.width(156.dp))
                                }
                            }
                        }
                    }
                }
                if (songs.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SectionHeader("Songs")
                            TrackCard(songs, RowStyle.Artwork, accent) { i -> app.activateSong(songs, i) }
                        }
                    }
                }
                if (albums.isEmpty() && songs.isEmpty()) {
                    item { EmptyState("Nothing here yet", "No matching albums or songs found.") }
                }
            }
        }
    }
}

@Composable
private fun CollectionTileCard(
    title: String,
    subtitle: String,
    coverArt: String?,
    serverId: String?,
    onClick: () -> Unit,
) {
    val p = rememberCoverPalette(coverArt, serverId) ?: Palette.Fallback
    Row(
        Modifier
            .fillMaxWidth()
            .glassCard(radius = 16.dp)
            .background(Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.22f), Color.Transparent)))
            .tap(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (coverArt != null) {
            Cover(coverArt, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), size = 160, corner = 8.dp, serverId = serverId)
        } else {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(p.accent.copy(alpha = 0.24f)))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = body(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
