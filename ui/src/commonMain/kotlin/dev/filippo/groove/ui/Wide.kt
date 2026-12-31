package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.subsonic.Playlist
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** True inside the wide (Mac-style) layout, where search lives in the top bar. */
val LocalWide = staticCompositionLocalOf { false }

private val SidebarFull = 232.dp
private val SidebarRail = 72.dp
private val QueueWidth = 320.dp

/** Windows and large tablets: the Mac app's layout, with a glass sidebar, a top search bar and the player bar. */
@Composable
internal fun WideLayout(app: AppState) {
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current
    val compact = app.prefs.sidebarCompact
    val sidebarWidth by animateDpAsState(if (compact) SidebarRail else SidebarFull, tween(300))
    // The page makes room for the queue only once it has slid in, so it re-lays out once instead of every frame.
    var queueSpace by remember { mutableStateOf(app.queueOpen) }
    LaunchedEffect(app.queueOpen) {
        if (app.queueOpen) delay(320)
        queueSpace = app.queueOpen
    }

    CompositionLocalProvider(LocalWide provides true) {
        Box(Modifier.fillMaxSize().systemBarsPadding().mouseNavigation(app)) {
            Column(Modifier.fillMaxSize()) {
                if (!app.lyricsOpen) {
                    UpdateHeader(app, Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp))
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                        Column(Modifier.width(sidebarWidth).fillMaxHeight()) {
                            Box(Modifier.fillMaxWidth().height(50.dp).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
                                GlassCircleButton(Icons.Outlined.ViewSidebar, if (compact) "Expand sidebar" else "Collapse sidebar", 26.dp) {
                                    app.prefs.sidebarCompact = !compact
                                }
                            }
                            Sidebar(app, compact, Modifier.weight(1f).fillMaxWidth().glassCard(radius = 18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            Box(Modifier.fillMaxSize().fadeUnderTopBar()) {
                                CompositionLocalProvider(LocalPagePadding provides PaddingValues(top = 50.dp, bottom = 24.dp)) {
                                    ScreenContent(app)
                                }
                            }
                            val dropdown = app.searchOpen && !app.lyricsOpen && !(app.onSearchResults && app.searchText.isNotBlank())
                            val entries = searchEntries(app, dropdown)
                            if (dropdown) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { app.closeSearch() } })
                            TopBar(app, entries, Modifier.alpha(if (app.lyricsOpen) 0f else 1f))
                            androidx.compose.animation.AnimatedVisibility(
                                dropdown,
                                Modifier.align(Alignment.TopCenter).padding(top = 50.dp).padding(horizontal = 44.dp).widthIn(max = 480.dp).fillMaxWidth(),
                                enter = fadeIn(tween(150)) + slideInVertically(tween(150)) { -it / 20 },
                                exit = fadeOut(tween(150)),
                            ) {
                                SearchDropdown(app, entries)
                            }
                            SelectionBar(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).padding(16.dp))
                        }
                        if (queueSpace && !app.lyricsOpen) Spacer(Modifier.width(QueueWidth + 8.dp))
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        app.queueOpen && !app.lyricsOpen,
                        Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp),
                        enter = slideInHorizontally(tween(300)) { it } + fadeIn(tween(300)),
                        exit = slideOutHorizontally(tween(250)) { it } + fadeOut(tween(250)),
                    ) {
                        WideQueue(Modifier.width(QueueWidth).fillMaxHeight().glassCard())
                    }
                }
                if (!app.lyricsOpen) WidePlayerBar(app, now, song, Modifier.padding(8.dp))
            }
            AnimatedVisibility(
                app.lyricsOpen && song != null,
                Modifier.fillMaxSize(),
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(150)),
            ) {
                WideLyrics(app, Modifier.fillMaxSize())
            }
        }
    }
}

/** Mouse back/forward side buttons move through the same history as the back button. */
private fun Modifier.mouseNavigation(app: AppState): Modifier = pointerInput(app) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type != PointerEventType.Press) continue
            when {
                e.buttons.isBackPressed -> app.goBack()
                e.buttons.isForwardPressed -> app.goForward()
            }
        }
    }
}

/** Pages scroll under the top bar and fade out just below it. */
private fun Modifier.fadeUnderTopBar(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val clear = 42.dp.toPx()
        val solid = clear + 24.dp.toPx()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, clear / size.height to Color.Transparent, solid / size.height to Color.Black),
            blendMode = BlendMode.DstIn,
        )
    }

// Sidebar

