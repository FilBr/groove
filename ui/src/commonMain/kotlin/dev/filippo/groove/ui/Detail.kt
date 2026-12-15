package dev.filippo.groove.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.subsonic.Song

@Composable
fun AlbumScreen(id: String) {
    val app = LocalApp.current
    val client = LocalClient.current
    val downloads = app.core.downloads
    val libRev by app.core.library.revision.collectAsState()
    val sid = app.core.serverIdOf(id)
    val album by load(
        client, id, app.libraryVersion, if (sid != null) libRev else 0L,
        cached = { if (sid != null) app.core.library.albumDetail(id) ?: downloads.album(id) else client.cachedAlbum(id) ?: downloads.album(id) },
    ) {
        val loaded = app.core.loadAlbum(id) ?: throw IllegalStateException("Album not found")
        downloads.syncAlbum(loaded)
        loaded
    }
    Loaded(album) { a ->
        val variants = rememberVariantView(a.song)
        CollectionPage(
            kicker = "Album" + (a.year?.let { " · $it" } ?: ""),
            title = a.name,
            artist = a.artist,
            onArtist = a.artistId?.let { { app.navigate(Screen.Artist(it)) } },
            coverArt = a.coverArt,
            serverId = app.core.serverIdOf(a.id),
            songs = variants.songs,
            variants = variants,
            style = RowStyle.Numbered,
            rating = a.id to (a.userRating ?: 0),
            download = a.id to { downloads.saveAlbum(a) },
            discTitle = a::discTitle,
            footer = { MissingTracks(a) },
        )
    }
}

@Composable
fun PlaylistScreen(id: String) {
    val app = LocalApp.current
    val client = LocalClient.current
    val downloads = app.core.downloads
    val libRev by app.core.library.revision.collectAsState()
    val sid = app.core.serverIdOf(id)
    val playlist by load(
        client, id, app.libraryVersion, if (sid != null) libRev else 0L,
        cached = { if (sid != null) app.core.library.playlistDetail(id) ?: downloads.playlist(id) else client.cachedPlaylist(id) ?: downloads.playlist(id) },
    ) {
        val loaded = app.core.loadPlaylist(id) ?: throw IllegalStateException("Playlist not found")
        downloads.syncPlaylist(loaded)
        loaded
    }
    Loaded(playlist) { p ->
        // Shows a new order straight away while the server catches up.
        var order by remember(p.entry) { mutableStateOf<List<Song>?>(null) }
        CollectionPage(
            kicker = "Playlist", title = p.name, artist = null, onArtist = null, coverArt = p.coverArt, serverId = app.core.serverIdOf(p.id), songs = order ?: p.entry, style = RowStyle.Artwork,
            onRemove = { i -> app.removeFromPlaylist(p.id, p.name, i) },
            onReorder = { songs -> order = songs; app.setPlaylistSongs(p.id, p.name, songs) },
            download = p.id to { downloads.savePlaylist(p) },
        )
    }
}

