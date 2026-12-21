package com.moncloudi

import com.moncloudi.ui.HomeCache
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Disk cache of the home rows (stale-while-revalidate). */
class HomeCacheTest {
    private lateinit var dir: File
    private val api = object : MainAPI() { override var name = "TestCache" }

    @BeforeTest
    fun setup() {
        dir = Files.createTempDirectory("homecache").toFile()
        HomeCache.cacheDir = dir
    }

    @AfterTest
    fun cleanup() {
        HomeCache.cacheDir = null
        dir.deleteRecursively()
    }

    @Test
    fun roundTripPreservesRows() {
        val movie = api.newMovieSearchResponse("Film", "https://site/film", TvType.Movie, fix = false) {
            posterUrl = "https://img/p.jpg"
            score = Score.from10(7.5)
            year = 2024
        }
        val show = api.newTvSeriesSearchResponse("Série", "https://site/serie", TvType.TvSeries, fix = false) {
            posterUrl = "https://img/s.jpg"
        }
        val live = api.newLiveSearchResponse("TF1", "https://site/tf1", TvType.Live, fix = false) {
            posterUrl = "https://img/t.png"
        }
        HomeCache.write(
            "Provider A",
            mapOf(0 to listOf(HomePageList("Films", listOf(movie, show), false), HomePageList("Direct", listOf(live), true))),
        )
        val cached = assertNotNull(HomeCache.read("Provider A"))
        val rows = assertNotNull(HomeCache.toSections(cached)[0])
        assertEquals(2, rows.size)
        assertEquals("Films", rows[0].name)
        val restored = rows[0].list
        assertEquals(listOf("Film", "Série"), restored.map { it.name })
        assertEquals("https://img/p.jpg", restored[0].posterUrl)
        assertEquals(TvType.Movie, restored[0].type)
        assertEquals(2024, (restored[0] as MovieSearchResponse).year)
        assertEquals(7.5, restored[0].score?.toDouble(10)!!, 0.01)
        assertEquals(TvType.TvSeries, restored[1].type)
        assertEquals(TvType.Live, rows[1].list[0].type)
        assertTrue(rows[1].isHorizontalImages)
    }

    @Test
    fun unknownProviderReadsNull() {
        assertNull(HomeCache.read("Nope"))
    }

    @Test
    fun expiredCacheIsIgnored() {
        HomeCache.write("Provider B", mapOf(0 to listOf(HomePageList("R", emptyList(), false))), now = 1_000_000L)
        assertNull(HomeCache.read("Provider B", now = 1_000_000L + 8 * 24 * 3600_000L))
        assertNotNull(HomeCache.read("Provider B", now = 1_000_000L + 3600_000L))
    }
}
