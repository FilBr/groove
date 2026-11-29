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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** A labelled row of choices, one selected. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(label: String?, options: List<T>, selected: T, title: (T) -> String, onPick: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        label?.let { Kicker(it, Modifier.padding(start = 4.dp)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { FilterChip(title(it), it == selected) { onPick(it) } }
        }
    }
}

/** Shown once anything in the card differs from the default; removes those saved values. */
@Composable
private fun ResetButton(vararg prefs: Pref<*>) {
    if (prefs.any { !it.isDefault }) OutlineButton("Reset", Icons.Default.Refresh) { prefs.forEach { it.reset() } }
}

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccentCard() {
    val prefs = LocalApp.current.prefs
    SettingsCard("Accent colour", "Buttons, highlights and the playing song take this colour. From album art follows each cover.") {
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

@Composable
internal fun TextCard() {
    val prefs = LocalApp.current.prefs
    SettingsCard("Text & density", null) {
        SettingSwitch("Serif headings", "Page and section titles in the serif face; off uses the system font.", prefs.serif) { prefs.serif = it }
        SettingSwitch("Compact track rows", "Fits more songs on screen.", prefs.compact) { prefs.compact = it }
        Choices("Text size", TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it }
        ResetButton(prefs.serifPref, prefs.textSizePref, prefs.compactPref)
    }
}

@Composable
internal fun NowPlayingCard() {
    val app = LocalApp.current
    val prefs = app.prefs
    SettingsCard("Player", null) {
        if (app.waveform != null) {
            SettingSwitch("Waveform seek bar", "Worked out from a small copy of each song (about 2 MB, or the downloaded file) and remembered.", app.waveformSeekBar) { app.waveformSeekBar = it }
        }
        SettingSwitch("Lyrics under the title", "The current and next line, when the song has synced lyrics.", prefs.lyricsPreview) { prefs.lyricsPreview = it }
        Choices("Cover", CoverSize.entries, prefs.coverSize, { it.label }) { prefs.coverSize = it }
        Choices("Background", BackgroundStyle.entries, prefs.background, { it.label }) { prefs.background = it }
        Text("Still colours and plain dark use less battery than moving colours.", style = body(12.sp, color = Ink.secondary))
        if (!app.waveformSeekBar || !prefs.lyricsPreviewPref.isDefault || !prefs.coverSizePref.isDefault || !prefs.backgroundPref.isDefault) {
            OutlineButton("Reset", Icons.Default.Refresh) {
                app.waveformSeekBar = true
                listOf(prefs.lyricsPreviewPref, prefs.coverSizePref, prefs.backgroundPref).forEach { it.reset() }
            }
        }
    }
}

@Composable
internal fun HomeSectionsCard() {
    val prefs = LocalApp.current.prefs
    SettingsCard("Home", "What Home shows, top to bottom. Hold and drag a row to move it. From Discover needs SoulSync.") {
        OrderList(HomeSection.entries, prefs.homeSections, { it.label }) { prefs.homeSections = it }
        ResetButton(prefs.homeSectionsPref)
    }
}

@Composable
internal fun LibraryDefaultsCard() {
    val prefs = LocalApp.current.prefs
    SettingsCard("Library", null) {
        Choices("Opens on", LibrarySection.entries, prefs.librarySection, { it.label }) { prefs.librarySection = it }
        Choices("Sort albums by", AlbumSort.entries, prefs.albumSort, { it.label }) { prefs.albumSort = it }
        ResetButton(prefs.librarySectionPref, prefs.albumSortPref)
    }
}

@Composable
internal fun TabsCard() {
    val app = LocalApp.current
    val prefs = app.prefs
    SettingsCard("Tabs", "Hold and drag a row to move it. The first one opens when Groove starts. Settings always stays.") {
        OrderList(Tab.entries, prefs.tabs, { it.label }, locked = { it == Tab.Settings }) { prefs.tabs = it }
        ResetButton(prefs.tabsPref)
    }
}

@Composable
internal fun PlaybackPrefsCard() {
    val app = LocalApp.current
    val prefs = app.prefs
    var autoplay by remember { mutableStateOf(app.core.autoplay) }
    SettingsCard("Playing songs", null) {
        SettingSwitch("Autoplay", "When the queue ends, keep going with similar songs from AudioMuse-AI.", autoplay) {
            autoplay = it
            app.core.autoplay = it
        }
        Choices("Tapping a song in a list", listOf(false, true), prefs.tapPlaysOnlySong, { if (it) "Plays only that song" else "Plays the list from there" }) {
            prefs.tapPlaysOnlySong = it
        }
        ResetButton(prefs.tapPlaysOnlySongPref)
    }
}

@Composable
internal fun SwipeCard() {
    val prefs = LocalApp.current.prefs
    SettingsCard("Swipe on a track", "Slide a song sideways in any list and let go.") {
        Choices("Left", SwipeChoice.entries, prefs.swipeLeft, { it.label }) { prefs.swipeLeft = it }
        Choices("Right", SwipeChoice.entries, prefs.swipeRight, { it.label }) { prefs.swipeRight = it }
        ResetButton(prefs.swipeLeftPref, prefs.swipeRightPref)
    }
}
