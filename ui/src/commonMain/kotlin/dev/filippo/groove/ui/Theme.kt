package dev.filippo.groove.ui

import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.composed
import dev.filippo.groove.ui.res.Res
import dev.filippo.groove.ui.res.source_serif_display_black
import dev.filippo.groove.ui.res.source_serif_display_bold
import dev.filippo.groove.ui.res.source_serif_display_regular
import dev.filippo.groove.ui.res.source_serif_display_semibold
import org.jetbrains.compose.resources.Font

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

val AppColors = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    secondary = Color(0xFFF2845C),
    background = Color(0xFF120A18),
    surface = Color(0xFF1A1220),
    surfaceVariant = Color(0x1FFFFFFF),
    surfaceContainer = Color(0xFF1E1624),
    surfaceContainerHigh = Color(0xFF261C2C),
    onSurface = Color.White,
    onSurfaceVariant = Color(0x99FFFFFF),
    outline = Color(0x33FFFFFF),
)

object Ink {
    val primary = Color.White
    val secondary = Color.White.copy(alpha = 0.6f)
    val tertiary = Color.White.copy(alpha = 0.38f)
    val hairline = Color.White.copy(alpha = 0.06f)
    val stroke = Color.White.copy(alpha = 0.12f)
    val fill = Color.White.copy(alpha = 0.1f)
}

/** Display face for headlines: serif in Editorial style, crisp sans in Modern and Minimal. */
@Composable
fun display(size: TextUnit, weight: FontWeight = FontWeight.Bold): TextStyle {
    val family = if ((activePrefs?.visualStyle ?: VisualStyle.Editorial) == VisualStyle.Editorial) serifFamily() else FontFamily.SansSerif
    return TextStyle(fontFamily = family, fontWeight = weight, fontSize = size, lineHeight = size * 1.1f, letterSpacing = (-0.01).em, color = Ink.primary)
}

@Composable
private fun serifFamily(): FontFamily = FontFamily(
    Font(Res.font.source_serif_display_regular, FontWeight.Normal),
    Font(Res.font.source_serif_display_semibold, FontWeight.SemiBold),
    Font(Res.font.source_serif_display_bold, FontWeight.Bold),
    Font(Res.font.source_serif_display_black, FontWeight.Black),
)

/** Small, widely tracked uppercase label face. */
fun kicker(size: TextUnit = 10.sp) =
    TextStyle(fontWeight = FontWeight.Bold, fontSize = size, letterSpacing = 0.16.em)

fun body(size: TextUnit = 14.sp, weight: FontWeight = FontWeight.Normal, color: Color = Ink.primary) =
    TextStyle(fontSize = size, fontWeight = weight, color = color)

@Composable
fun Kicker(text: String, modifier: Modifier = Modifier, size: TextUnit = 10.sp, color: Color = Ink.secondary) {
    Text(text.uppercase(), modifier, style = kicker(size), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Short white bar used under headlines. */
@Composable
fun TitleRule(modifier: Modifier = Modifier, width: Dp = 48.dp) {
    Box(modifier.width(width).height(3.dp).background(Color.White))
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, size: TextUnit = 24.sp, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title, Modifier.weight(1f, fill = false).then(if (onClick != null) Modifier.tap(onClick = onClick) else Modifier),
                style = display(size), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (onClick != null) {
                androidx.compose.material3.Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, "See all",
                    Modifier.padding(start = 2.dp).size(22.dp).tap(onClick = onClick), tint = Ink.secondary,
                )
            }
        }
        trailing()
    }
}

/** Frosted card: a dark translucent fill with a hairline border, floating over the ambient backdrop. */
fun Modifier.glassCard(radius: Dp = 22.dp, tint: Color = Color.Transparent, shadow: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .then(if (shadow) Modifier.shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f)) else Modifier)
        .clip(shape)
        .background(Color(0x40150F1C))
        .background(Brush.horizontalGradient(listOf(tint.copy(alpha = tint.alpha * 0.16f), Color.Transparent)))
        .border(1.dp, Ink.stroke, shape)
}

/** Opaque card for dialogs, which have no page behind them to frost. */
fun Modifier.dialogCard(): Modifier {
    val shape = RoundedCornerShape(24.dp)
    return this
        .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
        .clip(shape)
        .background(Color(0xFF1B1A21))
        .border(1.dp, Ink.stroke, shape)
}

/** Runs [action] on a right-click (mouse or trackpad); touch screens use long-press instead. */
fun Modifier.onRightClick(action: () -> Unit): Modifier = pointerInput(action) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                event.changes.forEach { it.consume() }
                action()
            }
        }
    }
}

/** Clickable without the Material ripple; the design uses its own pressed states. */
fun Modifier.tap(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = null, enabled = enabled, onClick = onClick)

@Composable
private fun Pill(
    title: String,
    icon: ImageVector?,
    foreground: Color,
    background: Color,
    border: Color?,
    height: Dp,
    modifier: Modifier,
    uppercase: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    busy: Boolean = false,
) {
    Row(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(background)
            .then(if (border != null) Modifier.border(1.dp, border, CircleShape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (uppercase) 20.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), color = foreground, strokeWidth = 2.dp, trackColor = foreground.copy(alpha = 0.15f))
        else if (icon != null) Icon(icon, null, Modifier.size(if (uppercase) 15.dp else 14.dp), tint = foreground)
        Text(
            if (uppercase) title.uppercase() else title,
            style = if (uppercase) kicker(11.sp).copy(letterSpacing = 0.12.em) else body(13.sp, FontWeight.SemiBold),
            color = foreground,
            maxLines = 1,
        )
    }
}

