package dev.filippo.groove.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.filippo.groove.subsonic.Song
import kotlinx.coroutines.launch

/** A song or album to share, by name (plus ISRC when the library knows it). */
data class ShareItem(val title: String, val artist: String, val isrc: String? = null, val album: Boolean = false) {
    constructor(song: Song) : this(song.title, song.artist.orEmpty(), song.isrc.firstOrNull())
}

/** Hands a link to the system share sheet; returns false when the platform copied it instead. */
@Composable
expect fun rememberLinkSharer(): (subject: String, link: String) -> Boolean

/** "Open in YouTube Music", for songs and albums not in the library. */
@Composable
fun OpenInYouTubeMusicItem(item: ShareItem, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val uri = LocalUriHandler.current
    DropdownMenuItem(
        { Text("Open in YouTube Music", style = body(14.sp)) },
        onClick = { onDismiss(); runCatching { uri.openUri(app.core.searchLinks(item.title, item.artist).youtubeMusic) } },
        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp), tint = Ink.secondary) },
    )
}

/** "Share", expanding in place to song.link / Spotify / YouTube Music. */
@Composable
fun ShareMenuItems(item: ShareItem, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val share = rememberLinkSharer()
    var open by remember(item) { mutableStateOf(false) }
    fun send(link: String, note: String? = null) {
        val shared = share(item.title, link)
        (note ?: "Link copied".takeIf { !shared })?.let(app::showMessage)
    }
    DropdownMenuItem(
        { Text("Share", style = body(14.sp)) },
        onClick = { open = !open },
        leadingIcon = { Icon(Icons.Default.Share, null, Modifier.size(18.dp), tint = Ink.secondary) },
    )
    if (!open) return
    @Composable
    fun Sub(text: String, onClick: () -> Unit) = DropdownMenuItem(
        { Text(text, style = body(14.sp, color = Ink.secondary)) },
        onClick = { onDismiss(); onClick() },
        leadingIcon = { Icon(Icons.Default.Link, null, Modifier.size(16.dp), tint = Ink.tertiary) },
        modifier = Modifier.padding(start = 16.dp),
    )
    Sub("song.link") {
        app.core.scope.launch {
            val links = runCatching {
                if (item.album) app.core.albumLinks(item.title, item.artist) else app.core.songLinks(item.title, item.artist, item.isrc)
            }.getOrElse { app.core.searchLinks(item.title, item.artist) }
            send(links.best, "Not found on song.link, used a Spotify search link".takeIf { links.songLink == null })
        }
    }
    Sub("Spotify") { send(app.core.searchLinks(item.title, item.artist).spotify) }
    Sub("YouTube Music") { send(app.core.searchLinks(item.title, item.artist).youtubeMusic) }
}
