package com.moncloudi

import com.moncloudi.player.buildStats
import com.moncloudi.player.formatBitrate
import com.moncloudi.player.formatFps
import com.moncloudi.player.parseNightMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Player pro helpers: night mode parsing, stats building, bitrate/fps formatting. */
class PlayerProTest {

    @Test
    fun nightModeParsingDetectsDynaudnorm() {
        assertTrue(parseNightMode("lavfi=[dynaudnorm=f=150:g=15:p=0.9]"))
        assertTrue(parseNightMode("[lavfi=[dynaudnorm]]"))
        assertFalse(parseNightMode(""))
        assertFalse(parseNightMode(null))
        assertFalse(parseNightMode("lavfi=[eq=brightness=0.1]"))
    }

    @Test
    fun statsAreBuiltFromRawProperties() {
        val stats = buildStats(mapOf(
            "estimated-vf-fps" to "23.976",
            "display-fps" to "60.0",
            "cache-speed" to "5.5MB/s",
            "hwdec-current" to "d3d11va",
            "video-bitrate" to "12300000",
        ))
        assertEquals("23.976", stats.fps)
        assertEquals("60.0", stats.displayFps)
        assertEquals("5.5MB/s", stats.cacheSpeed)
        assertEquals("d3d11va", stats.hwdec)
        assertEquals("12300000", stats.videoBitrate)
        assertNull(stats.avsync)
        assertNull(stats.audioBitrate)
    }

    @Test
    fun bitrateFormatting() {
        assertEquals("12.3 Mbit/s", formatBitrate("12300000"))
        assertEquals("450 kbit/s", formatBitrate("450000"))
        assertEquals("1.0 Mbit/s", formatBitrate("1e6"))
        assertNull(formatBitrate("0"))
        assertNull(formatBitrate("abc"))
        assertNull(formatBitrate(null))
    }

    @Test
    fun fpsFormatting() {
        assertEquals("23.98 fps", formatFps("23.976"))
        assertEquals("24 fps", formatFps("24.0"))
        assertEquals("59.94 fps", formatFps("59.94"))
        assertNull(formatFps("0"))
        assertNull(formatFps(null))
    }
}
