package dev.filippo.groove.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.discover.AcquireState
import dev.filippo.groove.discover.AlbumAcquire
import dev.filippo.groove.discover.Names
import dev.filippo.groove.discover.RemoteAlbum
import dev.filippo.groove.discover.RemoteArtist
import dev.filippo.groove.discover.RemoteTrack
import dev.filippo.groove.discover.TrackAcquire
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.AlbumDetail
import dev.filippo.groove.subsonic.Song

// Status

private class StatusLabel(val text: String, val icon: ImageVector, val progress: Float? = null)

private val wishlisted = StatusLabel("Wishlisted", Icons.Default.Bookmark)

private fun label(status: TrackAcquire?): StatusLabel? = when (status?.state) {
    AcquireState.WISHLISTED -> wishlisted
    AcquireState.SEARCHING -> StatusLabel("Searching", Icons.Default.Search)
    AcquireState.DOWNLOADING -> StatusLabel("${status.progress}%", Icons.Default.ArrowDownward, status.progress / 100f)
    AcquireState.IMPORTING -> StatusLabel("Importing", Icons.Default.Sync)
    AcquireState.DOWNLOADED -> StatusLabel("Awaiting scan", Icons.Default.Check)
    else -> null
}

private fun label(status: AlbumAcquire?): StatusLabel? = when {
    status == null || status.isEmpty -> null
    status.active > 0 -> StatusLabel(if (status.progress > 0) "Downloading ${status.progress}%" else "Searching", Icons.Default.ArrowDownward, status.progress / 100f)
    status.wishlisted > 0 -> wishlisted
    else -> StatusLabel("Downloaded", Icons.Default.Check)
}

