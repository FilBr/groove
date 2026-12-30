package dev.filippo.groove.ui

import dev.filippo.groove.downloads.DownloadedCollection
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalUriHandler
import dev.filippo.groove.update.UpdateState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.launch

/** Space reserved at the bottom (mini player, nav bar) and top (status bar) of scrolling pages. */
val LocalPagePadding = compositionLocalOf { PaddingValues() }

internal val shelves = listOf("newest" to "Recently Added", "recent" to "Recently Played", "frequent" to "Most Played", "random" to "Discover")

@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val client = LocalClient.current
    val scope = rememberCoroutineScope()
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    val featured by load(
        client, unified, sourceFilter, libRev, app.libraryVersion,
        cached = { if (unified) app.core.libraryAlbums("newest", sourceFilter, limit = 1, offset = 0).firstOrNull() else client.cachedAlbumList("newest", 1)?.firstOrNull() },
    ) {
        if (unified) app.core.libraryAlbums("newest", sourceFilter, limit = 1, offset = 0).firstOrNull()
        else client.albumList("newest", 1).firstOrNull()
    }
    val ss = app.soulSync.takeIf { app.discoverShown }
    val discoverPage = if (ss != null) {
        (load(ss, app.libraryVersion, cached = { ss.discovery.cachedPage }) { ss.discovery.page(false) }.value as? Load.Ok)?.value
    } else null
    val pad = LocalPagePadding.current
    val nowState = app.core.nowPlaying.collectAsState()
    val remote by remember { derivedStateOf { nowState.value.let { n -> n.current?.takeIf { n.remote != null }?.let { Triple(it, n.remoteDeviceName.orEmpty(), n.playing) } } } }
    val elsewhere by app.core.elsewhere.collectAsState()
    AndroidPullToRefresh(enabled = !app.offline, onRefresh = { app.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(34.dp)) {
        item {
            PageHeader(todayLabel(), greeting(), Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) {
                val wide = LocalWide.current
                val shuffleAction = {
                    if (app.offline) app.core.playSongs(app.core.downloads.allSongs(), shuffle = true)
                    else scope.launch { runCatching { app.core.playSongs(client.randomSongs(100)) } }
                    Unit
                }
                if (!app.offline) CircleIconButton(Icons.Default.Refresh, "Refresh library", size = 36.dp, modifier = Modifier.align(Alignment.Bottom).padding(bottom = 4.dp)) { app.refresh() }
                if (wide) {
                    OutlineButton(if (app.offline) "Shuffle downloads" else "Shuffle all", Icons.Default.Shuffle, onClick = shuffleAction)
                } else {
                    CircleIconButton(Icons.Default.Shuffle, if (app.offline) "Shuffle downloads" else "Shuffle all", size = 44.dp, onClick = shuffleAction)
                }
            }
        }
        if (app.updatesEnabled) {
            val uState = app.updateState
            val showBanner = (uState is UpdateState.Available && !uState.dismissed) ||
                uState is UpdateState.Downloading ||
                uState is UpdateState.Ready
            if (showBanner) {
                item(key = "update-banner") {
                    UpdateBanner(uState, Modifier.padding(horizontal = Metrics.page))
                }
            }
        }
        remote?.let { (song, device, playing) ->
            item(key = "continue") {
                ContinueCard(song, if (playing) "Playing on $device" else "Paused on $device", "Play here", Modifier.padding(horizontal = Metrics.page)) { app.core.playOn(app.core.deviceId) }
            }
        } ?: elsewhere?.let { e ->
            item(key = "continue") {
                val where = e.app?.let { "in $it" } ?: "on another device"
                ContinueCard(e.song, if (e.playing) "Playing $where" else "Paused $where", "Continue here", Modifier.padding(horizontal = Metrics.page)) { app.core.continueHere() }
            }
        }
        if (app.offline) {
            offlineShelves(
                app.downloads.collections.filter { c -> c.songIds.any { it in app.downloads.songIds } },
                app.core.downloads.cachedSongs().filter { it.id !in app.downloads.songIds }.take(10),
            )
        } else {
            app.prefs.homeSections.forEach { section ->
                when (section) {
                    HomeSection.Featured -> item(key = "featured") {
                        Box(Modifier.padding(horizontal = Metrics.page)) {
                            when (val f = featured) {
                                is Load.Ok -> f.value?.let { FeaturedAlbum(it) }
                                else -> FeaturedSkeleton()
                            }
                        }
                    }
                    HomeSection.Made -> discoverPage?.made?.takeIf { it.isNotEmpty() }?.let { mixes ->
                        item(key = "discover-made") { MixShelf("Made for you", mixes, section = HomeSection.Made) { app.select(Tab.Discover) } }
                    }
                    HomeSection.Releases -> discoverPage?.releases?.takeIf { it.isNotEmpty() }?.let { releases ->
                        item(key = "discover-releases") { RemoteAlbumShelf("New releases", releases, section = HomeSection.Releases, onTitle = { app.select(Tab.Discover) }) }
                    }
                    else -> shelves.firstOrNull { it.first == section.id }?.let { (type, title) ->
                        item(key = type) { AlbumShelf(section, type, title) }
                    }
                }
            }
        }
        }
    }
}

