package com.moncloudi

import com.moncloudi.ui.AmbientGlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ambient Glow color extraction: dominant average, vibrant saturated pick, useless pixels ignored. */
class AmbientGlowTest {

    private fun argb(r: Int, g: Int, b: Int, a: Int = 255): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun uniformRedImageGivesRedGlow() {
        val pixels = IntArray(256) { argb(200, 30, 40) }
        val colors = AmbientGlow.extract(pixels)
        assertTrue(colors.dominant.red > 0.6f, "dominant red = ${colors.dominant.red}")
        assertTrue(colors.dominant.green < 0.3f)
        assertTrue(colors.vibrant.red > 0.6f, "vibrant red = ${colors.vibrant.red}")
    }

    @Test
    fun vibrantPicksTheSaturatedHue() {
        // Majority of saturated blue, with a few saturated orange pixels.
        val pixels = IntArray(240) { argb(30, 60, 200) } + IntArray(16) { argb(255, 140, 0) }
        val colors = AmbientGlow.extract(pixels)
        // Dominant stays close to the majority (blue, saturated enough to avoid the gray boost).
        assertTrue(colors.dominant.blue > colors.dominant.red, "dominant = ${colors.dominant}")
        // Vibrant is the orange hue.
        assertTrue(colors.vibrant.red > 0.8f, "vibrant = ${colors.vibrant}")
        assertTrue(colors.vibrant.green in 0.3f..0.8f)
        assertTrue(colors.vibrant.blue < 0.2f)
    }

    @Test
    fun grayDominantIsBoostedTowardsTheVibrantHue() {
        // Desaturated majority + saturated minority: the dominant is blended towards the vibrant.
        val pixels = IntArray(240) { argb(70, 80, 100) } + IntArray(16) { argb(255, 140, 0) }
        val colors = AmbientGlow.extract(pixels)
        // Plain average would be blue-gray (blue > red); the boost moves it towards the orange.
        assertTrue(colors.dominant.red > 0.5f, "boosted dominant = ${colors.dominant}")
        assertTrue(colors.vibrant.red > 0.8f)
    }

    @Test
    fun transparentAndExtremePixelsAreIgnored() {
        // Fully transparent red + pure black + pure white must not influence the result.
        val pixels = intArrayOf(argb(255, 0, 0, 0), argb(0, 0, 0), argb(255, 255, 255)) +
            IntArray(64) { argb(20, 120, 60) }
        val colors = AmbientGlow.extract(pixels)
        assertTrue(colors.dominant.green > 0.3f, "dominant = ${colors.dominant}")
        assertTrue(colors.dominant.red < 0.2f)
    }

    @Test
    fun emptyOrUselessImageFallsBack() {
        val colors = AmbientGlow.extract(intArrayOf(argb(0, 0, 0, 0), argb(0, 0, 0), argb(255, 255, 255)))
        // Fallback = the app's accent colors, not black.
        assertTrue(colors.dominant.blue > 0.5f, "fallback = ${colors.dominant}")
    }

    @Test
    fun grayImageStillReturnsUsableColors() {
        val pixels = IntArray(64) { argb(128, 128, 128) }
        val colors = AmbientGlow.extract(pixels)
        // No crash, and both colors are the gray tone (a gray poster makes a gray halo).
        assertEquals(0.5f, colors.dominant.red, absoluteTolerance = 0.05f)
        assertEquals(colors.dominant.red, colors.dominant.green, absoluteTolerance = 0.02f)
    }
}
