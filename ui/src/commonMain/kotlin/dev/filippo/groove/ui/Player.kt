package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.TabletMac
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.cast.CastTarget
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.delay

/** Playback position that keeps advancing between state updates while playing. */
@Composable
fun rememberPosition(now: NowPlaying, tickMs: Long = 500): Long {
    var position by remember { mutableLongStateOf(now.positionMs) }
    val visible = LocalApp.current.visible
    val player = LocalApp.current.core.player
    LaunchedEffect(now, visible) {
        val remote = now.remote
        fun current(): Long {
            if (!now.playing) return now.positionMs
            // The player's own clock holds still while buffering, e.g. while a speaker is starting.
            val p = remote?.positionNow() ?: player.positionNow()
            return p.coerceAtMost(now.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        }
        position = current()
        if (!now.playing || !visible) return@LaunchedEffect
        while (true) {
            delay(tickMs)
            position = current()
        }
    }
    return position
}

/** Palette of the playing song's cover. */
@Composable
fun rememberNowPalette(): Palette? {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    return rememberCoverPalette(now.current?.coverArt, app.core.serverIdOf(now.current?.id))
}

/** Floating glass bar above the tabs: cover, title, play/pause, next, and a thin progress line. */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current ?: return
    val p = rememberNowPalette() ?: Palette.Fallback
    val position = rememberPosition(now, 1000)
    val progress = if (now.durationMs > 0) (position.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
    val expressive = LocalExpressive.current
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val corner = if (expressive) 24.dp else 18.dp
    val shape = RoundedCornerShape(corner)
    var dragX by remember { mutableFloatStateOf(0f) }
    var draggingX by remember { mutableStateOf(false) }
    val animX by animateFloatAsState(
        if (draggingX) dragX else 0f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "miniSwipe",
    )

    Box(
        modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = (if (draggingX) dragX else animX).coerceIn(-68f, 68f) }
            .shadow(if (expressive) 12.dp else 18.dp, shape)
            .clip(shape)
            .background(if (expressive) scheme.surfaceContainerHigh else p.background.copy(alpha = 0.92f))
            .then(if (expressive) Modifier else Modifier.border(1.dp, Ink.stroke, shape))
            .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> if (dy < -12) app.playerOpen = true } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { draggingX = true; dragX = 0f },
                    onDragEnd = {
                        if (dragX < -100f) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            app.core.next()
                        } else if (dragX > 100f) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            app.core.previous()
                        }
                        draggingX = false
                        dragX = 0f
                    },
                    onDragCancel = { draggingX = false; dragX = 0f },
                ) { _, dx -> dragX += dx }
            }
            .tap { app.playerOpen = true },
    ) {
        Row(
            Modifier.padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(song.coverArt, Modifier.size(44.dp), size = 120, corner = if (expressive) 12.dp else 8.dp, serverId = app.core.serverIdOf(song.id))
            Column(Modifier.weight(1f)) {
                Text(song.title, style = body(14.sp, FontWeight.SemiBold, if (expressive) scheme.onSurface else Ink.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val elsewhere = playingOn()
                val sub = elsewhere?.let { "Playing on $it" } ?: song.artist.orEmpty()
                val subColor = when {
                    elsewhere != null -> if (expressive) scheme.primary else p.accent
                    expressive -> scheme.onSurfaceVariant
                    else -> Ink.secondary
                }
                Text(sub, style = body(12.sp, color = subColor), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DeviceButton(size = 40.dp)
            if (expressive) {
                ExpressivePlayButton(
                    if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    "Play/pause",
                    playing = now.playing,
                    size = 40.dp,
                ) { app.core.toggle() }
            } else {
                CircleIconButton(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", size = 40.dp) { app.core.toggle() }
            }
            CircleIconButton(Icons.Default.SkipNext, "Next", size = 40.dp) { app.core.next() }
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = if (expressive) 18.dp else 14.dp, vertical = 3.dp)
                .fillMaxWidth()
                .height(if (expressive) 3.dp else 2.dp)
                .clip(CircleShape)
                .background(if (expressive) scheme.surfaceContainerHighest else Color.White.copy(alpha = 0.15f)),
        ) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(CircleShape).background(if (expressive) scheme.primary else Color.White))
        }
    }
}

/** Full-screen now playing: big cover, seek bar and transport, with lyrics and queue pages. */
@Composable
fun NowPlayingScreen(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current
    val p = rememberNowPalette() ?: Palette.Fallback
    if (song == null) {
        LaunchedEffect(Unit) { app.playerOpen = false }
        return
    }
    var dragY by remember { mutableFloatStateOf(0f) }
    var draggingDown by remember { mutableStateOf(false) }
    val smoothDragY by animateFloatAsState(
        if (draggingDown) dragY else 0f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "playerDragY",
    )
    val offsetY = (if (draggingDown) dragY else smoothDragY).coerceAtLeast(0f)
    val swipeDown = Modifier
        .graphicsLayer {
            if (offsetY > 0.5f) {
                translationY = offsetY
                val f = (offsetY / 1800f).coerceIn(0f, 0.10f)
                scaleX = 1f - f
                scaleY = 1f - f
                shape = RoundedCornerShape((28f * (offsetY / 240f).coerceIn(0f, 1f)).dp)
                clip = true
            }
        }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragStart = { draggingDown = true; dragY = 0f },
                onDragEnd = {
                    val dismiss = dragY > 170f
                    draggingDown = false
                    dragY = 0f
                    if (dismiss) app.playerOpen = false
                },
                onDragCancel = { draggingDown = false; dragY = 0f },
            ) { _, dy -> dragY = (dragY + dy).coerceAtLeast(0f) }
        }
    BoxWithConstraints(modifier.fillMaxSize().then(swipeDown)) {
        if (maxWidth > maxHeight && maxHeight < 560.dp) {
            Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                PlayerPages(song, p, Modifier.weight(1f).fillMaxHeight().padding(vertical = 16.dp))
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    PlayerHeader(song, p)
                    Column {
                        PlayerTitle(song, compact = true)
                        SeekBar(now, Modifier.padding(top = 12.dp), waveform = rememberWaveform(song))
                        PlayerTransport(now, p, Modifier.padding(top = 6.dp))
                    }
                    PlayerActions(p, Modifier.padding(bottom = 8.dp))
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
                PlayerHeader(song, p)
                PlayerPages(song, p, Modifier.weight(1f).fillMaxWidth().padding(vertical = 20.dp))
                PlayerTitle(song)
                if (app.prefs.lyricsPreview) LyricsPeek(song, now, Modifier.padding(top = 14.dp))
                SeekBar(now, Modifier.padding(top = 16.dp), waveform = rememberWaveform(song))
                PlayerTransport(now, p, Modifier.padding(top = 14.dp))
                PlayerActions(p, Modifier.padding(top = 10.dp, bottom = 16.dp))
            }
        }
    }
}

