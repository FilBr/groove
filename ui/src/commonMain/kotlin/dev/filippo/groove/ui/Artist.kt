package dev.filippo.groove.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.ArtistDetail
import kotlinx.coroutines.launch

private enum class ReleaseKind(val label: String) {
    All("All"), Albums("Albums"), EPs("EPs"), Singles("Singles"), Compilations("Compilations"), Live("Live"), AppearsOn("Appears on");

    companion object {
        fun of(album: Album): ReleaseKind {
            val types = album.releaseTypes.map { it.lowercase() }
            return when {
                album.isCompilation == true || "compilation" in types -> Compilations
                "live" in types -> Live
                "ep" in types -> EPs
                "single" in types -> Singles
                else -> Albums
            }
        }
    }
}

@Composable
fun ArtistScreen(id: String) {
    val app = LocalApp.current
    val client = LocalClient.current
    val artist by load(client, id, app.libraryVersion, cached = {
        // Offline, only the downloaded albums can play.
        if (app.offline) app.core.downloads.artist(id) ?: client.cachedArtist(id) else client.cachedArtist(id) ?: app.core.downloads.artist(id)
    }) { client.artist(id) }
    Loaded(artist) { ArtistPage(it) }
}

@Composable
private fun ArtistPage(artist: ArtistDetail) {
    val app = LocalApp.current
    val client = LocalClient.current
    val scope = rememberCoroutineScope()
    val palette = rememberCoverPalette(artist.coverArt ?: artist.album.firstOrNull()?.coverArt)
    PagePalette(app, palette)
    val p = palette ?: Palette.Fallback
    val popular by load(client, artist.name) { client.topSongs(artist.name, 10) }
    val info by load(client, artist.id, cached = { client.cachedArtistInfo(artist.id) }) { client.artistInfo(artist.id) }
    var kind by remember(artist.id) { mutableStateOf(ReleaseKind.All) }
    val appearsOn = (load(client, artist.id) { client.appearsOn(artist.id, artist.name, artist.album.map { it.id }.toSet()) }.value as? Load.Ok)?.value.orEmpty()
    val kinds = remember(artist.album, appearsOn) {
        ReleaseKind.entries.filter { k -> k == ReleaseKind.All || (if (k == ReleaseKind.AppearsOn) appearsOn.isNotEmpty() else artist.album.any { ReleaseKind.of(it) == k }) }
    }
    val albums = if (kind == ReleaseKind.AppearsOn) appearsOn else artist.album.filter { kind == ReleaseKind.All || ReleaseKind.of(it) == kind }.sortedByDescending { it.year ?: 0 }
    val pad = LocalPagePadding.current

    fun playAll(shuffle: Boolean) = scope.launch {
        val songs = artist.album.flatMap { a -> client.cachedAlbum(a.id)?.song ?: runCatching { client.album(a.id).song }.getOrDefault(emptyList()) }
        if (songs.isNotEmpty()) app.core.playSongs(songs, shuffle = shuffle)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(30.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Metrics.page).padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Cover(
                    artist.coverArt ?: artist.album.firstOrNull()?.coverArt,
                    Modifier.width(200.dp).shadow(30.dp, CircleShape, ambientColor = p.accent, spotColor = p.accent),
                    size = 600, corner = 999.dp,
                    url = (info as? Load.Ok)?.value?.largeImageUrl?.takeIf { artist.coverArt == null },
                )
                Kicker("Artist", Modifier.padding(top = 22.dp), color = p.accent)
                Text(artist.name, Modifier.padding(top = 8.dp), style = display(38.sp, FontWeight.Black), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TitleRule(Modifier.padding(top = 12.dp))
                Text(plural(artist.albumCount, "release"), Modifier.padding(top = 12.dp), style = body(13.sp, color = Ink.secondary))
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccentButton("Play", Icons.Default.PlayArrow) { playAll(false) }
                    OutlineButton("Shuffle", Icons.Default.Shuffle) { playAll(true) }
                }
            }
        }
        (popular as? Load.Ok)?.value?.takeIf { it.isNotEmpty() }?.let { all ->
            item {
                val variants = rememberVariantView(all)
                val songs = variants.songs
                Column(Modifier.padding(horizontal = Metrics.page - 6.dp)) {
                    SectionHeader("Popular", Modifier.padding(start = 6.dp), size = 22.sp)
                    TrackCard(songs.take(5), RowStyle.Artwork, p.accent, Modifier.padding(top = 14.dp), albumArtist = artist.name, variants = variants) { i ->
                        app.core.playSongs(songs, i)
                    }
                }
            }
        }
        item {
            Column {
                SectionHeader("Discography", Modifier.padding(horizontal = Metrics.page), size = 22.sp)
                if (kinds.size > 2) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Metrics.page).padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) { kinds.forEach { k -> FilterChip(k.label, kind == k) { kind = k } } }
                }
            }
        }
        item {
            androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = Metrics.page)) {
                AdaptiveColumns { columns, width ->
                    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        albums.chunked(columns).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                row.forEach {
                                    val sub = listOfNotNull(it.year?.toString(), it.artist.takeIf { kind == ReleaseKind.AppearsOn }).joinToString(" · ").ifEmpty { null }
                                    AlbumTile(it, Modifier.width(width), subtitle = sub)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (app.discoverEnabled) item(key = "missing") { MissingReleases(artist.name, artist.album) }
        (info as? Load.Ok)?.value?.similarArtist?.takeIf { it.isNotEmpty() }?.let { similar ->
            item {
                Column {
                    SectionHeader("Fans also like", Modifier.padding(horizontal = Metrics.page), size = 22.sp)
                    LazyRow(Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(similar, key = { it.id }) { ArtistTile(it, Modifier.width(120.dp)) }
                    }
                }
            }
        }
    }
}
