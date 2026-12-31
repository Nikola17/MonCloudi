package com.moncloudi.player

import com.moncloudi.core.Store
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse

/** Builds the list of things to play from a details page, and picks where to start. */
object PlayQueue {
    /** Prefix of the playable data of torrent pages: played directly, without `loadLinks`. */
    const val TORRENT_DATA = "moncloudi-torrent:"
    /** Same prefix in the history of the versions named CloudStreamPC. */
    const val LEGACY_TORRENT_DATA = "cspc-torrent:"

    /** Episodes grouped by dub status (animes); series have a single `null` group. */
    fun episodesByDub(response: LoadResponse): Map<DubStatus?, List<Episode>> = when (response) {
        is TvSeriesLoadResponse -> mapOf(null to response.episodes)
        is AnimeLoadResponse -> response.episodes.mapKeys { it.key as DubStatus? }.filterValues { it.isNotEmpty() }
        else -> emptyMap()
    }

    fun episodeLabel(ep: Episode, index: Int): String {
        val number = ep.episode ?: (index + 1)
        val prefix = if (ep.season != null) "S${ep.season}·E$number" else "Épisode $number"
        return if (ep.name.isNullOrBlank()) prefix else "$prefix  ${ep.name}"
    }

    fun build(response: LoadResponse, episodes: List<Episode>): List<Playable> = when (response) {
        is MovieLoadResponse -> listOf(Playable(response.dataUrl, null, response.name))
        is LiveStreamLoadResponse -> listOf(Playable(response.dataUrl, null, response.name))
        // Torrent pages of extensions: the magnet (or .torrent link) is what plays.
        is com.lagradost.cloudstream3.TorrentLoadResponse ->
            listOfNotNull((response.magnet ?: response.torrent)?.let { Playable(TORRENT_DATA + it, null, response.name) })
        else -> episodes.mapIndexed { index, ep ->
            Playable(ep.data, episodeLabel(ep, index), response.name, ep.season, ep.episode ?: (index + 1))
        }
    }

    /** Last episode launched, or the next one once it was watched; -1 when nothing is playable. */
    fun startIndex(response: LoadResponse, queue: List<Playable>): Int {
        if (queue.isEmpty()) return -1
        val last = Store.library.history.firstOrNull { it.item.apiName == response.apiName && it.item.url == response.url }
        val lastIndex = queue.indexOfFirst { it.data == last?.episodeData }
        return when {
            lastIndex < 0 -> 0
            Store.isWatched(response.apiName, queue[lastIndex].data) && lastIndex + 1 < queue.size -> lastIndex + 1
            else -> lastIndex
        }
    }

    /**
     * The episodes of the dub shown by default (the first one, like the details page and [play]).
     * Episode counting (new-episode watcher, trackers) must use the same dub as playback,
     * otherwise a multi-dub anime notifies for episodes of the dub nobody watches.
     */
    fun defaultEpisodes(response: LoadResponse): List<Episode> = episodesByDub(response).values.firstOrNull().orEmpty()

    /** "Lire" from anywhere: resumes where the user left off. */
    fun play(api: MainAPI, response: LoadResponse, autoPlay: Boolean = false): Boolean {
        val queue = build(response, defaultEpisodes(response))
        val index = startIndex(response, queue)
        if (index < 0) return false
        PlaybackManager.request(PlayRequest(api, response, queue, index, autoPlay = autoPlay))
        return true
    }

    /**
     * Builds the request that plays the first title of "Lire ensuite" (null when the queue is empty,
     * the provider is gone or the title no longer loads).
     */
    suspend fun nextQueued(): PlayRequest? {
        val item = Store.library.playQueue.firstOrNull() ?: return null
        val api = com.moncloudi.plugins.PluginManager.providers.firstOrNull { it.name == item.apiName } ?: return null
        val response = runCatching { api.load(item.url) }.getOrNull() ?: return null
        val queue = build(response, defaultEpisodes(response))
        val index = startIndex(response, queue)
        if (index < 0) return null
        return PlayRequest(api, response, queue, index, autoPlay = true, fromQueue = true)
    }