/** Offline Home: downloaded playlists and albums plus recently played songs from the cache, the only things that play. */
private fun LazyListScope.offlineShelves(saved: List<DownloadedCollection>, recent: List<Song>) {
    if (recent.isNotEmpty()) item(key = "offline-recent") {
        val app = LocalApp.current
        Column(Modifier.padding(horizontal = Metrics.page - 6.dp)) {
            SectionHeader("Played recently", Modifier.padding(start = 6.dp), size = 22.sp)
            Column(Modifier.padding(top = 14.dp).glassCard(radius = 18.dp).padding(vertical = 6.dp)) {
                recent.forEachIndexed { i, song ->
                    TrackRow(song, i, RowStyle.Artwork, Palette.Fallback.accent, { app.activateSong(recent, i) })
                }
            }
        }
    }
    if (saved.isEmpty()) {
        if (recent.isNotEmpty()) return
        item(key = "offline-empty") {
            EmptyState("You're offline", "Download albums and playlists to listen without a connection.", Modifier.fillMaxWidth().padding(top = 40.dp))
        }
        return
    }
    listOf("Downloaded playlists" to saved.filter { !it.isAlbum }, "Downloaded albums" to saved.filter { it.isAlbum })
        .filter { it.second.isNotEmpty() }
        .forEach { (title, list) ->
            item(key = title) {
                Column {
                    SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp)
                    Spacer(Modifier.height(14.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(list, key = { it.id }) { DownloadTile(it, Modifier.width(Metrics.tile)) }
                    }
                }
            }
        }
}

/** Another device is playing: shows what, with a button to continue here (like Spotify's "Listening on"). */
@Composable
private fun UpdateBanner(state: UpdateState, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val uri = LocalUriHandler.current
    val accent = Palette.Fallback.accent
    Row(
        modifier
            .fillMaxWidth()
            .glassCard(radius = 20.dp)
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent)))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Default.SystemUpdateAlt, null, Modifier.size(20.dp), tint = accent)
        when (state) {
            is UpdateState.Available -> {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Groove ${state.update.version} is available", style = body(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Update ready to download", style = body(12.sp, color = Ink.secondary), maxLines = 1)
                }
                val canDownload = state.update.canDownloadInApp && app.updateDownloadDir != null && app.onInstallUpdate != null
                PillButton(if (canDownload) "Update" else "Download", filled = true) {
                    if (canDownload) app.downloadUpdate(state.update)
                    else runCatching { uri.openUri(state.update.htmlUrl) }
                }
                Icon(Icons.Default.Close, "Dismiss update", Modifier.size(18.dp).tap { app.dismissUpdate(state.update.version) }, tint = Ink.secondary)
            }
            is UpdateState.Downloading -> {
                val pct = if (state.progress >= 0f) "${(state.progress * 100).toInt()}%" else ""
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Downloading Groove ${state.update.version}… $pct".trim(), style = body(13.sp, FontWeight.SemiBold), maxLines = 1)
                    if (state.progress >= 0f) {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().height(4.dp), color = accent, trackColor = Color.White.copy(alpha = 0.12f))
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp), color = accent, trackColor = Color.White.copy(alpha = 0.12f))
                    }
                }
                PillButton("Cancel", filled = false) { app.cancelUpdateDownload() }
            }
            is UpdateState.Ready -> {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Groove ${state.update.version} is ready", style = body(14.sp, FontWeight.SemiBold), maxLines = 1)
                    Text("Install now — won't interrupt until you tap Install", style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PillButton("Install", filled = true) { app.installUpdate(state.filePath) }
            }
            else -> {}
        }
    }
}