@Composable
private fun PlayerHeader(song: Song, p: Palette) {
    val app = LocalApp.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(app.playerPage == PlayerPage.Cover, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "close") { cover ->
            if (cover) CircleIconButton(Icons.Default.KeyboardArrowDown, "Close") { app.playerOpen = false }
            else CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back to cover") { app.playerPage = PlayerPage.Cover }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val elsewhere = playingOn()
            Kicker(elsewhere?.let { "Playing on $it" } ?: "Now playing", color = if (elsewhere != null) p.accent else Ink.secondary)
            Text(
                song.album.orEmpty(),
                Modifier.padding(top = 2.dp).tap(enabled = song.albumId != null) { song.albumId?.let { id -> app.select(Tab.Library); app.navigate(Screen.Album(id)) } },
                style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DeviceButton()
            NowPlayingMoreButton(song, p.accent) { app.playerOpen = false }
        }
    }
}

/** Overflow menu on Now Playing (mobile & desktop): rating, radio, playlist, album/artist links, and Share. */
@Composable
internal fun NowPlayingMoreButton(song: Song, accent: Color, wide: Boolean = false, onNavigateAway: () -> Unit) {
    val app = LocalApp.current
    var open by remember { mutableStateOf(false) }
    Box {
        if (wide) {
            GlassCircleButton(Icons.Default.MoreVert, "More options", 34.dp) { open = true }
        } else {
            CircleIconButton(Icons.Default.MoreVert, "More options") { open = true }
        }
        androidx.compose.material3.DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = Color(0xFF1C1C21),
            border = androidx.compose.foundation.BorderStroke(1.dp, Ink.stroke),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(song.title, style = body(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                RatingStars(app.rating(song.id, song.userRating), accent, Modifier.padding(top = 4.dp)) {
                    app.setRating(song.id, song.userRating, it)
                }
            }
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Start radio", style = body(14.sp)) },
                leadingIcon = { Icon(Icons.Default.Radio, null, Modifier.size(18.dp), tint = Ink.secondary) },
                onClick = { open = false; app.core.startSongRadio(song); app.setAutoplayEnabled(true); app.showMessage("Starting radio from ${song.title}") },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Add to playlist", style = body(14.sp)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, Modifier.size(18.dp), tint = Ink.secondary) },
                onClick = { open = false; app.playlistTarget = listOf(song) },
            )
            song.albumId?.let { id ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text("Go to album", style = body(14.sp)) },
                    leadingIcon = { Icon(Icons.Default.Album, null, Modifier.size(18.dp), tint = Ink.secondary) },
                    onClick = { open = false; onNavigateAway(); app.navigate(Screen.Album(id)) },
                )
            }
            if (song.artistId != null || song.artists.isNotEmpty()) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (song.artists.distinctBy { it.id }.size > 1) "Go to artists" else "Go to artist", style = body(14.sp)) },
                    leadingIcon = { Icon(Icons.Default.Person, null, Modifier.size(18.dp), tint = Ink.secondary) },
                    onClick = { open = false; onNavigateAway(); app.openArtist(song) },
                )
            }
            ShareMenuItems(ShareItem(song)) { open = false }
        }
    }
}

/** Debounces brief buffering pauses on track change so cover scale and morphing Play/Pause don't flicker mid-skip. */
@Composable
private fun rememberVisuallyPlaying(playing: Boolean): Boolean {
    var visual by remember { mutableStateOf(playing) }
    LaunchedEffect(playing) {
        if (playing) {
            visual = true
        } else {
            delay(280)
            visual = false
        }
    }
    return visual
}

