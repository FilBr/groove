package dev.filippo.navi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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

/** Download / progress / downloaded icon for an album or playlist header; [save] stores it. */
@Composable
fun DownloadButton(id: String, save: () -> Unit) {
    val downloads = LocalApp.current.core.downloads
    val state by downloads.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val progress = state.progress[id]
    when {
        progress != null && progress.failed > 0 -> CircleIconButton(Icons.Default.Refresh, "Retry download") { downloads.retry() }
        progress != null -> Box(contentAlignment = Alignment.Center) {
            CircleIconButton(Icons.Default.Downloading, "Downloading ${progress.done} of ${progress.total}") { confirm = true }
            val fraction = progress.done.toFloat() / progress.total.coerceAtLeast(1)
            Canvas(Modifier.size(40.dp)) {
                val w = 2.5.dp.toPx()
                drawArc(Color.White, -90f, 360f * fraction, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        state.isSaved(id) -> CircleIconButton(Icons.Default.DownloadDone, "Downloaded") { confirm = true }
        else -> CircleIconButton(Icons.Default.Download, "Download") { save() }
    }
    if (confirm) {
        ConfirmDialog("Remove the download?", "You can still stream it while online.", "Remove", onDismiss = { confirm = false }) {
            downloads.remove(id)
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
    val state by app.core.downloads.state.collectAsState()
    val progress = state.progress[c.id]
    Column(Modifier.tap { app.navigate(if (c.isAlbum) Screen.Album(c.id) else Screen.Playlist(c.id)) }) {
        Cover(c.coverArt, Modifier.fillMaxWidth(), corner = 10.dp)
        Spacer(Modifier.height(10.dp))
        Text(c.name, style = display(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            progress?.let { "Downloading ${it.done}/${it.total}" } ?: (if (c.isAlbum) c.artist.orEmpty() else "Playlist"),
            style = body(12.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
