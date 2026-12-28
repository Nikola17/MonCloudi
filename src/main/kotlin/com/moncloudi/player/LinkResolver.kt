package com.moncloudi.player

import com.moncloudi.core.Logger
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.Cinemeta
import com.moncloudi.providers.JellyfinProvider
import com.moncloudi.providers.NuvioProvider
import com.moncloudi.providers.PlexProvider
import com.moncloudi.providers.StremioProvider
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList

/** Fetches the sources (and subtitles) of a movie or episode from its extension. */
object LinkResolver {
    class Resolved(val links: List<ExtractorLink>, val subtitles: List<SubtitleFile>, val error: Throwable?)

    /** Sources found for the last item asked (live TV: the others are the relay's backups). */
    private val found = java.util.concurrent.ConcurrentHashMap<String, CopyOnWriteArrayList<ExtractorLink>>()

    /** Resolved sources cache: a details page prefetches, the Play click reuses while fresh. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Resolved>>()
    /** In-flight deduplication so Details prefetch, Play, and Sources tab share one network fan-out. */
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Resolved>>()
    private const val CACHE_TTL_MS = 10 * 60 * 1000L

    fun found(data: String): List<ExtractorLink> = found[data].orEmpty()

    private fun cacheKey(request: PlayRequest): String = "${request.api.name}|${request.playable.data}"

    /** Fresh cached result for [request], or null if not yet resolved / expired. */
    fun cached(request: PlayRequest): Resolved? {
        if (request.isLive) return null
        val (at, resolved) = cache[cacheKey(request)] ?: return null
        if (System.currentTimeMillis() - at >= CACHE_TTL_MS) return null
        return resolved.takeIf { it.links.isNotEmpty() }
    }

    /** Stores a resolved list in the 10-min cache (e.g. when streamed by [LinksDialog]). */
    fun putCache(request: PlayRequest, links: List<ExtractorLink>, subtitles: List<SubtitleFile>) {
        if (request.isLive || links.isEmpty()) return
        val clean = links.filterNot(SmartPicker::isErrorPlaceholder)
        if (clean.isEmpty()) return
        val data = request.playable.data
        found[data] = CopyOnWriteArrayList(clean)
        cache[cacheKey(request)] = System.currentTimeMillis() to Resolved(clean, subtitles, null)
    }

    /** Streams sources and subtitles as the extractors find them, without duplicates. */
    suspend fun load(
        request: PlayRequest,
        onSubtitle: (SubtitleFile) -> Unit,
        onFound: (ExtractorLink) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val data = request.playable.data
        val bucket = CopyOnWriteArrayList<ExtractorLink>()
        found.keys.removeIf { it != data }
        found[data] = bucket
        val onLink: (ExtractorLink) -> Unit = { link ->
            if (link.url.isNotBlank() && !SmartPicker.isErrorPlaceholder(link) && bucket.none { it.url == link.url }) {
                bucket += link
                onFound(link)
            }
        }
        if (data.startsWith(PlayQueue.TORRENT_DATA) || data.startsWith(PlayQueue.LEGACY_TORRENT_DATA)) {
            val torrent = data.removePrefix(PlayQueue.TORRENT_DATA).removePrefix(PlayQueue.LEGACY_TORRENT_DATA)
            val type = if (torrent.startsWith("magnet:")) com.lagradost.cloudstream3.utils.ExtractorLinkType.MAGNET else com.lagradost.cloudstream3.utils.ExtractorLinkType.TORRENT
            onLink(com.lagradost.cloudstream3.utils.newExtractorLink(request.api.name, "Torrent", torrent, type))
            return@withContext true
        }
        // True Super-Aggregator: main provider + Plex/Jellyfin local servers + Stremio + Nuvio
        // all answer concurrently into the same deduplicated bucket (non-live titles only).
        coroutineScope {
            val jobs = mutableListOf(
                async { request.api.loadLinks(data, false, onSubtitle, onLink) },
            )
            if (!request.isLive) {
                val isSeries = request.playable.season != null || request.playable.episode != null ||
                    request.response.type in setOf(TvType.TvSeries, TvType.Anime, TvType.Cartoon, TvType.AsianDrama, TvType.OVA)
                val otherProviders = PluginManager.providers.filter { it.name != request.api.name }

                // 1. Nuvio JS scrapers
                jobs += async {
                    runCatching {
                        NuvioProvider.loadLinks(
                            request.response, request.playable.data, request.playable.season, request.playable.episode,
                            false, onLink,
                        )
                    }.onFailure { Logger.error("Nuvio", it) }.getOrDefault(false)
                }

                // 2. Local Plex & Jellyfin servers (+100 SmartPicker local server priority)
                otherProviders.filterIsInstance<PlexProvider>().forEach { plex ->
                    jobs += async {
                        withTimeoutOrNull(4_000) {
                            runCatching {
                                plex.findLinksFor(
                                    request.response.name, request.response.year, isSeries,
                                    request.playable.season, request.playable.episode, onSubtitle, onLink,
                                )
                            }.getOrDefault(false)
                        } == true
                    }
                }
                otherProviders.filterIsInstance<JellyfinProvider>().forEach { jf ->
                    jobs += async {
                        withTimeoutOrNull(4_000) {
                            runCatching {
                                jf.findLinksFor(
                                    request.response.name, request.response.year, isSeries,
                                    request.playable.season, request.playable.episode, onSubtitle, onLink,
                                )
                            }.getOrDefault(false)
                        } == true
                    }
                }

                // 3. Stremio stream addons (when title was opened from CloudStream / Plex / Jellyfin / IPTV VOD)
                if (request.api !is StremioProvider) {
                    val stremio = otherProviders.filterIsInstance<StremioProvider>().firstOrNull()
                    if (stremio != null) {
                        val stremioType = if (isSeries) "series" else "movie"
                        if (stremio.canStream(stremioType)) {
                            jobs += async {
                                withTimeoutOrNull(6_000) {
                                    runCatching {
                                        val imdb = NuvioProvider.extractImdbId(request.response.url, data)
                                            ?: Cinemeta.imdbId(request.response)
                                            ?: return@runCatching false
                                        val stremioData = if (isSeries) {
                                            val s = request.playable.season ?: return@runCatching false
                                            val e = request.playable.episode ?: return@runCatching false
                                            "series|$imdb:$s:$e"
                                        } else {
                                            "movie|$imdb"
                                        }
                                        stremio.loadLinks(stremioData, false, onSubtitle, onLink)
                                    }.getOrDefault(false)
                                } == true
                            }
                        }
                    }
                }
            }
            jobs.awaitAll().any { it }
        }
    }

