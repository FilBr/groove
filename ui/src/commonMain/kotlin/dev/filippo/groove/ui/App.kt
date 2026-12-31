package dev.filippo.groove.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

private val frosted = HazeBlurStyle { blurRadius(28.dp); noiseFactor(0.08f) }

private val Tab.icon: ImageVector
    get() = when (this) {
        Tab.Home -> Icons.Default.Home
        Tab.Discover -> Icons.Default.AutoAwesome
        Tab.Search -> Icons.Default.Search
        Tab.Library -> Icons.Default.LibraryMusic
        Tab.Settings -> Icons.Default.Settings
    }

@Composable
fun App(app: AppState, predictiveBackProgress: Float = 0f, expressiveOverride: Boolean? = null) {
    val client by app.core.client.collectAsState()
    val now by app.core.nowPlaying.collectAsState()
    val expressive = expressiveOverride ?: (isAndroidPlatform() && app.prefs.materialExpressive)
    val c = client
    val platformContext = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(app, platformContext) {
        app.onClearCoilCache = {
            val loader = coil3.SingletonImageLoader.get(platformContext)
            loader.memoryCache?.clear()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { loader.diskCache?.clear() }
            }
        }
    }
    LaunchedEffect(app.tabs) { if (app.tab !in app.tabs && app.tabs.isNotEmpty()) app.select(app.tabs.first()) }
    CompositionLocalProvider(
        LocalApp provides app,
        LocalExpressive provides expressive,
        LocalPredictiveBackProgress provides predictiveBackProgress,
    ) {
        if (c == null) {
            val scheme = if (expressive) rememberExpressiveColorScheme(Palette.Fallback, app.prefs.dynamicColor) else AppColors
            MaterialTheme(colorScheme = scheme) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AmbientBackground(Palette.Fallback)
                    LoginScreen(app)
                }
            }
        } else {
            CompositionLocalProvider(LocalClient provides c) {
                val nowPalette = rememberCoverPalette(now.current?.coverArt, app.core.serverIdOf(now.current?.id))
                val activePalette = app.pagePalette ?: nowPalette ?: Palette.Fallback
                val scheme = if (expressive) rememberExpressiveColorScheme(activePalette, app.prefs.dynamicColor) else AppColors
                MaterialTheme(colorScheme = scheme) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        if (!app.setupDone) {
                            AmbientBackground(Palette.Fallback)
                            SetupScreen(app)
                        } else {
                            val haze = rememberHazeState()
                            AmbientBackground(
                                activePalette,
                                if (expressive) Modifier else Modifier.hazeSource(haze),
                                // Still while paused or covered by the player: every step re-blurs the frosted bars.
                                drifting = now.playing && !app.playerOpen && app.visible,
                            )
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                when {
                                    // A phone on its side: too short for the wide layout's player bar and side panel.
                                    maxWidth > maxHeight && maxHeight < 560.dp -> RailLayout(app, haze)
                                    maxWidth >= 840.dp -> WideLayout(app)
                                    // Small tablets, unfolded foldables and split screen.
                                    maxWidth >= 600.dp -> RailLayout(app, haze)
                                    else -> PhoneLayout(app, haze)
                                }
                                MessageToast(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp))
                            }
                            PlaylistPicker()
                            ArtistPicker()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScreenContent(app: AppState) {
    val holder = rememberSaveableStateHolder()
    val expressive = LocalExpressive.current
    val stateKey = Triple(app.tab, app.stack.size, app.screen)
    AnimatedContent(
        stateKey,
        transitionSpec = {
            if (!expressive || initialState.first != targetState.first) {
                fadeIn(tween(160)) togetherWith fadeOut(tween(110))
            } else if (targetState.second > initialState.second) {
                (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 12 }) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { -it / 18 })
            } else {
                (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 18 }) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { it / 12 })
            }
        },
        label = "screen",
    ) { (tab, depth, screen) ->
        holder.SaveableStateProvider("$tab-$depth-$screen") {
            when (screen) {
                is Screen.Root -> when (screen.tab) {
                    Tab.Home -> HomeScreen()
                    Tab.Discover -> DiscoverScreen()
                    Tab.Search -> SearchScreen()
                    Tab.Library -> LibraryScreen()
                    Tab.Settings -> if (LocalWide.current) WideSettingsScreen() else SettingsScreen()
                }
                is Screen.Album -> AlbumScreen(screen.id)
                is Screen.Artist -> ArtistScreen(screen.id)
                is Screen.Playlist -> PlaylistScreen(screen.id)
                is Screen.Genre -> GenreScreen(screen.name)
                is Screen.Decade -> DecadeScreen(screen.decade)
                is Screen.Shelf -> ShelfScreen(screen.type, screen.title)
                is Screen.SettingsPage -> SettingsPageScreen(screen.section)
                is Screen.RemoteAlbum -> RemoteAlbumScreen(screen.album)
                is Screen.RemoteArtist -> RemoteArtistScreen(screen.artist)
                is Screen.DiscoverMix -> DiscoverMixScreen(screen.key)
                is Screen.DiscoverPlaylist -> DiscoverPlaylistScreen(screen.playlist)
            }
        }
    }
}

