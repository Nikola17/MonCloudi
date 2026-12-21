package com.moncloudi

import com.moncloudi.core.mapper
import com.moncloudi.providers.ReleaseCalendar
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Release calendar: parsing of Cinemeta episode release dates. */
class ReleaseCalendarTest {

    private val today: LocalDate = LocalDate.of(2026, 1, 10)
    private val horizon: LocalDate = today.plusDays(14)

    private fun videos(json: String) = mapper.readTree(json)

    @Test
    fun upcomingEpisodesAreKeptPastOnesDropped() {
        val node = videos("""
            [
              {"season": 2, "episode": 1, "title": "Le réveil", "released": "2026-01-12T20:00:00.000Z", "thumbnail": "https://img/ep1.jpg"},
              {"season": 2, "episode": 2, "title": "La fuite", "released": "2026-01-19T20:00:00.000Z"},
              {"season": 1, "episode": 9, "title": "Déjà passé", "released": "2026-01-05T20:00:00.000Z"},
              {"season": 2, "episode": 3, "title": "Trop loin", "released": "2026-02-15T20:00:00.000Z"},
              {"season": 2, "episode": 4, "title": "Sans date"}
            ]
        """.trimIndent())
        val result = ReleaseCalendar.parseUpcoming("Ma Série", "https://img/poster.jpg", "addon", "url://1", node, today, horizon)
        assertEquals(2, result.size)
        assertEquals(LocalDate.of(2026, 1, 12), result[0].date)
        assertEquals(LocalDate.of(2026, 1, 19), result[1].date)
        assertEquals("S2 · E1 · Le réveil", result[0].label)
        assertEquals("https://img/ep1.jpg", result[0].posterUrl)
        // No thumbnail on the second episode: the series poster is the fallback.
        assertEquals("https://img/poster.jpg", result[1].posterUrl)
        assertEquals("addon", result[0].apiName)
        assertEquals("url://1", result[0].url)
    }

    @Test
    fun boundaryDatesAreRespected() {
        val node = videos("""
            [
              {"season": 1, "episode": 1, "released": "2026-01-10T00:00:00.000Z"},
              {"season": 1, "episode": 2, "released": "2026-01-11T00:00:00.000Z"},
              {"season": 1, "episode": 3, "released": "2026-01-24T23:59:00.000Z"},
              {"season": 1, "episode": 4, "released": "2026-01-25T00:00:00.000Z"}
            ]
        """.trimIndent())
        val result = ReleaseCalendar.parseUpcoming("S", null, "a", "u", node, today, horizon)
        // Today is excluded, the horizon day is included.
        assertEquals(listOf(LocalDate.of(2026, 1, 11), LocalDate.of(2026, 1, 24)), result.map { it.date })
    }

    @Test
    fun emptyOrBrokenInputGivesNothing() {
        assertTrue(ReleaseCalendar.parseUpcoming("S", null, "a", "u", videos("[]"), today, horizon).isEmpty())
        assertTrue(ReleaseCalendar.parseUpcoming("S", null, "a", "u", videos("""[{"released": "pas-une-date"}]"""), today, horizon).isEmpty())
    }
}
