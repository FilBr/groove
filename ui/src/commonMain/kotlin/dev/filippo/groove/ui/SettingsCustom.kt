package dev.filippo.groove.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import dev.filippo.groove.player.TrackVariant
import dev.filippo.groove.player.VariantDisplay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The shown items in order, then the hidden ones; hold and drag a shown row to move it, tap the circle to show or hide. */
@Composable
private fun <T> OrderList(all: List<T>, shown: List<T>, label: (T) -> String, locked: (T) -> Boolean = { false }, onChange: (List<T>) -> Unit) {
    var dragging by remember { mutableStateOf<T?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableFloatStateOf(1f) }
    val commit by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(shown)
    val haptics = LocalHapticFeedback.current
    val from = dragging?.let { shown.indexOf(it) } ?: -1
    val to = if (from < 0) -1 else (from + (offset / rowHeight).roundToInt()).coerceIn(0, shown.lastIndex)
    Column {
        (shown + all.filter { it !in shown }).forEachIndexed { index, item ->
            key(item) {
                val on = index < shown.size
                val lifted = dragging == item
                // Rows between the lifted one and its target slide over to make room.
                val target = when {
                    from < 0 || lifted || !on -> 0f
                    index in (from + 1)..to -> -rowHeight
                    index in to until from -> rowHeight
                    else -> 0f
                }
                val shift by animateFloatAsState(target, spring(stiffness = Spring.StiffnessMediumLow), label = "shift")
                val lift by animateFloatAsState(if (lifted) 1f else 0f, label = "lift")
                Row(
                    Modifier.fillMaxWidth()
                        .onSizeChanged { rowHeight = it.height.toFloat().coerceAtLeast(1f) }
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            translationY = when {
                                lifted -> offset
                                dragging == null -> 0f
                                else -> shift
                            }
                            scaleX = 1f + 0.03f * lift
                            scaleY = 1f + 0.03f * lift
                            shadowElevation = 12.dp.toPx() * lift
                            shape = RoundedCornerShape(14.dp)
                            clip = true
                        }
                        .background(Color(0xFF2A2A2E).copy(alpha = lift))
                        .then(if (on) Modifier.pointerInput(item) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragging = item; offset = 0f; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onDragEnd = {
                                    val list = current
                                    val start = list.indexOf(item)
                                    val end = (start + (offset / rowHeight).roundToInt()).coerceIn(0, list.lastIndex)
                                    dragging = null
                                    offset = 0f
                                    if (start >= 0 && end != start) commit(list.toMutableList().apply { add(end, removeAt(start)) })
                                },
                                onDragCancel = { dragging = null; offset = 0f },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val list = current
                                    val start = list.indexOf(item)
                                    val before = (start + (offset / rowHeight).roundToInt()).coerceIn(0, list.lastIndex)
                                    offset = (offset + amount.y).coerceIn(-start * rowHeight, (list.lastIndex - start) * rowHeight)
                                    val after = (start + (offset / rowHeight).roundToInt()).coerceIn(0, list.lastIndex)
                                    if (after != before) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                            )
                        } else Modifier)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (on) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, if (on) "Shown" else "Hidden",
                        Modifier.size(40.dp).clip(CircleShape).tap(enabled = !locked(item)) { commit(if (on) shown - item else shown + item) }.padding(8.dp)
                            .alpha(if (locked(item)) 0.4f else 1f),
                        tint = if (on) Color.White else Ink.tertiary,
                    )
                    Text(label(item), Modifier.weight(1f).padding(start = 6.dp), style = body(15.sp, FontWeight.Medium, if (on) Ink.primary else Ink.tertiary))
                    if (on && shown.size > 1) Icon(Icons.Default.DragHandle, "Hold and drag to move", Modifier.size(40.dp).padding(8.dp), tint = Ink.secondary)
                }
            }
        }
    }
}

@Composable
internal fun PlayingSongsGroup() {
    val app = LocalApp.current
    val prefs = app.prefs
    var autoplay by remember { mutableStateOf(app.core.autoplay) }
    SettingsGroup("Playing songs") {
        ToggleRow("Autoplay", "When the queue ends, keep going with similar songs from AudioMuse-AI.", autoplay) {
            autoplay = it
            app.core.autoplay = it
        }
        ChoiceRow("Tapping a song in a list", listOf(false, true), prefs.tapPlaysOnlySong, { if (it) "Plays only that song" else "Plays the list from there" }) {
            prefs.tapPlaysOnlySong = it
        }
    }
}

