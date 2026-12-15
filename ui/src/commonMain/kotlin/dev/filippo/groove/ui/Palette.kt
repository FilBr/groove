package dev.filippo.groove.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlin.math.max
import kotlin.math.min

/** Colours derived from a cover: a vivid accent and a dark tint for surfaces. Ported from the Mac app. */
data class Palette(val accent: Color, val background: Color) {
    val onAccent: Color get() = if (accent.luminance() > 0.55f) Color.Black else Color.White

    /** 3x3 mesh colours, row by row: dark edges with an accent glow in the middle. */
    val meshColors: List<Color>
        get() {
            val dark = tone(background, 0f, 1.1f, 0.5f)
            val base = tone(background, 0f, 1.3f, 1.4f)
            val shifted = tone(background, 0.07f, 1.4f, 1.8f)
            val dim = tone(accent, -0.05f, 1.1f, 0.55f)
            val glow = tone(accent, 0f, 1.15f, 0.95f)
            return listOf(dark, shifted, dark, dim, glow, base, dark, dim, dark)
        }

    companion object {
        private val Default = Palette(accent = Color(0.95f, 0.52f, 0.32f), background = Color(0.22f, 0.09f, 0.28f))
        val Fallback: Palette get() = activePrefs?.accent?.color?.let { Default.copy(accent = it) } ?: Default

        /** Builds a palette from ARGB pixels of a small (e.g. 32x32) downscaled cover. */
        fun extract(pixels: IntArray): Palette {
            if (pixels.isEmpty()) return Default
            val buckets = 36
            val weight = DoubleArray(buckets)
            val sums = Array(buckets) { DoubleArray(3) }
            var ar = 0.0; var ag = 0.0; var ab = 0.0
            for (p in pixels) {
                val r = ((p shr 16) and 0xFF) / 255.0
                val g = ((p shr 8) and 0xFF) / 255.0
                val b = (p and 0xFF) / 255.0
                ar += r; ag += g; ab += b
                val (h, s, v) = hsv(r, g, b)
                if (s <= 0.22 || v <= 0.28) continue
                val k = min((h * buckets).toInt(), buckets - 1)
                val w = s * s * v
                weight[k] += w
                sums[k][0] += r * w; sums[k][1] += g * w; sums[k][2] += b * w
            }
            val n = pixels.size.toDouble()
            val average = doubleArrayOf(ar / n, ag / n, ab / n)
            val smoothed = DoubleArray(buckets) { k ->
                weight[(k + buckets - 1) % buckets] * 0.5 + weight[k] + weight[(k + 1) % buckets] * 0.5
            }
            val best = smoothed.indices.maxBy { smoothed[it] }
            val accent = if (weight[best] < 1.5) {
                adjusted(average, 0.0..0.12, 0.9..0.95)
            } else {
                val w = weight[best]
                adjusted(doubleArrayOf(sums[best][0] / w, sums[best][1] / w, sums[best][2] / w), 0.45..0.85, 0.78..1.0)
            }
            return Palette(accent, adjusted(average, 0.0..0.6, 0.14..0.24))
        }
    }
}

private fun hsv(r: Double, g: Double, b: Double): Triple<Double, Double, Double> {
    val mx = max(r, max(g, b))
    val mn = min(r, min(g, b))
    val d = mx - mn
    val h = when {
        d == 0.0 -> 0.0
        mx == r -> ((g - b) / d).mod(6.0) / 6
        mx == g -> ((b - r) / d + 2) / 6
        else -> ((r - g) / d + 4) / 6
    }
    return Triple(h, if (mx == 0.0) 0.0 else d / mx, mx)
}

private fun fromHsv(h: Double, s: Double, v: Double): Color {
    val hue = ((h % 1.0) + 1.0) % 1.0
    return Color.hsv((hue * 360).toFloat().coerceIn(0f, 359.99f), s.toFloat().coerceIn(0f, 1f), v.toFloat().coerceIn(0f, 1f))
}

private fun adjusted(rgb: DoubleArray, saturation: ClosedFloatingPointRange<Double>, brightness: ClosedFloatingPointRange<Double>): Color {
    val (h, s, v) = hsv(rgb[0], rgb[1], rgb[2])
    return fromHsv(h, s.coerceIn(saturation), v.coerceIn(brightness))
}

private fun tone(color: Color, hueShift: Float, saturation: Float, brightness: Float): Color {
    val (h, s, v) = hsv(color.red.toDouble(), color.green.toDouble(), color.blue.toDouble())
    return fromHsv(h + hueShift, min(s * saturation, 1.0), min(v * brightness, 1.0))
}

/** Prepares a request whose result can be read back as pixels (no hardware bitmaps on Android). */
expect fun ImageRequest.Builder.readablePixels(): ImageRequest.Builder

expect fun coil3.Image.toImageBitmap(): ImageBitmap

private val paletteCache = mutableMapOf<String, Palette>()

internal fun clearPaletteCache() {
    paletteCache.clear()
}

/** Loads the palette of a cover URL, cached per URL; null until it's known. */
@Composable
fun rememberPalette(url: String?, headers: Map<String, String>): Palette? {
    val context = LocalPlatformContext.current
    val app = LocalApp.current
    val loader = SingletonImageLoader.get(context)
    var extracted by remember(url, app.libraryVersion) { mutableStateOf(url?.let { paletteCache[it] }) }
    val fixed = activePrefs?.accent?.color
    val palette = if (fixed == null) extracted else extracted?.copy(accent = fixed)
    LaunchedEffect(url, app.libraryVersion) {
        if (url == null || extracted != null) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(url).size(32, 32).withHeaders(headers).readablePixels().build()
        val result = loader.execute(request) as? SuccessResult ?: return@LaunchedEffect
        val bitmap = result.image.toImageBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(pixels)
        Palette.extract(pixels).also { paletteCache[url] = it; extracted = it }
    }
    return palette
}