@Composable
private fun Sidebar(app: AppState, compact: Boolean, modifier: Modifier) {
    val client = LocalClient.current
    val servers by app.core.servers.collectAsState()
    val sourceFilter by app.core.sourceFilter.collectAsState()
    val libRev by app.core.library.revision.collectAsState()
    val unified = remember(servers, sourceFilter, libRev) { app.core.useUnifiedLibrary() }
    val loaded by load(client, app.libraryVersion, unified, libRev, sourceFilter, cached = {
        if (unified) app.core.libraryPlaylists(sourceFilter) else client.cachedPlaylists()
    }) { if (unified) app.core.libraryPlaylists(sourceFilter) else client.playlists() }
    val playlists = (loaded as? Load.Ok)?.value.orEmpty()
    val openPlaylist = (app.stack.getOrNull(1) as? Screen.Playlist)?.id.takeIf { app.tab == Tab.Library }
    fun at(tab: Tab, section: LibrarySection? = null) =
        app.tab == tab && (section == null || (app.librarySection == section && openPlaylist == null))

    Column(modifier) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp).padding(top = 10.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SidebarRow("Home", Icons.Outlined.GridView, null, at(Tab.Home), compact) { app.openRoot(Tab.Home) }
            if (app.discoverShown) SidebarRow("Discover", Icons.Default.AutoAwesome, null, at(Tab.Discover), compact) { app.openRoot(Tab.Discover) }
            SidebarHeading("Library", compact)
            SidebarRow("Albums", Icons.Outlined.Album, null, at(Tab.Library, LibrarySection.Albums), compact) { app.openRoot(Tab.Library, LibrarySection.Albums) }
            SidebarRow("Artists", Icons.Outlined.Mic, null, at(Tab.Library, LibrarySection.Artists), compact) { app.openRoot(Tab.Library, LibrarySection.Artists) }
            SidebarRow("Playlists", Icons.AutoMirrored.Filled.QueueMusic, null, at(Tab.Library, LibrarySection.Playlists), compact) {
                app.openRoot(Tab.Library, LibrarySection.Playlists)
            }
            SidebarRow("Favourites", Icons.Default.FavoriteBorder, null, at(Tab.Library, LibrarySection.Favourites), compact) {
                app.openRoot(Tab.Library, LibrarySection.Favourites)
            }
            SidebarRow("Genres", Icons.Default.Category, null, at(Tab.Library, LibrarySection.Genres), compact) {
                app.openRoot(Tab.Library, LibrarySection.Genres)
            }
            SidebarRow("Years", Icons.Default.CalendarMonth, null, at(Tab.Library, LibrarySection.Years), compact) {
                app.openRoot(Tab.Library, LibrarySection.Years)
            }
            SidebarRow("History", Icons.Default.History, null, at(Tab.Library, LibrarySection.History), compact) {
                app.openRoot(Tab.Library, LibrarySection.History)
            }
            if (playlists.isNotEmpty()) {
                val expanded = app.prefs.playlistsExpanded
                val turn by animateFloatAsState(if (expanded) 90f else 0f, tween(200))
                val ordered = remember(playlists, app.prefs.sidebarPlaylistOrder) {
                    orderSidebarPlaylists(playlists, app.prefs.sidebarPlaylistOrder)
                }
                var resetMenuAt by remember { mutableStateOf<IntOffset?>(null) }
                Box(
                    Modifier.fillMaxWidth().onRightClickAt { pos ->
                        if (!compact && app.prefs.sidebarPlaylistOrder.isNotEmpty()) {
                            resetMenuAt = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                        }
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth().tap(enabled = !compact) { app.prefs.playlistsExpanded = !expanded },
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        SidebarHeading("Your playlists", compact, Modifier.weight(1f))
                        if (!compact) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight, if (expanded) "Hide playlists" else "Show playlists",
                                Modifier.padding(end = 6.dp, bottom = 4.dp).size(14.dp).rotate(turn), tint = Color.White.copy(alpha = 0.45f),
                            )
                        }
                    }
                    ContextMenuAnchor(resetMenuAt, onDismiss = { resetMenuAt = null }) {
                        DropdownMenuItem(
                            text = { Text("Reset order", style = body(13.sp, FontWeight.Medium)) },
                            onClick = { resetMenuAt = null; app.prefs.sidebarPlaylistOrder = emptyList() },
                        )
                    }
                }
                AnimatedVisibility(expanded || compact, enter = fadeIn(tween(200)), exit = fadeOut(tween(150))) {
                    SidebarPlaylists(
                        playlists = ordered,
                        openPlaylist = openPlaylist,
                        compact = compact,
                        app = app,
                        onReorder = { reordered -> app.prefs.sidebarPlaylistOrder = reordered.map { it.id } },
                    )
                }
            }
        }
        if (app.offline) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 6.dp), contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) {
                OfflineBanner(compact = compact)
            }
        }
        Box(Modifier.padding(horizontal = 10.dp).padding(bottom = 10.dp)) {
            SidebarRow("Settings", Icons.Outlined.Settings, null, app.tab == Tab.Settings, compact) { app.openRoot(Tab.Settings) }
        }
    }
}

/** Places new playlists on top and keeps hand-ordered playlists in their saved order, matching macOS. */
internal fun orderSidebarPlaylists(playlists: List<Playlist>, savedOrder: List<String>): List<Playlist> {
    if (savedOrder.isEmpty()) return playlists
    val byId = playlists.associateBy { it.id }
    val known = savedOrder.toHashSet()
    return playlists.filter { it.id !in known } + savedOrder.mapNotNull { byId[it] }
}

