package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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
    val libRev by app.core.library.revision.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val unified = remember(id, libRev, sourceFilter) { app.core.cachedUnifiedArtist(id) }
    if (unified != null && !app.offline) {
        ArtistPage(unified)
        return
    }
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
    val isLiveId = app.core.serverIdOf(artist.id) == null && !artist.id.startsWith("mbid:") && !artist.id.startsWith("name:") && !artist.id.startsWith("id:")
    val popular by load(client, artist.id, artist.name, app.libraryVersion) { app.core.loadArtistTopSongs(artist, 10) }
    val info by load(client, artist.id, isLiveId, cached = { if (isLiveId) client.cachedArtistInfo(artist.id) else null }) {
        app.core.loadArtistInfo(artist.id)
    }
    val bio = remember(info) { cleanBiography((info as? Load.Ok)?.value?.biography) }
    var kind by remember(artist.id) { mutableStateOf(ReleaseKind.All) }
    val appearsOn = (load(client, artist.id, app.libraryVersion) {
        app.core.loadArtistAppearsOn(artist)
    }.value as? Load.Ok)?.value.orEmpty()
    val featuredOnly = artist.album.isEmpty() && appearsOn.isNotEmpty()
    val coverArt = artist.coverArt ?: artist.album.firstOrNull()?.coverArt ?: appearsOn.firstOrNull()?.coverArt
    val coverSid = app.core.serverIdOf(artist.coverArt) ?: app.core.serverIdOf(artist.id)
        ?: artist.album.firstOrNull()?.let { app.core.serverIdOf(it.id) }
        ?: appearsOn.firstOrNull()?.let { app.core.serverIdOf(it.id) }
    val palette = rememberCoverPalette(coverArt, coverSid)
    PagePalette(app, palette)
    val p = palette ?: Palette.Fallback
    val kinds = remember(artist.album, appearsOn) {
        ReleaseKind.entries.filter { k -> k == ReleaseKind.All || (if (k == ReleaseKind.AppearsOn) appearsOn.isNotEmpty() else artist.album.any { ReleaseKind.of(it) == k }) }
    }
    val showAppearsOn = featuredOnly || kind == ReleaseKind.AppearsOn
    val albums = if (showAppearsOn) appearsOn else artist.album.filter { kind == ReleaseKind.All || ReleaseKind.of(it) == kind }.sortedByDescending { it.year ?: 0 }
    val pad = LocalPagePadding.current
    val wide = LocalWide.current
    var showAllPopular by remember(artist.id) { mutableStateOf(false) }

    val statsLine = remember(artist, appearsOn, featuredOnly) {
        if (featuredOnly) {
            plural(appearsOn.size, "appearance")
        } else {
            val parts = mutableListOf(plural(artist.albumCount.coerceAtLeast(artist.album.size), "release"))
            val totalSongs = artist.album.sumOf { it.songCount }
            if (totalSongs > 0) parts += plural(totalSongs, "song")
            val years = artist.album.mapNotNull { it.year?.takeIf { y -> y > 0 } }
            if (years.isNotEmpty()) {
                val lo = years.min()
                val hi = years.max()
                parts += if (lo == hi) "$lo" else "$lo–$hi"
            }
            val totalPlays = artist.album.sumOf { it.playCount ?: 0L }
            if (totalPlays > 0L) parts += if (totalPlays == 1L) "1 play" else "$totalPlays plays"
            parts.joinToString(" · ")
        }
    }
    val genres = remember(artist.album) {
        artist.album.mapNotNull { it.genre?.trim()?.takeIf { g -> g.isNotEmpty() } }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }
            .map { it.key }
            .take(4)
    }

    fun playAll(shuffle: Boolean) = scope.launch {
        val ownSongs = artist.album.flatMap { a ->
            if (app.core.serverIdOf(a.id) != null) {
                app.core.library.albumDetail(a.id)?.song ?: runCatching { app.core.loadAlbum(a.id)?.song.orEmpty() }.getOrDefault(emptyList())
            } else {
                client.cachedAlbum(a.id)?.song ?: runCatching { client.album(a.id).song }.getOrDefault(emptyList())
            }
        }
        val songs = ownSongs.ifEmpty { (popular as? Load.Ok)?.value.orEmpty().ifEmpty { runCatching { app.core.loadArtistAppearsOnSongs(artist) }.getOrDefault(emptyList()) } }
        if (songs.isNotEmpty()) app.core.playSongs(songs, shuffle = shuffle)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(30.dp)) {
        item {
            @OptIn(ExperimentalLayoutApi::class)
            val heroMeta: @Composable (Alignment.Horizontal) -> Unit = { align ->
                Column(horizontalAlignment = align) {
                    Kicker("Artist", color = p.accent)
                    Text(
                        artist.name,
                        Modifier.padding(top = 8.dp),
                        style = display(if (wide) 48.sp else 38.sp, FontWeight.Black),
                        textAlign = if (wide) TextAlign.Start else TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TitleRule(Modifier.padding(top = 12.dp))
                    Text(statsLine, Modifier.padding(top = 12.dp), style = body(13.sp, color = Ink.secondary))
                    if (genres.isNotEmpty()) {
                        FlowRow(
                            Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, align),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            genres.forEach { g ->
                                Box(
                                    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f))
                                        .border(1.dp, Ink.stroke, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(g, style = body(11.sp, FontWeight.Medium, Ink.secondary))
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AccentButton("Play", Icons.Default.PlayArrow) { playAll(false) }
                        OutlineButton("Shuffle", Icons.Default.Shuffle) { playAll(true) }
                        if (!app.offline) {
                            OutlineButton("Radio", Icons.Default.Radio) { app.playArtistRadio(artist.id, artist.name) }
                        }
                    }
                }
            }
            if (wide) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Metrics.page).padding(top = 24.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Cover(
                        coverArt,
                        Modifier.width(220.dp).shadow(30.dp, CircleShape, ambientColor = p.accent, spotColor = p.accent),
                        size = 600, corner = 999.dp,
                        url = (info as? Load.Ok)?.value?.largeImageUrl?.takeIf { artist.coverArt == null },
                        serverId = coverSid,
                    )
                    heroMeta(Alignment.Start)
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = Metrics.page).padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Cover(
                        coverArt,
                        Modifier.width(200.dp).shadow(30.dp, CircleShape, ambientColor = p.accent, spotColor = p.accent),
                        size = 600, corner = 999.dp,
                        url = (info as? Load.Ok)?.value?.largeImageUrl?.takeIf { artist.coverArt == null },
                        serverId = coverSid,
                    )
                    Box(Modifier.padding(top = 22.dp)) { heroMeta(Alignment.CenterHorizontally) }
                }
            }
        }
        val popularSongs = (popular as? Load.Ok)?.value.orEmpty()
        if (wide && popularSongs.isNotEmpty() && bio != null) {
            item(key = "wide-popular-about") {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Metrics.page)) {
                    val sideBySide = maxWidth >= 960.dp
                    val variants = rememberVariantView(popularSongs)
                    val songs = variants.songs
                    val shown = if (showAllPopular) songs else songs.take(5)
                    val popularBlock: @Composable (Modifier) -> Unit = { mod ->
                        Column(mod) {
                            SectionHeader("Popular", size = 22.sp) {
                                if (songs.size > 5) {
                                    Text(
                                        if (showAllPopular) "SHOW LESS" else "SHOW MORE",
                                        Modifier.clip(CircleShape).tap { showAllPopular = !showAllPopular }.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = body(10.sp, FontWeight.SemiBold, Ink.secondary).copy(letterSpacing = 1.sp),
                                    )
                                }
                            }
                            TrackCard(shown, RowStyle.Artwork, p.accent, Modifier.padding(top = 14.dp), albumArtist = artist.name, variants = variants, sources = false) { i ->
                                app.core.playSongs(songs, i)
                            }
                        }
                    }
                    if (sideBySide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                            popularBlock(Modifier.weight(0.62f))
                            ArtistAboutCard(bio, Modifier.weight(0.38f).padding(top = 42.dp))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                            popularBlock(Modifier.fillMaxWidth())
                            ArtistAboutCard(bio)
                        }
                    }
                }
            }
        } else {
            if (popularSongs.isNotEmpty()) {
                item {
                    val variants = rememberVariantView(popularSongs)
                    val songs = variants.songs
                    val shown = if (showAllPopular) songs else songs.take(5)
                    Column(Modifier.padding(horizontal = Metrics.page - 6.dp)) {
                        SectionHeader("Popular", Modifier.padding(start = 6.dp), size = 22.sp) {
                            if (songs.size > 5) {
                                Text(
                                    if (showAllPopular) "SHOW LESS" else "SHOW MORE",
                                    Modifier.clip(CircleShape).tap { showAllPopular = !showAllPopular }.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = body(10.sp, FontWeight.SemiBold, Ink.secondary).copy(letterSpacing = 1.sp),
                                )
                            }
                        }
                        TrackCard(shown, RowStyle.Artwork, p.accent, Modifier.padding(top = 14.dp), albumArtist = artist.name, variants = variants, sources = false) { i ->
                            app.core.playSongs(songs, i)
                        }
                    }
                }
            }
            bio?.let { text ->
                item(key = "about") {
                    ArtistAboutCard(text, Modifier.padding(horizontal = Metrics.page))
                }
            }
        }
        if (albums.isNotEmpty()) {
            item {
                Column {
                    SectionHeader(if (featuredOnly) "Appears on" else "Discography", Modifier.padding(horizontal = Metrics.page), size = 22.sp)
                    if (!featuredOnly && kinds.size > 2) {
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
                                        val releaseType = if (!showAppearsOn) ReleaseKind.of(it).takeIf { rk -> rk != ReleaseKind.Albums }?.label?.removeSuffix("s") else null
                                        val sub = listOfNotNull(
                                            it.year?.toString(),
                                            releaseType,
                                            it.artist.takeIf { showAppearsOn },
                                        ).joinToString(" · ").ifEmpty { null }
                                        AlbumTile(it, Modifier.width(width), subtitle = sub)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (app.discoverShown) item(key = "missing") { MissingReleases(artist.name, artist.album) }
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

private val bioLinkRegex = Regex("<a [^>]*>.*?</a>", RegexOption.IGNORE_CASE)
private val bioTagRegex = Regex("<[^>]+>")

private fun cleanBiography(raw: String?): String? = raw
    ?.replace(bioLinkRegex, "")
    ?.replace(bioTagRegex, "")
    ?.replace("&amp;", "&")
    ?.replace("&quot;", "\"")
    ?.replace("&#39;", "'")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }

@Composable
private fun ArtistAboutCard(text: String, modifier: Modifier = Modifier) {
    var expanded by remember(text) { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().glassCard(radius = 20.dp).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader("About", size = 20.sp)
        Text(
            text,
            style = body(13.sp, color = Ink.secondary).copy(lineHeight = 20.sp),
            maxLines = if (expanded) Int.MAX_VALUE else 5,
            overflow = TextOverflow.Ellipsis,
        )
        if (text.length > 220) {
            Kicker(if (expanded) "Show less" else "Read more", Modifier.tap { expanded = !expanded }, size = 9.sp)
        }
    }
}
