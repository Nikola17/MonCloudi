package com.moncloudi.tv

import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.SourcePreferences
import com.moncloudi.tv.providers.TvNuvioEngine
import com.moncloudi.tv.providers.TvSmartPicker
import com.moncloudi.tv.ui.TvHubs
import com.moncloudi.tv.ui.TvMoods
import com.moncloudi.tv.ui.TvTechBadges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvV4ParityTest {
    @Test
    fun smartPickerPrioritizesLocalServerVfAndPenalizesCamAndOversized() {
        val prefs = SourcePreferences(
            preferLocalServers = true,
            preferredLanguages = listOf("VF", "VFF", "MULTI", "VOSTFR"),
            excludeCamTs = true,
            maxFileSizeGb = 12.0,
        )
        val local = PlayableLink("Plex · Direct Play · 1080p · VF · 4.2 Go", "https://lan/plex.mkv", 1080)
        val huge4k = PlayableLink("Stremio · 2160p · VF · 42 GB", "https://cdn/huge.mkv", 2160)
        val cam = PlayableLink("Web · HDCAM · VF", "https://cdn/cam.mp4", 720)
        val good1080 = PlayableLink("Stremio · 1080p · MULTI · 3.1 Go", "https://cdn/good.mkv", 1080)

        assertTrue(TvSmartPicker.score(local, prefs, null) > TvSmartPicker.score(good1080, prefs, null))
        assertTrue(TvSmartPicker.score(good1080, prefs, null) > TvSmartPicker.score(huge4k, prefs, null))
        assertTrue(TvSmartPicker.score(good1080, prefs, null) > TvSmartPicker.score(cam, prefs, null))
        assertEquals(42.0, TvSmartPicker.fileSizeGb(huge4k)!!, 0.05)
    }

    @Test
    fun nuvioParsesWrappedStreamsAndStringQualities() {
        val json = """
            {
              "streams": [
                {
                  "name": "Serveur Alpha",
                  "title": "4K HDR10 VF · 9.5 Go",
                  "quality": "4K",
                  "url": "https://cdn.example.com/movie.m3u8"
                },
                {
                  "name": "Serveur Beta",
                  "description": "1080p MULTI",
                  "quality": 1080,
                  "url": "https://cdn.example.com/movie.mp4"
                }
              ]
            }
        """.trimIndent()
        val parsed = TvNuvioEngine.parseStreams("DemoPlugin", json)
        assertEquals(2, parsed.size)
        assertEquals(2160, parsed[0].quality)
        assertEquals("application/x-mpegURL", parsed[0].mimeType)
        assertTrue(parsed[0].name.contains("Serveur Alpha"))
        assertTrue(parsed[0].name.contains("4K HDR10 VF"))
        assertEquals(1080, parsed[1].quality)
    }

    @Test
    fun techBadgesHubAliasesAndMoodsMatchPcParity() {
        val badges = TvTechBadges.extract("Plex · Direct Play · 2160p · Dolby Vision · Atmos · VFF")
        assertTrue(badges.contains("4K UHD"))
        assertTrue(badges.contains("DOLBY VISION"))
        assertTrue(badges.contains("ATMOS"))
        assertTrue(badges.contains("DIRECT PLAY"))
        assertTrue(badges.contains("VF"))

        val pixar = TvHubs.all.first { it.id == "pixar" }
        assertTrue(pixar.matchesItem("Toy Story 4"))
        assertTrue(pixar.matchesItem("Vice-Versa 2"))
        assertFalse(pixar.matchesItem("Dune"))

        val hbo = TvHubs.all.first { it.id == "hbo" }
        assertTrue(hbo.matchesItem("House of the Dragon"))

        assertTrue(TvMoods.matches("masterpiece", "Interstellar", 2014, 8.7))
        assertFalse(TvMoods.matches("masterpiece", "Test", 2024, 6.2))
        assertTrue(TvMoods.matches("vf", "Film Demo [VFF]", 2025, 7.0))
        assertFalse(TvMoods.matches("vf", "Film Demo [VOSTFR]", 2025, 7.0))
        assertTrue(TvMoods.matches("vostfr", "Anime Demo [VOSTFR]", 2025, 7.0))
    }

    @Test
    fun smartPickerFiltersStremioErrorPlaceholderVideos() {
        val errClip = PlayableLink(
            "🚩 Stream-Fusion · Aucun résultat trouvé pour ce titre.",
            "https://streamfusion.stremio-epsilon.ca/static/videos/error.mp4",
            1080,
        )
        val realClip = PlayableLink("Stremio · 1080p VF", "https://cdn.example.com/movie.m3u8", 1080)
        assertTrue(TvSmartPicker.isErrorPlaceholder(errClip))
        assertFalse(TvSmartPicker.isErrorPlaceholder(realClip))
        assertEquals(-500, TvSmartPicker.score(errClip, SourcePreferences(), null))
        val sorted = TvSmartPicker.sort(listOf(errClip, realClip))
        assertEquals(1, sorted.size)
        assertEquals(realClip.url, sorted[0].url)
    }
}
