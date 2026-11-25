package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.filippo.groove.cast.CastTarget
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.NowPlaying
import dev.filippo.groove.subsonic.Song
import dev.filippo.groove.player.RepeatMode
import kotlinx.coroutines.delay
import kotlin.time.TimeSource

/** Playback position that keeps advancing between state updates while playing. */
@Composable
fun rememberPosition(now: NowPlaying, tickMs: Long = 500): Long {
    var position by remember { mutableLongStateOf(now.positionMs) }
    val visible = LocalApp.current.visible
    val since = remember(now) { TimeSource.Monotonic.markNow() }
    LaunchedEffect(now, visible) {
        val remote = now.remote
        fun current(): Long {
            if (!now.playing) return now.positionMs
            val p = remote?.positionNow() ?: (now.positionMs + since.elapsedNow().inWholeMilliseconds)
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
    return rememberCoverPalette(now.current?.coverArt)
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

    Box(
        modifier
            .fillMaxWidth()
            .shadow(18.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(p.background.copy(alpha = 0.92f))
            .border(1.dp, Ink.stroke, RoundedCornerShape(18.dp))
            .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> if (dy < -12) app.playerOpen = true } }
            .tap { app.playerOpen = true },
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(song.coverArt, Modifier.size(44.dp), size = 120, corner = 8.dp)
            Column(Modifier.weight(1f)) {
                Text(song.title, style = body(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val elsewhere = playingOn()
                val sub = elsewhere?.let { "Playing on $it" } ?: song.artist.orEmpty()
                Text(sub, style = body(12.sp, color = if (elsewhere != null) p.accent else Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DeviceButton(size = 40.dp)
            CircleIconButton(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", size = 40.dp) { app.core.toggle() }
            CircleIconButton(Icons.Default.SkipNext, "Next", size = 40.dp) { app.core.next() }
        }
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp, vertical = 3.dp).fillMaxWidth().height(2.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color.White))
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
    var dragTotal by remember { mutableStateOf(0f) }
    val swipeDown = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = { dragTotal = 0f },
            onDragEnd = { if (dragTotal > 160) app.playerOpen = false },
        ) { _, dy -> dragTotal += dy }
    }
    BoxWithConstraints(modifier.fillMaxSize().then(swipeDown)) {
        if (maxWidth > maxHeight && maxHeight < 560.dp) {
            Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                PlayerPages(song, p, Modifier.weight(1f).fillMaxHeight().padding(vertical = 16.dp))
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    PlayerHeader(song, p)
                    Column {
                        PlayerTitle(song, compact = true)
                        SeekBar(now, Modifier.padding(top = 12.dp))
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
                SeekBar(now, Modifier.padding(top = 20.dp))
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
        CircleIconButton(Icons.Default.KeyboardArrowDown, "Close") { app.playerOpen = false }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val elsewhere = playingOn()
            Kicker(elsewhere?.let { "Playing on $it" } ?: "Now playing", color = if (elsewhere != null) p.accent else Ink.secondary)
            song.album?.let { Text(it, Modifier.padding(top = 2.dp), style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        DeviceButton()
    }
}

/** Cover, lyrics or queue, whichever page is open. */
@Composable
private fun PlayerPages(song: Song, p: Palette, modifier: Modifier) {
    val app = LocalApp.current
    Box(modifier, contentAlignment = Alignment.Center) {
        AnimatedContent(app.playerPage, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "page") { page ->
            when (page) {
                PlayerPage.Cover -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val side = minOf(maxWidth, maxHeight)
                    Cover(
                        song.coverArt,
                        Modifier.size(side)
                            .shadow(36.dp, RoundedCornerShape(16.dp), ambientColor = p.accent, spotColor = Color.Black)
                            .pointerInput(song.id) {
                                var dx = 0f
                                detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                                    if (dx < -120) app.core.next() else if (dx > 120) app.core.previous()
                                }) { _, d -> dx += d }
                            },
                        size = 900, corner = 16.dp,
                    )
                }
                PlayerPage.Lyrics -> LyricsPane(Modifier.fillMaxSize())
                PlayerPage.Queue -> QueuePane(Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun PlayerTitle(song: Song, compact: Boolean = false) {
    val app = LocalApp.current
    Text(song.title, style = display(if (compact) 22.sp else 26.sp, FontWeight.Black), maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
    Text(
        song.artist.orEmpty(),
        Modifier.padding(top = 4.dp).tap(enabled = song.artistId != null) { song.artistId?.let { app.select(Tab.Library); app.navigate(Screen.Artist(it)) } },
        style = body(if (compact) 14.sp else 16.sp, FontWeight.Medium, Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PlayerTransport(now: NowPlaying, p: Palette, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        ShuffleButton(now, p.accent)
        CircleIconButton(Icons.Default.SkipPrevious, "Previous", size = 52.dp) { app.core.previous() }
        PlayCircle(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", size = 72.dp, glow = p.accent) { app.core.toggle() }
        CircleIconButton(Icons.Default.SkipNext, "Next", size = 52.dp) { app.core.next() }
        RepeatButton(now, p.accent)
    }
}

@Composable
private fun PlayerActions(p: Palette, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        var autoplay by remember { mutableStateOf(app.core.autoplay) }
        BarIcon(Icons.Default.AllInclusive, "Autoplay similar", on = autoplay, accent = p.accent) { autoplay = !autoplay; app.core.autoplay = autoplay }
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
private fun SeekBar(now: NowPlaying, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val position = rememberPosition(now, 250)
    var drag by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val fraction = drag ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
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
            val h = if (drag != null) 6.dp else 4.dp
            Box(Modifier.fillMaxWidth().height(h).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime((fraction * duration).toLong()), style = body(11.sp, FontWeight.Medium, Ink.secondary))
            Spacer(Modifier.weight(1f))
            Text("-" + formatTime(duration - (fraction * duration).toLong()), style = body(11.sp, FontWeight.Medium, Ink.secondary))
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
    val lyrics by load(client, song.id) { client.lyrics(song) }
    val position = rememberPosition(now, 300)
    val list = rememberLazyListState()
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
            LaunchedEffect(active) { if (active >= 0) list.animateScrollToItem(maxOf(0, active - 2)) }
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
                        style = display(if (synced) 24.sp else 19.sp, FontWeight.Bold), color = color,
                    )
                }
                item { Spacer(Modifier.height(120.dp)) }
            }
        }
    }
}

@Composable
fun QueuePane(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    val p = rememberNowPalette() ?: Palette.Fallback
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, now.index))
    Column(modifier) {
        SectionHeader("Up next", size = 22.sp, trailing = { Text(plural(now.queue.size - now.index - 1, "song"), style = body(12.sp, color = Ink.secondary)) })
        LazyColumn(Modifier.padding(top = 10.dp).weight(1f), state = list) {
            itemsIndexed(now.queue, key = { i, s -> "$i-${s.id}" }) { i, song ->
                Box(Modifier.alpha(if (i < now.index) 0.45f else 1f)) {
                    TrackRow(song, i, RowStyle.Artwork, p.accent, { app.core.skipTo(i) })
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
    val app = LocalApp.current
    val c = app.core.continuity.collectAsState().value
    val devices = c?.devices?.collectAsState()?.value.orEmpty()
    val active = c?.activeDeviceId?.collectAsState()?.value
    val connected = c?.connected?.collectAsState()?.value ?: false
    val localPlaying = app.core.player.state.collectAsState().value.playing
    val speakers by app.core.cast.targets.collectAsState()
    val casting by app.core.cast.active.collectAsState()
    val searching by app.core.cast.searching.collectAsState()
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().dialogCard()
                .verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Kicker("Continuity")
            Text("Play on", Modifier.padding(top = 6.dp), style = display(26.sp, FontWeight.Black))
            TitleRule(Modifier.padding(top = 10.dp, bottom = 14.dp))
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
                val kind = when (d.platform) { "android" -> "Android"; "macos" -> "Mac"; "windows" -> "Windows"; else -> "Computer" }
                val status = when {
                    self && isActive && localPlaying -> "Playing"
                    self -> d.name
                    isActive -> "Playing · " + (app.core.nowPlaying.value.remote?.state?.speaker?.let { "on $it" } ?: kind)
                    else -> kind
                }
                DeviceRow(
                    if (d.platform == "android") Icons.Default.PhoneAndroid else Icons.Default.Computer,
                    if (self) "This device" else d.name, status, isActive, playing = isActive && (!self || localPlaying),
                ) { onDismiss(); app.core.playOn(d.id) }
            }
            Kicker("Speakers", Modifier.padding(top = 18.dp, bottom = 6.dp))
            if (speakers.isEmpty()) {
                Text(if (searching) "Looking for speakers…" else if (app.core.cast.homeAssistant.configured) "No speakers found." else "No speakers found on this network. Set up Home Assistant in Settings → Speakers for Music Assistant speakers.", Modifier.padding(vertical = 8.dp), style = body(14.sp, color = Ink.secondary))
            }
            speakers.forEach { t ->
                val on = t.id == casting?.id
                DeviceRow(Icons.Default.Speaker, t.name, if (on) "Playing" else "Speaker", on, playing = on && localPlaying) {
                    onDismiss()
                    if (on) app.core.cast.stopCasting() else app.core.cast.castTo(t)
                }
                if (on) SpeakerVolume()
            }
        }
    }
}

/** Drag-only volume slider for the speaker being cast to (the phone's volume keys work too). */
@Composable
private fun SpeakerVolume() {
    val app = LocalApp.current
    val volume by app.core.cast.volume.collectAsState()
    val level = volume ?: return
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
                    app.core.cast.setVolume((next * 100).toInt())
                    change.consume()
                }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(if (drag != null) 6.dp else 4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White))
            }
        }
        Text("${(fraction * 100).toInt()}", style = body(12.sp, FontWeight.Medium, Ink.secondary))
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

/** Desktop side panel version of the now-playing extras. */
@Composable
fun PlayerSidePanel(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    Column(modifier.glassCard(radius = 22.dp).padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip("Lyrics", app.playerPage != PlayerPage.Queue) { app.playerPage = PlayerPage.Lyrics }
            FilterChip("Queue", app.playerPage == PlayerPage.Queue) { app.playerPage = PlayerPage.Queue }
        }
        Spacer(Modifier.height(14.dp))
        if (app.playerPage == PlayerPage.Queue) QueuePane(Modifier.weight(1f)) else LyricsPane(Modifier.weight(1f))
    }
}

/** Wide-layout bottom bar: track, transport with seek bar, and extras. */
@Composable
fun DesktopPlayerBar(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current ?: return
    val p = rememberNowPalette() ?: Palette.Fallback
    Row(
        modifier.fillMaxWidth().glassCard(radius = 22.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(song.coverArt, Modifier.size(52.dp), size = 160, corner = 8.dp)
            Column {
                Text(song.title, style = body(14.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(playingOn()?.let { "Playing on $it" } ?: song.artist.orEmpty(), style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShuffleButton(now, p.accent)
                CircleIconButton(Icons.Default.SkipPrevious, "Previous") { app.core.previous() }
                PlayCircle(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", glow = p.accent) { app.core.toggle() }
                CircleIconButton(Icons.Default.SkipNext, "Next") { app.core.next() }
                RepeatButton(now, p.accent)
            }
            SeekBar(now)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            var autoplay by remember { mutableStateOf(app.core.autoplay) }
            BarIcon(Icons.Default.AllInclusive, "Autoplay similar", on = autoplay, accent = p.accent) { autoplay = !autoplay; app.core.autoplay = autoplay }
            BarIcon(Icons.Default.Lyrics, "Lyrics and queue", on = app.playerOpen, accent = p.accent) { app.playerOpen = !app.playerOpen }
            DeviceButton()
        }
    }
}
