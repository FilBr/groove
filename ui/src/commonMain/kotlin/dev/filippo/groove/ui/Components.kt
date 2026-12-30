package dev.filippo.groove.ui

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewComfy
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.filippo.groove.subsonic.Album
import dev.filippo.groove.subsonic.Artist
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.search.SearchHistory
import dev.filippo.groove.player.VariantDisplay
import dev.filippo.groove.subsonic.SubsonicClient
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

val LocalApp = compositionLocalOf<AppState> { error("No AppState") }
val LocalClient = compositionLocalOf<SubsonicClient> { error("No client") }
/** Set under search results: tiles opened there go into the recent searches. */
val LocalSearchHistory = compositionLocalOf<SearchHistory?> { null }

expect fun hourOfDay(): Int
expect fun todayLabel(): String

fun greeting(): String = when (hourOfDay()) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

object Metrics {
    val page = 20.dp
    val tile = 152.dp
}

fun ImageRequest.Builder.withHeaders(headers: Map<String, String>): ImageRequest.Builder =
    if (headers.isEmpty()) this
    else httpHeaders(NetworkHeaders.Builder().apply { headers.forEach { (k, v) -> set(k, v) } }.build())

/** True when [img] is Navidrome's unresized 1024x1024 blue vinyl fallback PNG (transparent corners + royal blue disc). */
internal fun isNavidromePlaceholder(img: coil3.Image): Boolean {
    if (img.width != 1024 || img.height != 1024) return false
    return runCatching {
        val bmp = img.toImageBitmap()
        if (bmp.width < 16 || bmp.height < 16) return@runCatching false
        val corner = IntArray(1)
        val groove = IntArray(1)
        bmp.readPixels(corner, startX = 4, startY = 4, width = 1, height = 1)
        bmp.readPixels(groove, startX = bmp.width / 4, startY = bmp.height / 2, width = 1, height = 1)
        val alpha = (corner[0] ushr 24) and 0xFF
        val r = (groove[0] ushr 16) and 0xFF
        val g = (groove[0] ushr 8) and 0xFF
        val b = groove[0] and 0xFF
        alpha < 16 && r < 30 && g in 55..135 && b > 175
    }.getOrDefault(true)
}

/** Cover art with the server's auth headers, a placeholder note while loading, and rounded corners. */
@Composable
fun Cover(
    coverArt: String?,
    modifier: Modifier = Modifier,
    size: Int = 300,
    corner: Dp = 8.dp,
    url: String? = null,
    serverId: String? = null,
) {
    val client = LocalClient.current
    val app = LocalApp.current
    val discovery = app.soulSync?.discovery
    // SoulSync's copies of library covers come straight from Navidrome, so they load without SoulSync.
    val libraryCover = url?.let { discovery?.coverArtOf(it) }
    val direct = url.takeIf { libraryCover == null }
    val cover = coverArt ?: libraryCover
    val sid = serverId ?: cover?.let { app.core.serverIdOf(it) }
    // Downloads keep their covers on disk so they show offline.
    val src = direct
        ?: app.core.downloads.coverPath(cover, sid)
        ?: app.core.coverUrl(cover, size, sid)
        ?: client.coverUrl(cover, size)
    val headers = imageHeaders(direct) ?: app.core.coverAuthHeaders(cover, sid).ifEmpty { client.credentials.headers }
    val context = LocalPlatformContext.current
    val shape = if (corner >= 999.dp) CircleShape else RoundedCornerShape(corner)
    Box(
        modifier.aspectRatio(1f).clip(shape).background(Color.White.copy(alpha = 0.07f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.MusicNote, null, Modifier.size(22.dp), tint = Ink.tertiary)
        if (src != null) {
            val coverIdKey = if (direct == null) cover?.let { app.core.coverCacheKey(it, sid) } else null
            val cacheKey = if (coverIdKey != null) "cover:$coverIdKey:$size" else discovery?.imageKey(direct.orEmpty())
            val fallbackMemKey = if (coverIdKey != null && size > 300) {
                val loader = coil3.SingletonImageLoader.get(context)
                val k300 = coil3.memory.MemoryCache.Key("cover:$coverIdKey:300")
                val k120 = coil3.memory.MemoryCache.Key("cover:$coverIdKey:120")
                when {
                    loader.memoryCache?.get(k300) != null -> k300
                    loader.memoryCache?.get(k120) != null -> k120
                    else -> null
                }
            } else null
            var retryCount by remember(src, app.libraryVersion) { mutableStateOf(0) }
            var hidingPlaceholder by remember(src, app.libraryVersion) { mutableStateOf(false) }
            val request = remember(src, headers, sid, app.libraryVersion, retryCount) {
                ImageRequest.Builder(context).data(src).withHeaders(headers).crossfade(true)
                    // Scopes cache keys per server so identical remote cover IDs never collide.
                    .apply {
                        if (direct == null && size in 1..960) size(coil3.size.Size.ORIGINAL)
                        cacheKey?.let { memoryCacheKey(it); diskCacheKey(it) }
                        fallbackMemKey?.let { placeholderMemoryCacheKey(it) }
                        if (retryCount > 0) {
                            memoryCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
                            diskCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
                        }
                    }
                    .build()
            }
            key(retryCount) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize().alpha(if (hidingPlaceholder) 0f else 1f),
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        val img = state.result.image
                        // Navidrome returns its unresized 1024x1024 blue vinyl placeholder while busy extracting art; evict & retry.
                        // Check pixels on main thread (Skia Bitmap isn't thread-safe across threads on Desktop) before dispatching disk I/O.
                        if (direct == null && size in 1..960 && isNavidromePlaceholder(img)) {
                            val loader = coil3.SingletonImageLoader.get(context)
                            val fromNetwork = state.result.dataSource == coil3.decode.DataSource.NETWORK
                            val backoffMs = listOf(1000L, 2500L, 5000L, 10000L)
                            hidingPlaceholder = retryCount < backoffMs.size
                            app.core.scope.launch {
                                cacheKey?.let { k ->
                                    loader.memoryCache?.remove(coil3.memory.MemoryCache.Key(k))
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching { loader.diskCache?.remove(k) }
                                    }
                                }
                                if (retryCount < backoffMs.size) {
                                    if (fromNetwork) kotlinx.coroutines.delay(backoffMs[retryCount])
                                    retryCount++
                                }
                            }
                        } else {
                            hidingPlaceholder = false
                        }
                    },
                )
            }
            if (hidingPlaceholder && fallbackMemKey != null) {
                val fallbackReq = remember(fallbackMemKey) {
                    ImageRequest.Builder(context)
                        .data(fallbackMemKey)
                        .memoryCacheKey(fallbackMemKey)
                        .networkCachePolicy(coil3.request.CachePolicy.DISABLED)
                        .diskCachePolicy(coil3.request.CachePolicy.DISABLED)
                        .build()
                }
                AsyncImage(fallbackReq, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

/** Compact source-filter chip row shown only when more than one music server is enabled. */
@Composable
fun SourceFilterRow(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val servers by app.core.servers.collectAsState()
    val filter by app.core.sourceFilter.collectAsState()
    val enabled = remember(servers) { servers.filter { it.enabled } }
    if (enabled.size <= 1) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip("All sources", filter.serverIds.isEmpty()) {
            app.core.setSourceFilter(dev.filippo.groove.library.SourceFilter.ALL)
        }
        enabled.forEach { server ->
            val selected = filter.serverIds == setOf(server.id)
            FilterChip(server.name, selected) {
                val next = if (selected) dev.filippo.groove.library.SourceFilter.ALL
                else dev.filippo.groove.library.SourceFilter(setOf(server.id))
                app.core.setSourceFilter(next)
            }
        }
    }
}

/** SoulSync's own images need its key; null for anything else. */
@Composable
fun imageHeaders(url: String?): Map<String, String>? =
    url?.let { LocalApp.current.soulSync?.discovery?.imageHeaders(it) }?.takeIf { it.isNotEmpty() }

/** Palette of an image from anywhere other than the music server. */
@Composable
fun rememberUrlPalette(url: String?): Palette? = rememberPalette(url, imageHeaders(url).orEmpty())

@Composable
fun rememberCoverPalette(coverArt: String?, serverId: String? = null): Palette? {
    val app = LocalApp.current
    val client = LocalClient.current
    val sid = serverId ?: coverArt?.let { app.core.serverIdOf(it) }
    val url = app.core.coverUrl(coverArt, 300, sid) ?: client.coverUrl(coverArt, 300)
    val headers = app.core.coverAuthHeaders(coverArt, sid).ifEmpty { client.credentials.headers }
    return rememberPalette(url, headers)
}

/** Positions a styled context menu at the exact local pointer coordinates [at] inside a parent Box. */
@Composable
internal fun ContextMenuAnchor(
    at: IntOffset?,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.offset { at ?: IntOffset.Zero }) {
        DropdownMenu(
            expanded = at != null,
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(16.dp),
            containerColor = Color(0xFF1C1C21),
            border = BorderStroke(1.dp, Ink.stroke),
            content = content,
        )
    }
}

