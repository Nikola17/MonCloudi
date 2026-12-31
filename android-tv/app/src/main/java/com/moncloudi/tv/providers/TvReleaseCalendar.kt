package com.moncloudi.tv.providers

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.moncloudi.tv.core.LibraryData
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.WatchStatus
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-config Release Calendar powered by Cinemeta `videos[].released`:
 * - Collects followed & in-progress series from favorites, history and statuses
 * - Automatically excludes series marked [WatchStatus.ON_HOLD] or [WatchStatus.DROPPED]
 * - Flags season premieres (`episode == 1`) with [CalendarEpisode.isSeasonPremiere]
 * - Caches results for 6 hours
 */
object TvReleaseCalendar {
    data class CalendarEpisode(
        val series: String,
        val posterUrl: String?,
        val season: Int?,
        val episode: Int?,
        val title: String?,
        val date: LocalDate,
        val apiName: String,
        val url: String,
        val isSeasonPremiere: Boolean = (episode == 1),
    ) {
        val codeLabel: String
            get() = listOfNotNull(season?.let { "S$it" }, episode?.let { "E$it" }).joinToString("·")
    }

    private val seriesTypes = setOf(TvType.TvSeries, TvType.Anime, TvType.AsianDrama, TvType.Cartoon, TvType.OVA)
    private val cache = AtomicReference<Pair<Long, List<CalendarEpisode>>?>(null)
    private const val TTL_MS = 6 * 3_600_000L

    fun clearCache() {
        cache.set(null)
    }

    private fun String.toLocalDateOrNull(): LocalDate? =
        if (length >= 10) runCatching { LocalDate.parse(take(10)) }.getOrNull() else null

    /**
     * Pure filtering of followed/in-progress series from [library].
     * Automatically excludes any series whose status is [WatchStatus.ON_HOLD] or [WatchStatus.DROPPED].
     */
    internal fun followedSeries(library: LibraryData): List<SavedItem> {
        val excludedKeys = library.statuses
            .filterValues { it.status == WatchStatus.ON_HOLD || it.status == WatchStatus.DROPPED }
            .keys

        val candidates = LinkedHashMap<String, SavedItem>()
        fun offer(item: SavedItem) {
            if (item.type !in seriesTypes) return
            val key = "${item.apiName}|${item.url}"
            if (key in excludedKeys) return
            candidates.putIfAbsent(key, item)
        }

        // Priority: explicitly WATCHING/PLAN_TO_WATCH -> recent history -> favorites
        library.statuses.values
            .filter { it.status == WatchStatus.WATCHING || it.status == WatchStatus.PLAN_TO_WATCH }
            .sortedByDescending { it.updatedAt }
            .forEach { offer(it.item) }
        library.history.forEach { offer(it.item) }
        library.favorites.forEach { offer(it) }
        return candidates.values.toList()
    }

    /**
     * Pure Cinemeta `videos[]` parser returning episodes airing between [fromDate] and [toDate] (inclusive).
     * Automatically flags season premieres (`episode == 1`).
     */
    internal fun parseEpisodes(
        series: String,
        posterUrl: String?,
        apiName: String,
        url: String,
        videos: JsonNode,
        fromDate: LocalDate,
        toDate: LocalDate,
    ): List<CalendarEpisode> = videos.mapNotNull { v ->
        val released = v.path("released").asText().toLocalDateOrNull() ?: return@mapNotNull null
        if (released.isBefore(fromDate) || released.isAfter(toDate)) return@mapNotNull null
        val season = v.path("season").asInt(0).takeIf { it > 0 }
        val epNum = v.path("episode").asInt(0).takeIf { it > 0 }
            ?: v.path("number").asInt(0).takeIf { it > 0 }
        CalendarEpisode(
            series = series,
            posterUrl = v.path("thumbnail").asText().takeIf { it.startsWith("http") } ?: posterUrl,
            season = season,
            episode = epNum,
            title = v.path("title").asText().ifBlank { v.path("name").asText() }.ifBlank { null },
            date = released,
            apiName = apiName,
            url = url,
            isSeasonPremiere = epNum == 1,
        )
    }.sortedWith(compareBy({ it.date }, { it.season ?: 0 }, { it.episode ?: 0 }))

    private suspend fun resolveImdbId(item: SavedItem): String? {
        Regex("tt\\d{5,}").find(item.url)?.value?.let { return it }
        return runCatching {
            val clean = TvEnrichment.cleanTitle(item.name)
            val q = URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
            val text = app.get("https://v3-cinemeta.strem.io/catalog/series/top/search=$q.json", timeout = 10).text
            tvMapper.readTree(text).path("metas").firstOrNull()?.path("id")?.asText()?.takeIf { it.startsWith("tt") }
        }.getOrNull()
    }

    suspend fun loadCalendar(
        daysBack: Int = 7,
        daysAhead: Int = 45,
        maxSeries: Int = 16,
        force: Boolean = false,
    ): List<CalendarEpisode> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force) {
            cache.get()?.takeIf { now - it.first < TTL_MS }?.let { return@withContext it.second }
        }
        val today = LocalDate.now()
        val fromDate = today.minusDays(daysBack.toLong())
        val toDate = today.plusDays(daysAhead.toLong())
        val seriesList = followedSeries(TvStore.library).take(maxSeries)
        if (seriesList.isEmpty()) return@withContext emptyList()

        val episodes = coroutineScope {
            seriesList.map { item ->
                async {
                    runCatching {
                        val imdb = resolveImdbId(item) ?: return@async emptyList()
                        val text = app.get("https://v3-cinemeta.strem.io/meta/series/$imdb.json", timeout = 12).text
                        val meta = tvMapper.readTree(text).path("meta")
                        val fallbackPoster = meta.path("poster").asText().takeIf { it.startsWith("http") } ?: item.posterUrl
                        parseEpisodes(
                            series = item.name,
                            posterUrl = fallbackPoster,
                            apiName = item.apiName,
                            url = item.url,
                            videos = meta.path("videos"),
                            fromDate = fromDate,
                            toDate = toDate,
                        )
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }.sortedWith(compareBy({ it.date }, { it.series.lowercase() }, { it.season ?: 0 }, { it.episode ?: 0 }))

        cache.set(now to episodes)
        episodes
    }
}