/** Cover, lyrics or queue, whichever page is open. */
@Composable
private fun PlayerPages(song: Song, p: Palette, modifier: Modifier) {
    val app = LocalApp.current
    Box(modifier, contentAlignment = Alignment.Center) {
        AnimatedContent(app.playerPage, transitionSpec = { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(120)) }, label = "page") { page ->
            when (page) {
                PlayerPage.Cover -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val expressive = LocalExpressive.current
                    val now by app.core.nowPlaying.collectAsState()
                    val visuallyPlaying = rememberVisuallyPlaying(now.playing)
                    val artScale by animateFloatAsState(
                        if (expressive && !visuallyPlaying) 0.92f else 1f,
                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
                        label = "artScale",
                    )
                    val corner = if (expressive) 26.dp else 16.dp
                    val side = minOf(maxWidth, maxHeight)
                    Cover(
                        song.coverArt,
                        Modifier.size(side)
                            .graphicsLayer { scaleX = artScale; scaleY = artScale }
                            .shadow(if (expressive) 18.dp else 36.dp, RoundedCornerShape(corner), clip = expressive, ambientColor = p.accent, spotColor = Color.Black)
                            .pointerInput(song.id) {
                                var dx = 0f
                                detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                                    if (dx < -120) app.core.next() else if (dx > 120) app.core.previous()
                                }) { _, d -> dx += d }
                            },
                        // Unify on size=600 (matches Album Detail & MediaSession) to prevent Navidrome cover-resize stampedes.
                        size = 600, corner = corner, serverId = app.core.serverIdOf(song.id),
                    )
                }
                PlayerPage.Lyrics -> LyricsPane(Modifier.fillMaxSize())
                PlayerPage.Queue -> QueuePane(Modifier.fillMaxSize())
            }
        }
    }
}

internal fun audioQualityLabel(song: Song): String? {
    val format = song.suffix?.uppercase()?.trim()?.takeIf { it.isNotEmpty() }
    val depth = song.bitDepth?.takeIf { it > 0 }
    val rate = song.samplingRate?.takeIf { it > 0 }
    val bitrate = song.bitRate?.takeIf { it > 0 }
    val parts = buildList {
        if (format != null) add(format)
        if (depth != null && rate != null) {
            val khz = rate / 1000.0
            val khzText = if (khz % 1.0 == 0.0) "${khz.toInt()}" else ((khz * 10).toInt() / 10.0).toString()
            add("$depth-bit/${khzText}kHz")
        } else if (bitrate != null) {
            add("$bitrate kbps")
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun PlayerTitle(song: Song, compact: Boolean = false) {
    val app = LocalApp.current
    val p = rememberNowPalette() ?: Palette.Fallback
    val starred = app.isStarred(song)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                style = display(if (compact) 22.sp else 26.sp, FontWeight.Black),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    song.artist.orEmpty(),
                    Modifier.weight(1f, fill = false).tap(enabled = song.artistId != null || song.artists.isNotEmpty()) { app.openArtist(song, inLibrary = true) },
                    style = body(if (compact) 14.sp else 16.sp, FontWeight.Medium, Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                audioQualityLabel(song)?.let { quality ->
                    Text(
                        quality,
                        Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.11f)).padding(horizontal = 7.dp, vertical = 2.dp),
                        style = body(10.sp, FontWeight.SemiBold, Color.White.copy(alpha = 0.72f)),
                        maxLines = 1,
                    )
                }
            }
        }
        Icon(
            if (starred) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            if (starred) "Remove favourite" else "Favourite",
            Modifier.size(36.dp).clip(CircleShape).tap { app.toggleStar(song) }.padding(6.dp),
            tint = if (starred) p.accent else Color.White.copy(alpha = 0.85f),
        )
    }
}

@Composable
internal fun PlayerTransport(now: NowPlaying, p: Palette, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val expressive = LocalExpressive.current
    val haptics = LocalHapticFeedback.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        ShuffleButton(now, p.accent)
        CircleIconButton(Icons.Default.SkipPrevious, "Previous", size = 52.dp) {
            if (expressive) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            app.core.previous()
        }
        if (expressive) {
            val visuallyPlaying = rememberVisuallyPlaying(now.playing)
            ExpressivePlayButton(
                if (visuallyPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                "Play/pause",
                playing = visuallyPlaying,
                size = 76.dp,
            ) { app.core.toggle() }
        } else {
            PlayCircle(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", size = 72.dp, glow = p.accent) { app.core.toggle() }
        }
        CircleIconButton(Icons.Default.SkipNext, "Next", size = 52.dp) {
            if (expressive) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            app.core.next()
        }
        RepeatButton(now, p.accent)
    }
}

@Composable
private fun PlayerActions(p: Palette, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val current = app.core.nowPlaying.collectAsState().value.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            BarIcon(Icons.Default.AllInclusive, "Autoplay similar", on = app.autoplay, accent = p.accent) {
                app.setAutoplayEnabled(!app.autoplay)
            }
            BarIcon(Icons.Default.Radio, "Start radio from this song", on = false, accent = p.accent, enabled = current != null) {
                current?.let {
                    app.core.startSongRadio(it)
                    app.setAutoplayEnabled(true)
                    app.showMessage("Starting radio from ${it.title}")
                }
            }
            SleepTimerButton(p.accent, wide = false)
        }
        PillButton(
            if (app.playerPage == PlayerPage.Queue) "Back to cover" else "Up next",
            Icons.AutoMirrored.Filled.QueueMusic,
        ) { app.playerPage = if (app.playerPage == PlayerPage.Queue) PlayerPage.Cover else PlayerPage.Queue }
        BarIcon(Icons.Default.Lyrics, "Lyrics", on = app.playerPage == PlayerPage.Lyrics, accent = p.accent) {
            app.playerPage = if (app.playerPage == PlayerPage.Lyrics) PlayerPage.Cover else PlayerPage.Lyrics
        }
    }
}

