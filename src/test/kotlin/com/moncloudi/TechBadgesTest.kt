package com.moncloudi

import com.moncloudi.ui.TechBadges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Technical badges parsed from source names (4K, DV, HDR, ATMOS, VF…). */
class TechBadgesTest {

    @Test
    fun fullQualitySourceName() {
        assertEquals(
            listOf("4K UHD", "DOLBY VISION", "HDR10+", "ATMOS", "5.1", "MULTI"),
            TechBadges.of("Torrentio · Dune 2160p DV HDR10+ ATMOS 5.1 MULTI"),
        )
    }

    @Test
    fun frenchVersionsAreDistinguished() {
        assertEquals(listOf("VF"), TechBadges.of("French Stream · Film 1080p VF"))
        assertEquals(listOf("VF"), TechBadges.of("Addon · Film TRUEFRENCH 720p"))
        assertEquals(listOf("VOSTFR"), TechBadges.of("Addon · Film 1080p VOSTFR"))
        assertEquals(listOf("MULTI"), TechBadges.of("Addon · Film MULTI 1080p"))
        // VOSTFR wins over VF when both appear.
        assertEquals(listOf("VOSTFR"), TechBadges.of("Addon · Film VF VOSTFR"))
    }

    @Test
    fun plainNamesGiveNoBadge() {
        assertTrue(TechBadges.of("Plex · Direct Play").contains("DIRECT PLAY"))
        assertTrue(TechBadges.of("Film sans prétention").isEmpty())
        assertTrue(TechBadges.of("").isEmpty())
    }

    @Test
    fun hdrWithoutPlusIsPlainHdr() {
        assertEquals(listOf("4K UHD", "HDR"), TechBadges.of("Film 4K HDR 1080p"))
        assertEquals(listOf("HDR10+"), TechBadges.of("Film HDR10+"))
    }
}
