package com.moncloudi.tv.providers

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.moncloudi.tv.core.ExternalSubtitle
import com.moncloudi.tv.core.MediaServerKind
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.SkipSegment
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

object BuiltinProviders {
    private val mutex = Mutex()
    private val managed = mutableListOf<MainAPI>()

    suspend fun reload() = mutex.withLock {
        val s = TvStore.settings
        val next = mutableListOf<MainAPI>()
        for (acc in s.iptvAccounts.filter { it.enabled && it.url.isNotBlank() }) {
            next += IptvProvider(acc)
        }
        next += StremioHub.syncFromStore()
        for (acc in s.mediaServerAccounts.filter { it.enabled && it.serverUrl.isNotBlank() }) {
            val prov: MainAPI = when (acc.kind) {
                MediaServerKind.PLEX -> TvPlexProvider(acc).also { runCatching { it.prepare() } }
                MediaServerKind.JELLYFIN, MediaServerKind.EMBY -> TvJellyfinProvider(acc).also { runCatching { it.prepare() } }
            }
            next += prov
        }
        runCatching { TvNuvioRepository.sync(s.nuvioRepos) }
        if (s.companionHostUrl.isNotBlank() && s.companionToken.isNotBlank()) {
            next += TvCompanionClient.listBridgeProviders(s.companionHostUrl, s.companionToken)
        }

        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.removeAll(managed.toSet())
            managed.clear()
            managed += next
            APIHolder.allProviders.addAll(next)
        }
        TvPluginManager.notifyProvidersChanged()
    }
}

/** True Super-Aggregator + 10-min prefetch cache + SmartPicker scoring for Android TV. */
object TvLinkResolver {
    private const val RESOLVE_TIMEOUT_MS = 45_000L
    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private val cache = ConcurrentHashMap<String, Pair<Long, Pair<List<PlayableLink>, List<ExternalSubtitle>>>>()

    suspend fun resolve(
        api: MainAPI,
        data: String,
        isLive: Boolean = false,
        response: LoadResponse? = null,
        season: Int? = null,
        episode: Int? = null,
        force: Boolean = false,
    ): Pair<List<PlayableLink>, List<ExternalSubtitle>> = withContext(Dispatchers.IO) {
        val key = "${api.name}|$data"
        if (!force && !isLive) {
            cache[key]?.let { (at, cached) ->
                if (System.currentTimeMillis() - at < CACHE_TTL_MS) return@withContext cached
            }
        }
        val links = Collections.synchronizedList(mutableListOf<PlayableLink>())
        val subs = Collections.synchronizedList(mutableListOf<ExternalSubtitle>())

        val subCb: (com.lagradost.cloudstream3.SubtitleFile) -> Unit = { sub ->
            if (sub.url.startsWith("http")) subs += ExternalSubtitle(label = sub.lang, url = sub.url, lang = sub.lang)
        }
        val linkCb: (com.lagradost.cloudstream3.utils.ExtractorLink) -> Unit = { link ->
            if (link.url.startsWith("http")) {
                val mime = when (link.type) {
                    ExtractorLinkType.M3U8 -> "application/x-mpegURL"
                    ExtractorLinkType.DASH -> "application/dash+xml"
                    else -> null
                }
                links += PlayableLink(
                    name = listOf(link.source, link.name).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                    url = link.url,
                    quality = link.quality,
                    headers = link.headers,
                    referer = link.referer,
                    isLive = isLive,
                    mimeType = mime,
                )
            }
        }

        coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<Any?>>()
            jobs.add(async {
                runCatching {
                    withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { api.loadLinks(data, false, subCb, linkCb) }
                }.onFailure { TvLogger.error("Résolution liens ${api.name}", it) }
            })
            if (!isLive && response != null) {
                val isSeries = season != null || episode != null ||
                    response.type in setOf(TvType.TvSeries, TvType.Anime, TvType.Cartoon, TvType.AsianDrama, TvType.OVA)
                val others = TvPluginManager.providers.filter { it.name != api.name }

                // 1. Nuvio JS scrapers (native Android V8 WebView)
                jobs.add(async {
                    runCatching { links += TvNuvioEngine.resolveFor(response, data, season, episode, false) }
                })
                // 2. Local Plex & Jellyfin servers (+100 SmartPicker priority)
                others.filterIsInstance<TvPlexProvider>().forEach { plex ->
                    jobs.add(async {
                        withTimeoutOrNull(4_000) {
                            runCatching { plex.findLinksFor(response.name, response.year, isSeries, season, episode, subCb, linkCb) }
                        }
                    })
                }
                others.filterIsInstance<TvJellyfinProvider>().forEach { jf ->
                    jobs.add(async {
                        withTimeoutOrNull(4_000) {
                            runCatching { jf.findLinksFor(response.name, response.year, isSeries, season, episode, subCb, linkCb) }
                        }
                    })
                }
            }
            jobs.awaitAll()
        }

