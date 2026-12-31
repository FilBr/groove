package dev.filippo.groove.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.filippo.groove.player.ReplayGainMode
import dev.filippo.groove.player.StreamQuality
import dev.filippo.groove.player.TrackVariant
import dev.filippo.groove.player.VariantDisplay
import kotlin.math.roundToInt

/** The shown items in order, then the hidden ones; hold and drag a shown row to move it, tap the circle to show or hide. */
@Composable
private fun <T> OrderList(
    all: List<T>,
    shown: List<T>,
    label: (T) -> String,
    locked: (T) -> Boolean = { false },
    trailing: @Composable (T) -> Unit = {},
    onChange: (List<T>) -> Unit,
) {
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
                        Modifier.size(32.dp).clip(CircleShape).tap(enabled = !locked(item)) { commit(if (on) shown - item else shown + item) }.padding(6.dp)
                            .alpha(if (locked(item)) 0.4f else 1f),
                        tint = if (on) Color.White else Ink.tertiary,
                    )
                    Text(label(item), Modifier.weight(1f).padding(start = 4.dp), style = body(15.sp, FontWeight.Medium, if (on) Ink.primary else Ink.tertiary))
                    if (on) trailing(item)
                    if (on && shown.size > 1) Icon(Icons.Default.DragHandle, "Hold and drag to move", Modifier.size(32.dp).padding(6.dp), tint = Ink.secondary)
                }
            }
        }
    }
}

// MARK: - Playback Groups

@Composable
internal fun PlayingSongsGroup() {
    val app = LocalApp.current
    val core = app.core
    val prefs = app.prefs
    val wide = LocalWide.current
    val scrobbling by core.scrobbling.collectAsState()
    val crossfadeSeconds by core.crossfadeSeconds.collectAsState()
    val lrclibFallback by core.lrclibFallback.collectAsState()
    val metered by core.networkMetered.collectAsState()
    val mobileQuality by core.mobileQuality.collectAsState()
    val replayGain by core.replayGain.collectAsState()
    val audioOutputDevice by core.audioOutputDevice.collectAsState()
    val audioExclusive by core.audioExclusive.collectAsState()
    val audioDevices = remember(app.listAudioDevices) { app.listAudioDevices?.invoke().orEmpty() }
    SettingsGroup("Playing songs") {
        ChoiceRow(
            if (wide) "Double-clicking a song" else "Tapping a song",
            SongActivateAction.entries,
            prefs.tapPlaysOnlySong,
            { it.label },
        ) { prefs.tapPlaysOnlySong = it }
        RowDivider()
        ToggleRow("Autoplay similar songs", "Uses AudioMuse-AI when the queue ends.", app.autoplay) {
            app.setAutoplayEnabled(it)
        }
        RowDivider()
        ToggleRow("Scrobble plays", "Reports what you listen to back to Navidrome.", scrobbling) {
            core.setScrobbling(it)
        }
        RowDivider()
        CrossfadeRow(crossfadeSeconds) { core.setCrossfadeSeconds(it) }
        RowDivider()
        ToggleRow("LRCLIB lyrics fallback", "Fetches synced lyrics from LRCLIB when your server has none.", lrclibFallback) {
            core.setLrclibFallback(it)
        }
        if (metered != null && !wide) {
            RowDivider()
            ChoiceRow(
                "Mobile data quality",
                StreamQuality.entries,
                mobileQuality,
                { it.label },
                detail = "Applies on cellular and metered hotspots. Wi-Fi always streams original quality.",
            ) { core.setMobileQuality(it) }
        }
        if (app.setReplayGain != null) {
            RowDivider()
            ChoiceRow(
                "ReplayGain",
                ReplayGainMode.entries,
                replayGain,
                { it.label },
                detail = "Normalizes track loudness using ReplayGain tags.",
            ) {
                core.setReplayGain(it)
                app.setReplayGain?.invoke(it)
            }
        }
        if (app.setAudioOutputDevice != null && audioDevices.isNotEmpty()) {
            RowDivider()
            val selectedDevice = audioDevices.firstOrNull { it.id == audioOutputDevice } ?: audioDevices.first()
            ChoiceRow(
                "Audio output",
                audioDevices,
                selectedDevice,
                { it.label },
                detail = "Switch audio output device without interrupting playback.",
            ) { dev ->
                core.setAudioOutputDevice(dev.id)
                app.setAudioOutputDevice?.invoke(dev.id)
            }
        }
        if (app.setAudioExclusive != null) {
            RowDivider()
            ToggleRow(
                "Exclusive audio mode",
                "Bypasses the OS mixer (WASAPI / ALSA) for bit-perfect output.",
                audioExclusive,
            ) { on ->
                core.setAudioExclusive(on)
                app.setAudioExclusive?.invoke(on)
            }
        }
    }
}