    /**
     * Same smart fast rule as automatic playback: finishes as soon as all extractors finish,
     * or 1.5–3.5 s once playable sources have arrived (45 s max if none arrived yet).
     * Concurrent calls for the same item share a single in-flight network fan-out.
     */
    suspend fun resolve(request: PlayRequest, force: Boolean = false): Resolved {
        val key = cacheKey(request)
        // A details page prefetches the sources; the Play click & Sources tab reuse them while fresh (10 min).
        if (!force) {
            cached(request)?.let { return it }
            inFlight[key]?.let { existing ->
                return existing.await()
            }
        }
        val deferred = kotlinx.coroutines.CompletableDeferred<Resolved>()
        if (!force && !request.isLive) {
            inFlight.putIfAbsent(key, deferred)?.let { existing ->
                return existing.await()
            }
        }
        try {
            val resolved = coroutineScope {
                val links = CopyOnWriteArrayList<ExtractorLink>()
                val subtitles = CopyOnWriteArrayList<SubtitleFile>()
                var error: Throwable? = null
                val job = async(Dispatchers.IO) {
                    try {
                        load(
                            request,
                            { sub -> if (subtitles.none { it.url == sub.url }) subtitles += sub },
                            { link ->
                                if (!SmartPicker.isErrorPlaceholder(link) && links.none { it.url == link.url }) {
                                    links += link
                                }
                            },
                        )
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        Logger.error("loadLinks ${request.api.name}", t)
                        error = t
                    }
                }
                val startedAt = System.currentTimeMillis()
                var firstFoundAt = 0L
                var lastFoundAt = 0L
                var lastCount = 0
                while (job.isActive) {
                    val now = System.currentTimeMillis()
                    if (now - startedAt >= 45_000) break
                    val count = links.size
                    if (count != lastCount) {
                        if (firstFoundAt == 0L && count > 0) firstFoundAt = now
                        lastFoundAt = now
                        lastCount = count
                    }
                    if (count > 0) {
                        val sinceFirst = now - firstFoundAt
                        val sinceLast = now - lastFoundAt
                        if (sinceFirst >= 3_500 || (sinceFirst >= 1_500 && sinceLast >= 1_200)) break
                    }
                    delay(100)
                }
                if (!job.isActive) delay(150) else job.cancel()
                Resolved(links.toList(), subtitles.toList(), error)
            }
            if (!request.isLive && resolved.error == null && resolved.links.isNotEmpty()) {
                cache[key] = System.currentTimeMillis() to resolved
            }
            deferred.complete(resolved)
            return resolved
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(key, deferred)
        }
    }
}