@Composable
private fun ContinueCard(song: Song, label: String, action: String, modifier: Modifier = Modifier, onAction: () -> Unit) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val sid = app.core.serverIdOf(song.id)
    val p = rememberCoverPalette(song.coverArt, sid) ?: Palette.Fallback
    Row(
        modifier
            .fillMaxWidth()
            .glassCard(radius = 22.dp)
            .background(Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.22f), Color.Transparent)))
            .tap { if (wide) app.lyricsOpen = true else app.playerOpen = true }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(song.coverArt, Modifier.size(56.dp), size = 160, corner = 8.dp, serverId = sid)
        Column(Modifier.weight(1f)) {
            Kicker(label, color = p.accent)
            Text(song.title, Modifier.padding(top = 4.dp), style = body(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist.orEmpty(), style = body(13.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PillButton(action, filled = true, onClick = onAction)
    }
}

@Composable
private fun FeaturedAlbum(album: Album) {
    val app = LocalApp.current
    val sid = app.core.serverIdOf(album.id)
    val p = rememberCoverPalette(album.coverArt, sid) ?: Palette.Fallback
    val style = app.prefs.featuredStyle
    val coverSize = when (style) {
        FeaturedStyle.Compact -> 60.dp
        FeaturedStyle.Banner -> 88.dp
        FeaturedStyle.Poster -> 112.dp
    }
    val titleSize = when (style) {
        FeaturedStyle.Compact -> 17.sp
        FeaturedStyle.Banner -> 22.sp
        FeaturedStyle.Poster -> 26.sp
    }
    val radius = if (style == FeaturedStyle.Compact) 18.dp else 22.dp
    val pad = when (style) {
        FeaturedStyle.Compact -> 12.dp
        FeaturedStyle.Banner -> 14.dp
        FeaturedStyle.Poster -> 18.dp
    }
    val meta = listOfNotNull(
        album.artist,
        album.year?.toString(),
        if (style == FeaturedStyle.Poster && album.songCount > 0) plural(album.songCount, "song") else null,
    ).joinToString(" · ")
    AlbumContextBox(album, Modifier.fillMaxWidth()) { openMenu ->
        Row(
            Modifier
                .fillMaxWidth()
                .glassCard(radius = radius)
                .background(Brush.horizontalGradient(listOf(p.accent.copy(alpha = if (style == FeaturedStyle.Poster) 0.34f else 0.25f), Color.Transparent)))
                .combinedClickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onLongClick = openMenu,
                    onClick = { app.navigate(Screen.Album(album.id)) },
                )
                .padding(pad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (style == FeaturedStyle.Compact) 12.dp else 16.dp),
        ) {
            Cover(album.coverArt, Modifier.size(coverSize).shadow(12.dp, RoundedCornerShape(10.dp)), corner = 10.dp, serverId = sid)
            Column(Modifier.weight(1f)) {
                Kicker("Just added", color = p.accent)
                Text(album.name, Modifier.padding(top = if (style == FeaturedStyle.Compact) 4.dp else 6.dp), style = display(titleSize, FontWeight.Black), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    meta,
                    Modifier.padding(top = 4.dp), style = body(13.sp, FontWeight.Medium, Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FeaturedStyleButton()
                CircleIconButton(Icons.Default.Shuffle, "Shuffle", size = if (style == FeaturedStyle.Compact) 36.dp else 40.dp) {
                    app.core.scope.launch {
                        runCatching { app.core.loadAlbum(album.id)?.song.orEmpty() }.onSuccess {
                            if (it.isNotEmpty()) app.core.playSongs(it, shuffle = true)
                        }
                    }
                }
                PlayCircle(Icons.Default.PlayArrow, "Play", size = if (style == FeaturedStyle.Compact) 40.dp else 44.dp, glow = p.accent) { app.playAlbum(album.id) }
            }
        }
    }
}

@Composable
private fun FeaturedSkeleton() {
    val style = LocalApp.current.prefs.featuredStyle
    val coverSize = when (style) {
        FeaturedStyle.Compact -> 60.dp
        FeaturedStyle.Banner -> 88.dp
        FeaturedStyle.Poster -> 112.dp
    }
    Row(
        Modifier.fillMaxWidth().glassCard(radius = if (style == FeaturedStyle.Compact) 18.dp else 22.dp).shimmer().padding(if (style == FeaturedStyle.Compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (style == FeaturedStyle.Compact) 12.dp else 16.dp),
    ) {
        Box(Modifier.size(coverSize).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)))
        Column(Modifier.weight(1f)) {
            SkeletonBlock(width = 70.dp, height = 9.dp)
            SkeletonBlock(Modifier.padding(top = if (style == FeaturedStyle.Compact) 8.dp else 10.dp), width = 170.dp, height = if (style == FeaturedStyle.Compact) 18.dp else 22.dp, corner = 6.dp)
            SkeletonBlock(Modifier.padding(top = 8.dp), width = 110.dp, height = 11.dp)
        }
    }
}

@Composable
private fun AlbumShelf(section: HomeSection, type: String, title: String) {
    val app = LocalApp.current
    val client = LocalClient.current
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    val albums by load(
        client, type, unified, sourceFilter, libRev, app.libraryVersion,
        cached = { if (unified) app.core.libraryAlbums(type, sourceFilter, limit = 24, offset = 0) else client.cachedAlbumList(type, 24) },
    ) {
        if (unified) app.core.libraryAlbums(type, sourceFilter, limit = 24, offset = 0)
        else client.albumList(type, 24)
    }
    val list = (albums as? Load.Ok)?.value
    if (list != null && list.isEmpty()) return
    val style = app.prefs.shelfStyle(section)
    val tileWidth = if (style == ShelfStyle.Compact) 124.dp else Metrics.tile
    val spacing = if (style == ShelfStyle.Tiles) 16.dp else 12.dp
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp, onClick = { app.navigate(Screen.Shelf(type, title)) }) {
            ShelfStyleButton(section)
        }
        Spacer(Modifier.height(14.dp))
        when {
            list == null -> {
                LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    items(4) { TileSkeleton(Modifier.width(tileWidth).shimmer()) }
                }
            }
            style == ShelfStyle.List -> {
                PagedListRow(list, key = { it.id }) { AlbumListRow(it) }
            }
            style == ShelfStyle.QuickGrid -> {
                QuickGridRow(list, key = { it.id }) { album, m -> AlbumQuickCell(album, m) }
            }
            style == ShelfStyle.Cards -> {
                LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(list, key = { it.id }) { AlbumShelfCard(it, Modifier.width(248.dp)) }
                }
            }
            else -> {
                LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    items(list, key = { it.id }) { AlbumTile(it, Modifier.width(tileWidth)) }
                }
            }
        }
    }
}