@Composable
private fun StatusBadge(label: StatusLabel, modifier: Modifier = Modifier) {
    Row(
        modifier.height(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val progress = label.progress
        if (progress != null && progress > 0f) {
            CircularProgressIndicator({ progress }, Modifier.size(11.dp), color = Color.White, strokeWidth = 2.dp, trackColor = Color.White.copy(alpha = 0.25f))
        } else {
            Icon(label.icon, null, Modifier.size(11.dp), tint = Color.White)
        }
        Text(label.text, style = body(11.sp, FontWeight.SemiBold), maxLines = 1)
    }
}

/** Request button or SoulSync status for one track; long-press a status to take it off the wishlist. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRequestControl(track: RemoteTrack, owned: Boolean, wanted: Boolean = false, onRequest: (() -> Unit)? = null, album: RemoteAlbum? = null) {
    val app = LocalApp.current
    val status = app.status(track)
    var menu by remember { mutableStateOf(false) }
    Box(contentAlignment = Alignment.CenterEnd) {
        val shown = label(status) ?: wishlisted.takeIf { wanted }
        when {
            owned -> Icon(Icons.Default.CheckCircle, "In library", Modifier.size(18.dp), tint = Ink.secondary)
            track.id in app.requesting || (status?.wishlistId?.let { it in app.requesting } == true) -> Spinner(size = 16.dp)
            shown != null -> {
                var badgeMenuAt by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
                Box(Modifier.onRightClickAt { pos -> if (status?.wishlistId != null) badgeMenuAt = androidx.compose.ui.unit.IntOffset(pos.x.toInt(), pos.y.toInt()) }) {
                    StatusBadge(shown, Modifier.combinedClickable(onLongClick = { if (status?.wishlistId != null) badgeMenuAt = androidx.compose.ui.unit.IntOffset.Zero }, onClick = {}))
                    ContextMenuAnchor(badgeMenuAt, onDismiss = { badgeMenuAt = null }) {
                        DropdownMenuItem(
                            { Text("Remove from ${app.discoverQueue}", style = body(14.sp)) },
                            onClick = { badgeMenuAt = null; status?.let { app.unwish(it, track.title) } },
                            leadingIcon = { Icon(Icons.Default.BookmarkRemove, null) },
                        )
                    }
                }
            }
            else -> Row(
                Modifier.height(28.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                    .tap {
                        when {
                            onRequest != null -> onRequest()
                            album != null -> app.request(album, listOf(track.id))
                            else -> app.request(track)
                        }
                    }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Default.Add, null, Modifier.size(13.dp), tint = Color.White)
                Text(if (status?.state == AcquireState.FAILED) "Retry" else "Request", style = body(11.sp, FontWeight.Bold))
            }
        }
    }
}

/** A song that may or may not be in the library: plays when it is, otherwise shows its request control. */
@Composable
fun RequestRow(
    title: String,
    subtitle: String,
    durationMs: Long,
    song: Song?,
    dim: Boolean,
    accent: Color,
    onPlay: () -> Unit,
    /** Gets whether this song is playing; the row adds bouncing bars on top. */
    leading: @Composable (current: Boolean) -> Unit,
    /** Long-press menu: share, plus "Open in YouTube Music" when not in the library. */
    share: ShareItem? = null,
    control: @Composable () -> Unit,
) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val now by app.core.nowPlaying.collectAsState()
    val current = song != null && now.current?.id == song.id
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var menuAt by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
    val hasMenu = share != null || song != null
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(if (wide && hovered) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                .then(if (wide) Modifier.hoverable(hover) else Modifier)
                .onRightClickAt { pos -> if (hasMenu) menuAt = androidx.compose.ui.unit.IntOffset(pos.x.toInt(), pos.y.toInt()) }
                .combinedClickable(onLongClick = { if (hasMenu) menuAt = androidx.compose.ui.unit.IntOffset.Zero }, onClick = { if (song != null) onPlay() })
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                leading(current)
                if (wide && hovered && song != null) {
                    Icon(Icons.Default.PlayArrow, "Play $title", Modifier.size(20.dp), tint = Color.White)
                } else if (current) {
                    Equalizer(now.playing, accent)
                }
            }
            Column(Modifier.weight(1f).alpha(if (dim) 0.55f else 1f)) {
                Text(title, style = body(15.sp, FontWeight.Medium, if (current) accent else Ink.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) Text(subtitle, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            control()
            if (durationMs > 0) Text(formatTime(durationMs), style = body(12.sp, color = Ink.secondary).copy(fontFeatureSettings = "tnum"))
        }
        if (hasMenu) {
            ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
                if (song != null) {
                    DropdownMenuItem({ Text("Play", style = body(14.sp)) }, onClick = { menuAt = null; onPlay() }, leadingIcon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = Ink.secondary) })
                    DropdownMenuItem({ Text("Play next", style = body(14.sp)) }, onClick = { menuAt = null; app.core.playNext(listOf(song)); app.showMessage("Playing ${song.title} next") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, Modifier.size(18.dp), tint = Ink.secondary) })
                    DropdownMenuItem({ Text("Add to queue", style = body(14.sp)) }, onClick = { menuAt = null; app.core.addToQueue(listOf(song)); app.showMessage("Added ${song.title} to the queue") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(18.dp), tint = Ink.secondary) })
                    DropdownMenuItem({ Text("Add to playlist", style = body(14.sp)) }, onClick = { menuAt = null; app.playlistTarget = listOf(song) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, Modifier.size(18.dp), tint = Ink.secondary) })
                    song.albumId?.let { id ->
                        DropdownMenuItem({ Text("Go to album", style = body(14.sp)) }, onClick = { menuAt = null; app.navigate(Screen.Album(id)) }, leadingIcon = { Icon(Icons.Default.Album, null, Modifier.size(18.dp), tint = Ink.secondary) })
                    }
                    if (song.artistId != null || song.artists.isNotEmpty()) {
                        DropdownMenuItem({ Text("Go to artist", style = body(14.sp)) }, onClick = { menuAt = null; app.openArtist(song) }, leadingIcon = { Icon(Icons.Default.Person, null, Modifier.size(18.dp), tint = Ink.secondary) })
                    }
                } else if (share != null) {
                    OpenInYouTubeMusicItem(share) { menuAt = null }
                }
                (song?.let(::ShareItem) ?: share)?.let { item -> ShareMenuItems(item) { menuAt = null } }
            }
        }
    }
}

// Tiles