/** Hold and drag a playlist row to reorder it; siblings slide smoothly to show the drop target. */
@Composable
private fun SidebarPlaylists(
    playlists: List<Playlist>,
    openPlaylist: String?,
    compact: Boolean,
    app: AppState,
    onReorder: (List<Playlist>) -> Unit,
) {
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val currentList by rememberUpdatedState(playlists)
    val rowStepPx = with(LocalDensity.current) { 36.dp.toPx() }
    val fromIndex = draggingId?.let { id -> playlists.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    val targetIndex = fromIndex?.let { start ->
        (start + (dragOffset / rowStepPx).roundToInt()).coerceIn(0, playlists.lastIndex)
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        playlists.forEachIndexed { index, p ->
            key(p.id) {
                val lifted = draggingId == p.id
                val lift by animateFloatAsState(if (lifted) 1f else 0f, tween(150))
                val shift by animateFloatAsState(
                    when {
                        lifted || fromIndex == null || targetIndex == null -> 0f
                        fromIndex < targetIndex && index in (fromIndex + 1)..targetIndex -> -rowStepPx
                        fromIndex > targetIndex && index in targetIndex until fromIndex -> rowStepPx
                        else -> 0f
                    },
                    tween(180),
                )
                Box(
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (lifted) dragOffset else shift
                            scaleX = 1f + 0.04f * lift
                            scaleY = 1f + 0.04f * lift
                            shadowElevation = 10.dp.toPx() * lift
                        }
                        .pointerInput(p.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggingId = p.id
                                    dragOffset = 0f
                                },
                                onDragEnd = {
                                    val list = currentList
                                    val start = list.indexOfFirst { it.id == p.id }
                                    val end = if (start >= 0 && list.isNotEmpty()) (start + (dragOffset / rowStepPx).roundToInt()).coerceIn(0, list.lastIndex) else -1
                                    draggingId = null
                                    dragOffset = 0f
                                    if (start >= 0 && end != start) {
                                        onReorder(list.toMutableList().apply { add(end, removeAt(start)) })
                                    }
                                },
                                onDragCancel = {
                                    draggingId = null
                                    dragOffset = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val list = currentList
                                    val start = list.indexOfFirst { it.id == p.id }
                                    if (start >= 0) {
                                        dragOffset = (dragOffset + amount.y).coerceIn(
                                            -start * rowStepPx,
                                            (list.lastIndex - start) * rowStepPx,
                                        )
                                    }
                                },
                            )
                        },
                ) {
                    SidebarRow(
                        title = p.name,
                        icon = null,
                        coverArt = p.coverArt,
                        selected = openPlaylist == p.id,
                        compact = compact,
                        serverId = app.core.serverIdOf(p.id),
                        frozen = draggingId != null,
                    ) {
                        if (draggingId == null) app.openPlaylistRoot(p.id)
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarHeading(title: String, compact: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp).height(12.dp), contentAlignment = Alignment.CenterStart) {
        val label by animateFloatAsState(if (compact) 0f else 1f, tween(200))
        Kicker(title, Modifier.padding(start = 10.dp).alpha(label).wrapContentWidth(Alignment.Start, unbounded = true), size = 9.sp, color = Color.White.copy(alpha = 0.45f))
        Box(Modifier.padding(start = 15.dp).size(22.dp, 1.5.dp).alpha(1f - label).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)))
    }
}