@Composable
private fun CrossfadeRow(seconds: Int, onChange: (Int) -> Unit) {
    val accent = LocalApp.current.prefs.accent.color ?: Palette.Fallback.accent
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Crossfade", style = body(15.sp, FontWeight.Medium, Ink.primary))
            Text(
                if (seconds == 0) "Off" else "${seconds}s",
                style = body(13.sp, FontWeight.SemiBold, Ink.secondary).copy(fontFeatureSettings = "tnum"),
            )
        }
        androidx.compose.material3.Slider(
            value = seconds.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = 0f..dev.filippo.groove.player.Crossfade.MAX_SECONDS.toFloat(),
            steps = dev.filippo.groove.player.Crossfade.MAX_SECONDS - 1,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Smoothly blends consecutive tracks together.", style = body(12.sp, color = Ink.secondary))
    }
}

@Composable
internal fun SwipeGroup() {
    if (LocalWide.current) return
    val prefs = LocalApp.current.prefs
    SettingsGroup("Swipe on a track", "Slide a song sideways in any list and let go.") {
        ChoiceRow("Swipe left", SwipeChoice.entries, prefs.swipeLeft, { it.label }) { prefs.swipeLeft = it }
        RowDivider()
        ChoiceRow("Swipe right", SwipeChoice.entries, prefs.swipeRight, { it.label }) { prefs.swipeRight = it }
    }
}

@Composable
internal fun TrackVersionsGroup() {
    val app = LocalApp.current
    val core = app.core
    var skipped by remember { mutableStateOf(core.skippedVariants) }
    var display by remember { mutableStateOf(core.variantDisplay) }
    SettingsGroup(
        "Track versions",
        "Skipped in shuffle and autoplay based on track titles such as “Song (Live)” or “Song - Acoustic”. Live albums always show every track.",
    ) {
        TrackVariant.entries.forEachIndexed { i, v ->
            if (i > 0) RowDivider()
            ToggleRow(v.label, checked = v in skipped) {
                core.setVariantSkipped(v, it)
                skipped = core.skippedVariants
                app.variantRevision++
            }
        }
        RowDivider()
        ChoiceRow("On album & popular pages", VariantDisplay.entries, display, { it.label }) {
            core.variantDisplay = it
            display = it
            app.variantRevision++
        }
    }
}

