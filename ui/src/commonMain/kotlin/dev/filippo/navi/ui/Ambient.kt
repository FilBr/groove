package dev.filippo.navi.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** Mesh points (x, y in 0..1) for the 3x3 colours, slightly off-grid so the glow sits off-centre. */
private val meshPoints = listOf(
    0f to 0f, 0.62f to 0f, 1f to 0f,
    0f to 0.42f, 0.55f to 0.5f, 1f to 0.62f,
    0f to 1f, 0.4f to 1f, 1f to 1f,
)

/**
 * Drifting colour wash built from a palette, approximating the Mac mesh with radial glows.
 * Colours cross-fade on palette changes; the drift only transforms the cached layer, so frames stay cheap.
 */
@Composable
fun AmbientBackground(palette: Palette, modifier: Modifier = Modifier) {
    val target = palette.meshColors
    val colors = target.map { animateColorAsState(it, tween(1200), label = "mesh").value }
    val drift = rememberInfiniteTransition(label = "drift")
    val t by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(47_000, easing = LinearEasing), RepeatMode.Restart), label = "t")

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