@Composable
internal fun SwipeGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup("Swipe on a track", "Slide a song sideways in any list and let go.") {
        ChoiceRow("Swipe left", SwipeChoice.entries, prefs.swipeLeft, { it.label }) { prefs.swipeLeft = it }
        ChoiceRow("Swipe right", SwipeChoice.entries, prefs.swipeRight, { it.label }) { prefs.swipeRight = it }
    }
}

@Composable
internal fun SkippedVersionsGroup() {
    val app = LocalApp.current
    val core = app.core
    var skipped by remember { mutableStateOf(core.skippedVariants) }
    SettingsGroup("Leave out of shuffle and autoplay", "Live recordings, demos, remixes and the like, recognised from the title, e.g. \"(Live)\".") {
        TrackVariant.entries.forEach { v ->
            ToggleRow(v.label, checked = v in skipped) {
                core.setVariantSkipped(v, it)
                skipped = core.skippedVariants
                app.variantRevision++
            }
        }
    }
}

@Composable
internal fun VersionsGroup() {
    val app = LocalApp.current
    val core = app.core
    var display by remember { mutableStateOf(core.variantDisplay) }
    SettingsGroup(footer = "Albums made only of them, like live albums, always show everything.") {
        ChoiceRow("Those versions on album pages and popular songs", VariantDisplay.entries, display, { it.label }) {
            core.variantDisplay = it
            display = it
            app.variantRevision++
        }
    }
}

@Composable
internal fun PlaybackReset() {
    val prefs = LocalApp.current.prefs
    val page = listOf(prefs.tapPlaysOnlySongPref, prefs.swipeLeftPref, prefs.swipeRightPref)
    ResetToDefaults(page.any { !it.isDefault }) { page.forEach { it.reset() } }
}

@Composable
internal fun DownloadsGroup() {
    val core = LocalApp.current.core
    val downloads = core.downloads
    val state by downloads.state.collectAsState()
    val wifiOnly by core.downloadsWifiOnly.collectAsState()
    val metered by core.networkMetered.collectAsState()
    val offlineOnly by core.offlineOnly.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    SettingsGroup("Downloads", "Albums and playlists you download play from this device, with or without a connection.") {
        ValueRow("Downloaded", if (state.collections.isEmpty()) "Nothing yet" else "${plural(state.collections.size, "album or playlist", "albums and playlists")} · ${formatBytes(state.bytes)}")
        if (state.waitingForWifi && state.progress.values.any { !it.paused }) StatusLine(Tone.Neutral, "Waiting for Wi-Fi", Modifier.padding(vertical = 8.dp))
        if (metered != null) ToggleRow("Download on Wi-Fi only", "Holds downloads on mobile data and metered hotspots.", wifiOnly) { core.setDownloadsWifiOnly(it) }
        ToggleRow("Offline mode", "Plays only what's downloaded and makes no requests to your server.", offlineOnly) { core.setOfflineOnly(it) }
        val unfinished = state.progress.values
        if (unfinished.any { !it.paused }) ButtonRow("Pause all downloads") { downloads.pauseAll() }
        else if (unfinished.any { it.paused }) ButtonRow("Resume all downloads") { downloads.resumeAll() }
        ButtonRow("Remove all downloads…", destructive = true, enabled = state.collections.isNotEmpty()) { confirm = true }
    }
    if (confirm) ConfirmDialog("Remove all downloads?", "They'll stream again while online.", "Remove all", onDismiss = { confirm = false }) { downloads.removeAll() }
}