@Composable
private fun SidebarRow(
    title: String,
    icon: ImageVector?,
    coverArt: String?,
    selected: Boolean,
    compact: Boolean,
    serverId: String? = null,
    frozen: Boolean = false,
    onClick: () -> Unit,
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val fill by animateColorAsState(
        when {
            selected -> Color.White
            hovered && !compact -> Color.White.copy(alpha = 0.07f)
            else -> Color.White.copy(alpha = 0f)
        },
        tween(150),
    )
    val ink = if (selected) Color.Black else Color.White.copy(alpha = if (hovered) 1f else 0.78f)
    val glyph = if (icon == null) 24.dp else 20.dp
    val label by animateFloatAsState(if (compact) 0f else 1f, tween(200))
    val grow by animateFloatAsState(if (compact && hovered && !frozen) 1.35f else 1f, tween(180))
    Box {
        Row(
            Modifier.fillMaxWidth().height(if (icon == null) 34.dp else 32.dp)
                .clip(RoundedCornerShape(10.dp)).background(fill)
                .hoverable(hover).tap(onClick = onClick)
                .padding(start = if (compact) (SidebarRail - 20.dp - glyph) / 2 else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.width(glyph).scale(grow), contentAlignment = Alignment.Center) {
                if (icon != null) Icon(icon, if (compact) title else null, Modifier.size(16.dp), tint = ink)
                else Cover(coverArt, Modifier.size(24.dp), size = 120, corner = 5.dp, serverId = serverId)
            }
            // Keeps its full-width size so it never re-truncates while the sidebar resizes.
            Text(
                title, Modifier.requiredWidth(SidebarFull - 50.dp - glyph).alpha(label),
                style = body(13.sp, if (selected) FontWeight.SemiBold else FontWeight.Medium, ink), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (compact && hovered && !frozen) {
            val tipX = with(LocalDensity.current) { (SidebarRail - 4.dp).roundToPx() }
            Popup(
                alignment = Alignment.CenterStart,
                offset = IntOffset(tipX, 0),
                properties = PopupProperties(focusable = false),
            ) {
                Box(
                    Modifier
                        .height(26.dp)
                        .shadow(10.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
                        .clip(CircleShape)
                        .background(Color(0xEB1C1A22))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(title, style = body(12.sp, FontWeight.SemiBold, Color.White), maxLines = 1)
                }
            }
        }
    }
}

// Top bar

@Composable
private fun TopBar(app: AppState, entries: List<SearchEntry>, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(top = 8.dp).height(38.dp).padding(horizontal = 10.dp)) {
        AnimatedVisibility(
            app.canGoBackWide,
            Modifier.align(Alignment.CenterStart),
            enter = fadeIn(tween(200)) + scaleIn(tween(200), initialScale = 0.8f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.8f),
        ) {
            GlassCircleButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", 30.dp) { app.goBack() }
        }
        TopSearchField(app, entries, Modifier.align(Alignment.Center).padding(horizontal = 44.dp).widthIn(max = 440.dp).fillMaxWidth())
    }
}

/** The Mac's round glass button: faint fill and hairline, brighter on hover. */
@Composable
internal fun GlassCircleButton(icon: ImageVector, description: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Color.White.copy(alpha = if (hovered) 0.14f else 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .hoverable(hover).tap(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(size * 0.55f), tint = Color.White.copy(alpha = if (hovered) 1f else 0.75f))
    }
}

// Player bar

@Composable
private fun WidePlayerBar(app: AppState, now: NowPlaying, song: Song?, modifier: Modifier) {
    val p = rememberNowPalette() ?: Palette.Fallback
    val accent by animateColorAsState(p.accent, tween(600))
    val shape = RoundedCornerShape(22.dp)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(74.dp)
            .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f))
            .clip(shape)
            .background(Color(0xE0191320))
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.12f), Color.Transparent)))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(horizontal = 18.dp),
    ) {
        val inner = maxWidth - 48.dp
        val centre = (inner / 3).coerceIn(320.dp, 560.dp)
        val side = (inner - centre) / 2
        val toggles = if (app.prefs.lyricsPreview) 4 else 5
        val preview = song != null && app.prefs.lyricsPreview && side - (28.dp + 14.dp) * toggles >= 160.dp
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            if (song != null) {
                BarNowPlaying(app, song, accent, Modifier.weight(1f))
            } else {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Kicker("Nothing playing", color = Color.White.copy(alpha = 0.35f), size = 9.sp)
                }
            }
            Column(Modifier.width(centre), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BarTransport(app, now, accent)
                BarProgress(app, now, accent)
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End)) {
                if (preview && song != null) LyricPreview(app, song, now, accent, Modifier.weight(1f, fill = false).widthIn(min = 160.dp, max = 440.dp))
                if (!app.prefs.lyricsPreview) BarToggle(Icons.Outlined.FormatQuote, if (app.lyricsOpen) "Close lyrics" else "Open lyrics", app.lyricsOpen, accent, enabled = song != null) {
                    app.lyricsOpen = !app.lyricsOpen
                }
                BarToggle(Icons.Default.AllInclusive, "Autoplay similar songs when the queue ends", app.autoplay, accent) {
                    app.setAutoplayEnabled(!app.autoplay)
                }
                SleepTimerButton(accent, wide = true)
                BarToggle(Icons.AutoMirrored.Outlined.FormatListBulleted, "Up next", app.queueOpen, accent) { app.queueOpen = !app.queueOpen }
                BarDevices(app, accent)
                BarVolume(app, accent)
                BarToggle(Icons.Default.OpenInFull, "Now playing", app.lyricsOpen, accent, enabled = song != null) { app.lyricsOpen = !app.lyricsOpen }
            }
        }
    }
}