@Composable
private fun PhoneLayout(app: AppState, haze: HazeState) {
    val now by app.core.nowPlaying.collectAsState()
    val hasSong = now.current != null
    val expressive = LocalExpressive.current
    val backProgress = LocalPredictiveBackProgress.current
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navHeight = if (expressive) 84.dp else 64.dp
    val chrome = navHeight + (if (hasSong) 74.dp else 0.dp) + bottom + 16.dp
    val screenBack = if (!app.playerOpen && app.stack.size > 1) backProgress else 0f
    val showUpdate = app.showUpdateHeader

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            UpdateHeader(app, Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    Modifier.fillMaxSize()
                        .then(if (expressive) Modifier else Modifier.hazeSource(haze, zIndex = 1f))
                        .graphicsLayer {
                            if (screenBack > 0f) {
                                val s = 1f - 0.06f * screenBack
                                scaleX = s
                                scaleY = s
                                translationX = 28.dp.toPx() * screenBack
                                shape = RoundedCornerShape(24.dp * screenBack)
                                clip = true
                            }
                        },
                ) {
                    CompositionLocalProvider(LocalPagePadding provides PaddingValues(top = if (showUpdate) 0.dp else top, bottom = chrome), LocalBackInset provides if (app.stack.size > 1) 36.dp else 0.dp) {
                        ScreenContent(app)
                    }
                }
                if (app.stack.size > 1) {
                    Box((if (showUpdate) Modifier else Modifier.statusBarsPadding()).padding(start = 12.dp, top = 6.dp)) {
                        if (expressive) {
                            CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
                        } else {
                            Box(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.35f))) {
                                CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
                            }
                        }
                    }
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                    OfflineBanner(Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 10.dp).padding(bottom = 8.dp))
                    SelectionBar(Modifier.padding(horizontal = 10.dp).padding(bottom = 8.dp))
                    MiniPlayer(Modifier.padding(horizontal = if (expressive) 14.dp else 10.dp).padding(bottom = if (expressive) 2.dp else 8.dp))
                    if (expressive) {
                        ExpressiveFloatingNavBar(app)
                    } else {
                        Box(
                            Modifier.fillMaxWidth()
                                .hazeBlur(HazeInput.Sources(haze), frosted)
                                .background(Color.Black.copy(alpha = 0.32f))
                                .drawBehind { drawLine(Ink.hairline, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                                .navigationBarsPadding()
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) { BottomTabs(app) }
                    }
                }
            }
        }
        AnimatedVisibility(
            app.playerOpen && hasSong,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val playerBack = if (app.playerOpen) backProgress else 0f
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    if (playerBack > 0f) {
                        val s = 1f - 0.10f * playerBack
                        scaleX = s
                        scaleY = s
                        translationY = 120.dp.toPx() * playerBack
                        shape = RoundedCornerShape(28.dp * playerBack)
                        clip = true
                    }
                },
            ) {
                AmbientBackground(rememberNowPalette() ?: Palette.Fallback, drifting = now.playing && app.visible)
                NowPlayingScreen(Modifier.systemBarsPadding())
            }
        }
    }
}