/** A release from SoulSync; right-click or long-press to request it or take it off the wishlist. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RemoteAlbumTile(album: RemoteAlbum, modifier: Modifier = Modifier, subtitle: String = album.artist) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var menuAt by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
    val status = label(app.status(album))
    Box(
        modifier
            .then(if (wide) Modifier.hoverable(hover) else Modifier)
            .onRightClickAt { pos -> menuAt = androidx.compose.ui.unit.IntOffset(pos.x.toInt(), pos.y.toInt()) },
    ) {
        Column(Modifier.fillMaxWidth().combinedClickable(onLongClick = { menuAt = androidx.compose.ui.unit.IntOffset.Zero }, onClick = { app.navigate(Screen.RemoteAlbum(album)) })) {
            Box {
                Cover(null, Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(10.dp)), corner = 10.dp, url = album.imageUrl)
                status?.let { StatusBadge(it, Modifier.align(Alignment.BottomStart).padding(8.dp)) }
                if (album.id in app.requesting) {
                    Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                        Spinner(size = 16.dp)
                    }
                } else if (wide && hovered && status == null) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp)
                            .clip(CircleShape).background(Color.White).tap { app.request(album) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Add, "Request ${album.title}", Modifier.size(18.dp), tint = Color.Black)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(album.title, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
            DropdownMenuItem({ Text("Request ${album.typeLabel.lowercase()}", style = body(14.sp)) }, onClick = { menuAt = null; app.request(album) }, leadingIcon = { Icon(Icons.Default.Add, null) })
            if (status != null) {
                DropdownMenuItem({ Text("Remove from ${app.discoverQueue}", style = body(14.sp)) }, onClick = { menuAt = null; app.unwish(album) }, leadingIcon = { Icon(Icons.Default.BookmarkRemove, null) })
            }
            val item = ShareItem(album.title, album.artist, album = true)
            OpenInYouTubeMusicItem(item) { menuAt = null }
            ShareMenuItems(item) { menuAt = null }
        }
    }
}

@Composable
fun RemoteArtistTile(artist: RemoteArtist, modifier: Modifier = Modifier, note: String? = null) {
    val app = LocalApp.current
    Column(modifier.tap { app.navigate(Screen.RemoteArtist(artist)) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(null, Modifier.fillMaxWidth(), corner = 999.dp, url = artist.imageUrl)
        Spacer(Modifier.height(10.dp))
        Text(artist.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!note.isNullOrEmpty()) {
            Text(note, style = body(11.sp, color = Ink.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        } else {
            Kicker("Not in library", Modifier.padding(top = 2.dp), size = 8.sp)
        }
    }
}

@Composable
private fun NeedsSoulSync() =
    EmptyState("Discovery isn't set up", "Add an Aurral or SoulSync instance in Settings to browse music outside your library.", Modifier.fillMaxSize())

// Artist

private enum class RemoteKind(val label: String) {
    All("All"), Albums("Albums"), Eps("EPs"), Singles("Singles"), Compilations("Compilations");

    companion object {
        fun of(album: RemoteAlbum) = when (album.albumType) {
            "ep" -> Eps
            "single" -> Singles
            "compilation" -> Compilations
            else -> Albums
        }
    }
}

/** SoulSync releases with type filters (full albums first); long-press a tile to request it. */
@Composable
fun RemoteDiscography(title: String, albums: List<RemoteAlbum>, note: String? = null) {
    val present = albums.map(RemoteKind::of).toSet()
    val kinds = if (present.size > 1) RemoteKind.entries.filter { it == RemoteKind.All || it in present } else emptyList()
    var picked by remember(albums) { mutableStateOf<RemoteKind?>(null) }
    val kind = picked ?: if (RemoteKind.Albums in present && kinds.size > 2) RemoteKind.Albums else RemoteKind.All
    val shown = albums.filter { kind == RemoteKind.All || RemoteKind.of(it) == kind }
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp)
        if (!note.isNullOrEmpty()) Text(note, Modifier.padding(horizontal = Metrics.page).padding(top = 4.dp), style = body(12.sp, color = Ink.secondary))
        if (kinds.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Metrics.page).padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { kinds.forEach { k -> FilterChip(k.label, kind == k) { picked = k } } }
        }
        Box(Modifier.padding(horizontal = Metrics.page).padding(top = 18.dp)) {
            AdaptiveColumns { columns, width ->
                Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    shown.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { RemoteAlbumTile(it, Modifier.width(width), listOf(it.year, it.typeLabel).filter { s -> s.isNotEmpty() }.joinToString(" · ")) }
                        }
                    }
                }
            }
        }
    }
}

/** An artist that isn't in the library: their discography, ready to request. */
@Composable
fun RemoteArtistScreen(artist: RemoteArtist) {
    val app = LocalApp.current
    val ss = app.soulSync ?: return NeedsSoulSync()
    val albums by load(ss, artist.id) { ss.discography(artist.id, artist.name) }
    LaunchedEffect(ss) { app.followSoulSync() }
    Loaded(albums) { RemoteArtistPage(artist, it) }
}

