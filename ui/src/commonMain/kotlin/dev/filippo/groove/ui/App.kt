package dev.filippo.groove.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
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
fun App(app: AppState) {
    MaterialTheme(colorScheme = AppColors) {
        val client by app.core.client.collectAsState()
        val now by app.core.nowPlaying.collectAsState()
        val c = client
        LaunchedEffect(app.tabs) { if (app.tab !in app.tabs && app.tabs.isNotEmpty()) app.select(app.tabs.first()) }
        val density = LocalDensity.current
        val scale = app.prefs.textSize.scale
        CompositionLocalProvider(LocalApp provides app, LocalDensity provides Density(density.density, density.fontScale * scale)) {
            Box(Modifier.fillMaxSize().background(AppColors.background)) {
                if (c == null) {
                    AmbientBackground(Palette.Fallback)
                    LoginScreen(app)
                } else {
                    CompositionLocalProvider(LocalClient provides c) {
                        val nowPalette = rememberCoverPalette(now.current?.coverArt)
                        val haze = rememberHazeState()
                        AmbientBackground(
                            app.pagePalette ?: nowPalette ?: Palette.Fallback,
                            Modifier.hazeSource(haze),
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

@Composable
private fun ScreenContent(app: AppState) {
    val holder = rememberSaveableStateHolder()
    val key = "${app.tab}-${app.stack.size}-${app.screen}"
    AnimatedContent(key, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { k ->
        holder.SaveableStateProvider(k) {
            val screen = app.stack.lastOrNull() ?: return@SaveableStateProvider
            when (screen) {
                is Screen.Root -> when (screen.tab) {
                    Tab.Home -> HomeScreen()
                    Tab.Discover -> DiscoverScreen()
                    Tab.Search -> SearchScreen()
                    Tab.Library -> LibraryScreen()
                    Tab.Settings -> SettingsScreen()
                }
                is Screen.Album -> AlbumScreen(screen.id)
                is Screen.Artist -> ArtistScreen(screen.id)
                is Screen.Playlist -> PlaylistScreen(screen.id)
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
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val chrome = 64.dp + (if (hasSong) 72.dp else 0.dp) + bottom + 16.dp

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(haze, zIndex = 1f)) {
            CompositionLocalProvider(LocalPagePadding provides PaddingValues(top = top, bottom = chrome), LocalBackInset provides if (app.stack.size > 1) 36.dp else 0.dp) {
                ScreenContent(app)
            }
        }
        if (app.stack.size > 1) {
            Box(Modifier.statusBarsPadding().padding(start = 12.dp, top = 6.dp)) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.35f))) {
                    CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            OfflineBanner(Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 10.dp).padding(bottom = 8.dp))
            SelectionBar(Modifier.padding(horizontal = 10.dp).padding(bottom = 8.dp))
            MiniPlayer(Modifier.padding(horizontal = 10.dp).padding(bottom = 8.dp))
            Box(
                Modifier.fillMaxWidth()
                    .hazeBlur(HazeInput.Sources(haze), frosted)
                    .background(Color.Black.copy(alpha = 0.32f))
                    .drawBehind { drawLine(Ink.hairline, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) { BottomTabs(app) }
        }
        AnimatedVisibility(
            app.playerOpen && hasSong,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            Box(Modifier.fillMaxSize()) {
                AmbientBackground(rememberNowPalette() ?: Palette.Fallback, drifting = now.playing && app.visible)
                NowPlayingScreen(Modifier.systemBarsPadding())
            }
        }
    }
}

/** Phone in landscape or a medium-width screen: a frosted rail of tabs on the side, the mini player under the content. */
@Composable
private fun RailLayout(app: AppState, haze: HazeState) {
    val now by app.core.nowPlaying.collectAsState()
    val hasSong = now.current != null
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    val chrome = (if (hasSong) 72.dp else 0.dp) + bottom + 16.dp

    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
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
            Box(Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))) {
                Box(Modifier.fillMaxSize().hazeSource(haze, zIndex = 1f)) {
                    CompositionLocalProvider(LocalPagePadding provides PaddingValues(top = top, bottom = chrome), LocalBackInset provides if (app.stack.size > 1) 36.dp else 0.dp) {
                        ScreenContent(app)
                    }
                }
                if (app.stack.size > 1) {
                    Box(Modifier.padding(start = 12.dp, top = top + 6.dp)) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.35f))) {
                            CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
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
        AnimatedVisibility(
            app.playerOpen && hasSong,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            Box(Modifier.fillMaxSize()) {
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

@Composable
private fun WideLayout(app: AppState) {
    val now by app.core.nowPlaying.collectAsState()
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(210.dp).fillMaxHeight().glassCard(radius = 22.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Kicker("Groove", Modifier.padding(start = 10.dp, top = 8.dp, bottom = 14.dp))
                app.tabs.forEach { t ->
                    val on = app.tab == t
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                            .tap { app.select(t) }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(t.icon, null, Modifier.size(20.dp), tint = if (on) Color.White else Ink.secondary)
                        Text(t.label, style = body(14.sp, if (on) FontWeight.SemiBold else FontWeight.Medium, if (on) Color.White else Ink.secondary))
                    }
                }
                Spacer(Modifier.weight(1f))
                OfflineBanner()
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(LocalPagePadding provides PaddingValues(top = if (app.stack.size > 1) 40.dp else 0.dp, bottom = 24.dp)) {
                    ScreenContent(app)
                }
                SelectionBar(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).padding(16.dp))
                if (app.stack.size > 1) {
                    Box(Modifier.padding(start = 8.dp, top = 4.dp).clip(RoundedCornerShape(50)).border(1.dp, Ink.stroke, RoundedCornerShape(50))) {
                        CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { app.back() }
                    }
                }
            }
            if (app.playerOpen && now.current != null) PlayerSidePanel(Modifier.width(340.dp).fillMaxHeight())
        }
        if (now.current != null) DesktopPlayerBar(Modifier.padding(top = 12.dp))
    }
}
