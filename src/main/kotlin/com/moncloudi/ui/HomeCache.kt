package com.moncloudi.ui

import com.moncloudi.core.AppDirs
import com.moncloudi.core.readJsonFile
import com.moncloudi.core.writeJsonFile
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import java.io.File

/**
 * Disk cache of the home rows (stale-while-revalidate): the last known rows are shown instantly
 * at startup while the network refreshes them, instead of a skeleton screen. One file per
 * provider, kept for a week at most.
 */
object HomeCache {
    data class CachedItem(
        val name: String = "",
        val url: String = "",
        val posterUrl: String? = null,
        val type: String? = null,
        val year: Int? = null,
        val score10: Double? = null,
        val apiName: String? = null,
    )

    data class CachedRow(val name: String = "", val horizontal: Boolean = false, val items: List<CachedItem> = emptyList())

    data class CachedPage(val index: Int = 0, val rows: List<CachedRow> = emptyList())

    data class CachedHome(val provider: String = "", val savedAt: Long = 0, val pages: List<CachedPage> = emptyList())

    /** Beyond a week, fresh network data is more useful than stale rows. */
    private const val MAX_AGE_MS = 7 * 24 * 3600_000L

    /** Overridden by tests to keep the real cache untouched. */
    internal var cacheDir: File? = null

    private val seriesTypes = setOf(
        TvType.TvSeries, TvType.Anime, TvType.OVA, TvType.Cartoon, TvType.AsianDrama, TvType.Documentary,
    )

    private fun file(provider: String): File =
        File(cacheDir ?: AppDirs.cache, "home-" + Integer.toHexString(provider.hashCode()) + ".json")

    /** Last known rows of a provider, or null when never cached or too old. */
    fun read(provider: String, now: Long = System.currentTimeMillis()): CachedHome? {
        val cached: CachedHome? = readJsonFile(file(provider)) { null }
        if (cached == null || cached.pages.isEmpty()) return null
        if (now - cached.savedAt > MAX_AGE_MS) return null
        return cached
    }

    /** Saves the rows the network just gave, per home page index. */
    fun write(provider: String, sections: Map<Int, List<HomePageList>>, now: Long = System.currentTimeMillis()) {
        val pages = sections.map { (index, rows) ->
            CachedPage(index, rows.map { row ->
                CachedRow(row.name, row.isHorizontalImages, row.list.map(::cachedItem))
            })
        }
        writeJsonFile(file(provider), CachedHome(provider, now, pages))
    }

    /** Rebuilds the home sections from a cached snapshot, preserving the real provider name on every item. */
    fun toSections(cached: CachedHome): Map<Int, List<HomePageList>> = cached.pages.associate { page ->
        page.index to page.rows.map { row ->
            HomePageList(row.name, row.items.map { toSearchResponse(it, cached.provider) }, row.horizontal)
        }
    }

    private fun cachedItem(item: SearchResponse) = CachedItem(
        item.name, item.url, item.posterUrl, item.type?.name, item.yearOrNull(), item.score?.toDouble(10), item.apiName,
    )

    private fun toSearchResponse(item: CachedItem, providerName: String): SearchResponse {
        val realProvider = item.apiName?.takeIf { it.isNotBlank() } ?: providerName
        val hostApi = object : com.lagradost.cloudstream3.MainAPI() {
            override var name = realProvider
        }
        val type = runCatching { TvType.valueOf(item.type ?: "") }.getOrDefault(TvType.Movie)
        val score = item.score10?.let { Score.from10(it) }
        return when {
            type == TvType.Live -> hostApi.newLiveSearchResponse(item.name, item.url, type, fix = false) {
                posterUrl = item.posterUrl
            }
            type in seriesTypes -> hostApi.newTvSeriesSearchResponse(item.name, item.url, type, fix = false) {
                posterUrl = item.posterUrl
                this.score = score
                year = item.year
            }
            else -> hostApi.newMovieSearchResponse(item.name, item.url, type, fix = false) {
                posterUrl = item.posterUrl
                this.score = score
                year = item.year
            }
        }
    }
}
