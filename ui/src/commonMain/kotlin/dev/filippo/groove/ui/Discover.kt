package dev.filippo.groove.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.discover.AcquireState
import dev.filippo.groove.discover.DiscoverArtist
import dev.filippo.groove.discover.DiscoverGroup
import dev.filippo.groove.discover.DiscoverMix
import dev.filippo.groove.discover.DiscoverPage
import dev.filippo.groove.discover.DiscoverPlaylist
import dev.filippo.groove.discover.DiscoverTrack
import dev.filippo.groove.discover.RemoteAlbum
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.ui.res.Res
import dev.filippo.groove.ui.res.flow
import org.jetbrains.compose.resources.painterResource

/** SoulSync's recommendations: mixes, new releases and artists, with missing music ready to request. */
@Composable
fun DiscoverScreen() {
    val app = LocalApp.current
    val ss = app.soulSync
    if (ss == null || !app.discoverShown) {
        val backendName = ss?.backend?.displayName ?: "Discovery"
        EmptyState(
            "Discover isn't available",
            when {
                app.offline -> "Recommendations come back when you're online."
                app.soulSyncUnavailable -> "$backendName isn't reachable right now. It will come back automatically when reachable."
                else -> "Add an Aurral or SoulSync instance in Settings to get recommendations."
            },
            Modifier.fillMaxSize(),
        )
        return
    }
    var refresh by rememberSaveable { mutableIntStateOf(0) }
    val page by load(ss, refresh, cached = { ss.discovery.cachedPage.takeIf { refresh == 0 } }) { ss.discovery.page(refresh > 0) }
    LaunchedEffect(ss) { app.followSoulSync() }
    val pad = LocalPagePadding.current
    val backendName = ss.backend.displayName
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(34.dp)) {
        item {
            PageHeader("From $backendName", "Discover", Modifier.padding(horizontal = Metrics.page).padding(top = 24.dp)) {
                CircleIconButton(Icons.Default.Refresh, "Reload recommendations", size = 40.dp) { refresh++ }
            }
        }
        when (val p = page) {
            is Load.Ok -> discoverSections(p.value, backendName)
            is Load.Failed -> item { EmptyState("Couldn't load", p.message, Modifier.fillMaxWidth().padding(top = 40.dp)) }
            Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) { Spinner() } }
        }
    }
}

private fun LazyListScope.discoverSections(page: DiscoverPage, backendName: String) {
    if (page.isEmpty) {
        item { EmptyState("Nothing yet", "$backendName hasn't built any recommendations yet. Open its Discover page to get it started.", Modifier.fillMaxWidth().padding(top = 40.dp)) }
        return
    }
    if (page.made.isNotEmpty()) item(key = "made") { MixShelf("Made for you", page.made, section = HomeSection.Made) }
    if (page.releases.isNotEmpty()) item(key = "releases") { RemoteAlbumShelf("New releases", page.releases, section = HomeSection.Releases) }
    if (page.fresh.isNotEmpty()) item(key = "fresh") { MixShelf("New for you", page.fresh) }
    if (page.artists.isNotEmpty()) item(key = "artists") { DiscoverArtistShelf("Artists for you", page.artists) }
    page.groups.forEach { group -> item(key = "because-${group.artist}") { BecauseGroup(group) } }
    if (page.picks.isNotEmpty()) item(key = "picks") { MixShelf("Picks", page.picks) }
    if (page.played.isNotEmpty()) item(key = "played") { DiscoverArtistShelf("Based on what you play", page.played) }
    page.season?.let { season ->
        item(key = "season") { RemoteAlbumShelf(listOf(season.icon, season.name).filter { it.isNotEmpty() }.joinToString(" "), season.albums, season.description) }
    }
    if (page.listenBrainz.isNotEmpty()) item(key = "listenbrainz") { MixShelf("ListenBrainz", page.listenBrainz) }
    if (page.editorial.isNotEmpty()) item(key = "editorial") { EditorialShelf(page.editorial) }
}

// Shelves

@Composable
private fun <T> Shelf(title: String, items: List<T>, key: (T) -> Any, note: String? = null, width: Dp = Metrics.tile, onTitle: (() -> Unit)? = null, tile: @Composable (T, Modifier) -> Unit) {
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp, onClick = onTitle)
        if (!note.isNullOrEmpty()) Text(note, Modifier.padding(horizontal = Metrics.page).padding(top = 4.dp), style = body(12.sp, color = Ink.secondary), maxLines = 2)
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(items, key = key) { tile(it, Modifier.width(width)) }
        }
    }
}