@Composable
internal fun SleepTimerButton(accent: Color, wide: Boolean = false) {
    val app = LocalApp.current
    val timer by app.core.sleepTimer.collectAsState()
    var open by remember { mutableStateOf(false) }
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box {
        if (timer.active) {
            Row(
                Modifier
                    .height(if (wide) 28.dp else 36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f))
                    .hoverable(hover)
                    .tap { open = true }
                    .padding(horizontal = if (wide) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Default.Bedtime, "Sleep timer: ${timer.label}", Modifier.size(if (wide) 14.dp else 16.dp), tint = accent)
                Text(
                    timer.shortLabel,
                    style = body(if (wide) 11.sp else 12.sp, FontWeight.SemiBold, accent).copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        } else if (wide) {
            Box(
                Modifier.size(28.dp).clip(CircleShape)
                    .hoverable(hover).tap { open = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Bedtime, "Sleep timer", Modifier.size(17.dp), tint = if (hovered) Color.White else Ink.secondary)
            }
        } else {
            BarIcon(Icons.Default.Bedtime, "Sleep timer", on = false, accent = accent) { open = true }
        }
        androidx.compose.material3.DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = Color(0xFF1C1C21),
            border = androidx.compose.foundation.BorderStroke(1.dp, Ink.stroke),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Kicker("Sleep timer", color = if (timer.active) accent else Ink.secondary, size = 9.sp)
                if (timer.active) {
                    Text(timer.label, Modifier.padding(top = 2.dp), style = body(13.sp, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"))
                }
            }
            if (timer.mode == dev.filippo.groove.player.SleepTimerMode.DURATION) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text("+10 minutes", style = body(14.sp)) },
                    onClick = { open = false; app.core.extendSleepTimer(10) },
                )
            }
            dev.filippo.groove.player.SleepTimer.PRESETS_MINUTES.forEach { mins ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text("$mins minutes", style = body(14.sp)) },
                    onClick = {
                        open = false
                        app.core.startSleepTimer(mins)
                        app.showMessage("Sleep timer set for $mins minutes")
                    },
                )
            }
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("End of track", style = body(14.sp)) },
                onClick = {
                    open = false
                    app.core.startSleepTimerEndOfTrack()
                    app.showMessage("Playback will stop at the end of this track")
                },
            )
            if (timer.active) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text("Turn off", style = body(14.sp, color = Color(0xFFF87171))) },
                    onClick = {
                        open = false
                        app.core.cancelSleepTimer()
                        app.showMessage("Sleep timer off")
                    },
                )
            }
        }
    }
}

@Composable
private fun ShuffleButton(now: NowPlaying, accent: Color) {
    val app = LocalApp.current
    BarIcon(Icons.Default.Shuffle, if (now.shuffle) "Shuffle on" else "Shuffle off", on = now.shuffle, accent = accent, enabled = now.current != null) {
        app.core.toggleShuffle()
    }
}

@Composable
private fun RepeatButton(now: NowPlaying, accent: Color) {
    val app = LocalApp.current
    val icon = if (now.repeat == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat
    val label = when (now.repeat) { RepeatMode.ALL -> "Repeat all"; RepeatMode.ONE -> "Repeat one"; else -> "Repeat off" }
    BarIcon(icon, label, on = now.repeat != RepeatMode.OFF, accent = accent, enabled = now.current != null) { app.core.cycleRepeat() }
}

@Composable
internal fun SeekBar(now: NowPlaying, modifier: Modifier = Modifier, waveform: FloatArray? = null) {
    val app = LocalApp.current
    val expressive = LocalExpressive.current
    val position = rememberPosition(now, 250)
    var drag by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val fraction = drag ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    val visuallyPlaying = rememberVisuallyPlaying(now.playing)
    Column(modifier.fillMaxWidth()) {
        // Constant 44dp height so switching between plain/wavy bar and loaded waveform never shifts layout vertically.
        Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
            if (expressive && waveform == null) {
                WavySeekBar(
                    fraction = fraction,
                    playing = visuallyPlaying,
                    dragging = drag != null,
                    onFractionChange = { drag = it },
                    onScrubEnd = { f -> app.core.seekTo((f * duration).toLong()); drag = null },
                    onScrubCancel = { drag = null },
                    onTap = { f -> app.core.seekTo((f * duration).toLong()) },
                )
            } else {
                BoxWithConstraints(
                    Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .pointerInput(duration) {
                            detectTapGestures { o -> app.core.seekTo((o.x / size.width * duration).toLong()) }
                        }
                        .pointerInput(duration) {
                            detectHorizontalDragGestures(
                                onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                                onDragEnd = { drag?.let { app.core.seekTo((it * duration).toLong()) }; drag = null },
                                onDragCancel = { drag = null },
                            ) { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) }
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (waveform != null) {
                        WaveformBars(waveform, fraction, dragging = drag != null)
                    } else {
                        val h = if (drag != null) 6.dp else 4.dp
                        Box(Modifier.fillMaxWidth().height(h).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White))
                        }
                    }
                }
            }
        }
        var showRemaining by remember { mutableStateOf(true) }
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime((fraction * duration).toLong()), style = body(11.sp, FontWeight.Medium, Ink.secondary).copy(fontFeatureSettings = "tnum"))
            Spacer(Modifier.weight(1f))
            Text(
                if (showRemaining) "-" + formatTime(duration - (fraction * duration).toLong()) else formatTime(duration),
                Modifier.tap { showRemaining = !showRemaining },
                style = body(11.sp, FontWeight.Medium, Ink.secondary).copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}

