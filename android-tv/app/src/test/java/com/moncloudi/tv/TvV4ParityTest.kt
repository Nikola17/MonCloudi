package com.moncloudi.tv

import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.SourcePreferences
import com.moncloudi.tv.core.tvMapper
import com.moncloudi.tv.player.computeFinishLabel
import com.moncloudi.tv.player.computeScrubStep
import com.moncloudi.tv.player.formatMs
import com.moncloudi.tv.player.formatPlayerHeaderSubtitle
import com.moncloudi.tv.player.formatSubDelay
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvNuvioEngine
import com.moncloudi.tv.providers.TvSmartPicker
import com.moncloudi.tv.ui.TvHubs
import com.moncloudi.tv.ui.TvMoods
import com.moncloudi.tv.ui.TvTechBadges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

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

    @Test
    fun playerCinemaOverhaulFinishTimeScrubbingAndHeaderLogic() {
        val baseNow = Instant.parse("2026-12-31T20:00:00Z").toEpochMilli()
        val utc = ZoneOffset.UTC

        // Movie (2h00 at 0:00) trims -5 min credits -> 21h55
        assertEquals("Fini à 21h55", computeFinishLabel(0L, 7_200_000L, isSeries = false, speed = 1.0f, nowMs = baseNow, zoneId = utc))
        // Series (45 min at 0:00) trims -2 min credits -> 20h43
        assertEquals("Fini à 20h43", computeFinishLabel(0L, 2_700_000L, isSeries = true, speed = 1.0f, nowMs = baseNow, zoneId = utc))
        // Movie at 2.0x speed (65 min left - 5 min credits = 60 min / 2 = 30 min -> 20h30)
        assertEquals("Fini à 20h30", computeFinishLabel(3_300_000L, 7_200_000L, isSeries = false, speed = 2.0f, nowMs = baseNow, zoneId = utc))
        // Short clip (< 2x credits) does not over-subtract credits (6 min -> 20h06)
        assertEquals("Fini à 20h06", computeFinishLabel(0L, 360_000L, isSeries = false, speed = 1.0f, nowMs = baseNow, zoneId = utc))
        // Unknown duration returns empty label
        assertEquals("", computeFinishLabel(0L, 0L, isSeries = false, nowMs = baseNow, zoneId = utc))

        // Progressive fast scrubbing escalation (30 s -> 2 min -> 5 min -> 10 min)
        assertEquals(30_000L to "30 s", computeScrubStep(1))
        assertEquals(120_000L to "2 min", computeScrubStep(3))
        assertEquals(300_000L to "5 min", computeScrubStep(6))
        assertEquals(600_000L to "10 min", computeScrubStep(10))

        // Header subtitle: director for movies, omitted when missing, episode for series, EPG for live
        assertEquals("Réalisé par : Denis Villeneuve", formatPlayerHeaderSubtitle(isLive = false, isSeries = false, episodeSubtitle = "Stremio", director = "Denis Villeneuve", liveProgramLabel = null))
        assertEquals("", formatPlayerHeaderSubtitle(isLive = false, isSeries = false, episodeSubtitle = "Compte Stremio", director = null, liveProgramLabel = null))
        assertEquals("S1·E4 — L'hiver arrive", formatPlayerHeaderSubtitle(isLive = false, isSeries = true, episodeSubtitle = "S1·E4 — L'hiver arrive", director = "Someone", liveProgramLabel = null))
        assertEquals("Cinéma  •  20:50–22:45 · Dune", formatPlayerHeaderSubtitle(isLive = true, isSeries = false, episodeSubtitle = "Cinéma", director = null, liveProgramLabel = "20:50–22:45 · Dune"))

        // Delay & time formatting
        assertEquals("+0,5 s", formatSubDelay(0.5f))
        assertEquals("−1,5 s", formatSubDelay(-1.5f))
        assertEquals("0,0 s", formatSubDelay(0.0f))
        assertEquals("1:05:09", formatMs(3_909_000L))
        assertEquals("08:04", formatMs(484_000L))
    }

    @Test
    fun parsesTmdbAddonPrincipalCastAndDirectors() {
        val json = """
            {
              "director": ["Christopher Nolan"],
              "app_extras": {
                "directors": [{ "name": "Christopher Nolan" }],
                "cast": [
                  { "name": "Cillian Murphy", "character": "J. Robert Oppenheimer", "photo": "https://image.tmdb.org/t/p/w342/cillian.jpg" },
                  { "name": "Emily Blunt", "character": "Kitty Oppenheimer", "photo": "/emily.jpg" }
                ]
              }
            }
        """.trimIndent()
        val (dirs, cast) = TvEnrichment.parseTmdbAddonMeta(tvMapper.readTree(json))
        assertEquals(listOf("Christopher Nolan"), dirs)
        assertEquals(2, cast.size)
        assertEquals("Cillian Murphy", cast[0].name)
        assertEquals("J. Robert Oppenheimer", cast[0].role)
        assertEquals("https://image.tmdb.org/t/p/w342/cillian.jpg", cast[0].photo)
        assertEquals("Emily Blunt", cast[1].name)
        assertEquals("https://image.tmdb.org/t/p/w342/emily.jpg", cast[1].photo)
    }
}