@Composable
internal fun MixShelf(title: String, mixes: List<DiscoverMix>, section: HomeSection? = null, onTitle: (() -> Unit)? = null) {
    val style = section?.let { LocalApp.current.prefs.shelfStyle(it) } ?: ShelfStyle.Tiles
    val tileWidth = if (style == ShelfStyle.Compact) 124.dp else Metrics.tile
    val spacing = if (style == ShelfStyle.Tiles) 16.dp else 12.dp
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp, onClick = onTitle) {
            if (section != null) ShelfStyleButton(section)
        }
        Spacer(Modifier.height(14.dp))
        when (style) {
            ShelfStyle.List -> PagedListRow(mixes, key = { it.key }) { MixListRow(it) }
            ShelfStyle.QuickGrid -> QuickGridRow(mixes, key = { it.key }) { mix, m -> MixQuickCell(mix, m) }
            ShelfStyle.Cards -> LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(mixes, key = { it.key }) { MixCard(it, Modifier.width(248.dp)) }
            }
            else -> LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                items(mixes, key = { it.key }) { MixTile(it, Modifier.width(tileWidth)) }
            }
        }
    }
}

@Composable
internal fun RemoteAlbumShelf(title: String, albums: List<RemoteAlbum>, note: String? = null, section: HomeSection? = null, onTitle: (() -> Unit)? = null) {
    val style = section?.let { LocalApp.current.prefs.shelfStyle(it) } ?: ShelfStyle.Tiles
    val tileWidth = if (style == ShelfStyle.Compact) 124.dp else Metrics.tile
    val spacing = if (style == ShelfStyle.Tiles) 16.dp else 12.dp
    Column {
        SectionHeader(title, Modifier.padding(horizontal = Metrics.page), size = 22.sp, onClick = onTitle) {
            if (section != null) ShelfStyleButton(section)
        }
        if (!note.isNullOrEmpty()) Text(note, Modifier.padding(horizontal = Metrics.page).padding(top = 4.dp), style = body(12.sp, color = Ink.secondary), maxLines = 2)
        Spacer(Modifier.height(14.dp))
        when (style) {
            ShelfStyle.List -> PagedListRow(albums, key = { it.id }) { RemoteAlbumListRow(it) }
            ShelfStyle.QuickGrid -> QuickGridRow(albums, key = { it.id }) { album, m -> RemoteAlbumQuickCell(album, m) }
            ShelfStyle.Cards -> LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(albums, key = { it.id }) { RemoteAlbumCard(it, Modifier.width(248.dp)) }
            }
            else -> LazyRow(contentPadding = PaddingValues(horizontal = Metrics.page), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                items(albums, key = { it.id }) { album ->
                    RemoteAlbumTile(album, Modifier.width(tileWidth), listOf(album.artist, album.typeLabel).filter { it.isNotEmpty() }.joinToString(" · "))
                }
            }
        }
    }
}

@Composable
private fun DiscoverArtistShelf(title: String, artists: List<DiscoverArtist>) =
    Shelf(title, artists, { it.id }, width = 132.dp) { artist, m -> RemoteArtistTile(artist.asRemote(), m, artist.reason) }

@Composable
private fun EditorialShelf(playlists: List<DiscoverPlaylist>) =
    Shelf("Editorial playlists", playlists, { it.id }, note = "From Deezer") { playlist, m -> EditorialTile(playlist, m) }