/** The song's loudness for the waveform seek bar, once analysed; null while loading, when off or unavailable. */
@Composable
internal fun rememberWaveform(song: Song): FloatArray? {
    val app = LocalApp.current
    val source = app.waveform
    val on = app.waveformSeekBar
    val wave by produceState<FloatArray?>(null, song.id, on, source) {
        value = null
        if (on && source != null) value = runCatching { source(song) }.getOrNull()
    }
    return wave
}

/** Rounded bars for each slice of the song; played ones white. */
@Composable
private fun WaveformBars(wave: FloatArray, fraction: Float, dragging: Boolean) {
    val expressive = LocalExpressive.current
    val scheme = MaterialTheme.colorScheme
    val playedColor = if (expressive) scheme.primary else Color.White
    val unplayedColor = if (expressive) scheme.onSurface.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.26f)
    val appear = remember(wave) { Animatable(0f) }
    LaunchedEffect(wave) { appear.animateTo(1f, tween(500)) }
    Canvas(Modifier.fillMaxWidth().height(if (dragging) 40.dp else 34.dp)) {
        val bar = 3.dp.toPx()
        val gap = 2.dp.toPx()
        val count = ((size.width + gap) / (bar + gap)).toInt().coerceAtLeast(1)
        val step = (size.width + gap) / count
        for (i in 0 until count) {
            val from = i * wave.size / count
            val to = maxOf(from + 1, (i + 1) * wave.size / count)
            var level = 0f
            for (k in from until minOf(to, wave.size)) level = maxOf(level, wave[k])
            val h = maxOf(bar, size.height * (0.12f + 0.88f * level) * appear.value)
            val played = (i + 0.5f) / count <= fraction
            drawRoundRect(
                if (played) playedColor else unplayedColor,
                topLeft = Offset(i * step, (size.height - h) / 2),
                size = Size(bar, h),
                cornerRadius = CornerRadius(bar / 2),
            )
        }
    }
}

private data class LyricSlide(val songId: String, val index: Int, val current: String?, val next: String?)

