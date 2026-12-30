package dev.filippo.groove.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.filippo.groove.downloads.DownloadedCollection

/** Spotify-style download toggle for an album or playlist header; [save] stores it. */
@Composable
fun DownloadButton(id: String, accent: Color, save: () -> Unit) {
    val app = LocalApp.current
    val downloads = app.core.downloads
    var confirm by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    val paused by remember(id) { derivedStateOf { app.downloads.progress[id]?.paused == true } }
    val saved by remember(id) { derivedStateOf { app.downloads.isSaved(id) } }
    val failed by remember(id) { derivedStateOf { (app.downloads.progress[id]?.failed ?: 0) > 0 } }
    val pending by remember(id) { derivedStateOf { app.downloads.progress[id] != null } }
    // Rounded to whole percents so the header doesn't recompose on every chunk.
    val fraction by remember(id) { derivedStateOf { (app.downloads.fraction(id) * 100).toInt() / 100f } }
    val ring by animateFloatAsState(fraction, tween(300))
    val done = saved && !pending
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .background(if (done) accent else Color.Black.copy(alpha = 0.25f))
            .then(if (done) Modifier else Modifier.border(1.dp, Ink.stroke, CircleShape))
            .clickable { if (failed && !paused) downloads.retry() else if (pending) options = true else if (saved) confirm = true else save() },
        contentAlignment = Alignment.Center,
    ) {
        if (pending) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 2.5.dp.toPx()
                val inset = Offset(w / 2, w / 2)
                val box = Size(size.width - w, size.height - w)
                drawArc(Color.White.copy(alpha = 0.15f), 0f, 360f, false, inset, box, style = Stroke(w))
                drawArc(if (paused) Ink.secondary else accent, -90f, 360f * ring, false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        Icon(
            when { paused -> Icons.Default.Pause; failed -> Icons.Default.Refresh; else -> Icons.Default.ArrowDownward },
            when { paused -> "Download paused"; failed -> "Retry download"; pending -> "Downloading"; saved -> "Downloaded"; else -> "Download" },
            Modifier.size(20.dp),
            tint = when { done -> Color.Black; paused -> Color.White; pending -> accent; else -> Color.White },
        )
    }
    if (options) {
        ChoiceDialog(
            if (paused) "Download paused" else "Downloading",
            "Songs downloaded so far stay on this device either way.",
            onDismiss = { options = false },
            Choice(if (paused) "Resume" else "Pause", if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, primary = true) {
                if (paused) downloads.resume(id) else downloads.pause(id)
            },
            Choice("Remove", Icons.Default.Delete) { confirm = true },
        )
    }
    if (confirm) {
        ConfirmDialog("Remove the download?", "You can still stream it while online.", "Remove", onDismiss = { confirm = false }) {
            downloads.remove(id)
        }
    }
}

/** "Downloading 34 of 208" under a collection header while it fetches. */
@Composable
fun DownloadStatus(id: String, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val progress by remember(id) { derivedStateOf { app.downloads.progress[id] } }
    val waiting by remember { derivedStateOf { app.downloads.waitingForWifi } }
    val p = progress ?: return
    Text(
        when {
            p.paused -> "Paused · ${p.done} of ${p.total} downloaded"
            waiting -> "Waiting for Wi-Fi · ${p.done} of ${p.total} downloaded"
            p.failed > 0 -> "${p.failed} couldn't download · tap the button to retry"
            else -> "Downloading ${p.done + 1} of ${p.total}"
        },
        modifier, style = body(13.sp, FontWeight.Medium, Ink.secondary),
    )
}

/** A song's offline status: null if not in any download, -1 waiting, 0–1 receiving, 1 saved. */
@Composable
fun rememberSongDownload(id: String): Float? {
    val app = LocalApp.current
    val value by remember(id) {
        derivedStateOf {
            val d = app.downloads
            when {
                d.hasSong(id) -> 1f
                !d.isPending(id) -> null
                else -> d.songFraction(id).let { if (it < 0) -1f else (it * 20).toInt() / 20f }
            }
        }
    }
    return value
}

/** Small arrow badge before a track's artist: filled when saved, a ring while receiving, faint while waiting. */
@Composable
fun SongDownloadBadge(state: Float, accent: Color) {
    Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
        when {
            state >= 1f -> Box(Modifier.size(14.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.ArrowDownward, "Downloaded", Modifier.size(10.dp), tint = Color.Black)
            }
            state < 0f -> Icon(Icons.Default.ArrowDownward, "Waiting to download", Modifier.size(12.dp), tint = Ink.tertiary)
            else -> {
                val ring by animateFloatAsState(state, tween(300))
                Canvas(Modifier.size(14.dp)) {
                    val w = 1.5.dp.toPx()
                    val inset = Offset(w / 2, w / 2)
                    val box = Size(size.width - w, size.height - w)
                    drawArc(Color.White.copy(alpha = 0.2f), 0f, 360f, false, inset, box, style = Stroke(w))
                    drawArc(accent, -90f, 360f * ring, false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
                }
            }
        }
    }
}

