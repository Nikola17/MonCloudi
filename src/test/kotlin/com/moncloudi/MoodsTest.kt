package com.moncloudi

import com.moncloudi.ui.Moods
import java.time.Year
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Quick discovery moods: pure matching logic. */
class MoodsTest {

    @Test
    fun nullMoodMatchesEverything() {
        assertTrue(Moods.matches(null, "Anything", null, null))
    }

    @Test
    fun recentMoodUsesTheCurrentYear() {
        val thisYear = Year.now().value
        assertTrue(Moods.matches("recent", "Film", thisYear, null))
        assertTrue(Moods.matches("recent", "Film", thisYear - 1, null))
        assertFalse(Moods.matches("recent", "Film", thisYear - 2, null))
        assertFalse(Moods.matches("recent", "Film", null, null))
    }

    @Test
    fun masterpieceMoodNeedsAGoodScore() {
        assertTrue(Moods.matches("masterpiece", "Film", null, 8.0))
        assertTrue(Moods.matches("masterpiece", "Film", null, 9.3))
        assertFalse(Moods.matches("masterpiece", "Film", null, 7.9))
        assertFalse(Moods.matches("masterpiece", "Film", null, null))
    }

    @Test
    fun vfAndVostfrAreDistinguished() {
        assertTrue(Moods.matches("vf", "Film VF 1080p", null, null))
        assertTrue(Moods.matches("vf", "Film TRUEFRENCH", null, null))
        assertTrue(Moods.matches("vf", "Film MULTI", null, null))
        assertFalse(Moods.matches("vf", "Film VOSTFR", null, null))
        assertFalse(Moods.matches("vf", "Film sans marque", null, null))
        assertTrue(Moods.matches("vostfr", "Film VOSTFR", null, null))
        assertFalse(Moods.matches("vostfr", "Film VF", null, null))
    }

    @Test
    fun pillsAreLabelled() {
        assertTrue(Moods.all.any { it.id == "recent" && it.label.contains(Year.now().value.toString()) })
        assertTrue(Moods.all.any { it.id == "masterpiece" })
        assertTrue(Moods.all.any { it.id == "vf" })
        assertTrue(Moods.all.any { it.id == "vostfr" })
    }
}