/** The line being sung, highlighted, and the next one under the title; tap to open the full lyrics. */
@Composable
private fun LyricsPeek(song: Song, now: NowPlaying, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val client = LocalClient.current
    val lyrics by load(client, song.id, cached = { app.core.cachedLyrics(song) }) { app.core.lyrics(song) }
    val lines = (lyrics as? Load.Ok)?.value?.let { l -> l.lines.filter { it.value.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { l.synced to it } }
    if (app.playerPage != PlayerPage.Cover) return
    // Fixed height reserves space while lyrics load or change length so the cover never jumps on track change.
    Box(modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
        AnimatedVisibility(lines != null, enter = fadeIn(tween(220)), exit = fadeOut(tween(150))) {
            val (synced, list) = lines ?: return@AnimatedVisibility
            val position = rememberPosition(now, 300)
            val active = if (synced) list.indexOfLast { it.start <= position } else -1
            val current = if (synced && active < 0) null else list.getOrNull(active.coerceAtLeast(0))?.value
            val next = list.getOrNull(if (current == null) 0 else active.coerceAtLeast(0) + 1)?.value
            AnimatedContent(
                LyricSlide(song.id, active, current, next),
                Modifier.fillMaxWidth().tap { app.playerPage = PlayerPage.Lyrics },
                transitionSpec = { (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 5 }) togetherWith (fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 5 }) },
                label = "line",
            ) { slide ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(slide.current ?: "♪", style = display(18.sp, FontWeight.Bold), color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    slide.next?.let { Text(it, Modifier.padding(top = 4.dp), style = display(17.sp, FontWeight.Bold), color = Ink.tertiary, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

/** The bar's lyrics preview: the current line and the next, centred, never cut off; tap to open the lyrics. */
@Composable
internal fun BarLyrics(song: Song, now: NowPlaying, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val app = LocalApp.current
    val client = LocalClient.current
    val lyrics by load(client, song.id, cached = { app.core.cachedLyrics(song) }) { app.core.lyrics(song) }
    val l = lyrics
    val list = (l as? Load.Ok)?.value?.lines?.filter { it.value.isNotBlank() }.orEmpty()
    val status = when {
        l is Load.Loading -> "Finding lyrics…"
        l !is Load.Ok || l.value == null -> "No lyrics"
        list.isEmpty() -> "Instrumental"
        else -> null
    }
    if (status != null) {
        Box(modifier.clip(RoundedCornerShape(10.dp)).tap(onClick = onOpen), contentAlignment = Alignment.Center) {
            Text(status, style = body(12.sp, FontWeight.Medium, Color.White.copy(alpha = 0.4f)))
        }
        return
    }
    val synced = (l as Load.Ok).value?.synced == true
    val position = rememberPosition(now, 300)
    val active = if (synced) list.indexOfLast { it.start <= position } else 0
    val current = if (active < 0) "♪" else list.getOrNull(active)?.value ?: "♪"
    val next = if (synced) list.getOrNull(active + 1)?.value else "Open to read the lyrics"
    AnimatedContent(
        LyricSlide(song.id, active, current, next),
        modifier.clip(RoundedCornerShape(10.dp)).tap(onClick = onOpen),
        transitionSpec = { (fadeIn(tween(450)) + slideInVertically(tween(450)) { it / 4 }) togetherWith (fadeOut(tween(300)) + slideOutVertically(tween(450)) { -it / 4 }) },
        contentAlignment = Alignment.Center,
        label = "barLine",
    ) { slide ->
        val currentText = slide.current ?: "♪"
        val nextText = slide.next
        val style = display(15.sp, FontWeight.SemiBold).copy(color = Color.White.copy(alpha = 0.94f), textAlign = TextAlign.Center)
        val nextStyle = style.copy(color = Color.White.copy(alpha = 0.38f))
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val measurer = rememberTextMeasurer()
            val fit = Constraints(maxWidth = constraints.maxWidth)
            val gap = with(LocalDensity.current) { 3.dp.roundToPx() }
            val currentHeight = measurer.measure(currentText, style, constraints = fit).size.height
            val nextHeight = nextText?.let { measurer.measure(it, nextStyle, constraints = fit).size.height }
            // Both lines in full when they fit, else the current one alone, shrunk if it has to be.
            when {
                nextText != null && nextHeight != null && currentHeight + gap + nextHeight <= constraints.maxHeight -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(currentText, style = style)
                    Text(nextText, Modifier.padding(top = 3.dp), style = nextStyle)
                }
                currentHeight <= constraints.maxHeight -> Text(currentText, style = style)
                else -> BasicText(currentText, style = style, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 15.sp))
            }
        }
    }
}

/** Synced lyrics that follow playback, tap a line to seek; plain lyrics just scroll. */
@Composable
fun LyricsPane(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val client = LocalClient.current
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current ?: return
    val lyrics by load(client, song.id, cached = { app.core.cachedLyrics(song) }) { app.core.lyrics(song) }
    val position = rememberPosition(now, 300)
    when (val l = lyrics) {
        Load.Loading -> Box(modifier, contentAlignment = Alignment.Center) { Spinner() }
        is Load.Failed -> EmptyState("No lyrics", modifier = modifier)
        is Load.Ok -> {
            val lines = l.value?.lines.orEmpty().filter { it.value.isNotBlank() }
            if (lines.isEmpty()) {
                Box(modifier, contentAlignment = Alignment.Center) { EmptyState("No lyrics", "This song doesn't have lyrics on the server.") }
                return
            }
            val synced = l.value?.synced == true
            val active = if (synced) lines.indexOfLast { it.start <= position } else -1
            // Opens already on the current line; only later lines scroll.
            val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, active - 2))
            var shown by remember { mutableStateOf(active) }
            LaunchedEffect(active) {
                if (active >= 0 && active != shown) list.animateScrollToItem(maxOf(0, active - 2))
                shown = active
            }
            LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                itemsIndexed(lines) { i, line ->
                    val color = when {
                        !synced -> Ink.primary
                        i == active -> Color.White
                        i < active -> Ink.tertiary
                        else -> Ink.secondary
                    }
                    Text(
                        line.value,
                        Modifier.fillMaxWidth().tap(enabled = synced) { app.core.seekTo(line.start) },
                        style = display(if (synced) 24.sp else 19.sp, FontWeight.Bold), color = color, textAlign = TextAlign.Center,
                    )
                }
                item { Spacer(Modifier.height(120.dp)) }
            }
        }
    }
}

private data class QueueEntry(val queueIndex: Int, val song: Song)