@Composable
private fun RemoteArtistPage(artist: RemoteArtist, albums: List<RemoteAlbum>) {
    val app = LocalApp.current
    val palette = rememberUrlPalette(artist.imageUrl)
    PagePalette(app, palette)
    val p = palette ?: Palette.Fallback
    val pad = LocalPagePadding.current
    var confirm by remember { mutableStateOf(false) }
    val full = albums.filter { it.albumType == "album" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(30.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Metrics.page).padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Cover(null, Modifier.width(200.dp).shadow(30.dp, CircleShape, ambientColor = p.accent, spotColor = p.accent), size = 600, corner = 999.dp, url = artist.imageUrl)
                Kicker("Artist · Not in your library", Modifier.padding(top = 22.dp), color = p.accent)
                Text(artist.name, Modifier.padding(top = 8.dp), style = display(38.sp, FontWeight.Black), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TitleRule(Modifier.padding(top = 12.dp))
                Text(artistStats(artist, albums), Modifier.padding(top = 12.dp), style = body(13.sp, color = Ink.secondary), textAlign = TextAlign.Center)
                if (full.isNotEmpty()) {
                    val busy = full.any { it.id in app.requesting }
                    Box(Modifier.padding(top = 18.dp)) {
                        if (busy) Spinner()
                        else AccentButton(if (full.size == 1) "Request album" else "Request all ${full.size} albums", Icons.Default.Add) { confirm = true }
                    }
                }
            }
        }
        item { RemoteDiscography("Discography", albums) }
    }
    if (confirm) {
        ChoiceDialog(
            "Request ${plural(full.size, "album")} by ${artist.name}?",
            "Every track on these albums goes to the ${app.discoverName} ${app.discoverQueue}. EPs and singles aren't included.",
            { confirm = false },
            Choice("Cancel", null) {},
            Choice("Request", Icons.Default.Add, primary = true) { app.requestAlbums(full) },
        )
    }
}

private fun artistStats(artist: RemoteArtist, albums: List<RemoteAlbum>): String {
    val parts = mutableListOf<String>()
    listOf(Triple("album", "album", "albums"), Triple("ep", "EP", "EPs"), Triple("single", "single", "singles")).forEach { (type, one, many) ->
        val n = albums.count { it.albumType == type }
        if (n > 0) parts += if (n == 1) "1 $one" else "$n $many"
    }
    val years = albums.mapNotNull { it.year.toIntOrNull() }
    if (years.isNotEmpty()) parts += if (years.min() == years.max()) "${years.min()}" else "${years.min()}–${years.max()}"
    if (artist.source.isNotEmpty()) parts += "via ${artist.source.replaceFirstChar { it.uppercase() }}"
    return parts.joinToString(" · ")
}

// Album