@Composable
private fun BecauseGroup(group: DiscoverGroup) {
    Column(Modifier.padding(horizontal = Metrics.page)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(group.coverArt, Modifier.size(44.dp), size = 120, corner = 999.dp, url = group.imageUrl.takeIf { group.coverArt == null })
            Column(Modifier.weight(1f)) {
                Kicker("Because you listen to", size = 9.sp)
                Text(group.artist, style = display(22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (group.reason.isNotEmpty()) Text(group.reason, Modifier.padding(top = 6.dp), style = body(12.sp, color = Ink.secondary))
        DiscoverTrackList(group.tracks, Palette.Fallback.accent, Modifier.padding(top = 12.dp))
    }
}

// Tiles

/** Up to four covers in a square, like a playlist's. */
@Composable
fun Collage(urls: List<String>, modifier: Modifier = Modifier, corner: Dp = 10.dp) {
    when {
        urls.singleOrNull() == FLOW_ART -> Image(
            painterResource(Res.drawable.flow), null,
            modifier.aspectRatio(1f).clip(RoundedCornerShape(corner)), contentScale = ContentScale.Crop,
        )
        urls.size >= 4 -> Column(modifier.aspectRatio(1f).clip(RoundedCornerShape(corner))) {
            urls.take(4).chunked(2).forEach { row ->
                Row(Modifier.weight(1f)) { row.forEach { Cover(null, Modifier.weight(1f), size = 200, corner = 0.dp, url = it) } }
            }
        }
        urls.isNotEmpty() -> Cover(null, modifier, size = 400, corner = corner, url = urls.first())
        else -> Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(corner)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.AutoAwesome, null, Modifier.size(28.dp), tint = Ink.tertiary)
        }
    }
}

/** Stands in for the covers of mixes SoulSync builds on opening. */
const val FLOW_ART = "groove:flow"

val DiscoverMix.artwork: List<String> get() = if (generated) listOf(FLOW_ART) else covers

@Composable
private fun MixTile(mix: DiscoverMix, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Column(modifier.tap { app.navigate(Screen.DiscoverMix(mix.key)) }) {
        Collage(mix.artwork, Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(10.dp)))
        Spacer(Modifier.height(10.dp))
        Text(mix.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (mix.blurb.isNotEmpty()) Text(mix.blurb, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MixQuickCell(mix: DiscoverMix, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, Ink.stroke, RoundedCornerShape(10.dp))
            .clickable { app.navigate(Screen.DiscoverMix(mix.key)) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Collage(mix.artwork, Modifier.size(44.dp), corner = 6.dp)
        Column(Modifier.weight(1f)) {
            Text(mix.name, style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (mix.blurb.isNotEmpty()) Text(mix.blurb, Modifier.padding(top = 1.dp), style = body(11.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MixCard(mix: DiscoverMix, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Row(
        modifier
            .glassCard(radius = 14.dp)
            .tap { app.navigate(Screen.DiscoverMix(mix.key)) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Collage(mix.artwork, Modifier.size(56.dp), corner = 8.dp)
        Column(Modifier.weight(1f)) {
            Text(mix.name, style = display(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (mix.blurb.isNotEmpty()) Text(mix.blurb, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MixListRow(mix: DiscoverMix) {
    val app = LocalApp.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { app.navigate(Screen.DiscoverMix(mix.key)) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Collage(mix.artwork, Modifier.size(48.dp), corner = 8.dp)
        Column(Modifier.weight(1f)) {
            Text(mix.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (mix.blurb.isNotEmpty()) Text(mix.blurb, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RemoteAlbumQuickCell(album: RemoteAlbum, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val sub = listOf(album.artist, album.typeLabel).filter { it.isNotEmpty() }.joinToString(" · ")
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, Ink.stroke, RoundedCornerShape(10.dp))
            .clickable { app.navigate(Screen.RemoteAlbum(album)) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Cover(null, Modifier.size(44.dp), size = 160, corner = 6.dp, url = album.imageUrl)
        Column(Modifier.weight(1f)) {
            Text(album.title, style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, Modifier.padding(top = 1.dp), style = body(11.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RemoteAlbumCard(album: RemoteAlbum, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val sub = listOf(album.artist, album.typeLabel).filter { it.isNotEmpty() }.joinToString(" · ")
    Row(
        modifier
            .glassCard(radius = 14.dp)
            .tap { app.navigate(Screen.RemoteAlbum(album)) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(null, Modifier.size(56.dp), size = 160, corner = 8.dp, url = album.imageUrl)
        Column(Modifier.weight(1f)) {
            Text(album.title, style = display(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RemoteAlbumListRow(album: RemoteAlbum) {
    val app = LocalApp.current
    val sub = listOf(album.artist, album.typeLabel).filter { it.isNotEmpty() }.joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { app.navigate(Screen.RemoteAlbum(album)) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(null, Modifier.size(48.dp), size = 160, corner = 8.dp, url = album.imageUrl)
        Column(Modifier.weight(1f)) {
            Text(album.title, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EditorialTile(playlist: DiscoverPlaylist, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Column(modifier.tap { app.navigate(Screen.DiscoverPlaylist(playlist)) }) {
        Cover(null, Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(10.dp)), size = 400, corner = 10.dp, url = playlist.imageUrl)
        Spacer(Modifier.height(10.dp))
        Text(playlist.title, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val sub = listOf(playlist.creator, if (playlist.trackCount > 0) plural(playlist.trackCount, "song") else "").filter { it.isNotEmpty() }.joinToString(" · ")
        if (sub.isNotEmpty()) Text(sub, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// Songs

/** Library songs for the recommendations SoulSync says are owned. */
@Composable
private fun rememberMatches(key: Any, tracks: List<DiscoverTrack>): Map<String, Song> {
    val app = LocalApp.current
    return (load(key, tracks.size, app.libraryVersion) { app.core.libraryMatches(tracks) }.value as? Load.Ok)?.value.orEmpty()
}

@Composable
private fun DiscoverTrackList(tracks: List<DiscoverTrack>, accent: Color, modifier: Modifier = Modifier, matches: Map<String, Song>? = null) {
    val app = LocalApp.current
    val found = matches ?: rememberMatches(tracks.firstOrNull()?.id ?: "", tracks)
    val songs = tracks.mapNotNull { found[it.id] }
    Column(modifier.glassCard(radius = 18.dp).padding(vertical = 6.dp)) {
        tracks.forEach { track ->
            val song = found[track.id]
            RequestRow(
                title = track.title,
                subtitle = listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · "),
                durationMs = track.durationMs,
                song = song,
                dim = track.owned && song == null,
                accent = accent,
                onPlay = { song?.let { app.activateSong(songs, songs.indexOf(it)) } },
                share = ShareItem(track.title, track.artist),
                leading = { current ->
                    Box {
                        Cover(song?.coverArt ?: track.coverArt, Modifier.size(44.dp), size = 120, corner = 6.dp,
                            url = track.imageUrl.takeIf { song?.coverArt == null && track.coverArt == null })
                        if (current) Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.45f)))
                    }
                },
            ) {
                TrackRequestControl(track.asRemote(), owned = track.owned, wanted = track.wanted, onRequest = { app.requestDiscover(listOf(track)) })
            }
        }
    }
}

// Mix and playlist pages

@Composable
fun DiscoverMixScreen(key: String) {
    val app = LocalApp.current
    val ss = app.soulSync ?: return EmptyState("Discovery isn't set up", modifier = Modifier.fillMaxSize())
    val detail by load(ss, key) { ss.discovery.mix(key) }
    Loaded(detail) { d ->
        DiscoverSongsPage(key, if (d.mix.section == "listenbrainz") "ListenBrainz" else "Mix", d.mix.name, d.mix.blurb, d.mix.artwork, d.tracks)
    }
}

@Composable
fun DiscoverPlaylistScreen(playlist: DiscoverPlaylist) {
    val app = LocalApp.current
    val ss = app.soulSync ?: return EmptyState("Discovery isn't set up", modifier = Modifier.fillMaxSize())
    val detail by load(ss, playlist.id) { ss.discovery.playlist(playlist) }
    Loaded(detail) { d ->
        DiscoverSongsPage(
            "deezer|${playlist.id}", listOf("Playlist", playlist.creator).filter { it.isNotEmpty() }.joinToString(" · "),
            d.playlist.title, d.description, listOfNotNull(d.playlist.imageUrl), d.tracks,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoverSongsPage(key: String, kicker: String, title: String, blurb: String, covers: List<String>, tracks: List<DiscoverTrack>) {
    val app = LocalApp.current
    val palette = rememberUrlPalette(covers.firstOrNull())
    PagePalette(app, palette)
    val p = palette ?: Palette.Fallback
    val pad = LocalPagePadding.current
    LaunchedEffect(app.soulSync) { app.followSoulSync() }
    val matches = rememberMatches(key, tracks)
    val songs = tracks.mapNotNull { matches[it.id] }
    val open = tracks.filter {
        !it.owned && !it.wanted && (app.status(it.asRemote())?.state ?: AcquireState.MISSING) in setOf(AcquireState.MISSING, AcquireState.FAILED)
    }
    val owned = tracks.count { it.owned }
    val meta = buildList {
        add(plural(tracks.size, "song"))
        val minutes = tracks.sumOf { it.durationMs } / 60_000
        if (minutes > 0) add("$minutes min")
        add(if (owned == tracks.size) "all in your library" else "$owned in your library")
    }.joinToString(" · ")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad) {
        item {
            RemoteHero(cover = { m -> Collage(covers, m, corner = 14.dp) }, kicker = kicker, title = title, artist = null, meta = meta, palette = p, note = blurb) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (songs.isNotEmpty()) {
                        AccentButton("Play", Icons.Default.PlayArrow) { app.core.playSongs(songs) }
                        OutlineButton("Shuffle", Icons.Default.Shuffle) { app.core.playSongs(songs, shuffle = true) }
                    }
                    if (key in app.requesting) Spinner(Modifier.padding(8.dp))
                    else if (open.isNotEmpty()) OutlineButton(if (open.size == 1) "Request 1 missing" else "Request ${open.size} missing", Icons.Default.Add) {
                        app.requestDiscover(open, key)
                    }
                }
            }
        }
        item {
            if (tracks.isEmpty()) EmptyState("This one's empty right now")
            else DiscoverTrackList(tracks, p.accent, Modifier.padding(horizontal = Metrics.page - 6.dp), matches)
        }
    }
}