/** Wraps an album card/row so right-click (desktop) or long-press (touch) opens an album context menu at the cursor. */
@Composable
internal fun AlbumContextBox(
    album: Album,
    modifier: Modifier = Modifier,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    val app = LocalApp.current
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier
            .onSizeChanged { boxSize = it }
            .onRightClickAt { pos -> menuAt = IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) },
    ) {
        content { menuAt = IntOffset(boxSize.width / 2, boxSize.height / 2) }
        ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
            val dismiss = { menuAt = null }
            MenuItem("Play", Icons.Default.PlayArrow) { app.playAlbum(album.id); dismiss() }
            MenuItem("Play next", Icons.AutoMirrored.Filled.PlaylistPlay) { app.playAlbumNext(album.id, album.name); dismiss() }
            MenuItem("Add to queue", Icons.AutoMirrored.Filled.QueueMusic) { app.addAlbumToQueue(album.id, album.name); dismiss() }
            album.artistId?.let { id ->
                MenuItem("Go to artist", Icons.Default.Person) { app.navigate(Screen.Artist(id)); dismiss() }
            }
            ShareMenuItems(ShareItem(album.name, album.artist.orEmpty(), album = true), dismiss)
        }
    }
}

@Composable
private fun HoverPlayCircle(onPlay: () -> Unit, modifier: Modifier = Modifier, size: Dp = 34.dp) {
    Box(
        modifier
            .size(size)
            .shadow(8.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
            .clip(CircleShape)
            .background(Color.White)
            .tap(onClick = onPlay),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.PlayArrow, "Play", Modifier.size(size * 0.56f), tint = Color.Black)
    }
}

