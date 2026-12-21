package com.moncloudi

import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.moncloudi.core.SourcePreferences
import com.moncloudi.player.SmartPicker
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Smart Source Picker: every scoring rule, including the MPEG-TS false-positive guard. */
class SmartPickerTest {
    private fun link(name: String, quality: Int = 1080, url: String = "https://cdn.example/video.m3u8"): ExtractorLink =
        runBlocking { newExtractorLink("TestProvider", name, url, ExtractorLinkType.M3U8) { this.quality = quality } }

    private val default = SourcePreferences()

    @Test
    fun unknownQualityRanksJustUnder720p() {
        assertEquals(719, SmartPicker.qualityRank(link("Adaptive", quality = 0)))
        assertEquals(719, SmartPicker.qualityRank(link("Adaptive", quality = -1)))
        assertEquals(1080, SmartPicker.qualityRank(link("Full HD", quality = 1080)))
    }

    @Test
    fun localServerBeatsHigherQualityWebSource() {
        val plex = link("Plex · Direct Play", quality = 1080)
        val web4k = link("FrenchStream · VF 2160p", quality = 2160)
        assertTrue(SmartPicker.score(plex, default, null) > SmartPicker.score(web4k, default, null))
    }

    @Test
    fun localServerBonusCanBeDisabled() {
        val prefs = default.copy(preferLocalServers = false)
        val plex = link("Plex · Direct Play", quality = 1080)
        val web4k = link("FrenchStream · 2160p", quality = 2160)
        assertTrue(SmartPicker.score(web4k, prefs, null) > SmartPicker.score(plex, prefs, null))
    }

    @Test
    fun preferredLanguageOrderDecides() {
        val vf = link("Site A · VF 1080p", quality = 1080)
        val vostfr = link("Site B · VOSTFR 1080p", quality = 1080)
        // Default list: VF before VOSTFR.
        assertTrue(SmartPicker.score(vf, default, null) > SmartPicker.score(vostfr, default, null))
        // Reversed preference: VOSTFR wins.
        val reversed = default.copy(preferredLanguages = listOf("VOSTFR", "VF"))
        assertTrue(SmartPicker.score(vostfr, reversed, null) > SmartPicker.score(vf, reversed, null))
        // No language tag at all: no bonus, scores equal.
        val plain = link("Site C 1080p", quality = 1080)
        assertEquals(SmartPicker.score(plain, default, null), SmartPicker.score(link("Site D 1080p", quality = 1080), default, null))
    }

    @Test
    fun languageTagMatchesWholeWordsOnly() {
        assertEquals("VF", SmartPicker.languageTag(link("Site · VF 1080p"), default.preferredLanguages))
        assertNull(SmartPicker.languageTag(link("Site · VFF 1080p"), listOf("VF")))
        assertEquals("VFF", SmartPicker.languageTag(link("Site · VFF 1080p"), listOf("VFF")))
        assertNull(SmartPicker.languageTag(link("Site 1080p"), default.preferredLanguages))
    }

    @Test
    fun camRipIsPenalizedButStillPlayableIfAlone() {
        // No language tag on either side: this test isolates the CAM rule and the quality tiebreak.
        val cam = link("Site · CAM 2160p", quality = 2160)
        val clean = link("Site · 720p", quality = 720)
        assertTrue(SmartPicker.isCamTs(cam))
        assertTrue(SmartPicker.score(clean, default, null) > SmartPicker.score(cam, default, null))
        // With the filter off, the 4K CAM wins on quality.
        val noFilter = default.copy(excludeCamTs = false)
        assertTrue(SmartPicker.score(cam, noFilter, null) > SmartPicker.score(clean, noFilter, null))
    }

    @Test
    fun mpegTsLiveStreamIsNotMistakenForATelesync() {
        // The classic false positive: live IPTV links are MPEG-TS / .ts files.
        val live = link("IPTV · Salon · MPEG-TS", quality = 1080, url = "http://iptv.example/live/user/pass/42.ts")
        val hls = link("IPTV · Salon · HLS", quality = 1080, url = "http://iptv.example/live/user/pass/42.m3u8")
        assertFalse(SmartPicker.isCamTs(live))
        assertFalse(SmartPicker.isCamTs(hls))
        assertEquals(SmartPicker.score(live, default, null), SmartPicker.score(hls, default, null))
    }

    @Test
    fun resolutionTargetScoring() {
        val full = link("Site · 1080p", quality = 1080)
        val low = link("Site · 480p", quality = 480)
        // Cap 1080: 1080p meets the target (+30), 480p gets a scaled partial bonus.
        assertTrue(SmartPicker.score(full, default, 1080) > SmartPicker.score(low, default, 1080))
        // No cap: 2160p target, 1080p gets a partial bonus.
        val uhd = link("Site · 2160p", quality = 2160)
        assertTrue(SmartPicker.score(uhd, default, null) > SmartPicker.score(full, default, null))
    }

    @Test
    fun qualityTiebreakKeepsBestQualityAmongEquals() {
        val high = link("Site A 1080p", quality = 1080)
        val low = link("Site B 720p", quality = 720)
        assertTrue(SmartPicker.score(high, default, null) > SmartPicker.score(low, default, null))
    }
}