/** Solid white pill, the primary action. */
@Composable
fun AccentButton(title: String, icon: ImageVector?, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) =
    Pill(title, icon, Color.Black, Color.White.copy(alpha = if (enabled || busy) 1f else 0.4f), null, 40.dp, modifier, true, enabled && !busy, onClick, busy)

/** Translucent pill, the secondary action. */
@Composable
fun OutlineButton(title: String, icon: ImageVector?, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Pill(title, icon, Color.White, Ink.fill, Color.White.copy(alpha = 0.2f), 40.dp, modifier, true, enabled, onClick)

/** Small sentence-case pill for section actions. */
@Composable
fun PillButton(title: String, icon: ImageVector? = null, filled: Boolean = false, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Pill(
        title, icon, if (filled) Color.Black else Color.White,
        if (filled) Color.White.copy(alpha = if (enabled) 1f else 0.4f) else Ink.fill, null, 34.dp, modifier, false, enabled, onClick,
    )

@Composable
fun FilterChip(title: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (selected) Color.White else Ink.fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = body(13.sp, FontWeight.SemiBold), color = if (selected) Color.Black else Color.White, maxLines = 1)
    }
}

/** Round glass icon button. */
@Composable
fun CircleIconButton(icon: ImageVector, description: String?, modifier: Modifier = Modifier, size: Dp = 40.dp, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.25f)).border(1.dp, Ink.stroke, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(size * 0.45f), tint = tint) }
}

/** Plain icon button with a soft circular highlight when on. */
@Composable
fun BarIcon(icon: ImageVector, description: String?, on: Boolean = false, accent: Color = Color.White, size: Dp = 40.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (on) accent.copy(alpha = 0.18f) else Color.Transparent).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(size * 0.5f), tint = if (on) accent else if (enabled) Ink.secondary else Ink.tertiary)
    }
}

/** Round white play button. */
@Composable
fun PlayCircle(icon: ImageVector, description: String?, size: Dp = 44.dp, glow: Color = Color.Transparent, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .shadow(14.dp, CircleShape, ambientColor = glow, spotColor = glow)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(size * 0.46f), tint = Color.Black) }
}

/** Soft light sweep across placeholder shapes while content loads. */
fun Modifier.shimmer(): Modifier = composedShimmer(this)

@Composable
private fun shimmerPhase(): State<Float> {
    val t = rememberInfiniteTransition()
    return t.animateFloat(-1f, 1.6f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart))
}

private fun composedShimmer(m: Modifier): Modifier = m.then(
    Modifier.composed {
        val phase by shimmerPhase()
        Modifier.drawWithContent {
            drawContent()
            val w = size.width
            val x = phase * w
            drawRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent),
                    start = Offset(x, 0f), end = Offset(x + w * 0.6f, 0f),
                ),
            )
        }
    },
)

@Composable
fun SkeletonBlock(modifier: Modifier = Modifier, width: Dp? = null, height: Dp, corner: Dp = 4.dp) {
    Box(
        (if (width != null) modifier.width(width) else modifier.fillMaxWidth())
            .height(height)
            .clip(RoundedCornerShape(corner))
            .background(Color.White.copy(alpha = 0.08f)),
    )
}

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 20.dp) {
    CircularProgressIndicator(modifier.size(size), color = Color.White, strokeWidth = 2.dp, trackColor = Color.White.copy(alpha = 0.15f))
}

@Composable
fun EmptyState(title: String, message: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 60.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = display(22.sp, FontWeight.SemiBold))
        if (message != null) {
            Spacer(Modifier.height(8.dp))
            Text(message, style = body(14.sp, color = Ink.secondary), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
fun WithContentColor(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, content = content)

val PageShape: Shape = RoundedCornerShape(22.dp)

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

/** Shows the cached copy straight away (if any), then the fresh result. */
@Composable
fun <T> load(vararg keys: Any?, cached: () -> T? = { null }, block: suspend () -> T): State<Load<T>> {
    // Offline, only saved copies show; going back online loads again.
    val offline = LocalApp.current.offline
    return produceState<Load<T>>(cached()?.let { Load.Ok(it) } ?: if (offline) Load.Failed(OFFLINE) else Load.Loading, *keys, offline) {
        val stale = cached()
        value = stale?.let { Load.Ok(it) } ?: if (offline) Load.Failed(OFFLINE) else Load.Loading
        if (offline) return@produceState
        try {
            value = Load.Ok(block())
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (stale == null) value = Load.Failed(e.message ?: "Something went wrong")
        }
    }
}

const val OFFLINE = "offline"

@Composable
fun <T> Loaded(state: Load<T>, content: @Composable (T) -> Unit) {
    when (state) {
        Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
        is Load.Failed -> if (state.message == OFFLINE) {
            EmptyState("Not downloaded", "You're offline. What you've downloaded is on Home.", Modifier.fillMaxSize())
        } else {
            EmptyState("Couldn't load", state.message, Modifier.fillMaxSize())
        }
        is Load.Ok -> content(state.value)
    }
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

fun formatTotal(songs: List<dev.filippo.groove.subsonic.Song>): String {
    val minutes = songs.sumOf { it.duration } / 60
    val length = if (minutes >= 60) "${minutes / 60} hr ${minutes % 60} min" else "$minutes min"
    return "${songs.size} songs · $length"
}

fun plural(n: Int, word: String, words: String = word + "s") = if (n == 1) "1 $word" else "$n $words"