@Composable
fun AlbumTile(album: Album, modifier: Modifier = Modifier, subtitle: String? = album.artist) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val history = LocalSearchHistory.current
    val expressive = LocalExpressive.current
    val corner = if (expressive) 16.dp else 10.dp
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    AlbumContextBox(album, modifier.then(if (wide) Modifier.hoverable(hover) else Modifier)) { openMenu ->
        Column(
            Modifier.fillMaxWidth().combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = openMenu,
                onClick = { history?.addAlbum(album); app.navigate(Screen.Album(album.id)) },
            ),
        ) {
            Box {
                Cover(album.coverArt, Modifier.fillMaxWidth().shadow(if (expressive) 6.dp else 10.dp, RoundedCornerShape(corner), clip = expressive), corner = corner, serverId = app.core.serverIdOf(album.id))
                if (wide && hovered) {
                    HoverPlayCircle({ app.playAlbum(album.id) }, Modifier.align(Alignment.BottomEnd).padding(8.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(album.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ArtistTile(artist: Artist, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val history = LocalSearchHistory.current
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier
            .onSizeChanged { boxSize = it }
            .onRightClickAt { pos -> menuAt = IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) },
    ) {
        Column(
            Modifier.fillMaxWidth().combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = { menuAt = IntOffset(boxSize.width / 2, boxSize.height / 2) },
                onClick = { history?.addArtist(artist); app.navigate(Screen.Artist(artist.id)) },
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Cover(artist.coverArt, Modifier.fillMaxWidth(), corner = 999.dp, serverId = app.core.serverIdOf(artist.id))
            Spacer(Modifier.height(10.dp))
            Text(artist.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist.albumCount > 0) Text(plural(artist.albumCount, "album"), style = body(12.sp, color = Ink.secondary))
        }
        ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
            MenuItem("Play", Icons.Default.PlayArrow) { app.playArtist(artist.id); menuAt = null }
            MenuItem("Go to artist", Icons.Default.Person) { history?.addArtist(artist); app.navigate(Screen.Artist(artist.id)); menuAt = null }
        }
    }
}

@Composable
fun PlaylistTile(playlist: Playlist, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val history = LocalSearchHistory.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier
            .onSizeChanged { boxSize = it }
            .then(if (wide) Modifier.hoverable(hover) else Modifier)
            .onRightClickAt { pos -> menuAt = IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) },
    ) {
        Column(
            Modifier.fillMaxWidth().combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = { menuAt = IntOffset(boxSize.width / 2, boxSize.height / 2) },
                onClick = { history?.addPlaylist(playlist); app.navigate(Screen.Playlist(playlist.id)) },
            ),
        ) {
            Box {
                Cover(playlist.coverArt, Modifier.fillMaxWidth(), corner = 10.dp, serverId = app.core.serverIdOf(playlist.id))
                if (wide && hovered) {
                    HoverPlayCircle({ app.playPlaylist(playlist.id) }, Modifier.align(Alignment.BottomEnd).padding(8.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(playlist.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plural(playlist.songCount, "song"), style = body(12.sp, color = Ink.secondary))
        }
        ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
            MenuItem("Play", Icons.Default.PlayArrow) { app.playPlaylist(playlist.id); menuAt = null }
            MenuItem("Open playlist", Icons.AutoMirrored.Filled.QueueMusic) { history?.addPlaylist(playlist); app.navigate(Screen.Playlist(playlist.id)); menuAt = null }
        }
    }
}

/** Compact cell used in 2-row quick-access Home shelves (ShelfStyle.QuickGrid). */
@Composable
fun AlbumQuickCell(album: Album, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val history = LocalSearchHistory.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    AlbumContextBox(album, modifier.then(if (wide) Modifier.hoverable(hover) else Modifier)) { openMenu ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = if (wide && hovered) 0.13f else 0.07f))
                .border(1.dp, Ink.stroke, RoundedCornerShape(10.dp))
                .combinedClickable(
                    onLongClick = openMenu,
                    onClick = { history?.addAlbum(album); app.navigate(Screen.Album(album.id)) },
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Cover(album.coverArt, Modifier.size(44.dp), size = 160, corner = 6.dp, serverId = app.core.serverIdOf(album.id))
            Column(Modifier.weight(1f)) {
                Text(album.name, style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!album.artist.isNullOrEmpty()) {
                    Text(album.artist!!, Modifier.padding(top = 1.dp), style = body(11.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (wide && hovered) HoverPlayCircle({ app.playAlbum(album.id) }, size = 28.dp)
        }
    }
}

/** Horizontal card used in Home shelves under ShelfStyle.Cards. */
@Composable
fun AlbumShelfCard(album: Album, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val history = LocalSearchHistory.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    AlbumContextBox(album, modifier.then(if (wide) Modifier.hoverable(hover) else Modifier)) { openMenu ->
        Row(
            Modifier
                .fillMaxWidth()
                .glassCard(radius = 14.dp)
                .background(Color.White.copy(alpha = if (wide && hovered) 0.06f else 0f), RoundedCornerShape(14.dp))
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onLongClick = openMenu,
                    onClick = { history?.addAlbum(album); app.navigate(Screen.Album(album.id)) },
                )
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(album.coverArt, Modifier.size(56.dp), size = 160, corner = 8.dp, serverId = app.core.serverIdOf(album.id))
            Column(Modifier.weight(1f)) {
                Text(album.name, style = display(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!album.artist.isNullOrEmpty()) {
                    Text(album.artist!!, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (wide && hovered) HoverPlayCircle({ app.playAlbum(album.id) }, size = 28.dp)
        }
    }
}

/** Scannable horizontal row for Albums under List style. */
@Composable
fun AlbumListRow(album: Album, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val history = LocalSearchHistory.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val meta = listOfNotNull(album.artist, album.year?.toString()).joinToString(" · ")
    AlbumContextBox(album, modifier.then(if (wide) Modifier.hoverable(hover) else Modifier)) { openMenu ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = if (wide && hovered) 0.08f else 0f))
                .combinedClickable(
                    onLongClick = openMenu,
                    onClick = { history?.addAlbum(album); app.navigate(Screen.Album(album.id)) },
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Cover(album.coverArt, Modifier.size(48.dp), size = 160, corner = 8.dp, serverId = app.core.serverIdOf(album.id))
            Column(Modifier.weight(1f)) {
                Text(album.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (meta.isNotEmpty()) {
                    Text(meta, Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (album.songCount > 0) {
                Text(plural(album.songCount, "song"), style = body(12.sp, color = Ink.tertiary))
            }
            if (wide && hovered) HoverPlayCircle({ app.playAlbum(album.id) }, size = 28.dp)
        }
    }
}

/** Scannable horizontal row for Artists under LibraryLayout.List. */
@Composable
fun ArtistListRow(artist: Artist, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val history = LocalSearchHistory.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { history?.addArtist(artist); app.navigate(Screen.Artist(artist.id)) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(artist.coverArt, Modifier.size(48.dp), size = 160, corner = 999.dp, serverId = app.core.serverIdOf(artist.id))
        Column(Modifier.weight(1f)) {
            Text(artist.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist.albumCount > 0) {
                Text(plural(artist.albumCount, "album"), Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Scannable horizontal row for Playlists under LibraryLayout.List. */
@Composable
fun PlaylistListRow(playlist: Playlist, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val history = LocalSearchHistory.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { history?.addPlaylist(playlist); app.navigate(Screen.Playlist(playlist.id)) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(playlist.coverArt, Modifier.size(48.dp), size = 160, corner = 8.dp, serverId = app.core.serverIdOf(playlist.id))
        Column(Modifier.weight(1f)) {
            Text(playlist.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plural(playlist.songCount, "song"), Modifier.padding(top = 2.dp), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun ShelfStyle.icon(): ImageVector = when (this) {
    ShelfStyle.Tiles -> Icons.Default.GridView
    ShelfStyle.Compact -> Icons.Default.ViewComfy
    ShelfStyle.QuickGrid -> Icons.Default.ViewModule
    ShelfStyle.Cards -> Icons.Default.ViewAgenda
    ShelfStyle.List -> Icons.AutoMirrored.Filled.ViewList
}

internal fun FeaturedStyle.icon(): ImageVector = when (this) {
    FeaturedStyle.Banner -> Icons.Default.ViewAgenda
    FeaturedStyle.Compact -> Icons.AutoMirrored.Filled.ViewList
    FeaturedStyle.Poster -> Icons.Default.GridView
}

/** Subtle inline icon button in a Home shelf header to pick that section's style. */
@Composable
fun ShelfStyleButton(section: HomeSection) {
    val prefs = LocalApp.current.prefs
    val current = prefs.shelfStyle(section)
    var open by remember { mutableStateOf(false) }
    CircleIconButton(current.icon(), "Section style: ${current.label}", size = 32.dp, tint = Ink.secondary) { open = true }
    if (open) ChoiceDialog(
        "${section.label} style", "", { open = false },
        *ShelfStyle.entries.map { s ->
            Choice(s.label, if (s == current) Icons.Default.Check else s.icon(), primary = s == current) {
                prefs.setShelfStyle(section, s)
            }
        }.toTypedArray(),
    )
}

/** Subtle inline icon button on Just Added to pick its banner style. */
@Composable
fun FeaturedStyleButton() {
    val prefs = LocalApp.current.prefs
    val current = prefs.featuredStyle
    var open by remember { mutableStateOf(false) }
    CircleIconButton(current.icon(), "Section style: ${current.label}", size = 32.dp, tint = Ink.secondary) { open = true }
    if (open) ChoiceDialog(
        "Just Added style", "", { open = false },
        *FeaturedStyle.entries.map { s ->
            Choice(s.label, if (s == current) Icons.Default.Check else s.icon(), primary = s == current) {
                prefs.setFeaturedStyle(s)
            }
        }.toTypedArray(),
    )
}

/** Horizontal 2-row quick grid shared by Home album, mix, and release shelves. */
@Composable
fun <T> QuickGridRow(items: List<T>, key: (T) -> Any, cell: @Composable (T, Modifier) -> Unit) {
    val pairs = remember(items) { items.chunked(2) }
    LazyRow(
        contentPadding = PaddingValues(horizontal = Metrics.page),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(pairs, key = { key(it.first()) }) { pair ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                cell(pair[0], Modifier.width(224.dp))
                if (pair.size > 1) cell(pair[1], Modifier.width(224.dp))
            }
        }
    }
}

/** Horizontal paged list (4 floating rows per column, YouTube Music style), snapping page-by-page on phones and flowing side-by-side on wide screens. */
@Composable
fun <T> PagedListRow(items: List<T>, key: (T) -> Any, pageSize: Int = 4, row: @Composable (T) -> Unit) {
    val pages = remember(items, pageSize) { items.chunked(pageSize) }
    val listState = rememberLazyListState()
    val snap = rememberSnapFlingBehavior(listState)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columnWidth = if (maxWidth < 600.dp) {
            (maxWidth - Metrics.page * 2 - if (pages.size > 1) 24.dp else 0.dp).coerceAtLeast(240.dp)
        } else {
            400.dp
        }
        LazyRow(
            state = listState,
            flingBehavior = snap,
            contentPadding = PaddingValues(horizontal = Metrics.page),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(pages, key = { key(it.first()) }) { slice ->
                Column(Modifier.width(columnWidth)) {
                    slice.forEachIndexed { i, item ->
                        if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 66.dp, end = 8.dp).height(1.dp).background(Ink.hairline))
                        row(item)
                    }
                }
            }
        }
    }
}

/** Big serif page title with a date-like kicker and a trailing action. */
@Composable
fun PageHeader(kicker: String?, title: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = LocalBackInset.current), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            if (kicker != null) Kicker(kicker)
            Text(title, Modifier.padding(top = 6.dp), style = display(34.sp, FontWeight.Black), maxLines = 2, overflow = TextOverflow.Ellipsis)
            TitleRule(Modifier.padding(top = 12.dp))
        }
        trailing()
    }
}

/** Room above page headers for a floating back button (phone and rail layouts on pushed pages). */
val LocalBackInset = compositionLocalOf { 0.dp }

/** Three bouncing bars for the playing track. */
@Composable
fun Equalizer(playing: Boolean, color: Color, modifier: Modifier = Modifier) {
    val durations = listOf(450, 600, 380)
    val rest = listOf(0.45f, 0.8f, 0.6f)
    // Stepped at ~15 fps rather than every frame, since each frame also re-blurs any frosted bar above the list.
    var ms by remember { mutableLongStateOf(0L) }
    if (playing && LocalApp.current.visible) {
        LaunchedEffect(Unit) {
            val start = TimeSource.Monotonic.markNow()
            while (true) {
                ms = start.elapsedNow().inWholeMilliseconds
                delay(66)
            }
        }
    }
    Row(modifier.size(14.dp, 13.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        durations.forEachIndexed { i, d ->
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .graphicsLayer {
                        val phase = (ms % (2L * d)).toFloat() / d
                        scaleY = if (playing) 0.25f + 0.75f * (if (phase < 1f) phase else 2f - phase) else rest[i]
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .clip(RoundedCornerShape(1.dp))
                    .background(color),
            )
        }
    }
}

enum class RowStyle { Numbered, Artwork }

internal enum class TrackColumns { None, Compact, Full }

private object TrackColMetrics {
    val heart = 24.dp
    val plays = 64.dp
    val rating = 82.dp
    val format = 96.dp
    val time = 44.dp
    val headerHeight = 30.dp
}

internal data class AudioFormatLabel(val text: String, val lossless: Boolean)

private val LOSSLESS_CODECS = setOf("FLAC", "ALAC", "WAV", "AIFF", "APE", "WV")

/** Codec + resolution/bitrate label matching macOS FormatBadge, e.g. "FLAC 24/96" or "MP3 320". */
internal fun formatAudioBadge(song: Song): AudioFormatLabel? {
    val suffix = song.suffix?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
    val depth = song.bitDepth?.takeIf { it > 0 }
    val rate = song.samplingRate?.takeIf { it > 0 }
    val detail = when {
        depth != null && rate != null -> {
            val khzTenths = (rate / 100)
            val khzText = if (khzTenths % 10 == 0) "${khzTenths / 10}" else "${khzTenths / 10}.${khzTenths % 10}"
            "$depth/$khzText"
        }
        song.bitRate != null && song.bitRate!! > 0 -> "${song.bitRate}"
        else -> null
    }
    return AudioFormatLabel(listOfNotNull(suffix, detail).joinToString(" "), suffix in LOSSLESS_CODECS)
}

/** Play count text matching macOS TrackRow ("—", "1 play", "12 plays"). */
internal fun formatPlayCount(playCount: Int?): String = when (val n = playCount ?: 0) {
    0 -> "—"
    1 -> "1 play"
    else -> "$n plays"
}

/** Desktop column header bar above a TrackCard matching macOS TrackHeader. */
@Composable
private fun TrackHeader(style: RowStyle, columns: TrackColumns, sourceWidth: Dp?, artWidth: Dp) {
    val headingStyle = body(9.sp, FontWeight.SemiBold, Color.White.copy(alpha = 0.4f)).copy(letterSpacing = 1.4.sp)
    Column {
        Row(
            Modifier.fillMaxWidth().height(TrackColMetrics.headerHeight).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.width(if (style == RowStyle.Artwork) artWidth else 26.dp), contentAlignment = Alignment.Center) {
                if (style == RowStyle.Numbered) Text("#", style = headingStyle)
            }
            Text("TITLE", Modifier.weight(1f), style = headingStyle, maxLines = 1)
            if (sourceWidth != null) {
                Text("ARTIST", Modifier.width(sourceWidth), style = headingStyle, maxLines = 1)
                Text("ALBUM", Modifier.width(sourceWidth), style = headingStyle, maxLines = 1)
            }
            Spacer(Modifier.width(TrackColMetrics.heart))
            if (columns == TrackColumns.Full) {
                Box(Modifier.width(TrackColMetrics.plays), contentAlignment = Alignment.CenterEnd) {
                    Text("PLAYS", style = headingStyle, maxLines = 1)
                }
            }
            Text("RATING", Modifier.width(TrackColMetrics.rating), style = headingStyle, maxLines = 1)
            if (columns == TrackColumns.Full) {
                Box(Modifier.width(TrackColMetrics.format), contentAlignment = Alignment.CenterEnd) {
                    Text("FORMAT", style = headingStyle, maxLines = 1)
                }
            }
            Box(Modifier.width(TrackColMetrics.time), contentAlignment = Alignment.CenterEnd) {
                Icon(Icons.Outlined.Schedule, "Duration", Modifier.size(13.dp), tint = Color.White.copy(alpha = 0.4f))
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
    }
}

@Composable
private fun TrackFavouriteButton(starred: Boolean, rowHovered: Boolean, accent: Color, onToggle: () -> Unit) {
    Box(
        Modifier.size(TrackColMetrics.heart).clip(CircleShape)
            .tap(enabled = starred || rowHovered, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        if (starred || rowHovered) {
            Icon(
                if (starred) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                if (starred) "Remove from favourites" else "Add to favourites",
                Modifier.size(14.dp),
                tint = if (starred) accent else Color.White.copy(alpha = 0.55f),
            )
        }
    }
}

@Composable
private fun TrackRatingStars(rating: Int, rowHovered: Boolean, accent: Color, onRate: (Int) -> Unit) {
    var preview by remember { mutableStateOf<Int?>(null) }
    val shown = preview ?: rating
    Row(
        Modifier.width(TrackColMetrics.rating),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        if (rating > 0 || rowHovered) {
            for (n in 1..5) {
                val starHover = remember(n) { MutableInteractionSource() }
                val starHovered by starHover.collectIsHoveredAsState()
                LaunchedEffect(starHovered) {
                    if (starHovered) preview = n else if (preview == n) preview = null
                }
                val filled = n <= shown
                Box(
                    Modifier.size(15.dp, 22.dp)
                        .hoverable(starHover)
                        .tap { onRate(if (n == rating) 0 else n) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (filled) Icons.Default.Star else Icons.Default.StarBorder,
                        "Rate $n of 5",
                        Modifier.size(12.dp),
                        tint = when {
                            filled && preview != null -> Color.White
                            filled -> accent
                            else -> Color.White.copy(alpha = 0.3f)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioFormatBadge(song: Song, accent: Color) {
    val badge = remember(song.suffix, song.bitDepth, song.samplingRate, song.bitRate) { formatAudioBadge(song) }
    Box(Modifier.width(TrackColMetrics.format), contentAlignment = Alignment.CenterEnd) {
        if (badge != null) {
            val tint = if (badge.lossless) accent else Color.White.copy(alpha = 0.55f)
            val stroke = if (badge.lossless) accent.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.18f)
            Box(
                Modifier.height(18.dp).border(1.dp, stroke, CircleShape).padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    badge.text,
                    style = body(8.5.sp, FontWeight.SemiBold, tint).copy(letterSpacing = 0.6.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

/** A track in a list: compact mobile row or full desktop table row with plays, rating, favourite, and format columns. */
@Composable
internal fun TrackRow(
    song: Song, index: Int, style: RowStyle, accent: Color, onClick: () -> Unit, showArtist: Boolean = true, onRemove: (() -> Unit)? = null,
    removeLabel: String = "Remove from playlist",
    onMoveTop: (() -> Unit)? = null,
    onMoveBottom: (() -> Unit)? = null,
    swipeLeft: SwipeAction? = trackSwipe(LocalApp.current.prefs.swipeLeft, song, accent),
    swipeRight: SwipeAction? = trackSwipe(LocalApp.current.prefs.swipeRight, song, accent),
    columns: TrackColumns = TrackColumns.None,
    sourceWidth: Dp? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val now by app.core.nowPlaying.collectAsState()
    val current = now.current?.id == song.id
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    var rowSize by remember { mutableStateOf(IntSize.Zero) }
    val selecting = app.selection.isNotEmpty()
    val selected = selecting && app.selection.any { it.id == song.id }
    val unavailable by remember(song.id) { derivedStateOf { app.offline && !app.downloads.playable(song.id) } }
    val compact = app.prefs.compact
    val art = if (compact) 36.dp else 44.dp
    val swipeOn = !selecting && !unavailable
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val rowBg = when {
        selected -> accent.copy(alpha = 0.18f)
        wide && hovered -> Color.White.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    SwipeToAct(swipeLeft.takeIf { swipeOn }, swipeRight.takeIf { swipeOn }) {
    Box(Modifier.fillMaxWidth().onSizeChanged { rowSize = it }) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (unavailable) 0.38f else 1f)
            .clip(RoundedCornerShape(10.dp))
            .background(rowBg)
            .then(if (wide) Modifier.hoverable(hoverSource) else Modifier)
            .onRightClickAt { pos -> if (!selecting) menuAt = IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) }
            .combinedClickable(
                onLongClick = {
                    if (selecting) app.toggleSelected(song)
                    else menuAt = IntOffset(rowSize.width / 2, rowSize.height / 2)
                },
                onClick = { if (selecting) app.toggleSelected(song) else onClick() },
            )
            .padding(horizontal = 10.dp, vertical = if (compact) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(if (style == RowStyle.Artwork) art else 26.dp), contentAlignment = Alignment.Center) {
            when {
                selecting -> Icon(
                    if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, if (selected) "Selected" else "Not selected",
                    Modifier.size(24.dp), tint = if (selected) accent else Ink.tertiary,
                )
                style == RowStyle.Artwork -> {
                    Cover(song.coverArt, Modifier.size(art), size = 120, corner = 6.dp, serverId = app.core.serverIdOf(song.id))
                    if (wide && hovered) {
                        Box(
                            Modifier.size(art).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.52f))
                                .tap(onClick = onClick),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.PlayArrow, "Play ${song.title}", Modifier.size(20.dp), tint = Color.White)
                        }
                    } else if (current) {
                        Box(Modifier.size(art).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                            Equalizer(now.playing, Color.White)
                        }
                    }
                }
                wide && hovered -> Icon(Icons.Default.PlayArrow, "Play ${song.title}", Modifier.size(18.dp).tap(onClick = onClick), tint = Color.White)
                current -> Equalizer(now.playing, accent)
                else -> Text(
                    (song.track ?: (index + 1)).toString().padStart(2, '0'),
                    style = display(16.sp, FontWeight.Normal), color = Ink.secondary,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(song.title, style = body(15.sp, FontWeight.Medium, if (current) accent else Ink.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val showInlineSub = sourceWidth == null
            val sub = if (showInlineSub) listOfNotNull(song.artist.takeIf { showArtist }, song.album.takeIf { style == RowStyle.Artwork }).joinToString(" · ") else ""
            val download = rememberSongDownload(song.id)
            if (sub.isNotEmpty() || download != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (download != null) SongDownloadBadge(download, accent)
                    if (sub.isNotEmpty()) {
                        if (wide) {
                            SongLinks(song, showArtist, style == RowStyle.Artwork)
                        } else {
                            Text(sub, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (sourceWidth != null) {
            Box(Modifier.width(sourceWidth)) { SongLinks(song, showArtist = true, showAlbum = false) }
            Box(Modifier.width(sourceWidth)) { SongLinks(song, showArtist = false, showAlbum = true) }
        }
        if (columns != TrackColumns.None) {
            TrackFavouriteButton(app.isStarred(song), hovered, accent) { app.toggleStar(song) }
            if (columns == TrackColumns.Full) {
                val playCount = song.playCount ?: 0
                Box(Modifier.width(TrackColMetrics.plays), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        formatPlayCount(song.playCount),
                        style = body(12.sp, color = Color.White.copy(alpha = if (playCount > 0) 0.6f else 0.25f)).copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }
            TrackRatingStars(app.rating(song.id, song.userRating), hovered, accent) { app.setRating(song.id, song.userRating, it) }
            if (columns == TrackColumns.Full) {
                AudioFormatBadge(song, accent)
            }
            Box(Modifier.width(TrackColMetrics.time), contentAlignment = Alignment.CenterEnd) {
                Text(
                    formatTime(song.duration * 1000L),
                    style = body(12.sp, color = Ink.secondary).copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        } else {
            if (app.isStarred(song)) Icon(Icons.Default.Favorite, "Favourite", Modifier.size(14.dp), tint = accent)
            Text(formatTime(song.duration * 1000L), style = body(12.sp, color = Ink.secondary).copy(fontFeatureSettings = "tnum"))
        }
        trailing?.invoke()
    }
    TrackMenu(song, accent, menuAt, onPlay = onClick, onRemove = onRemove, removeLabel = removeLabel, onMoveTop = onMoveTop, onMoveBottom = onMoveBottom) { menuAt = null }
    }
    }
}

/** The line under a track's title with each artist and the album clickable, for mouse layouts. */
@Composable
private fun SongLinks(song: Song, showArtist: Boolean, showAlbum: Boolean) {
    val app = LocalApp.current
    val links = TextLinkStyles(hoveredStyle = SpanStyle(color = Ink.primary, textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        fun link(label: String, screen: Screen) =
            withLink(LinkAnnotation.Clickable(label, links) { app.navigate(screen) }) { append(label) }
        if (showArtist) {
            val refs = song.artists.distinctBy { it.id }
            when {
                refs.isNotEmpty() -> refs.forEachIndexed { i, ref ->
                    if (i > 0) append(", ")
                    link(ref.name, Screen.Artist(ref.id))
                }
                song.artistId != null && song.artist != null -> link(song.artist!!, Screen.Artist(song.artistId!!))
                else -> append(song.artist.orEmpty())
            }
        }
        val album = song.album?.takeIf { showAlbum && it.isNotEmpty() }
        if (album != null) {
            if (length > 0) append(" · ")
            song.albumId?.let { link(album, Screen.Album(it)) } ?: append(album)
        }
    }
    Text(text, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Context menu of a track: rating, favourite and where it comes from, anchored at [at]. */
@Composable
private fun TrackMenu(
    song: Song,
    accent: Color,
    at: IntOffset?,
    onPlay: () -> Unit,
    onRemove: (() -> Unit)?,
    removeLabel: String = "Remove from playlist",
    onMoveTop: (() -> Unit)? = null,
    onMoveBottom: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val app = LocalApp.current
    ContextMenuAnchor(at, onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(song.title, style = body(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            RatingStars(app.rating(song.id, song.userRating), accent, Modifier.padding(top = 4.dp)) { app.setRating(song.id, song.userRating, it) }
        }
        MenuItem("Play", Icons.Default.PlayArrow) { onPlay(); onDismiss() }
        MenuItem("Start radio", Icons.Default.Radio) {
            app.core.startSongRadio(song); app.showMessage("Starting radio from ${song.title}"); onDismiss()
        }
        MenuItem("Play next", Icons.AutoMirrored.Filled.PlaylistPlay) {
            app.core.playNext(listOf(song)); app.showMessage("Playing ${song.title} next"); onDismiss()
        }
        MenuItem("Add to queue", Icons.AutoMirrored.Filled.QueueMusic) {
            app.core.addToQueue(listOf(song)); app.showMessage("Added ${song.title} to the queue"); onDismiss()
        }
        MenuItem("Add to playlist", Icons.AutoMirrored.Filled.PlaylistAdd) { app.playlistTarget = listOf(song); onDismiss() }
        onMoveTop?.let { move -> MenuItem("Move to top", Icons.AutoMirrored.Filled.PlaylistPlay) { move(); onDismiss() } }
        onMoveBottom?.let { move -> MenuItem("Move to bottom", Icons.AutoMirrored.Filled.QueueMusic) { move(); onDismiss() } }
        onRemove?.let { remove -> MenuItem(removeLabel, Icons.Default.RemoveCircleOutline) { remove(); onDismiss() } }
        MenuItem("Select", Icons.Default.Checklist) { app.toggleSelected(song); onDismiss() }
        val starred = app.isStarred(song)
        MenuItem(if (starred) "Remove from favourites" else "Add to favourites", if (starred) Icons.Default.Favorite else Icons.Default.FavoriteBorder) {
            app.toggleStar(song); onDismiss()
        }
        song.albumId?.let { id -> MenuItem("Go to album", Icons.Default.Album) { app.navigate(Screen.Album(id)); onDismiss() } }
        if (song.artistId != null || song.artists.isNotEmpty()) {
            MenuItem(if (song.artists.distinctBy { it.id }.size > 1) "Go to artists" else "Go to artist", Icons.Default.Person) { app.openArtist(song); onDismiss() }
        }
        ShareMenuItems(ShareItem(song), onDismiss)
    }
}

@Composable
private fun MenuItem(text: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = body(14.sp)) },
        onClick = onClick,
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint = Ink.secondary) },
    )
}

/** Five tappable stars; tapping the current rating clears it. */
@Composable
fun RatingStars(rating: Int, accent: Color, modifier: Modifier = Modifier, onSet: (Int) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (n in 1..5) {
            Icon(
                if (n <= rating) Icons.Default.Star else Icons.Default.StarBorder,
                if (n == 1) "Rating: $rating of 5" else null,
                Modifier.size(30.dp).clip(CircleShape).clickable { onSet(n) }.padding(5.dp),
                tint = if (n <= rating) accent else Ink.tertiary,
            )
        }
    }
}

/** What an album or artist track list shows once skipped versions are dimmed or hidden (Settings → Playback). */
class VariantView(val songs: List<Song>, val dimmed: Set<String>, val footer: String?, val toggle: () -> Unit)

@Composable
fun rememberVariantView(songs: List<Song>): VariantView {
    val app = LocalApp.current
    var reveal by remember(songs) { mutableStateOf(false) }
    val revision = app.variantRevision
    val (ids, hide) = remember(songs, revision) { app.core.variantIds(songs) to (app.core.variantDisplay == VariantDisplay.HIDE) }
    val count = plural(ids.size, "version")
    return when {
        ids.isEmpty() -> VariantView(songs, emptySet(), null) {}
        hide && !reveal -> VariantView(songs.filter { it.id !in ids }, emptySet(), "$count hidden · Show") { reveal = true }
        hide -> VariantView(songs, ids, "Hide $count") { reveal = false }
        else -> VariantView(songs, ids, null) {}
    }
}

/** "Disc 2 · Bonus" label above each disc's tracks on multi-disc albums. */
@Composable
fun DiscHeader(disc: Int, title: String?, first: Boolean) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (first) 10.dp else 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Album, null, Modifier.size(16.dp), tint = Ink.secondary)
        Text(
            listOfNotNull("Disc $disc", title).joinToString(" · "), Modifier.padding(start = 8.dp),
            style = body(13.sp, FontWeight.SemiBold, Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Disc numbers of a track list, or null when everything is on one disc. */
fun <T> discsOf(items: List<T>, disc: (T) -> Int?): List<Int>? = items.map { disc(it) ?: 1 }.takeIf { it.distinct().size > 1 }

/** Glass card holding a list of tracks separated by hairlines; [discTitle] adds disc headers to multi-disc albums. */
@Composable
fun TrackCard(
    songs: List<Song>,
    style: RowStyle,
    accent: Color,
    modifier: Modifier = Modifier,
    albumArtist: String? = null,
    onRemove: ((Int) -> Unit)? = null,
    variants: VariantView? = null,
    discTitle: ((Int) -> String?)? = null,
    details: Boolean = true,
    sources: Boolean = true,
    onPlay: (Int) -> Unit,
) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val compact = app.prefs.compact
    val art = if (compact) 36.dp else 44.dp
    val discs = if (discTitle != null) discsOf(songs) { it.discNumber } else null
    BoxWithConstraints(modifier.fillMaxWidth().glassCard(radius = 20.dp).padding(6.dp)) {
        val isArtwork = style == RowStyle.Artwork
        val columns = when {
            !wide || !details -> TrackColumns.None
            maxWidth > (if (isArtwork) 1040.dp else 760.dp) -> TrackColumns.Full
            maxWidth > 480.dp -> TrackColumns.Compact
            else -> TrackColumns.None
        }
        val sourceWidth: Dp? = if (wide && details && sources && isArtwork && maxWidth > 720.dp) {
            val fixed = 20.dp + art + TrackColMetrics.heart + TrackColMetrics.rating + TrackColMetrics.time + 14.dp * 6 +
                if (columns == TrackColumns.Full) TrackColMetrics.plays + TrackColMetrics.format + 28.dp else 0.dp
            ((maxWidth - fixed) * 0.27f).coerceAtLeast(100.dp)
        } else null
        Column(Modifier.fillMaxWidth()) {
            if (columns != TrackColumns.None) TrackHeader(style, columns, sourceWidth, art)
            songs.forEachIndexed { i, song ->
                val disc = discs?.get(i)
                if (disc != null && (i == 0 || discs[i - 1] != disc)) DiscHeader(disc, discTitle?.invoke(disc), i == 0)
                else if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Ink.hairline))
                Box(Modifier.alpha(if (variants != null && song.id in variants.dimmed) 0.4f else 1f)) {
                    TrackRow(
                        song, i, style, accent,
                        {
                            when (app.prefs.tapPlaysOnlySong) {
                                SongActivateAction.List -> onPlay(i)
                                SongActivateAction.Song -> app.core.playSongs(listOf(song))
                                SongActivateAction.Radio -> {
                                    app.core.startSongRadio(song)
                                    app.showMessage("Starting radio from ${song.title}")
                                }
                            }
                        },
                        showArtist = albumArtist == null || song.artist != albumArtist,
                        onRemove = onRemove?.let { { it(i) } },
                        columns = columns,
                        sourceWidth = sourceWidth,
                    )
                }
            }
            variants?.footer?.let { label ->
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Ink.hairline))
                Text(
                    label,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { variants.toggle() }.padding(horizontal = 12.dp, vertical = 12.dp),
                    style = body(13.sp, FontWeight.Medium, Ink.secondary),
                )
            }
        }
    }
}

/** Width-aware column count for grids of tiles. */
@Composable
fun AdaptiveColumns(min: Dp = Metrics.tile, content: @Composable (columns: Int, width: Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 16.dp
        val columns = ((maxWidth + gap) / (min + gap)).toInt().coerceAtLeast(2)
        content(columns, (maxWidth - gap * (columns - 1)) / columns)
    }
}

/** Hairline-bordered square shown while a tile loads. */
@Composable
fun TileSkeleton(modifier: Modifier = Modifier) {
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)))
        SkeletonBlock(Modifier.padding(top = 10.dp), width = 110.dp, height = 12.dp)
        SkeletonBlock(Modifier.padding(top = 6.dp), width = 70.dp, height = 10.dp)
    }
}

@Composable
fun GlassPill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.3f)).border(1.dp, Ink.stroke, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}
