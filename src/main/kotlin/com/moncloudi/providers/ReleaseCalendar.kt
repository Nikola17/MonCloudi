package com.moncloudi.providers

import com.fasterxml.jackson.databind.JsonNode
import com.moncloudi.core.EpisodeWatcher
import com.moncloudi.core.SavedItem
import com.moncloudi.core.StatusEntry
import com.moncloudi.core.Store
import com.moncloudi.core.WatchStatus
import com.moncloudi.plugins.PluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * Release calendar: the episodes of the followed series airing in the next days.
 * Zero-config: Cinemeta lists every episode of a series with its release date (`videos[].released`).
 * Results are cached for 6 hours.
 */
object ReleaseCalendar {

    /** One upcoming episode of a followed series. */
    data class UpcomingEpisode(
        val series: String,
        val posterUrl: String?,
        val season: Int?,
        val episode: Int?,
        val title: String?,
        val date: LocalDate,
        val apiName: String,
        val url: String,
        /** True when this episode kicks off a new season (episode == 1). */
        val isPremiere: Boolean = episode == 1,
    ) {
        val label: String get() = listOfNotNull(
            season?.let { "S$it" },
            episode?.let { "E$it" },
            title,
        ).joinToString(" · ")
    }

    private val cache = ConcurrentHashMap<Int, Pair<Long, List<UpcomingEpisode>>>()
    private const val TTL_MS = 6 * 3_600_000L

    fun clearCache() {
        cache.clear()
    }

    /** Filters out series explicitly marked ON_HOLD or DROPPED by the user. Pure (unit tested). */
    internal fun filterFollowed(
        items: List<SavedItem>,
        statuses: Map<String, StatusEntry>,
    ): List<SavedItem> = items.filter { item ->
        val status = statuses["${item.apiName}|${item.url}"]?.status
        status != WatchStatus.ON_HOLD && status != WatchStatus.DROPPED
    }

    private fun String.toLocalDateOrNull(): LocalDate? = runCatching { LocalDate.parse(take(10)) }.getOrNull()

    /**
     * The upcoming episodes contained in a Cinemeta `videos` array, between [today] (excluded)
     * and [horizon] (included). Pure function (unit tested).
     */
    internal fun parseUpcoming(
        series: String,
        posterUrl: String?,
        apiName: String,
        url: String,
        videos: JsonNode,
        today: LocalDate,
        horizon: LocalDate,
    ): List<UpcomingEpisode> = videos.mapNotNull { video ->
        val released = video.path("released").asText().toLocalDateOrNull() ?: return@mapNotNull null
        if (!released.isAfter(today) || released.isAfter(horizon)) return@mapNotNull null
        val epNum = video.path("episode").asInt(0).takeIf { it > 0 }
        UpcomingEpisode(
            series = series,
            posterUrl = video.path("thumbnail").asText().ifBlank { posterUrl },
            season = video.path("season").asInt(0).takeIf { it > 0 },
            episode = epNum,
            title = video.path("title").asText().ifBlank { null },
            date = released,
            apiName = apiName,
            url = url,
            isPremiere = epNum == 1,
        )
    }

    /**
     * Episodes of the followed series airing in the next [days] days, soonest first.
     * Filters out series marked ON_HOLD or DROPPED.
     */
    suspend fun upcoming(days: Int = 14, maxSeries: Int = 8): List<UpcomingEpisode> = coroutineScope {
        val now = System.currentTimeMillis()
        cache[days]?.takeIf { now - it.first < TTL_MS }?.let { return@coroutineScope it.second }
        val today = LocalDate.now()
        val horizon = today.plusDays(days.toLong())
        val followed = filterFollowed(EpisodeWatcher.followed(), Store.library.statuses).take(maxSeries)
        val results = followed.map { item ->
            async(Dispatchers.IO) {
                runCatching {
                    val api = PluginManager.providers.firstOrNull { it.name == item.apiName } ?: return@async emptyList()
                    val response = api.load(item.url) ?: return@async emptyList()
                    val imdb = Cinemeta.imdbId(response) ?: return@async emptyList()
                    val meta = Cinemeta.meta(Cinemeta.typeOf(response), imdb) ?: return@async emptyList()
                    parseUpcoming(response.name, item.posterUrl, item.apiName, item.url, meta.path("videos"), today, horizon)
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten().sortedBy { it.date }
        cache[days] = now to results
        results
    }
}
