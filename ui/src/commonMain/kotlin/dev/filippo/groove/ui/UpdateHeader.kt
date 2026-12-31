package dev.filippo.groove.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.update.UpdateState

@Composable
internal fun UpdateHeader(app: AppState, modifier: Modifier = Modifier) {
    val state = app.updateState
    val visible = app.showUpdateHeader
    val uri = LocalUriHandler.current
    val expressive = LocalExpressive.current
    val accent = if (expressive) MaterialTheme.colorScheme.primary else Palette.Fallback.accent

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
    ) {
        Row(
            modifier
                .fillMaxWidth()
                .glassCard(radius = 16.dp)
                .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.04f))))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val icon = if (state is UpdateState.Ready) Icons.Default.CheckCircle else Icons.Default.SystemUpdateAlt
            val iconTint = if (state is UpdateState.Ready) Color(0xFF4ADE80) else accent
            Icon(icon, null, Modifier.size(18.dp), tint = iconTint)
            when (state) {
                is UpdateState.Available -> {
                    val label = if (state.update.prerelease) {
                        "Groove ${state.update.version} (Pre-release) is available"
                    } else {
                        "Groove ${state.update.version} is available"
                    }
                    Text(
                        label,
                        Modifier.weight(1f),
                        style = body(13.sp, FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val canDownload = state.update.canDownloadInApp && app.updateDownloadDir != null && app.onInstallUpdate != null
                    PillButton(if (canDownload) "Update" else "Download", filled = true) {
                        if (canDownload) app.downloadUpdate(state.update)
                        else runCatching { uri.openUri(state.update.htmlUrl) }
                    }
                    Icon(
                        Icons.Default.Close,
                        "Dismiss update",
                        Modifier.size(18.dp).tap { app.dismissUpdate(state.update.version) },
                        tint = Ink.secondary,
                    )
                }
                is UpdateState.Downloading -> {
                    val pct = if (state.progress >= 0f) " ${(state.progress * 100).toInt()}%" else ""
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Downloading Groove ${state.update.version}…$pct",
                            style = body(13.sp, FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = accent,
                                trackColor = Color.White.copy(alpha = 0.14f),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = accent,
                                trackColor = Color.White.copy(alpha = 0.14f),
                            )
                        }
                    }
                    PillButton("Cancel", filled = false) { app.cancelUpdateDownload() }
                }
                is UpdateState.Ready -> {
                    Text(
                        "Groove ${state.update.version} is ready to install",
                        Modifier.weight(1f),
                        style = body(13.sp, FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    PillButton("Install", filled = true) { app.installUpdate(state.filePath) }
                }
                else -> {}
            }
        }
    }
}