@Composable
private fun BarNowPlaying(app: AppState, song: Song, accent: Color, modifier: Modifier) {
    var menuAt by remember { mutableStateOf<IntOffset?>(null) }
    Box(modifier.onRightClickAt { pos -> menuAt = IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val albumHover = remember { MutableInteractionSource() }
            val onAlbum by albumHover.collectIsHoveredAsState()
            Row(
                Modifier.weight(1f, fill = false).hoverable(albumHover)
                    .tap(enabled = song.albumId != null) { song.albumId?.let { app.navigate(Screen.Album(it)) } },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(song.coverArt, Modifier.size(44.dp).shadow(4.dp, RoundedCornerShape(6.dp)), size = 120, corner = 6.dp, serverId = app.core.serverIdOf(song.id))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val line = if (onAlbum) TextDecoration.Underline else TextDecoration.None
                    Text(song.title, style = body(13.5.sp, FontWeight.SemiBold).copy(textDecoration = line), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    song.album?.let {
                        Text(it, style = body(12.sp, color = Color.White.copy(alpha = 0.5f)).copy(textDecoration = line), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            song.artist?.let { artist ->
                Box(Modifier.size(1.dp, 26.dp).background(Color.White.copy(alpha = 0.15f)))
                val hover = remember { MutableInteractionSource() }
                val on by hover.collectIsHoveredAsState()
                Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        artist,
                        Modifier.hoverable(hover).tap { app.openArtist(song) },
                        style = body(12.5.sp, FontWeight.Medium, Color.White.copy(alpha = if (on) 1f else 0.75f))
                            .copy(textDecoration = if (on) TextDecoration.Underline else TextDecoration.None),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    playingOn()?.let { Kicker(it, size = 8.sp, color = accent) }
                }
            }
        }
        ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
            val dismiss = { menuAt = null }
            DropdownMenuItem(
                { Text("Start radio", style = body(14.sp)) },
                leadingIcon = { Icon(Icons.Default.Radio, null, Modifier.size(18.dp), tint = Ink.secondary) },
                onClick = { dismiss(); app.core.startSongRadio(song); app.setAutoplayEnabled(true); app.showMessage("Starting radio from ${song.title}") },
            )
            val starred = app.isStarred(song)
            DropdownMenuItem(
                { Text(if (starred) "Remove from favourites" else "Add to favourites", style = body(14.sp)) },
                leadingIcon = { Icon(if (starred) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, Modifier.size(18.dp), tint = Ink.secondary) },
                onClick = { dismiss(); app.toggleStar(song) },
            )
            DropdownMenuItem(
                { Text("Add to playlist", style = body(14.sp)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, Modifier.size(18.dp), tint = Ink.secondary) },
                onClick = { dismiss(); app.playlistTarget = listOf(song) },
            )
            song.albumId?.let { id ->
                DropdownMenuItem(
                    { Text("Go to album", style = body(14.sp)) },
                    leadingIcon = { Icon(Icons.Default.Album, null, Modifier.size(18.dp), tint = Ink.secondary) },
                    onClick = { dismiss(); app.navigate(Screen.Album(id)) },
                )
            }
            if (song.artistId != null || song.artists.isNotEmpty()) {
                DropdownMenuItem(
                    { Text(if (song.artists.distinctBy { it.id }.size > 1) "Go to artists" else "Go to artist", style = body(14.sp)) },
                    leadingIcon = { Icon(Icons.Default.Person, null, Modifier.size(18.dp), tint = Ink.secondary) },
                    onClick = { dismiss(); app.openArtist(song) },
                )
            }
            ShareMenuItems(ShareItem(song), dismiss)
        }
    }
}

@Composable
private fun BarTransport(app: AppState, now: NowPlaying, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        SmallBarButton(Icons.Default.Shuffle, if (now.shuffle) "Shuffle on" else "Shuffle off", if (now.shuffle) accent else Ink.secondary, 16.dp) { app.core.toggleShuffle() }
        SmallBarButton(Icons.Default.SkipPrevious, "Previous", Color.White, 22.dp) { app.core.previous() }
        Box(
            Modifier.size(38.dp).shadow(10.dp, CircleShape, ambientColor = accent.copy(alpha = 0.5f), spotColor = accent.copy(alpha = 0.5f))
                .clip(CircleShape).background(Color.White).tap { app.core.toggle() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(20.dp), tint = Color.Black)
        }
        SmallBarButton(Icons.Default.SkipNext, "Next", Color.White, 22.dp) { app.core.next() }
        val repeat = now.repeat
        SmallBarButton(
            if (repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
            when (repeat) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat one"; else -> "Repeat off" },
            if (repeat != RepeatMode.OFF) accent else Ink.secondary, 16.dp,
        ) { app.core.cycleRepeat() }
    }
}

@Composable
private fun SmallBarButton(icon: ImageVector, description: String, tint: Color, iconSize: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(Modifier.size(26.dp).clip(CircleShape).tap(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(iconSize), tint = tint)
    }
}

@Composable
private fun BarProgress(app: AppState, now: NowPlaying, accent: Color) {
    val position = rememberPosition(now, 250)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val duration = now.durationMs.coerceAtLeast(1)
    val fraction = scrub ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    val time = body(10.sp, FontWeight.Medium, Ink.secondary).copy(fontFeatureSettings = "tnum", textAlign = androidx.compose.ui.text.style.TextAlign.End)
    val active = hovered || scrub != null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(formatTime((fraction * duration).toLong()), Modifier.width(38.dp), style = time, maxLines = 1)
        BoxWithConstraints(
            Modifier.weight(1f).height(14.dp).hoverable(hover)
                .pointerInput(duration) { detectTapGestures { o -> app.core.seekTo((o.x / size.width * duration).toLong()) } }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> scrub = (o.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { scrub?.let { app.core.seekTo((it * duration).toLong()) }; scrub = null },
                        onDragCancel = { scrub = null },
                    ) { change, _ -> scrub = (change.position.x / size.width).coerceIn(0f, 1f) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(if (active) accent else Color.White.copy(alpha = 0.85f)))
            }
            if (active) {
                val x = maxWidth * fraction - 5.5.dp
                Box(Modifier.padding(start = x.coerceAtLeast(0.dp)).size(11.dp).clip(CircleShape).background(Color.White))
            }
        }
        Text(formatTime(now.durationMs), Modifier.width(38.dp), style = time.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Start), maxLines = 1)
    }
}