/** Pill shown while offline: what still plays, and a way back online or to the downloads. */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier, compact: Boolean = false) {
    val app = LocalApp.current
    if (!app.offline) return
    val only by app.core.offlineOnly.collectAsState()
    if (compact) {
        Box(
            modifier.size(34.dp).clip(CircleShape).background(Color(0xFF1B1A21)).border(1.dp, Ink.stroke, CircleShape)
                .clickable { if (only) app.core.setOfflineOnly(false) else app.openDownloads() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.CloudOff, if (only) "Offline mode" else "Server unreachable", Modifier.size(16.dp), tint = Ink.secondary)
        }
        return
    }
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Color(0xFF1B1A21)).border(1.dp, Ink.stroke, RoundedCornerShape(50))
            .clickable { if (only) app.core.setOfflineOnly(false) else app.openDownloads() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Default.CloudOff, null, Modifier.size(16.dp), tint = Ink.secondary)
        Text(
            if (only) "Offline mode · only downloads play" else "Can't reach your server · playing downloads",
            Modifier.weight(1f, fill = false), style = body(13.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (only) Text("Go online", style = body(13.sp, FontWeight.SemiBold, Color.White))
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    ChoiceDialog(title, message, onDismiss, Choice("Cancel", null) {}, Choice(action, Icons.Default.Delete, primary = true, onClick = onConfirm))

class Choice(val title: String, val icon: ImageVector?, val primary: Boolean = false, val onClick: () -> Unit)

/** Dialog with a title, an optional line of explanation and pill actions that wrap; each closes it. */
@Composable
fun ChoiceDialog(title: String, message: String, onDismiss: () -> Unit, vararg choices: Choice) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().dialogCard().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = display(24.sp, FontWeight.Black))
            if (message.isNotEmpty()) Text(message, style = body(14.sp, color = Ink.secondary))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                choices.forEach { c ->
                    val click = { onDismiss(); c.onClick() }
                    if (c.primary) AccentButton(c.title, c.icon, onClick = click) else OutlineButton(c.title, c.icon, onClick = click)
                }
            }
        }
    }
}

@Composable
fun DownloadTile(c: DownloadedCollection, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val wide = LocalWide.current
    val progress by remember(c.id) { derivedStateOf { app.downloads.progress[c.id] } }
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var menuAt by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
    val play = { if (c.isAlbum) app.playAlbum(c.id) else app.playPlaylist(c.id) }
    Box(
        modifier
            .then(if (wide) Modifier.hoverable(hover) else Modifier)
            .onRightClickAt { pos -> menuAt = androidx.compose.ui.unit.IntOffset(pos.x.toInt(), pos.y.toInt()) },
    ) {
        Column(
            Modifier.fillMaxWidth().combinedClickable(
                onLongClick = { menuAt = androidx.compose.ui.unit.IntOffset.Zero },
                onClick = { app.navigate(if (c.isAlbum) Screen.Album(c.id) else Screen.Playlist(c.id)) },
            ),
        ) {
            Box {
                Cover(c.coverArt, Modifier.fillMaxWidth(), corner = 10.dp, serverId = app.core.serverIdOf(c.id))
                if (wide && hovered) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp)
                            .clip(CircleShape).background(Color.White).tap(onClick = play),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.PlayArrow, "Play ${c.name}", Modifier.size(18.dp), tint = Color.Black)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(c.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                progress?.let { if (it.paused) "Paused · ${it.done} of ${it.total}" else "Downloading ${it.done} of ${it.total}" } ?: (if (c.isAlbum) c.artist.orEmpty() else "Playlist"),
                style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        ContextMenuAnchor(menuAt, onDismiss = { menuAt = null }) {
            androidx.compose.material3.DropdownMenuItem(
                { Text("Play", style = body(14.sp)) },
                onClick = { menuAt = null; play() },
                leadingIcon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = Ink.secondary) },
            )
            progress?.let { p ->
                androidx.compose.material3.DropdownMenuItem(
                    { Text(if (p.paused) "Resume download" else "Pause download", style = body(14.sp)) },
                    onClick = { menuAt = null; if (p.paused) app.core.downloads.resume(c.id) else app.core.downloads.pause(c.id) },
                    leadingIcon = { Icon(if (p.paused) Icons.Default.PlayArrow else Icons.Default.Pause, null, Modifier.size(18.dp), tint = Ink.secondary) },
                )
            }
            androidx.compose.material3.DropdownMenuItem(
                { Text("Remove download", style = body(14.sp)) },
                onClick = { menuAt = null; app.core.downloads.remove(c.id) },
                leadingIcon = { Icon(Icons.Default.Delete, null, Modifier.size(18.dp), tint = Ink.secondary) },
            )
        }
    }
}