/** An album from SoulSync, with the tracks the library already has marked and playable. */
@Composable
fun RemoteAlbumScreen(album: RemoteAlbum) {
    val app = LocalApp.current
    val ss = app.soulSync ?: return NeedsSoulSync()
    val detail by load(ss, album.id) { ss.album(album) }
    LaunchedEffect(ss) { app.followSoulSync() }
    Loaded(detail) { RemoteAlbumPage(it.album, it.tracks) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemoteAlbumPage(album: RemoteAlbum, tracks: List<RemoteTrack>) {
    val app = LocalApp.current
    val client = LocalClient.current
    val palette = rememberUrlPalette(album.imageUrl)
    PagePalette(app, palette)
    val p = palette ?: Palette.Fallback
    val pad = LocalPagePadding.current
    val owned = (load(client, album.id, app.libraryVersion) {
        val songs = client.search(album.title).song.filter { Names.same(it.album, album.title) && Names.sameArtist(it.artist, album.artist) }
        tracks.mapNotNull { t -> Names.librarySong(t, songs)?.let { t.id to it } }.toMap()
    }.value as? Load.Ok)?.value.orEmpty()
    val songs = tracks.mapNotNull { owned[it.id] }
    val open = tracks.filter { it.id !in owned && (app.status(it)?.state ?: AcquireState.MISSING) in setOf(AcquireState.MISSING, AcquireState.FAILED) }
    val wished = tracks.any { app.status(it)?.wishlistId != null }
    val place = when (owned.size) {
        0 -> "Not in your library"
        tracks.size -> "In your library"
        else -> "Partly in your library"
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad) {
        item {
            val meta = buildList {
                add(plural(tracks.size, "track"))
                add("${tracks.sumOf { it.durationMs } / 60_000} min")
                if (owned.isNotEmpty()) add("${owned.size} in your library")
                if (album.source.isNotEmpty()) add("via ${album.source.replaceFirstChar { it.uppercase() }}")
            }.joinToString(" · ")
            RemoteHero(
                cover = { m -> Cover(null, m, size = 600, corner = 14.dp, url = album.imageUrl) },
                kicker = listOf(album.typeLabel, album.year, place).filter { it.isNotEmpty() }.joinToString(" · "),
                title = album.title,
                artist = album.artist,
                meta = meta,
                palette = p,
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (songs.isNotEmpty()) AccentButton("Play", Icons.Default.PlayArrow) { app.core.playSongs(songs) }
                    if (album.id in app.requesting) Spinner(Modifier.padding(8.dp))
                    else if (open.isNotEmpty()) {
                        val all = open.size == tracks.size
                        val text = if (all) "Request ${album.typeLabel.lowercase()}" else "Request ${open.size} missing"
                        val go = { app.request(album, if (all) emptyList() else open.map { it.id }) }
                        if (songs.isEmpty()) AccentButton(text, Icons.Default.Add, onClick = go) else OutlineButton(text, Icons.Default.Add, onClick = go)
                    }
                    songs.firstOrNull()?.albumId?.let { id -> OutlineButton("Open in library", Icons.AutoMirrored.Filled.QueueMusic) { app.navigate(Screen.Album(id)) } }
                    if (wished) OutlineButton("Remove from ${app.discoverQueue}", Icons.Default.BookmarkRemove) { app.unwish(album) }
                    label(app.status(album))?.let { StatusBadge(it, Modifier.align(Alignment.CenterVertically)) }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = Metrics.page - 6.dp).glassCard(radius = 18.dp).padding(vertical = 6.dp)) {
                val discs = discsOf(tracks) { it.disc }
                tracks.forEachIndexed { i, t ->
                    val disc = discs?.get(i)
                    if (disc != null && (i == 0 || discs[i - 1] != disc)) DiscHeader(disc, null, i == 0)
                    val song = owned[t.id]
                    RequestRow(
                        title = t.title,
                        subtitle = t.artist.takeIf { !Names.sameArtist(it, album.artist) }.orEmpty(),
                        durationMs = t.durationMs,
                        song = song,
                        dim = false,
                        accent = p.accent,
                        onPlay = { song?.let { s -> app.activateSong(songs, songs.indexOf(s)) } },
                        share = ShareItem(t.title, t.artist),
                        leading = { current ->
                            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                                if (!current) {
                                    Text("${if (t.number > 0) t.number else i + 1}", style = display(16.sp, FontWeight.Normal), color = Ink.secondary)
                                }
                            }
                        },
                    ) { TrackRequestControl(t, owned = song != null, album = album) }
                }
            }
        }
    }
}

/** Cover beside (wide) or above (phone) the title block, like the library's album page. */
@Composable
fun RemoteHero(
    cover: @Composable (Modifier) -> Unit,
    kicker: String,
    title: String,
    artist: String?,
    meta: String,
    palette: Palette,
    note: String? = null,
    actions: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Metrics.page).padding(top = 20.dp, bottom = 24.dp)) {
        val wide = maxWidth >= 600.dp
        val info: @Composable (Alignment.Horizontal) -> Unit = { align ->
            Column(horizontalAlignment = align) {
                Kicker(kicker, color = palette.accent)
                Text(
                    title, Modifier.padding(top = 8.dp), style = display(if (wide) 44.sp else 30.sp, FontWeight.Black),
                    textAlign = if (wide) TextAlign.Start else TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
                TitleRule(Modifier.padding(top = 12.dp))
                if (!artist.isNullOrEmpty()) Text(artist, Modifier.padding(top = 12.dp), style = body(17.sp, FontWeight.SemiBold))
                if (!note.isNullOrEmpty()) {
                    Text(note, Modifier.padding(top = 10.dp), style = body(14.sp, color = Ink.secondary), maxLines = 3, overflow = TextOverflow.Ellipsis,
                        textAlign = if (wide) TextAlign.Start else TextAlign.Center)
                }
                Text(meta, Modifier.padding(top = 4.dp), style = body(13.sp, color = Ink.secondary), textAlign = if (wide) TextAlign.Start else TextAlign.Center)
                Box(Modifier.padding(top = 18.dp)) { actions() }
            }
        }
        if (wide) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                cover(Modifier.width(240.dp).shadow(24.dp, RoundedCornerShape(14.dp), spotColor = Color.Black))
                info(Alignment.Start)
            }
        } else {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                cover(Modifier.fillMaxWidth(0.72f).shadow(28.dp, RoundedCornerShape(14.dp), ambientColor = palette.accent, spotColor = Color.Black))
                Box(Modifier.padding(top = 24.dp)) { info(Alignment.CenterHorizontally) }
            }
        }
    }
}

