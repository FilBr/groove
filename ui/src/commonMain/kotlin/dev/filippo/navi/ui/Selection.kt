package dev.filippo.navi.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** Floating bar while tracks are selected: play them or add them to a playlist. */
@Composable
fun SelectionBar(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    AnimatedVisibility(app.selection.isNotEmpty(), modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        Row(
            Modifier.fillMaxWidth().glassCard(radius = 22.dp, tint = Color.Black.copy(alpha = 0.45f), shadow = true).padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircleIconButton(Icons.Default.Close, "Clear selection", size = 36.dp) { app.selection.clear() }
            Text("${app.selection.size} selected", Modifier.weight(1f), style = body(14.sp, FontWeight.SemiBold))
            PillButton("Play", Icons.Default.PlayArrow) {
                app.core.playSongs(app.selection.toList())
                app.selection.clear()
            }
            PillButton("Add to playlist", Icons.AutoMirrored.Filled.PlaylistAdd, filled = true) { app.playlistTarget = app.selection.toList() }
        }
    }
}

/** Picks an existing playlist for [AppState.playlistTarget], or names a new one. */
@Composable
fun PlaylistPicker() {
    val app = LocalApp.current
    val songs = app.playlistTarget ?: return
    val client = LocalClient.current
    val playlists by load(client, app.libraryVersion, cached = { client.cachedPlaylists() }) { client.playlists() }
    val name = remember { TextFieldState() }
    fun done() {
        app.playlistTarget = null
        app.selection.clear()
    }
    Dialog(onDismissRequest = { app.playlistTarget = null }) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().glassCard(radius = 24.dp, tint = Color(0xFF16161B).copy(alpha = 0.96f), shadow = true).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Kicker(if (songs.size == 1) songs[0].title else "${songs.size} tracks")
            Text("Add to playlist", style = display(26.sp, FontWeight.Black))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassField("New playlist", name, Modifier.weight(1f), placeholder = "Name")
                AccentButton("Create", Icons.Default.Add, enabled = name.text.isNotBlank()) {
                    app.makePlaylist(name.text.toString().trim(), songs)
                    done()
                }
            }
            val list = (playlists as? Load.Ok)?.value.orEmpty()
            if (list.isNotEmpty()) {
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(list, key = { it.id }) { p ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).tap { app.addToPlaylist(p.id, p.name, songs); done() }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Cover(p.coverArt, Modifier.size(44.dp), size = 120, corner = 6.dp)
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = body(15.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${p.songCount} tracks", style = body(12.sp, color = Ink.secondary))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Short confirmation shown at the bottom of the window. */
@Composable
fun MessageToast(modifier: Modifier = Modifier) {
    val app = LocalApp.current
    AnimatedVisibility(app.message != null, modifier, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF26262C)).padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(app.message.orEmpty(), style = body(13.sp, FontWeight.Medium))
        }
    }
}