@Composable
fun QueuePane(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    val p = rememberNowPalette() ?: Palette.Fallback
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, now.index))
    val wide = LocalWide.current
    Column(modifier) {
        SectionHeader("Up next", size = 22.sp, trailing = { Text(plural((now.queue.size - now.index - 1).coerceAtLeast(0), "song"), style = body(12.sp, color = Ink.secondary)) })
        // Snapshot (index, song) pairs so LazyColumn's derivedStateOf never indexes a shrunken now.queue with stale indices.
        var order by remember(now.queue, now.index) { mutableStateOf(now.queue.mapIndexed(::QueueEntry)) }
        var dragged by remember { mutableStateOf<Int?>(null) }
        var offset by remember { mutableFloatStateOf(0f) }
        var rowHeight by remember { mutableIntStateOf(1) }
        val haptics = LocalHapticFeedback.current
        LazyColumn(Modifier.padding(top = 10.dp).weight(1f), state = list) {
            itemsIndexed(order, key = { _, entry -> "${entry.queueIndex}-${entry.song.id}" }) { _, entry ->
                val qi = entry.queueIndex
                val song = entry.song
                val reorderable = qi >= now.index
                val removable = qi != now.index
                val active = dragged == qi
                val rowInteraction = remember { MutableInteractionSource() }
                val rowHovered by rowInteraction.collectIsHoveredAsState()
                Box(
                    Modifier
                        .hoverable(rowInteraction)
                        .onSizeChanged { rowHeight = it.height }
                        .zIndex(if (active) 1f else 0f)
                        .then(if (active) Modifier.graphicsLayer { translationY = offset } else Modifier.animateItem())
                        .alpha(if (qi < now.index) 0.45f else 1f),
                ) {
                    TrackRow(
                        song, qi, RowStyle.Artwork, p.accent, { app.core.skipTo(qi) },
                        onRemove = if (!removable) null else ({ app.core.removeFromQueue(qi) }),
                        removeLabel = "Remove from queue",
                        onMoveTop = if (qi > now.index + 1) ({ app.core.moveInQueue(qi, now.index + 1) }) else null,
                        onMoveBottom = if (qi >= now.index && qi < now.queue.lastIndex) ({ app.core.moveInQueue(qi, now.queue.lastIndex) }) else null,
                        swipeRight = null,
                        swipeLeft = if (!removable) null else SwipeAction("Remove from queue", Icons.Default.RemoveCircleOutline, Color(0xFFB3261E)) { app.core.removeFromQueue(qi) },
                        trailing = if (!reorderable && !(wide && removable)) null else ({
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (wide && removable && rowHovered) {
                                    Box(
                                        Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.1f))
                                            .tap { app.core.removeFromQueue(qi) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Default.Close, "Remove from queue", Modifier.size(14.dp), tint = Color.White.copy(alpha = 0.85f))
                                    }
                                }
                                if (reorderable) {
                                    Icon(
                                        Icons.Default.DragHandle, "Drag to reorder",
                                        Modifier.size(40.dp).pointerInput(qi) {
                                            detectDragGestures(
                                                onDragStart = { dragged = qi; offset = 0f; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                                onDragEnd = {
                                                    val to = order.indexOfFirst { it.queueIndex == qi }
                                                    dragged = null
                                                    offset = 0f
                                                    if (to != qi && to >= 0) app.core.moveInQueue(qi, to)
                                                },
                                                onDragCancel = { dragged = null; offset = 0f; order = now.queue.mapIndexed(::QueueEntry) },
                                            ) { change, amount ->
                                                change.consume()
                                                offset += amount.y
                                                val at = order.indexOfFirst { it.queueIndex == qi }
                                                // Swaps with a neighbour once dragged past half of it.
                                                if (offset > rowHeight / 2f && at in 0 until order.lastIndex) {
                                                    order = order.toMutableList().apply { add(at + 1, removeAt(at)) }
                                                    offset -= rowHeight
                                                } else if (offset < -rowHeight / 2f && at > 0) {
                                                    order = order.toMutableList().apply { add(at - 1, removeAt(at)) }
                                                    offset += rowHeight
                                                }
                                            }
                                        }.padding(8.dp),
                                        tint = if (active) p.accent else Ink.secondary,
                                    )
                                }
                            }
                        }),
                    )
                }
            }
        }
    }
}


/** Where this session plays when it's not this device: another device or a speaker. */
@Composable
fun playingOn(): String? {
    val app = LocalApp.current
    val remote = app.core.nowPlaying.collectAsState().value.remoteDeviceName
    val cast by app.core.cast.active.collectAsState()
    return remote ?: cast?.name
}

/** Opens the device and speaker list; lights up while playing elsewhere. */
@Composable
fun DeviceButton(size: androidx.compose.ui.unit.Dp = 40.dp) {
    val app = LocalApp.current
    val p = rememberNowPalette() ?: Palette.Fallback
    var open by remember { mutableStateOf(false) }
    val elsewhere = playingOn() != null
    CircleIconButton(Icons.Default.Devices, "Play on", size = size, tint = if (elsewhere) p.accent else Color.White) {
        open = true
        app.core.cast.refresh()
    }
    if (open) DeviceSheet { open = false }
}

@Composable
private fun DeviceSheet(onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().dialogCard()
                .verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Kicker("Continuity")
            Text("Play on", Modifier.padding(top = 6.dp), style = display(26.sp, FontWeight.Black))
            TitleRule(Modifier.padding(top = 10.dp, bottom = 14.dp))
            DeviceList(onDismiss)
        }
    }
}