// Missing music on library pages

/** Releases by a library artist that SoulSync knows about but the library doesn't have. */
@Composable
fun MissingReleases(artistName: String, owned: List<Album>) {
    val app = LocalApp.current
    val client = LocalClient.current
    val ss = app.soulSync
    if (ss == null || !app.discoverShown) return
    LaunchedEffect(ss) { app.followSoulSync() }
    val missing = (load(ss, artistName, app.libraryVersion) {
        val artist = ss.findArtist(artistName) ?: return@load emptyList()
        val byName = ss.discography(artist.id, artist.name).filter { !Names.owns(it, owned, emptyList()) }
        // Singles often sit on an album the library has, so check their songs too.
        val songs = if (byName.any { it.albumType == "single" }) {
            owned.flatMap { a -> client.cachedAlbum(a.id)?.song ?: runCatching { client.album(a.id).song }.getOrDefault(emptyList()) }
        } else emptyList()
        byName.filter { !Names.owns(it, owned, songs) }
    }.value as? Load.Ok)?.value.orEmpty()
    if (missing.isNotEmpty()) RemoteDiscography("Not in your library", missing, note = "From ${ss.backend.displayName}")
}

/** Tracks of a library album that the library is missing. */
@Composable
fun MissingTracks(album: AlbumDetail) {
    val app = LocalApp.current
    val ss = app.soulSync
    val artist = album.artist
    if (ss == null || !app.discoverShown || artist == null) return
    LaunchedEffect(ss) { app.followSoulSync() }
    val remote = (load(ss, album.id) {
        ss.findAlbum(artist, album.name)?.let { ss.album(it) }
    }.value as? Load.Ok)?.value ?: return
    val missing = Names.missing(remote, album.song)
    if (missing.isEmpty()) return
    val open = missing.filter { (app.status(it)?.state ?: AcquireState.MISSING) in setOf(AcquireState.MISSING, AcquireState.FAILED) }
    Column(Modifier.padding(horizontal = Metrics.page - 6.dp).padding(top = 30.dp)) {
        SectionHeader("Missing from this album", Modifier.padding(start = 6.dp), size = 22.sp) {
            if (remote.album.id in app.requesting) Spinner(size = 16.dp)
            else if (open.isNotEmpty()) PillButton(if (open.size == 1) "Request 1" else "Request ${open.size}", Icons.Default.Add, filled = true) {
                app.request(remote.album, open.map { it.id })
            }
        }
        Text(
            "${remote.album.title} has ${plural(remote.tracks.size, "track")} on ${remote.album.source.replaceFirstChar { it.uppercase() }}; ${missing.size} aren't in your library.",
            Modifier.padding(start = 6.dp, top = 4.dp), style = body(12.sp, color = Ink.secondary),
        )
        RemoteTrackCard(missing, Modifier.padding(top = 14.dp), album = remote.album, albumArtist = artist)
    }
}

/** SoulSync tracks with their request controls; [album] skips the album lookup when requesting. */
@Composable
fun RemoteTrackCard(tracks: List<RemoteTrack>, modifier: Modifier = Modifier, album: RemoteAlbum? = null, albumArtist: String? = null, artwork: Boolean = false) {
    Column(modifier.glassCard(radius = 18.dp).padding(vertical = 6.dp)) {
        val discs = if (artwork) null else discsOf(tracks) { it.disc }
        tracks.forEachIndexed { i, t ->
            val disc = discs?.get(i)
            if (disc != null && (i == 0 || discs[i - 1] != disc)) DiscHeader(disc, null, i == 0)
            RequestRow(
                title = t.title,
                subtitle = if (artwork) listOf(t.artist, t.albumTitle).filter { it.isNotEmpty() }.joinToString(" · ")
                else t.artist.takeIf { albumArtist == null || !Names.sameArtist(it, albumArtist) }.orEmpty(),
                durationMs = t.durationMs,
                song = null,
                dim = false,
                accent = Palette.Fallback.accent,
                onPlay = {},
                share = ShareItem(t.title, t.artist),
                leading = {
                    if (artwork) Cover(null, Modifier.size(44.dp), size = 120, corner = 6.dp, url = t.imageUrl)
                    else Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                        Text("${if (t.number > 0) t.number else i + 1}", style = display(16.sp, FontWeight.Normal), color = Ink.secondary)
                    }
                },
            ) { TrackRequestControl(t, owned = false, album = album) }
        }
    }
}