/** The current lyric line and the next beside an accent bar; opens the lyrics card. */
@Composable
private fun LyricPreview(app: AppState, song: Song, now: NowPlaying, accent: Color, modifier: Modifier) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val open = app.lyricsOpen
    Row(
        modifier.height(56.dp).alpha(if (open) 0.55f else 1f).clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = if (hovered && !open) 0.06f else 0f))
            .hoverable(hover).tap { app.lyricsOpen = !open }
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(2.5.dp, 38.dp).alpha(if (hovered || open) 1f else 0.7f).clip(CircleShape).background(accent))
        BarLyrics(song, now, Modifier.weight(1f).fillMaxHeight()) { app.lyricsOpen = !app.lyricsOpen }
    }
}

@Composable
private fun BarToggle(icon: ImageVector, description: String, on: Boolean, accent: Color, enabled: Boolean = true, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(if (on) accent.copy(alpha = 0.18f) else Color.Transparent)
            .hoverable(hover).tap(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val tint = when {
            on -> accent
            !enabled -> Ink.tertiary
            hovered -> Color.White
            else -> Ink.secondary
        }
        Icon(icon, description, Modifier.size(17.dp), tint = tint)
    }
}

@Composable
private fun BarDevices(app: AppState, accent: Color) {
    var open by remember { mutableStateOf(false) }
    val elsewhere = playingOn() != null
    val casting = app.core.cast.active.collectAsState().value != null
    Box {
        BarToggle(if (casting) Icons.Default.Speaker else Icons.Outlined.Cast, "Play on another device or speaker", elsewhere, accent) {
            open = true
            app.core.cast.refresh()
        }
        DropdownMenu(
            open, { open = false },
            shape = RoundedCornerShape(16.dp), containerColor = Color(0xFF1C1C21),
            border = androidx.compose.foundation.BorderStroke(1.dp, Ink.stroke),
        ) {
            Column(Modifier.width(320.dp).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Kicker("Play on", Modifier.padding(start = 6.dp, bottom = 6.dp), size = 9.sp)
                DeviceList { open = false }
                val outputs = remember(open, app.listAudioDevices) { if (open) app.listAudioDevices?.invoke().orEmpty() else emptyList() }
                if (outputs.size > 1 && app.setAudioOutputDevice != null) {
                    val activeOut by app.core.audioOutputDevice.collectAsState()
                    Kicker("Audio output", Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp), size = 9.sp)
                    outputs.forEach { dev ->
                        val selected = dev.id == activeOut
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
                                .tap {
                                    app.core.setAudioOutputDevice(dev.id)
                                    app.setAudioOutputDevice?.invoke(dev.id)
                                    open = false
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.Speaker, null, Modifier.size(16.dp), tint = if (selected) accent else Ink.secondary)
                            Text(
                                dev.label,
                                Modifier.weight(1f),
                                style = body(13.sp, if (selected) FontWeight.SemiBold else FontWeight.Normal, if (selected) Color.White else Ink.secondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Speaker icon; hovering or clicking shows a vertical slider above the bar. */
@Composable
private fun BarVolume(app: AppState, accent: Color) {
    val np by app.core.nowPlaying.collectAsState()
    val remote = np.remoteDeviceName != null
    val remoteVolume by app.core.remoteVolume.collectAsState()
    val castTarget by app.core.cast.active.collectAsState()
    val casting = !remote && castTarget != null
    val castVolume by app.core.cast.volume.collectAsState()
    val level = when {
        remote -> (remoteVolume ?: 0) / 100f
        casting -> (castVolume ?: 0) / 100f
        else -> app.volume
    }
    val enabled = when {
        remote -> remoteVolume != null
        casting -> castVolume != null
        else -> app.setVolume != null
    }
    fun set(v: Float) {
        val pct = (v.coerceIn(0f, 1f) * 100f).toInt()
        when {
            remote -> app.core.setRemoteVolume(pct)
            casting -> app.core.cast.setVolume(pct)
            else -> app.changeVolume(v)
        }
    }
    val label = when {
        remote && remoteVolume != null -> "${np.remoteDeviceName} volume"
        remote -> "Volume isn't controllable on ${np.remoteDeviceName}"
        casting -> "${castTarget?.name ?: "Speaker"} volume"
        else -> "Volume"
    }

    var hoverIcon by remember { mutableStateOf(false) }
    var hoverPanel by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(false) }
    val shown = remember { MutableTransitionState(false) }
    LaunchedEffect(hoverIcon, hoverPanel, dragging, pinned, enabled) {
        val want = enabled && (hoverIcon || hoverPanel || dragging || pinned)
        // Grace period so the pointer can travel from the icon to the panel.
        if (!want) delay(350)
        shown.targetState = want
    }
    val icon = when {
        level <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
        level < 0.34f -> Icons.AutoMirrored.Filled.VolumeMute
        level < 0.67f -> Icons.AutoMirrored.Filled.VolumeDown
        else -> Icons.AutoMirrored.Filled.VolumeUp
    }
    val iconHover = remember { MutableInteractionSource() }
    val iconHovered by iconHover.collectIsHoveredAsState()
    LaunchedEffect(iconHovered) { hoverIcon = iconHovered; if (!iconHovered) pinned = false }
    Box(Modifier.hoverable(iconHover)) {
        BarToggle(icon, label, (remote && remoteVolume != null) || (casting && castVolume != null), accent, enabled) { pinned = !pinned }
        if (shown.currentState || shown.targetState) {
            val lift = with(LocalDensity.current) { -40.dp.roundToPx() }
            Popup(alignment = Alignment.BottomCenter, offset = IntOffset(0, lift), properties = PopupProperties(focusable = false)) {
                AnimatedVisibility(
                    shown,
                    enter = fadeIn(tween(200)) + scaleIn(tween(200), 0.9f, TransformOrigin(0.5f, 1f)),
                    exit = fadeOut(tween(150)) + scaleOut(tween(150), 0.9f, TransformOrigin(0.5f, 1f)),
                ) {
                    val panelHover = remember { MutableInteractionSource() }
                    val panelHovered by panelHover.collectIsHoveredAsState()
                    LaunchedEffect(panelHovered) { hoverPanel = panelHovered }
                    VolumePanel(level, { dragging = it }, ::set, Modifier.hoverable(panelHover))
                }
            }
        }
    }
}

@Composable
private fun VolumePanel(level: Float, onDragging: (Boolean) -> Unit, onChange: (Float) -> Unit, modifier: Modifier) {
    val track = 110.dp
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.shadow(16.dp, shape).clip(shape).background(Color(0xF01C1A22)).border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("${(level * 100).toInt()}", style = body(10.sp, FontWeight.SemiBold, Color.White.copy(alpha = 0.6f)).copy(fontFeatureSettings = "tnum"))
        Box(
            Modifier.padding(horizontal = 12.dp).size(18.dp, track).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    onDragging(true)
                    onChange(1f - down.position.y / size.height)
                    down.consume()
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull() ?: break
                        if (!c.pressed) break
                        onChange((1f - c.position.y / size.height).coerceIn(0f, 1f))
                        c.consume()
                    }
                    onDragging(false)
                }
            },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(Modifier.width(6.dp).fillMaxHeight().clip(CircleShape).background(Color.White.copy(alpha = 0.14f)))
            Box(Modifier.width(6.dp).height((track * level.coerceIn(0f, 1f)).coerceAtLeast(6.dp)).clip(CircleShape).background(Color.White))
        }
    }
}

// Queue and lyrics

@Composable
private fun WideQueue(modifier: Modifier) {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current ?: return
    val p = rememberNowPalette() ?: Palette.Fallback
    Column(modifier.padding(start = 16.dp, end = 8.dp, top = 18.dp)) {
        Kicker(playingOn()?.let { "Playing on $it" } ?: "Now playing", color = p.accent, size = 9.sp)
        Row(Modifier.padding(top = 10.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(song.coverArt, Modifier.size(64.dp).shadow(6.dp, RoundedCornerShape(4.dp)), corner = 4.dp, serverId = app.core.serverIdOf(song.id))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(song.title, style = display(17.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                song.artist?.let { Text(it, style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        QueuePane(Modifier.weight(1f))
    }
}

/** Full-window Now Playing stage for Windows, Linux, and Android tablets: Player + Full Lyrics + simultaneous Up Next Queue. */
@Composable
private fun WideLyrics(app: AppState, modifier: Modifier) {
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current ?: return
    val p = rememberNowPalette() ?: Palette.Fallback
    val accent by animateColorAsState(p.accent, tween(600))
    var showLyricsCol by remember { mutableStateOf(true) }
    val threeColumns = showLyricsCol && app.queueOpen
    val sid = app.core.serverIdOf(song.id)
    val starred = app.isStarred(song)

    Box(modifier.background(Color(0xF5110E16))) {
        Cover(song.coverArt, Modifier.fillMaxSize().scale(1.6f).blur(90.dp).alpha(0.24f), corner = 0.dp, serverId = sid)
        Column(Modifier.fillMaxSize().padding(horizontal = if (threeColumns) 28.dp else 44.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassCircleButton(Icons.Default.KeyboardArrowDown, "Close now playing", 34.dp) { app.lyricsOpen = false }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val elsewhere = playingOn()
                    Kicker(elsewhere?.let { "Playing on $it" } ?: "Now playing", color = if (elsewhere != null) accent else Ink.secondary, size = 9.sp)
                    song.album?.let { album ->
                        Text(
                            album,
                            Modifier.padding(top = 2.dp).tap(enabled = song.albumId != null) {
                                song.albumId?.let { id -> app.lyricsOpen = false; app.navigate(Screen.Album(id)) }
                            },
                            style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                NowPlayingMoreButton(song, accent, wide = true) { app.lyricsOpen = false }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp, bottom = 12.dp)) {
                val boxW = maxWidth
                val boxH = maxHeight
                val playerWidth = if (threeColumns) (boxW * 0.29f).coerceIn(280.dp, 360.dp) else (boxW * 0.37f).coerceIn(320.dp, 440.dp)
                val coverSize = if (threeColumns) minOf(boxH * 0.34f, playerWidth - 32.dp, 240.dp) else minOf(boxH * 0.42f, playerWidth - 20.dp, 320.dp)
                val soloCoverSize = minOf(boxH * 0.48f, 380.dp)
                val queueWidth = if (threeColumns) (boxW * 0.25f).coerceIn(260.dp, 320.dp) else 330.dp
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(if (threeColumns) 24.dp else 36.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        if (showLyricsCol) Modifier.width(playerWidth).fillMaxHeight() else Modifier.widthIn(max = 440.dp).fillMaxHeight(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Cover(
                            song.coverArt,
                            Modifier.size(if (showLyricsCol) coverSize else soloCoverSize)
                                .shadow(28.dp, RoundedCornerShape(18.dp)),
                            size = 600, corner = 18.dp, serverId = sid,
                        )
                        Spacer(Modifier.height(if (threeColumns) 16.dp else 22.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(song.title, style = display(if (threeColumns) 22.sp else 28.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    song.artist?.let { artist ->
                                        Text(
                                            artist,
                                            Modifier.weight(1f, fill = false).tap(enabled = song.artistId != null || song.artists.isNotEmpty()) {
                                                app.lyricsOpen = false; app.openArtist(song)
                                            },
                                            style = body(14.sp, FontWeight.Medium, Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    audioQualityLabel(song)?.let { quality ->
                                        Text(
                                            quality,
                                            Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.11f)).padding(horizontal = 7.dp, vertical = 2.dp),
                                            style = body(10.sp, FontWeight.SemiBold, Color.White.copy(alpha = 0.72f)), maxLines = 1,
                                        )
                                    }
                                }
                            }
                            Icon(
                                if (starred) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                if (starred) "Remove favourite" else "Favourite",
                                Modifier.size(34.dp).clip(CircleShape).tap { app.toggleStar(song) }.padding(5.dp),
                                tint = if (starred) accent else Color.White.copy(alpha = 0.85f),
                            )
                        }
                        SeekBar(now, Modifier.padding(top = if (threeColumns) 12.dp else 18.dp), waveform = rememberWaveform(song))
                        PlayerTransport(now, p, Modifier.padding(top = if (threeColumns) 6.dp else 12.dp))
                        Row(
                            Modifier.fillMaxWidth().padding(top = if (threeColumns) 10.dp else 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            BarToggle(Icons.Default.AllInclusive, "Autoplay similar songs", app.autoplay, accent) {
                                app.setAutoplayEnabled(!app.autoplay)
                            }
                            BarToggle(Icons.Default.Radio, "Start radio from this song", false, accent) {
                                app.core.startSongRadio(song)
                                app.setAutoplayEnabled(true)
                                app.showMessage("Starting radio from ${song.title}")
                            }
                            SleepTimerButton(accent, wide = true)
                            Spacer(Modifier.weight(1f))
                            BarDevices(app, accent)
                            BarVolume(app, accent)
                        }
                    }

                    if (showLyricsCol) {
                        LyricsPane(Modifier.weight(1f).fillMaxHeight())
                    }

                    if (app.queueOpen) {
                        val queueShape = RoundedCornerShape(20.dp)
                        QueuePane(
                            Modifier.width(queueWidth)
                                .fillMaxHeight()
                                .clip(queueShape)
                                .background(Color(0xF216141B))
                                .border(1.dp, Color.White.copy(alpha = 0.12f), queueShape)
                                .padding(14.dp),
                        )
                    }
                }
            }

            // Anchored bottom-right so toggling Up Next or Lyrics never shifts the buttons.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                BarToggle(Icons.Outlined.FormatQuote, if (showLyricsCol) "Hide lyrics" else "Show lyrics", showLyricsCol, accent) {
                    showLyricsCol = !showLyricsCol
                }
                BarToggle(Icons.AutoMirrored.Outlined.FormatListBulleted, if (app.queueOpen) "Hide up next" else "Show up next", app.queueOpen, accent) {
                    app.queueOpen = !app.queueOpen
                }
            }
        }
    }
}