@Composable
internal fun SongCacheGroup() {
    val core = LocalApp.current.core
    val state by core.downloads.state.collectAsState()
    val limit by core.songCacheLimit.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    SettingsGroup("Song cache", "Songs you play, and the next ones up, are kept on the device so replays don't use data and still play offline. The least recently played go first when it's full.") {
        ValueRow("In the cache", if (limit == 0L) "Off" else "${plural(state.cached.size, "song")} · ${formatBytes(state.cacheBytes)} of ${formatBytes(limit)}")
        SliderRow("Cache size", CACHE_SIZES, limit, { if (it == 0L) "Off" else "${it / GB} GB" }) { core.setSongCacheLimit(it) }
        ButtonRow("Clear cache…", destructive = true, enabled = state.cached.isNotEmpty()) { confirm = true }
    }
    if (confirm) ConfirmDialog("Clear the cache?", "Cached songs download again the next time they play.", "Clear", onDismiss = { confirm = false }) { core.downloads.clearCache() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccentGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup("Accent colour", "Buttons, highlights and the playing song take this colour. From album art follows each cover.") {
        GroupContent {
            FilterChip(AccentChoice.Art.label, prefs.accent == AccentChoice.Art) { prefs.accent = AccentChoice.Art }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AccentChoice.entries.forEach { choice ->
                    val color = choice.color ?: return@forEach
                    val on = prefs.accent == choice
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(color)
                            .border(if (on) 2.dp else 1.dp, if (on) Color.White else Ink.stroke, CircleShape)
                            .tap { prefs.accent = choice },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Icon(Icons.Default.Check, choice.label, Modifier.size(18.dp), tint = Color.Black.copy(alpha = 0.7f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun TextGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup("Text & density") {
        ToggleRow("Serif headings", "Page and section titles in the serif face; off uses the system font.", prefs.serif) { prefs.serif = it }
        ToggleRow("Compact track rows", "Fits more songs on screen.", prefs.compact) { prefs.compact = it }
        ChoiceRow("Text size", TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it }
    }
}

@Composable
internal fun AppearanceReset() {
    val prefs = LocalApp.current.prefs
    val page = listOf(prefs.accentPref, prefs.serifPref, prefs.textSizePref, prefs.compactPref)
    ResetToDefaults(page.any { !it.isDefault }) { page.forEach { it.reset() } }
}

@Composable
internal fun PlayerGroup() {
    val app = LocalApp.current
    val prefs = app.prefs
    SettingsGroup("Player", "Still colours and plain dark use less battery than moving colours.") {
        if (app.waveform != null) {
            ToggleRow("Waveform seek bar", "Worked out from a small copy of each song (about 2 MB, or the downloaded file) and remembered.", app.waveformSeekBar) { app.waveformSeekBar = it }
        }
        ToggleRow("Lyrics under the title", "The current and next line, when the song has synced lyrics.", prefs.lyricsPreview) { prefs.lyricsPreview = it }
        ChoiceRow("Cover", CoverSize.entries, prefs.coverSize, { it.label }) { prefs.coverSize = it }
        ChoiceRow("Background", BackgroundStyle.entries, prefs.background, { it.label }) { prefs.background = it }
    }
}

@Composable
internal fun NowPlayingReset() {
    val app = LocalApp.current
    val prefs = app.prefs
    val page = listOf(prefs.lyricsPreviewPref, prefs.coverSizePref, prefs.backgroundPref)
    ResetToDefaults(!app.waveformSeekBar || page.any { !it.isDefault }) {
        app.waveformSeekBar = true
        page.forEach { it.reset() }
    }
}

@Composable
internal fun TabsGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup("Tabs", "Hold and drag a row to move it. The first one opens when Groove starts. Settings always stays.") {
        OrderList(Tab.entries, prefs.tabs, { it.label }, locked = { it == Tab.Settings }) { prefs.tabs = it }
    }
}

@Composable
internal fun HomeSectionsGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup("Home", "What Home shows, top to bottom. Hold and drag a row to move it. From Discover needs SoulSync.") {
        OrderList(HomeSection.entries, prefs.homeSections, { it.label }) { prefs.homeSections = it }
    }
}

@Composable
internal fun LibraryDefaultsGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup("Library") {
        ChoiceRow("Opens on", LibrarySection.entries, prefs.librarySection, { it.label }) { prefs.librarySection = it }
        ChoiceRow("Sort albums by", AlbumSort.entries, prefs.albumSort, { it.label }) { prefs.albumSort = it }
    }
}

@Composable
internal fun LayoutReset() {
    val prefs = LocalApp.current.prefs
    val page = listOf(prefs.tabsPref, prefs.homeSectionsPref, prefs.librarySectionPref, prefs.albumSortPref)
    ResetToDefaults(page.any { !it.isDefault }) { page.forEach { it.reset() } }
}

private const val GB = 1024L * 1024 * 1024
private val CACHE_SIZES = listOf(0L, 1 * GB, 2 * GB, 5 * GB, 10 * GB, 20 * GB)

internal fun formatBytes(bytes: Long): String = when {
    bytes >= GB -> "${(bytes * 10 / GB) / 10.0} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}