@Composable
internal fun PlaybackReset() {
    val app = LocalApp.current
    val core = app.core
    val prefs = app.prefs
    val wide = LocalWide.current
    val scrobbling by core.scrobbling.collectAsState()
    val crossfadeSeconds by core.crossfadeSeconds.collectAsState()
    val lrclibFallback by core.lrclibFallback.collectAsState()
    val metered by core.networkMetered.collectAsState()
    val mobileQuality by core.mobileQuality.collectAsState()
    val replayGain by core.replayGain.collectAsState()
    val audioOutputDevice by core.audioOutputDevice.collectAsState()
    val audioExclusive by core.audioExclusive.collectAsState()
    val prefList = if (wide) listOf(prefs.tapPlaysOnlySongPref) else listOf(prefs.tapPlaysOnlySongPref, prefs.swipeLeftPref, prefs.swipeRightPref)
    val changed = prefList.any { !it.isDefault } ||
        app.autoplay ||
        !scrobbling ||
        crossfadeSeconds != 0 ||
        !lrclibFallback ||
        (metered != null && !wide && mobileQuality != StreamQuality.ORIGINAL) ||
        (app.setReplayGain != null && replayGain != ReplayGainMode.OFF) ||
        (app.setAudioOutputDevice != null && audioOutputDevice != "auto") ||
        (app.setAudioExclusive != null && audioExclusive) ||
        core.skippedVariants.isNotEmpty() ||
        core.variantDisplay != VariantDisplay.SHOW
    HeaderResetButton(changed) {
        prefList.forEach { it.reset() }
        app.setAutoplayEnabled(false)
        core.setScrobbling(true)
        core.setCrossfadeSeconds(0)
        core.setLrclibFallback(true)
        if (metered != null && !wide) core.setMobileQuality(StreamQuality.ORIGINAL)
        if (app.setReplayGain != null) {
            core.setReplayGain(ReplayGainMode.OFF)
            app.setReplayGain?.invoke(ReplayGainMode.OFF)
        }
        if (app.setAudioOutputDevice != null) {
            core.setAudioOutputDevice("auto")
            app.setAudioOutputDevice?.invoke("auto")
        }
        if (app.setAudioExclusive != null) {
            core.setAudioExclusive(false)
            app.setAudioExclusive?.invoke(false)
        }
        core.skippedVariants = emptySet()
        core.variantDisplay = VariantDisplay.SHOW
        app.variantRevision++
    }
}

// MARK: - Downloads & Storage Groups

@Composable
internal fun DownloadsGroup() {
    val core = LocalApp.current.core
    val downloads = core.downloads
    val state by downloads.state.collectAsState()
    val wifiOnly by core.downloadsWifiOnly.collectAsState()
    val metered by core.networkMetered.collectAsState()
    val offlineOnly by core.offlineOnly.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val unfinished = state.progress.values

    SettingsGroup("Downloads", "Downloaded albums and playlists play from this device, with or without a connection.") {
        ToggleRow("Offline mode", "Plays only what's downloaded and makes no requests to your server.", offlineOnly) { core.setOfflineOnly(it) }
        if (metered != null && !LocalWide.current) {
            RowDivider()
            ToggleRow("Download on Wi-Fi only", "Holds downloads on mobile data and metered hotspots.", wifiOnly) { core.setDownloadsWifiOnly(it) }
        }
        RowDivider()
        SummaryActionRow(
            title = "Saved downloads",
            subtitle = if (state.collections.isEmpty()) "None"
            else "${plural(state.collections.size, "album or playlist", "albums and playlists")} · ${formatBytes(state.bytes)}",
            extraActions = {
                if (unfinished.any { !it.paused }) {
                    RowIconButton(Icons.Default.Pause, "Pause downloads") { downloads.pauseAll() }
                } else if (unfinished.any { it.paused }) {
                    RowIconButton(Icons.Default.PlayArrow, "Resume downloads") { downloads.resumeAll() }
                }
                RowIconButton(Icons.Default.Delete, "Remove all downloads", tint = ErrorRed, enabled = state.collections.isNotEmpty()) {
                    confirm = true
                }
            },
        )
        if (state.waitingForWifi && unfinished.any { !it.paused }) {
            RowDivider()
            StatusLine(Tone.Neutral, "Waiting for Wi-Fi", Modifier.padding(vertical = 8.dp))
        }
    }
    if (confirm) ConfirmDialog("Remove all downloads?", "You can still stream them while online.", "Remove all", onDismiss = { confirm = false }) {
        downloads.removeAll()
    }
}

