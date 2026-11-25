package dev.filippo.navi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.ArrowDownward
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
import dev.filippo.navi.downloads.DownloadedCollection

/** Spotify-style download toggle for an album or playlist header; [save] stores it. */
@Composable
fun DownloadButton(id: String, accent: Color, save: () -> Unit) {
    val app = LocalApp.current
    val downloads = app.core.downloads
    var confirm by remember { mutableStateOf(false) }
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
            .clickable { if (failed) downloads.retry() else if (saved) confirm = true else save() },
        contentAlignment = Alignment.Center,
    ) {
        if (pending) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 2.5.dp.toPx()
                val inset = Offset(w / 2, w / 2)
                val box = Size(size.width - w, size.height - w)
                drawArc(Color.White.copy(alpha = 0.15f), 0f, 360f, false, inset, box, style = Stroke(w))
                drawArc(accent, -90f, 360f * ring, false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        Icon(
            if (failed) Icons.Default.Refresh else Icons.Default.ArrowDownward,
            when { failed -> "Retry download"; pending -> "Downloading"; saved -> "Downloaded"; else -> "Download" },
            Modifier.size(20.dp),
            tint = when { done -> Color.Black; pending -> accent; else -> Color.White },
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
    val p = progress ?: return
    Text(
        if (p.failed > 0) "${p.failed} couldn't download · tap the button to retry" else "Downloading ${p.done + 1} of ${p.total}",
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

@Composable
fun ConfirmDialog(title: String, message: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().glassCard(radius = 24.dp, tint = Color(0xFF16161B).copy(alpha = 0.96f), shadow = true).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = display(24.sp, FontWeight.Black))
            Text(message, style = body(14.sp, color = Ink.secondary))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("Cancel", null, onClick = onDismiss)
                AccentButton(action, Icons.Default.Delete) { onConfirm(); onDismiss() }
            }
        }
    }
}

fun LazyGridScope.downloadItems(collections: List<DownloadedCollection>) {
    if (collections.isEmpty()) {
        item(span = { GridItemSpan(maxLineSpan) }) { EmptyState("No downloads yet", "Use the download button on an album or playlist to listen without a connection.") }
    }
    items(collections, key = { it.id }) { DownloadTile(it) }
}

@Composable
private fun DownloadTile(c: DownloadedCollection) {
    val app = LocalApp.current
    val progress by remember(c.id) { derivedStateOf { app.downloads.progress[c.id] } }
    Column(Modifier.tap { app.navigate(if (c.isAlbum) Screen.Album(c.id) else Screen.Playlist(c.id)) }) {
        Cover(c.coverArt, Modifier.fillMaxWidth(), corner = 10.dp)
        Spacer(Modifier.height(10.dp))
        Text(c.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            progress?.let { "Downloading ${it.done} of ${it.total}" } ?: (if (c.isAlbum) c.artist.orEmpty() else "Playlist"),
            style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
