package dev.filippo.groove.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

expect fun isAndroidPlatform(): Boolean

expect fun supportsDynamicColor(): Boolean

@Composable
expect fun platformDynamicColorScheme(): ColorScheme?

/** True when Material 3 Expressive mode is active on Android. */
val LocalExpressive = compositionLocalOf { false }

/** Live 0..1 progress of an in-flight Android predictive-back gesture. */
val LocalPredictiveBackProgress = compositionLocalOf { 0f }

private fun Tab.expressiveIcon(): ImageVector = when (this) {
    Tab.Home -> Icons.Default.Home
    Tab.Discover -> Icons.Default.AutoAwesome
    Tab.Search -> Icons.Default.Search
    Tab.Library -> Icons.Default.LibraryMusic
    Tab.Settings -> Icons.Default.Settings
}

/** Builds a cohesive dark Material 3 Expressive tonal palette from Material You or active cover art (stable per seed to avoid root recomposition storms). */
@Composable
internal fun rememberExpressiveColorScheme(palette: Palette, useDynamic: Boolean): ColorScheme {
    val dynamic = if (useDynamic && supportsDynamicColor()) platformDynamicColorScheme() else null
    if (dynamic != null) return dynamic
    val seed = palette.accent
    return remember(seed) {
        val primary = lerp(seed, Color.White, 0.22f)
        val onPrimary = if (primary.luminance() > 0.45f) Color(0xFF1A1116) else Color.White
        val primaryContainer = lerp(seed, Color(0xFF1B1520), 0.50f)
        val secondaryContainer = lerp(seed, Color(0xFF201A24), 0.62f)
        val surface = lerp(Color(0xFF121015), seed, 0.045f)
        val surfaceLow = lerp(Color(0xFF19161D), seed, 0.065f)
        val surfaceContainer = lerp(Color(0xFF201C25), seed, 0.085f)
        val surfaceHigh = lerp(Color(0xFF29242F), seed, 0.11f)
        val surfaceHighest = lerp(Color(0xFF342E3B), seed, 0.135f)
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = Color(0xFFFFF4FA),
            secondary = primary,
            onSecondary = onPrimary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = Color(0xFFF6ECF8),
            background = surface,
            onBackground = Color(0xFFECE6F0),
            surface = surface,
            onSurface = Color(0xFFECE6F0),
            surfaceVariant = surfaceHigh,
            onSurfaceVariant = Color(0xFFC4BDC9),
            surfaceContainerLowest = Color(0xFF0D0B10),
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            outline = Color(0xFF8E8794),
            outlineVariant = Color(0xFF47414D),
        )
    }
}

