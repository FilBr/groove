package dev.filippo.groove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Height of [TrayMenu], so the window hosting it can sit right above the tray icon. */
val TrayMenuHeight = 196.dp
val TrayMenuWidth = 280.dp

/** The Windows tray icon's menu in Groove's style: what's playing, transport, Show and Quit. */
@Composable
fun TrayMenu(app: AppState, onShow: () -> Unit, onQuit: () -> Unit) {
    val client by app.core.client.collectAsState()
    val now by app.core.nowPlaying.collectAsState()
    val song = now.current
    val shape = RoundedCornerShape(14.dp)
    MaterialTheme(colorScheme = AppColors) {
        CompositionLocalProvider(LocalApp provides app) {
            Column(
                Modifier.fillMaxSize().clip(shape).background(Color(0xFA1C1A22)).border(1.dp, Color.White.copy(alpha = 0.12f), shape).padding(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val c = client
                    if (song != null && c != null) {
                        CompositionLocalProvider(LocalClient provides c) {
                            Cover(song.coverArt, Modifier.size(44.dp), size = 120, corner = 6.dp, serverId = app.core.serverIdOf(song.id))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(song?.title ?: "Nothing playing", style = body(13.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        song?.artist?.let { Text(it, style = body(11.5.sp, color = Ink.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally),
                ) {
                    TrayTransport(Icons.Default.SkipPrevious, "Previous", song != null) { app.core.previous() }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = if (song != null) 1f else 0.4f))
                            .tap(enabled = song != null) { app.core.toggle() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(20.dp), tint = Color.Black)
                    }
                    TrayTransport(Icons.Default.SkipNext, "Next", song != null) { app.core.next() }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                TrayRow("Open Groove", Icons.Outlined.OpenInNew, onShow)
                TrayRow("Quit Groove", Icons.Default.PowerSettingsNew, onQuit)
            }
        }
    }
}

@Composable
private fun TrayTransport(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = if (hovered && enabled) 0.1f else 0f))
            .hoverable(hover).tap(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(22.dp), tint = if (enabled) Color.White else Ink.tertiary)
    }
}

@Composable
private fun TrayRow(title: String, icon: ImageVector, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = if (hovered) 0.1f else 0f))
            .hoverable(hover).tap(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = Ink.secondary)
        Text(title, style = body(13.sp, FontWeight.Medium))
    }
}