/** Other Groove devices and speakers to play on; picking one hands playback over. */
@Composable
fun DeviceList(onDismiss: () -> Unit) {
    val app = LocalApp.current
    val c = app.core.continuity.collectAsState().value
    val devices = c?.devices?.collectAsState()?.value.orEmpty()
    val active = c?.activeDeviceId?.collectAsState()?.value
    val connected = c?.connected?.collectAsState()?.value ?: false
    val localPlaying = app.core.player.state.collectAsState().value.playing
    val speakers by app.core.cast.targets.collectAsState()
    val casting by app.core.cast.active.collectAsState()
    val castVolume by app.core.cast.volume.collectAsState()
    val remoteVolume by app.core.remoteVolume.collectAsState()
    val searching by app.core.cast.searching.collectAsState()
    Column {
        if (c != null && !connected) {
            Text("Can't reach your server right now.", Modifier.padding(bottom = 8.dp), style = body(14.sp, color = Ink.secondary))
        } else if (c != null && devices.size <= 1) {
            Text("Open Groove on another device signed in to this server and it shows up here.", Modifier.padding(bottom = 8.dp), style = body(14.sp, color = Ink.secondary))
        }
        val selfListed = devices.any { it.id == app.core.deviceId }
        if (!selfListed && casting != null) {
            DeviceRow(Icons.Default.PhoneAndroid, "This device", "Bring playback back", active = false, playing = false) { onDismiss(); app.core.cast.stopCasting() }
        }
        devices.sortedByDescending { it.id == app.core.deviceId }.forEach { d ->
            val self = d.id == app.core.deviceId
            val isActive = casting == null && (d.id == active || (active == null && self))
            val kind = when (d.platform) {
                "android" -> "Android"
                "ios" -> "iPhone"
                "ipados" -> "iPad"
                "macos" -> "Mac"
                "windows" -> "Windows"
                "linux" -> "Linux"
                else -> "Computer"
            }
            val status = when {
                self && isActive && localPlaying -> "Playing"
                self -> d.name
                isActive -> "Playing · " + (app.core.nowPlaying.value.remote?.state?.speaker?.let { "on $it" } ?: kind)
                else -> kind
            }
            val icon = when (d.platform) {
                "android" -> Icons.Default.PhoneAndroid
                "ios" -> Icons.Default.PhoneIphone
                "ipados" -> Icons.Default.TabletMac
                else -> Icons.Default.Computer
            }
            DeviceRow(
                icon,
                if (self) "This device" else d.name, status, isActive, playing = isActive && (!self || localPlaying),
            ) { onDismiss(); app.core.playOn(d.id) }
            if (!self && isActive) {
                remoteVolume?.let { vol -> RemoteVolumeSlider(vol) { app.core.setRemoteVolume(it) } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Kicker("Speakers", Modifier.weight(1f))
            Text(
                "Refresh",
                Modifier.clip(CircleShape).tap { app.core.cast.refresh() }.padding(horizontal = 8.dp, vertical = 2.dp),
                style = body(11.sp, FontWeight.SemiBold, Palette.Fallback.accent),
            )
        }
        if (speakers.isEmpty()) {
            Text(if (searching) "Looking for speakers…" else if (app.core.cast.homeAssistant.configured) "No speakers found." else "No speakers found on this network. Set up Home Assistant in Settings → Speakers for Music Assistant speakers.", Modifier.padding(vertical = 8.dp), style = body(14.sp, color = Ink.secondary))
        }
        speakers.forEach { t ->
            val on = t.id == casting?.id
            DeviceRow(Icons.Default.Speaker, t.name, if (on) "Playing" else "Speaker", on, playing = on && localPlaying) {
                onDismiss()
                if (on) app.core.cast.stopCasting() else app.core.cast.castTo(t)
            }
            if (on) castVolume?.let { vol -> RemoteVolumeSlider(vol) { app.core.cast.setVolume(it) } }
        }
    }
}

/** Drag-only volume slider for an active cast speaker or remote Groove device (the phone's volume keys work too). */
@Composable
private fun RemoteVolumeSlider(level: Int, onChange: (Int) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val fraction = drag ?: (level / 100f)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(
            Modifier.weight(1f).height(28.dp).pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = level / 100f },
                    onDragEnd = { drag = null },
                    onDragCancel = { drag = null },
                ) { change, dx ->
                    val next = ((drag ?: 0f) + dx / size.width).coerceIn(0f, 1f)
                    drag = next
                    onChange(kotlin.math.round(next * 100f).toInt())
                    change.consume()
                }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(if (drag != null) 6.dp else 4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White))
            }
        }
        Text("${kotlin.math.round(fraction * 100f).toInt()}", style = body(12.sp, FontWeight.Medium, Ink.secondary))
    }
}

@Composable
private fun DeviceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, status: String, active: Boolean, playing: Boolean, onTap: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (active) Color.White.copy(alpha = 0.1f) else Color.Transparent)
            .tap(onClick = onTap)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = Color.White)
        Column(Modifier.weight(1f)) {
            Text(name, style = body(15.sp, FontWeight.SemiBold))
            Text(status, style = body(12.sp, color = Ink.secondary))
        }
        if (playing) Equalizer(true, Color.White)
    }
}