        val sorted = TvSmartPicker.sort(links)
        val result = sorted to subs.distinctBy { it.url }
        if (!isLive && result.first.isNotEmpty()) {
            cache[key] = System.currentTimeMillis() to result
        }
        result
    }

    /** Universal Skip Intro / Credits segments (Plex markers, Jellyfin MediaSegments/IntroSkipper). */
    suspend fun skipSegmentsFor(api: MainAPI, data: String): List<SkipSegment> = withContext(Dispatchers.IO) {
        when (api) {
            is TvPlexProvider -> if (data.startsWith("plex|")) api.skipSegments(data.removePrefix("plex|")) else emptyList()
            is TvJellyfinProvider -> if (data.startsWith("jf|")) api.skipSegments(data.removePrefix("jf|")) else emptyList()
            else -> emptyList()
        }
    }
}

/**
 * Binge Group source preference matcher:
 * extracts a normalized provider + quality + release/language signature from the active episode's link
 * and picks the matching source automatically on the next episode.
 */
object TvBingeMatcher {
    private val epNoise = Regex("(?i)\\b(s\\d{1,2}e\\d{1,3}|saison\\s*\\d+|ep\\.?\\s*\\d+|\\d+(?:[.,]\\d+)?\\s*(gb|go|mb|mo))\\b")
    private val langTokens = setOf("vf", "vff", "vfq", "multi", "vostfr", "french", "truefrench", "eng", "vo")

    fun signatureOf(link: PlayableLink): String {
        val cleaned = epNoise.replace(link.name, " ")
        val provider = cleaned.substringBefore("·").trim().lowercase()
        val lower = cleaned.lowercase()
        val qTag = when {
            link.quality >= 2160 || "2160" in lower || "4k" in lower -> "2160p"
            link.quality >= 1080 || "1080" in lower -> "1080p"
            link.quality >= 720 || "720" in lower -> "720p"
            else -> "sd"
        }
        val langs = langTokens.filter { Regex("\\b$it\\b").containsMatchIn(lower) }.sorted().joinToString("+")
        val codec = when {
            "dv" in lower || "dolby vision" in lower -> "dv"
            "hdr" in lower -> "hdr"
            "hevc" in lower || "x265" in lower || "h265" in lower -> "hevc"
            else -> ""
        }
        val groupTag = Regex("-([A-Za-z0-9]{2,14})(?:\\b|\\.)").find(cleaned)?.groupValues?.get(1)?.lowercase().orEmpty()
        return listOf(provider, qTag, langs, codec, groupTag).filter { it.isNotBlank() }.joinToString("|")
    }

    fun findBestMatchIndex(
        links: List<PlayableLink>,
        bingeSignature: String?,
        preferBingeGroup: Boolean = true,
    ): Int {
        if (!preferBingeGroup || bingeSignature.isNullOrBlank() || links.isEmpty()) return 0
        val exact = links.indexOfFirst { signatureOf(it) == bingeSignature }
        if (exact >= 0) return exact

        val targetParts = bingeSignature.split('|').filter { it.isNotBlank() }
        val targetProvider = targetParts.firstOrNull().orEmpty()
        val targetSet = targetParts.toSet()

        var bestIdx = 0
        var bestScore = 0
        links.forEachIndexed { idx, link ->
            val parts = signatureOf(link).split('|').filter { it.isNotBlank() }
            var score = 0
            if (targetProvider.isNotBlank() && parts.firstOrNull() == targetProvider) score += 50
            score += parts.count { it in targetSet } * 15
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
        }
        return if (bestScore >= 50) bestIdx else 0
    }
}
