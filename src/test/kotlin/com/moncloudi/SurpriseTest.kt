package com.moncloudi

import com.moncloudi.core.TasteSeed
import com.moncloudi.providers.TopRecentRanking
import com.moncloudi.ui.Surprise
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Surprenez-moi": preferred genres from taste seeds, genre-aware random pick. */
class SurpriseTest {

    private fun item(id: String, rating: Double?, genres: List<String>) =
        TopRecentRanking.Item(id, "Titre $id", null, 2026, rating, null, genres, 0.0, 0.0, "movie")

    @Test
    fun preferredTagsFollowTheWeights() {
        val seeds = listOf(
            TasteSeed(name = "A", tags = listOf("Science-Fiction", "Action"), weight = 2.0),
            TasteSeed(name = "B", tags = listOf("Action", "Drame"), weight = 5.0),
            TasteSeed(name = "C", tags = listOf("Drame"), weight = 1.0),
        )
        val tags = Surprise.preferredTags(seeds)
        // "action" (2+5) and "drame" (5+1) outweigh "science-fiction" (2).
        assertTrue("action" in tags)
        assertTrue("drame" in tags)
        assertEquals(3, tags.size)
    }

    @Test
    fun pickPrefersTheFavoriteGenres() {
        val candidates = listOf(
            item("1", 9.0, listOf("Horreur")),
            item("2", 7.0, listOf("Science-Fiction")),
            item("3", 8.0, listOf("Science-Fiction", "Action")),
        )
        val random = Random(42)
        repeat(30) {
            val picked = Surprise.pick(candidates, setOf("science-fiction"), random)
            assertTrue(picked?.id in setOf("2", "3"), "attendu un titre de science-fiction, reçu $picked")
        }
    }

    @Test
    fun pickFallsBackWhenNoGenreMatches() {
        val candidates = listOf(item("1", 9.0, listOf("Horreur")), item("2", 7.0, listOf("Drame")))
        val picked = Surprise.pick(candidates, setOf("comédie"), Random(7))
        assertTrue(picked?.id in setOf("1", "2"))
    }

    @Test
    fun emptyCandidatesGiveNull() {
        assertNull(Surprise.pick(emptyList(), emptySet(), Random(1)))
    }
}