@Composable
internal fun SongCacheGroup() {
    val core = LocalApp.current.core
    val state by core.downloads.state.collectAsState()
    val limit by core.songCacheLimit.collectAsState()
    var confirm by remember { mutableStateOf(false) }

    SettingsGroup("Song cache", "Played and upcoming songs stay cached so replays work offline. Least recently played songs are evicted first when full.") {
        SliderRow("Cache limit", CACHE_SIZES, limit, { if (it == 0L) "Off" else "${it / GB} GB" }) { core.setSongCacheLimit(it) }
        RowDivider()
        SummaryActionRow(
            title = "Cached songs",
            subtitle = when {
                limit == 0L && state.cached.isEmpty() -> "Cache is off"
                state.cached.isEmpty() -> "Nothing cached"
                else -> "${plural(state.cached.size, "song")} · ${formatBytes(state.cacheBytes)} of ${formatBytes(limit)}"
            },
            extraActions = {
                RowIconButton(Icons.Default.Delete, "Clear song cache", tint = ErrorRed, enabled = state.cached.isNotEmpty()) {
                    confirm = true
                }
            },
        )
    }
    if (confirm) ConfirmDialog("Clear the song cache?", "Cached songs download again the next time they play.", "Clear", onDismiss = { confirm = false }) {
        core.downloads.clearCache()
    }
}

// MARK: - Appearance Groups (Style & Presets, Look & Player, Home Sections, Library Layouts)

@Composable
internal fun StyleAndLayoutGroup() {
    val prefs = LocalApp.current.prefs
    val activePreset = prefs.activePreset
    var presetOpen by remember { mutableStateOf(false) }
    SettingsGroup("Style & presets") {
        RowShell({ presetOpen = true }) {
            RowLabel(
                "Layout preset",
                activePreset?.summary ?: "Custom mix of section styles. Pick a preset to apply one everywhere.",
                Modifier.weight(1f),
            )
            Text(activePreset?.label ?: "Custom", style = body(14.sp, color = Ink.secondary))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = Ink.tertiary)
        }
        RowDivider()
        ChoiceRow(
            "Visual style",
            VisualStyle.entries,
            prefs.visualStyle,
            { it.label },
            detail = prefs.visualStyle.summary,
        ) { prefs.visualStyle = it }
        if (isAndroidPlatform()) {
            RowDivider()
            ToggleRow(
                "Material 3 Expressive",
                "Native Android floating navigation, tonal surfaces, wavy seek bar and spring motion.",
                prefs.materialExpressive,
            ) { prefs.materialExpressive = it }
        }
    }
    if (presetOpen) ChoiceDialog(
        "Layout preset", "", { presetOpen = false },
        *LayoutPreset.entries.map { p ->
            Choice(p.label, if (p == activePreset) Icons.Default.Check else null, primary = p == activePreset) {
                prefs.apply(p)
            }
        }.toTypedArray(),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LookAndPlayerGroup() {
    val app = LocalApp.current
    val prefs = app.prefs
    val wide = LocalWide.current
    val expressiveDynamic = isAndroidPlatform() && prefs.materialExpressive && supportsDynamicColor()
    val usingMaterialYou = expressiveDynamic && prefs.dynamicColor
    SettingsGroup(
        "Look & player",
        if (expressiveDynamic) "Material You follows your Android wallpaper. Pick From album art or a colour swatch to tint Material 3 Expressive with your music instead."
        else "From album art follows the cover of what's playing. Choose Minimal above for a plain dark backdrop.",
    ) {
        GroupContent {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Accent colour", Modifier.weight(1f), style = body(15.sp, FontWeight.Medium))
                Text(if (usingMaterialYou) "Material You" else prefs.accent.label, style = body(13.sp, color = Ink.secondary))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (expressiveDynamic) {
                    FilterChip("Material You", usingMaterialYou) { prefs.dynamicColor = true }
                }
                FilterChip(AccentChoice.Art.label, !usingMaterialYou && prefs.accent == AccentChoice.Art) {
                    prefs.dynamicColor = false
                    prefs.accent = AccentChoice.Art
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AccentChoice.entries.forEach { choice ->
                    val color = choice.color ?: return@forEach
                    val on = !usingMaterialYou && prefs.accent == choice
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(color)
                            .border(if (on) 2.dp else 1.dp, if (on) Color.White else Ink.stroke, CircleShape)
                            .tap {
                                prefs.dynamicColor = false
                                prefs.accent = choice
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Icon(Icons.Default.Check, choice.label, Modifier.size(16.dp), tint = Color.Black.copy(alpha = 0.7f))
                    }
                }
            }
        }
        RowDivider()
        ToggleRow("Compact track rows", "Fits more songs on screen with smaller artwork.", prefs.compact) { prefs.compact = it }
        RowDivider()
        ToggleRow(
            if (wide) "Lyrics in the player bar" else "Lyrics under the title",
            "Shows current and next synced lines when available.",
            prefs.lyricsPreview,
        ) { prefs.lyricsPreview = it }
        if (app.waveform != null && !wide) {
            RowDivider()
            ToggleRow(
                "Waveform seek bar",
                "Computed from a small copy of each song and remembered on device.",
                app.waveformSeekBar,
            ) { app.waveformSeekBar = it }
        }
    }
}

@Composable
internal fun HomeAndLibraryGroup() {
    val prefs = LocalApp.current.prefs
    var editingSection by remember { mutableStateOf<HomeSection?>(null) }
    SettingsGroup(
        "Home sections",
        "Hold and drag a row to reorder Home sections, or tap its style pill to customize it. Made for You and New Releases require Aurral or SoulSync.",
    ) {
        OrderList(
            HomeSection.entries,
            prefs.homeSections,
            { it.label },
            trailing = { section ->
                val styleLabel = if (section == HomeSection.Featured) prefs.featuredStyle.label else prefs.shelfStyle(section).label
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(Ink.fill)
                        .tap { editingSection = section }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(styleLabel, style = body(12.sp, FontWeight.Medium, Ink.secondary))
                }
            },
        ) { prefs.homeSections = it }
    }
    editingSection?.let { section ->
        if (section == HomeSection.Featured) {
            val cur = prefs.featuredStyle
            ChoiceDialog(
                "Just Added style", "", { editingSection = null },
                *FeaturedStyle.entries.map { s ->
                    Choice(s.label, if (s == cur) Icons.Default.Check else null, primary = s == cur) {
                        prefs.setFeaturedStyle(s)
                    }
                }.toTypedArray(),
            )
        } else {
            val cur = prefs.shelfStyle(section)
            ChoiceDialog(
                "${section.label} style", "", { editingSection = null },
                *ShelfStyle.entries.map { s ->
                    Choice(s.label, if (s == cur) Icons.Default.Check else null, primary = s == cur) {
                        prefs.setShelfStyle(section, s)
                    }
                }.toTypedArray(),
            )
        }
    }
}

