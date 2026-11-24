package dev.filippo.navi.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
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
import dev.filippo.navi.subsonic.Album
import kotlinx.coroutines.launch

/** Space reserved at the bottom (mini player, nav bar) and top (status bar) of scrolling pages. */
val LocalPagePadding = compositionLocalOf { PaddingValues() }

internal val shelves = listOf("newest" to "Recently Added", "recent" to "Recently Played", "frequent" to "Most Played", "random" to "Discover")

@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val client = LocalClient.current
    val scope = rememberCoroutineScope()
    val featured by load(client, app.libraryVersion, cached = { client.cachedAlbumList("newest", 1)?.firstOrNull() }) {
        client.albumList("newest", 1).firstOrNull()
    }
    val pad = LocalPagePadding.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(34.dp)) {
        item {
            PageHeader(todayLabel(), greeting(), Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) {
                CircleIconButton(Icons.Default.Shuffle, "Shuffle all", size = 44.dp) {
                    scope.launch { runCatching { app.core.playSongs(client.randomSongs(100)) } }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = Metrics.page)) {
                when (val f = featured) {
                    is Load.Ok -> f.value?.let { FeaturedAlbum(it) }
                    else -> FeaturedSkeleton()
                }
            }
        }
        shelves.forEach { (type, title) -> item(key = type) { AlbumShelf(type, title) } }
    }
}

@Composable
private fun FeaturedAlbum(album: Album) {
    val app = LocalApp.current
    val p = rememberCoverPalette(album.coverArt) ?: Palette.Fallback
    Row(
        Modifier
            .fillMaxWidth()
            .glassCard(radius = 22.dp)
            .background(Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.25f), Color.Transparent)))
            .tap { app.navigate(Screen.Album(album.id)) }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Cover(album.coverArt, Modifier.size(88.dp).shadow(12.dp, RoundedCornerShape(10.dp)), corner = 10.dp)
        Column(Modifier.weight(1f)) {
            Kicker("Just added", color = p.accent)
            Text(album.name, Modifier.padding(top = 6.dp), style = display(22.sp, FontWeight.Black), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(album.artist, album.year?.toString()).joinToString(" · "),
                Modifier.padding(top = 4.dp), style = body(13.sp, FontWeight.Medium, Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        PlayCircle(Icons.Default.PlayArrow, "Play", glow = p.accent) { app.playAlbum(album.id) }
    }
}

@Composable
private fun FeaturedSkeleton() {
    Row(
        Modifier.fillMaxWidth().glassCard(radius = 22.dp).shimmer().padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)))
        Column(Modifier.weight(1f)) {
            SkeletonBlock(width = 70.dp, height = 9.dp)
            SkeletonBlock(Modifier.padding(top = 10.dp), width = 170.dp, height = 22.dp, corner = 6.dp)
            SkeletonBlock(Modifier.padding(top = 8.dp), width = 110.dp, height = 11.dp)
        }
    }
}

@Composable
private fun AlbumShelf(type: String, title: String) {
    val app = LocalApp.current
    val client = LocalClient.current
    val albums by load(client, type, app.libraryVersion, cached = { client.cachedAlbumList(type, 24) }) { client.albumList(type, 24) }
    val list = (albums as? Load.Ok)?.value
    if (list != null && list.isEmpty()) return
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp, onClick = { app.navigate(Screen.Shelf(type, title)) })
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (list == null) items(4) { TileSkeleton(Modifier.width(Metrics.tile).shimmer()) }
            else items(list, key = { it.id }) { AlbumTile(it, Modifier.width(Metrics.tile)) }
        }
    }
}