/** Phone in landscape or a medium-width screen: a frosted rail (or M3 NavigationRail) on the side, mini player under content. */
@Composable
private fun RailLayout(app: AppState, haze: HazeState) {
    val now by app.core.nowPlaying.collectAsState()
    val hasSong = now.current != null
    val expressive = LocalExpressive.current
    val backProgress = LocalPredictiveBackProgress.current
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    val chrome = (if (hasSong) 74.dp else 0.dp) + bottom + 16.dp

    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            if (expressive) {
                ExpressiveNavRail(app)
            } else {
                Column(
                    Modifier.fillMaxHeight()
                        .hazeBlur(HazeInput.Sources(haze), frosted)
                        .background(Color.Black.copy(alpha = 0.32f))
                        .drawBehind { drawLine(Ink.hairline, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx()) }
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                        .width(76.dp)
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    app.tabs.forEach { t ->
                        val on = app.tab == t
                        Column(
                            Modifier.width(64.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                                .tap { app.select(t) }.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(t.icon, t.label, Modifier.size(22.dp), tint = if (on) Color.White else Ink.tertiary)
                            Text(t.label, Modifier.padding(top = 2.dp), style = body(10.sp, if (on) FontWeight.SemiBold else FontWeight.Medium, if (on) Color.White else Ink.tertiary), maxLines = 1)
                        }
                    }
                }
            }
            val showUpdate = app.showUpdateHeader
            Column(Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))) {
                UpdateHeader(app, Modifier.padding(start = 12.dp, end = 12.dp, top = top + 6.dp, bottom = 6.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val screenBack = if (!app.playerOpen && app.stack.size > 1) backProgress else 0f
                    Box(
                        Modifier.fillMaxSize()
                            .then(if (expressive) Modifier else Modifier.hazeSource(haze, zIndex = 1f))
                            .graphicsLayer {
                                if (screenBack > 0f) {
                                    val s = 1f - 0.06f * screenBack
                                    scaleX = s
                                    scaleY = s
                                    translationX = 28.dp.toPx() * screenBack
                                    shape = RoundedCornerShape(24.dp * screenBack)
                                    clip = true
                                }
                            },
                    ) {
                        CompositionLocalProvider(LocalPagePadding provides PaddingValues(top = if (showUpdate) 0.dp else top, bottom = chrome), LocalBackInset provides if (app.stack.size > 1) 36.dp else 0.dp) {
                            ScreenContent(app)
                        }
                    }
                    if (app.stack.size > 1) {
                        Box(Modifier.padding(start = 12.dp, top = (if (showUpdate) 0.dp else top) + 6.dp)) {
                            if (expressive) {
                                CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
                            } else {
                                Box(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.35f))) {
                                    CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
                                }
                            }
                        }
                    }
                    Column(
                        Modifier.align(Alignment.BottomCenter).widthIn(max = 620.dp).fillMaxWidth()
                            .padding(horizontal = 10.dp).padding(bottom = bottom + 8.dp),
                    ) {
                        OfflineBanner(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp))
                        SelectionBar(Modifier.padding(bottom = 8.dp))
                        MiniPlayer()
                    }
                }
            }
        }
        AnimatedVisibility(
            app.playerOpen && hasSong,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val playerBack = if (app.playerOpen) backProgress else 0f
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    if (playerBack > 0f) {
                        val s = 1f - 0.10f * playerBack
                        scaleX = s
                        scaleY = s
                        translationY = 120.dp.toPx() * playerBack
                        shape = RoundedCornerShape(28.dp * playerBack)
                        clip = true
                    }
                },
            ) {
                AmbientBackground(rememberNowPalette() ?: Palette.Fallback, drifting = now.playing && app.visible)
                NowPlayingScreen(Modifier.safeDrawingPadding())
            }
        }
    }
}

@Composable
private fun BottomTabs(app: AppState) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceAround) {
        app.tabs.forEach { t ->
            val on = app.tab == t
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).tap { app.select(t) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(t.icon, t.label, Modifier.size(24.dp), tint = if (on) Color.White else Ink.tertiary)
                Text(t.label, Modifier.padding(top = 3.dp), style = body(11.sp, if (on) FontWeight.SemiBold else FontWeight.Medium, if (on) Color.White else Ink.tertiary))
            }
        }
    }
}
