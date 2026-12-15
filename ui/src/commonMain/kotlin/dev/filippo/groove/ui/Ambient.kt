package dev.filippo.groove.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/** Mesh points (x, y in 0..1) for the 3x3 colours, slightly off-grid so the glow sits off-centre. */
private val meshPoints = listOf(
    0f to 0f, 0.62f to 0f, 1f to 0f,
    0f to 0.42f, 0.55f to 0.5f, 1f to 0.62f,
    0f to 1f, 0.4f to 1f, 1f to 1f,
)

/** Drifting colour wash built from a palette; follows VisualStyle (drifting / static / plain dark). */
@Composable
fun AmbientBackground(palette: Palette, modifier: Modifier = Modifier, drifting: Boolean = true) {
    if (LocalExpressive.current) {
        val scheme = MaterialTheme.colorScheme
        val surface by animateColorAsState(scheme.surface, tween(420), label = "m3BgSurface")
        val glow by animateColorAsState(scheme.primaryContainer, tween(420), label = "m3BgGlow")
        Box(
            Modifier.fillMaxSize().then(modifier).drawWithCache {
                val wash = Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = 0.24f), surface.copy(alpha = 0f)),
                    center = Offset(size.width * 0.5f, size.height * 0.12f),
                    radius = max(size.width, size.height) * 0.78f,
                )
                onDrawBehind {
                    drawRect(surface)
                    drawRect(wash)
                }
            },
        )
        return
    }
    val style = activePrefs?.visualStyle ?: VisualStyle.Editorial
    if (style == VisualStyle.Minimal) {
        Box(Modifier.fillMaxSize().then(modifier).drawWithCache { onDrawBehind { drawRect(Color(0xFF141418)) } })
        return
    }
    val colors = palette.meshColors.map { animateColorAsState(it, tween(1200), label = "mesh").value }
    // Stepped a few times a second: the drift moves under a pixel per step, and each step re-blurs the frosted bars above it.
    var t by remember { mutableFloatStateOf(0f) }
    if (drifting && style == VisualStyle.Editorial) {
        LaunchedEffect(Unit) {
            val base = t
            val start = TimeSource.Monotonic.markNow()
            while (true) {
                t = (base + start.elapsedNow().inWholeMilliseconds / 47_000f) % 1f
                delay(320)
            }
        }
    }

    Box(Modifier.fillMaxSize().then(modifier).drawWithCache { onDrawBehind { drawRect(colors[0]) } }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val a = (t * 2 * PI).toFloat()
                    scaleX = 1.18f + 0.05f * sin(a)
                    scaleY = scaleX
                    translationX = size.width * 0.03f * sin(a)
                    translationY = size.height * 0.025f * sin(a * 2 + 1)
                }
                .drawWithCache {
                    val radius = max(size.width, size.height) * 0.62f
                    val glows = meshPoints.mapIndexed { i, (x, y) ->
                        val center = Offset(x * size.width, y * size.height)
                        Brush.radialGradient(listOf(colors[i], colors[i].copy(alpha = 0f)), center, radius * if (i == 4) 1.1f else 0.85f)
                    }
                    onDrawBehind {
                        glows.forEach { drawRect(it) }
                        drawRect(Color.Black.copy(alpha = 0.12f))
                    }
                },
        )
    }
}
