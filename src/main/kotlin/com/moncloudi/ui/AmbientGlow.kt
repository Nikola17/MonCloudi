package com.moncloudi.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import com.moncloudi.core.Store
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Ambient Glow (HBO Max style): two representative colors of a poster/backdrop, projected as soft
 * radial halos behind the hero and the details header. Colors are extracted from a 16×16 sampling
 * of the image (already cached by [ImageLoader]) and memoized per URL.
 */
object AmbientGlow {

    /** The two halo colors of an image. */
    data class GlowColors(val dominant: Color, val vibrant: Color)

    private val cache = ConcurrentHashMap<String, GlowColors>()

    fun cached(url: String): GlowColors? = cache[url]

    /** Fallback when an image has no usable pixel (transparent, tiny…): the app's own accents. */
    private val fallback = GlowColors(Color(0xFF3D50FA), Color(0xFF7B61FF))

    /**
     * Extracts the two glow colors from raw ARGB pixels. Pure function (unit tested):
     * [dominant] is the average of the usable pixels, [vibrant] the most saturated mid-bright
     * hue averaged with its neighbors. Near-transparent, near-black and near-white pixels are
     * ignored: they would make a gray or invisible halo.
     */
    fun extract(argb: IntArray): GlowColors {
        val usable = argb.filter { pixel ->
            if (pixel ushr 24 < 128) return@filter false
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            max(max(r, g), b) > 24 && min(min(r, g), b) < 245
        }
        if (usable.isEmpty()) return fallback

        var r = 0L
        var g = 0L
        var b = 0L
        usable.forEach { pixel ->
            r += (pixel shr 16) and 0xFF
            g += (pixel shr 8) and 0xFF
            b += pixel and 0xFF
        }
        val n = usable.size
        val dominant = Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())

        // HSV of every usable pixel; the vibrant pick favors saturated hues, with a mild
        // penalty for very dark or blown-out colors (they make poor halos).
        data class Hsv(val pixel: Int, val h: Float, val s: Float, val v: Float)
        val hsv = usable.map { pixel ->
            val hsb = java.awt.Color.RGBtoHSB((pixel shr 16) and 0xFF, (pixel shr 8) and 0xFF, pixel and 0xFF, null)
            Hsv(pixel, hsb[0], hsb[1], hsb[2])
        }
        val best = hsv.maxByOrNull { it.s * (1f - 0.5f * abs(it.v - 0.55f)) } ?: return GlowColors(dominant, dominant)
        val neighbors = hsv.filter { abs(it.h - best.h) < 0.08f && it.s > 0.2f }
        if (neighbors.isEmpty()) return GlowColors(dominant, Color(best.pixel))
        var vr = 0L
        var vg = 0L
        var vb = 0L
        neighbors.forEach { pixel ->
            vr += (pixel.pixel shr 16) and 0xFF
            vg += (pixel.pixel shr 8) and 0xFF
            vb += pixel.pixel and 0xFF
        }
        val vibrant = Color((vr / neighbors.size).toInt(), (vg / neighbors.size).toInt(), (vb / neighbors.size).toInt())

        // A gray dominant would make a dull halo: blend it towards the vibrant hue.
        val hsb = java.awt.Color.RGBtoHSB(
            (dominant.red * 255).toInt(), (dominant.green * 255).toInt(), (dominant.blue * 255).toInt(), null,
        )
        val boosted = if (hsb[1] < 0.18f) blend(dominant, vibrant, 0.5f) else dominant
        return GlowColors(boosted, vibrant)
    }

    private fun blend(a: Color, b: Color, ratio: Float): Color = Color(
        (a.red * (1 - ratio) + b.red * ratio).coerceIn(0f, 1f),
        (a.green * (1 - ratio) + b.green * ratio).coerceIn(0f, 1f),
        (a.blue * (1 - ratio) + b.blue * ratio).coerceIn(0f, 1f),
    )

    /** Colors of an image URL (loaded through the shared image cache), null when unavailable. */
    suspend fun colorsFor(url: String?, headers: Map<String, String>? = null): GlowColors? {
        if (url == null || !Store.settings.ambientGlow) return null
        cache[url]?.let { return it }
        val bitmap: ImageBitmap = ImageLoader.load(url, headers) ?: return null
        val colors = runCatching {
            val pm = bitmap.toPixelMap()
            val stepX = (pm.width / 16).coerceAtLeast(1)
            val stepY = (pm.height / 16).coerceAtLeast(1)
            val samples = ArrayList<Int>(256)
            var y = 0
            while (y < pm.height) {
                var x = 0
                while (x < pm.width) {
                    samples += pm.buffer[y * pm.width + x]
                    x += stepX
                }
                y += stepY
            }
            extract(samples.toIntArray())
        }.getOrNull() ?: return null
        cache[url] = colors
        return colors
    }
}

/** Remembers the glow colors of an image URL, loading them in the background. */
@Composable
fun rememberGlowColors(url: String?, headers: Map<String, String>? = null): AmbientGlow.GlowColors? {
    var colors by remember(url) { mutableStateOf(url?.let { AmbientGlow.cached(it) }) }
    LaunchedEffect(url, headers, Store.settings.ambientGlow) {
        if (Store.settings.ambientGlow) colors = AmbientGlow.colorsFor(url, headers)
    }
    return colors
}

/**
 * Soft radial halos in the two glow colors, drawn behind the content of [modifier].
 * No-op when the glow is disabled or the colors are unknown.
 */
@Composable
fun AmbientGlowBox(colors: AmbientGlow.GlowColors?, modifier: Modifier = Modifier, alpha: Float = 0.28f) {
    if (colors == null || !Store.settings.ambientGlow) return
    Box(modifier.drawBehind {
        drawRect(
            Brush.radialGradient(
                0f to colors.dominant.copy(alpha = alpha),
                1f to Color.Transparent,
                center = Offset(size.width * 0.30f, size.height * 0.35f),
                radius = size.maxDimension * 0.95f,
            ),
        )
        drawRect(
            Brush.radialGradient(
                0f to colors.vibrant.copy(alpha = alpha * 0.75f),
                1f to Color.Transparent,
                center = Offset(size.width * 0.78f, size.height * 0.75f),
                radius = size.maxDimension * 0.85f,
            ),
        )
    })
}