@Composable
internal fun LibraryLayoutsGroup() {
    val prefs = LocalApp.current.prefs
    SettingsGroup(
        "Library layouts",
        "You can also switch layout from the View chip on each Library page.",
    ) {
        LibrarySection.layoutSections.forEachIndexed { i, section ->
            if (i > 0) RowDivider()
            ChoiceRow(section.label, LibraryLayout.entries, prefs.libraryLayout(section), { it.label }) {
                prefs.setLibraryLayout(section, it)
            }
        }
    }
}

@Composable
internal fun AppearanceReset() {
    val app = LocalApp.current
    val prefs = app.prefs
    val wide = LocalWide.current
    val page = listOf(prefs.visualStylePref, prefs.materialExpressivePref, prefs.dynamicColorPref, prefs.sectionStylesPref, prefs.accentPref, prefs.compactPref, prefs.lyricsPreviewPref, prefs.homeSectionsPref)
    val waveformChanged = app.waveform != null && !wide && !app.waveformSeekBar
    HeaderResetButton(waveformChanged || page.any { !it.isDefault }) {
        if (app.waveform != null && !wide) app.waveformSeekBar = true
        page.forEach { it.reset() }
    }
}

private const val GB = 1024L * 1024 * 1024
private val CACHE_SIZES = listOf(0L, 1 * GB, 2 * GB, 5 * GB, 10 * GB, 20 * GB)

internal fun formatBytes(bytes: Long): String = when {
    bytes >= GB -> "${(bytes * 10 / GB) / 10.0} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}