    // ----- Binge Group Preference -----

    /**
     * Captures the active source/addon/release signature when watching a series episode so
     * auto-playing the next episode picks a matching source (same addon, release team, language,
     * and quality tier) instead of jumping randomly between providers/releases.
     */
    data class BingeSignature(
        val addonPrefix: String,
        val releaseGroup: String? = null,
        val qualityTag: String? = null,
        val langTags: Set<String> = emptySet(),
    )

    private val activeBingeGroups = java.util.concurrent.ConcurrentHashMap<String, BingeSignature>()
    private val bracketTeam = Regex("""\[([A-Za-z0-9._-]{2,20})]""")
    private val dashTeam = Regex("""-([A-Za-z0-9]{2,16})(?:\.[a-z0-9]{2,4})?(?:\s|$|\|)""")
    private val qualityRegex = Regex("""(?i)\b(2160p|4k|uhd|1440p|1080p|720p|480p)\b""")
    private val langRegex = Regex("""(?i)\b(vff|vfq|vf|vostfr|multi|truefrench|french|fr|en|eng|vo|dub|sub)\b""")
    private val nonTeamWords = setOf("1080p", "720p", "2160p", "4k", "x264", "x265", "h264", "h265", "hevc", "web", "webrip", "webdl", "bluray", "bdrip", "hdr", "hdr10", "dv", "aac", "ac3", "eac3", "dts", "ddp", "multi", "vff", "vf", "vostfr", "french", "eng")

    /** Extracts a binge-group signature from a link's display name and source provider. Pure (unit tested). */
    fun extractBingeSignature(sourceName: String, linkSource: String = ""): BingeSignature {
        val prefix = sourceName.split('·', '|', '/', '—')
            .firstOrNull()?.trim()?.lowercase()
            ?.ifBlank { linkSource.trim().lowercase() }
            ?: linkSource.trim().lowercase()
        val quality = qualityRegex.find(sourceName)?.groupValues?.get(1)?.lowercase()?.let {
            if (it == "4k" || it == "uhd") "2160p" else it
        }
        val langs = langRegex.findAll(sourceName).map { it.groupValues[1].lowercase() }.toSet()
        val group = bracketTeam.findAll(sourceName).map { it.groupValues[1] }
            .plus(dashTeam.findAll(sourceName).map { it.groupValues[1] })
            .map { it.trim().lowercase() }
            .firstOrNull { it.length >= 2 && it !in nonTeamWords }
        return BingeSignature(
            addonPrefix = prefix,
            releaseGroup = group,
            qualityTag = quality,
            langTags = langs,
        )
    }

    /** Scores how well [candidate] matches the active [binge] group (0..85 bonus). Pure (unit tested). */
    fun bingeMatchScore(candidate: com.lagradost.cloudstream3.utils.ExtractorLink, binge: BingeSignature?): Int {
        if (binge == null) return 0
        val cand = extractBingeSignature(candidate.name, candidate.source)
        var bonus = 0
        if (binge.addonPrefix.isNotBlank() && cand.addonPrefix == binge.addonPrefix) bonus += 25
        if (binge.releaseGroup != null && cand.releaseGroup == binge.releaseGroup) bonus += 40
        if (binge.qualityTag != null && cand.qualityTag == binge.qualityTag) bonus += 10
        if (binge.langTags.isNotEmpty() && cand.langTags.any { it in binge.langTags }) bonus += 10
        return bonus
    }

    fun rememberBinge(seriesKey: String, sourceName: String, linkSource: String = "") {
        activeBingeGroups[seriesKey] = extractBingeSignature(sourceName, linkSource)
    }

    fun activeBingeFor(seriesKey: String): BingeSignature? = activeBingeGroups[seriesKey]

    fun clearBinge(seriesKey: String) {
        activeBingeGroups.remove(seriesKey)
    }
}