/** Floating Material 3 Expressive pill toolbar for phone portrait navigation. */
@Composable
internal fun ExpressiveFloatingNavBar(app: AppState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .fillMaxWidth()
            .shadow(16.dp, RoundedCornerShape(32.dp), ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
            .clip(RoundedCornerShape(32.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        app.tabs.forEach { t ->
            val selected = app.tab == t
            val pillColor by animateColorAsState(
                if (selected) scheme.secondaryContainer else Color.Transparent,
                spring(stiffness = Spring.StiffnessMediumLow),
                label = "navPill",
            )
            val iconColor by animateColorAsState(
                if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                tween(180),
                label = "navIcon",
            )
            val indicatorWidth by animateDpAsState(
                if (selected) 56.dp else 36.dp,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                label = "navWidth",
            )
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        app.select(t)
                    }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    Modifier
                        .width(indicatorWidth)
                        .height(32.dp)
                        .clip(CircleShape)
                        .background(pillColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(t.expressiveIcon(), t.label, Modifier.size(22.dp), tint = iconColor)
                }
                Text(
                    t.label,
                    style = body(11.sp, if (selected) FontWeight.Bold else FontWeight.Medium, iconColor),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Material 3 Expressive NavigationRail for tablets, foldables, and landscape phones. */
@Composable
internal fun ExpressiveNavRail(app: AppState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Column(
        modifier
            .fillMaxHeight()
            .background(scheme.surfaceContainer)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
            .width(82.dp)
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        app.tabs.forEach { t ->
            val selected = app.tab == t
            val pillColor by animateColorAsState(
                if (selected) scheme.secondaryContainer else Color.Transparent,
                spring(stiffness = Spring.StiffnessMediumLow),
                label = "railPill",
            )
            val iconColor by animateColorAsState(
                if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                tween(180),
                label = "railIcon",
            )
            Column(
                Modifier
                    .width(68.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        app.select(t)
                    }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    Modifier
                        .width(56.dp)
                        .height(32.dp)
                        .clip(CircleShape)
                        .background(pillColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(t.expressiveIcon(), t.label, Modifier.size(22.dp), tint = iconColor)
                }
                Text(t.label, style = body(11.sp, if (selected) FontWeight.Bold else FontWeight.Medium, iconColor), maxLines = 1)
            }
        }
    }
}

/** Expressive morphing Play/Pause button: circle while paused, rounded squircle while playing. */
@Composable
internal fun ExpressivePlayButton(
    icon: ImageVector,
    description: String?,
    playing: Boolean,
    size: Dp = 74.dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        if (playing) size * 0.28f else size * 0.5f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "playMorph",
    )
    val scale by animateFloatAsState(
        if (pressed) 0.92f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "playScale",
    )
    val bg by animateColorAsState(
        if (playing) scheme.primary else scheme.primaryContainer,
        tween(220),
        label = "playBg",
    )
    val fg by animateColorAsState(
        if (playing) scheme.onPrimary else scheme.onPrimaryContainer,
        tween(220),
        label = "playFg",
    )
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(corner))
            .background(bg)
            .clickable(interactionSource = interaction, indication = null) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(size * 0.44f), tint = fg)
    }
}

/** Android 16 / Material 3 Expressive wavy seek bar: animates a living sine wave while playing and flattens on pause/scrub. */
@Composable
internal fun WavySeekBar(
    fraction: Float,
    playing: Boolean,
    dragging: Boolean,
    onFractionChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onScrubCancel: () -> Unit,
    onTap: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    var lastBucket by remember { mutableIntStateOf(-1) }
    val amplitude by animateFloatAsState(
        if (playing && !dragging) 1f else 0f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "waveAmp",
    )
    val phase = if (playing && !dragging) {
        rememberInfiniteTransition(label = "wave").animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
            label = "wavePhase",
        ).value
    } else 0f

    val activeColor = scheme.primary
    val trackColor = scheme.surfaceContainerHighest

    Box(
        modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTap((o.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                var latest = fraction
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        latest = (o.x / size.width).coerceIn(0f, 1f)
                        lastBucket = (latest * 20).toInt()
                        onFractionChange(latest)
                    },
                    onDragEnd = { onScrubEnd(latest) },
                    onDragCancel = { onScrubCancel() },
                ) { change, _ ->
                    latest = (change.position.x / size.width).coerceIn(0f, 1f)
                    val bucket = (latest * 20).toInt()
                    if (bucket != lastBucket) {
                        lastBucket = bucket
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    onFractionChange(latest)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val cy = size.height / 2f
            val strokePx = 4.dp.toPx()
            val thumbW = if (dragging) 5.dp.toPx() else 4.dp.toPx()
            val thumbH = if (dragging) 22.dp.toPx() else 18.dp.toPx()
            val gap = 6.dp.toPx()
            val splitX = (size.width * fraction).coerceIn(thumbW / 2f, size.width - thumbW / 2f)

            // Unplayed straight track after the thumb gap.
            val trackStart = (splitX + gap).coerceAtMost(size.width)
            if (trackStart < size.width - 1f) {
                drawLine(
                    color = trackColor,
                    start = Offset(trackStart, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
            }

            // Played wavy (or flattened) track up to the thumb gap.
            val activeEnd = (splitX - gap).coerceAtLeast(0f)
            if (activeEnd > 1f) {
                val maxAmp = 3.2.dp.toPx() * amplitude
                if (maxAmp < 0.25f) {
                    drawLine(
                        color = activeColor,
                        start = Offset(0f, cy),
                        end = Offset(activeEnd, cy),
                        strokeWidth = strokePx,
                        cap = StrokeCap.Round,
                    )
                } else {
                    val wavelength = 28.dp.toPx()
                    val step = 2.dp.toPx()
                    val path = Path()
                    var x = 0f
                    var first = true
                    while (x <= activeEnd) {
                        // Gently taper wave amplitude into the thumb so the join stays clean.
                        val edgeFade = ((activeEnd - x) / (wavelength * 0.4f)).coerceIn(0f, 1f)
                        val y = cy + sin((x / wavelength) * 2f * PI.toFloat() - phase) * maxAmp * edgeFade
                        if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
                        x += step
                    }
                    path.lineTo(activeEnd, cy)
                    drawPath(
                        path = path,
                        color = activeColor,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }

            // Expressive vertical pill thumb.
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(splitX - thumbW / 2f, cy - thumbH / 2f),
                size = Size(thumbW, thumbH),
                cornerRadius = CornerRadius(thumbW / 2f),
            )
        }
    }
}

/** Native Material 3 pull-to-refresh container on Android; passthrough on desktop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AndroidPullToRefresh(
    enabled: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!isAndroidPlatform() || !enabled) {
        content()
        return
    }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (refreshing) return@PullToRefreshBox
            refreshing = true
            onRefresh()
            scope.launch {
                delay(650)
                refreshing = false
            }
        },
        modifier = modifier,
    ) {
        content()
    }
}