/** Album/playlist page: cover hero tinted with its palette, play and shuffle, then the tracks on glass. */
@Composable
private fun CollectionPage(
    kicker: String, title: String, artist: String?, onArtist: (() -> Unit)?, coverArt: String?, songs: List<Song>, style: RowStyle,
    serverId: String? = null,
    rating: Pair<String, Int>? = null,
    variants: VariantView? = null,
    onRemove: ((Int) -> Unit)? = null,
    onReorder: ((List<Song>) -> Unit)? = null,
    /** Collection id and how to save it offline. */
    download: Pair<String, () -> Unit>? = null,
    discTitle: ((Int) -> String?)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val app = LocalApp.current
    var editing by remember { mutableStateOf(false) }
    val entries = remember { mutableStateListOf<OrderEntry>() }
    val palette = rememberCoverPalette(coverArt, serverId)
    PagePalette(app, palette)
    val p = palette ?: Palette.Fallback
    val pad = LocalPagePadding.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad) {
        item {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Metrics.page).padding(top = 20.dp, bottom = 24.dp)) {
                val wide = maxWidth >= 600.dp
                val meta = formatTotal(songs)
                val info: @Composable (Alignment.Horizontal) -> Unit = { align ->
                    Column(horizontalAlignment = align) {
                        Kicker(kicker, color = p.accent)
                        Text(
                            title, Modifier.padding(top = 8.dp), style = display(if (wide) 44.sp else 30.sp, FontWeight.Black),
                            textAlign = if (wide) TextAlign.Start else TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                        TitleRule(Modifier.padding(top = 12.dp))
                        if (artist != null) {
                            Text(
                                artist, Modifier.padding(top = 12.dp).then(if (onArtist != null) Modifier.tap(onClick = onArtist) else Modifier),
                                style = body(17.sp, FontWeight.SemiBold),
                            )
                        }
                        Text(meta, Modifier.padding(top = 4.dp), style = body(13.sp, color = Ink.secondary))
                        download?.let { DownloadStatus(it.first, Modifier.padding(top = 4.dp)) }
                        if (rating != null) {
                            val app = LocalApp.current
                            RatingStars(app.rating(rating.first, rating.second), p.accent, Modifier.padding(top = 6.dp)) { app.setRating(rating.first, rating.second, it) }
                        }
                        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            if (editing) {
                                AccentButton("Done", Icons.Default.Check) {
                                    editing = false
                                    val list = entries.map { it.song }
                                    if (entries.withIndex().any { (i, e) -> e.key != i }) onReorder?.invoke(list)
                                }
                            } else {
                                AccentButton("Play", Icons.Default.PlayArrow, enabled = songs.isNotEmpty()) { app.core.playSongs(songs) }
                                OutlineButton("Shuffle", Icons.Default.Shuffle, enabled = songs.isNotEmpty()) { app.core.playSongs(songs, shuffle = true) }
                                download?.let { (id, save) -> DownloadButton(id, p.accent, save) }
                                if (onReorder != null && songs.size > 1) {
                                    val startEditing = {
                                        app.selection.clear()
                                        entries.clear()
                                        entries.addAll(songs.mapIndexed { i, s -> OrderEntry(i, s) })
                                        editing = true
                                    }
                                    if (wide) OutlineButton("Edit", Icons.Default.SwapVert, onClick = startEditing)
                                    else CircleIconButton(Icons.Default.SwapVert, "Edit order", onClick = startEditing)
                                }
                            }
                        }
                    }
                }
                if (wide) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        Cover(coverArt, Modifier.width(240.dp).shadow(24.dp, RoundedCornerShape(14.dp), spotColor = Color.Black), size = 600, corner = 14.dp, serverId = serverId)
                        info(Alignment.Start)
                    }
                } else {
                    val expressive = LocalExpressive.current
                    val corner = if (expressive) 24.dp else 14.dp
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Cover(
                            coverArt, Modifier.fillMaxWidth(0.72f).shadow(if (expressive) 16.dp else 28.dp, RoundedCornerShape(corner), clip = expressive, ambientColor = p.accent, spotColor = Color.Black),
                            size = 600, corner = corner, serverId = serverId,
                        )
                        Box(Modifier.padding(top = 24.dp)) { info(Alignment.CenterHorizontally) }
                    }
                }
            }
        }
        item {
            if (songs.isEmpty()) EmptyState("Nothing here yet")
            else if (editing) ReorderCard(entries, style, p.accent, Modifier.padding(horizontal = Metrics.page - 6.dp))
            else TrackCard(songs, style, p.accent, Modifier.padding(horizontal = Metrics.page - 6.dp), albumArtist = artist, onRemove = onRemove, variants = variants, discTitle = discTitle) { i ->
                app.core.playSongs(songs, i)
            }
        }
        if (footer != null && !editing) item { footer() }
    }
}
