package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.mapper
import com.moncloudi.player.SkipSegment
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLEncoder

private const val PAGE_SIZE = 60

/**
 * A Jellyfin/Emby personal server as a built-in CloudStream provider: libraries become home
 * rows, the server's own metadata feeds the details pages, and the server itself serves the
 * streams (Direct Play, with a transcoded HLS fallback). The access token travels in the
 * Authorization header of every API request, and inside the image/stream URLs that the UI
 * and the player load directly. Never logged.
 */
class JellyfinProvider(val account: MediaServerAccount) : MainAPI() {
    private val isEmby get() = account.kind == com.moncloudi.core.MediaServerKind.EMBY
    private val brand get() = if (isEmby) "Emby" else "Jellyfin"
    override var name = "${if (account.kind == com.moncloudi.core.MediaServerKind.EMBY) "Emby" else "Jellyfin"} · ${account.name}"
    override var mainUrl = account.serverUrl.trimEnd('/')
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val scheme = "${if (account.kind == com.moncloudi.core.MediaServerKind.EMBY) "emby" else "jellyfin"}://${account.id}"
    private val server get() = account.serverUrl.trimEnd('/')
    private val uid = account.userId

    /** Headers sent with every API request (Jellyfin + Emby compatible); the token must never end up in a log message. */
    private val authHeaders = buildMap {
        val authVal = "MediaBrowser Client=\"MonCloudi\", Device=\"PC\", DeviceId=\"${account.clientId}\", Version=\"5.0.0\", Token=\"${account.accessToken}\""
        put("Authorization", authVal)
        put("X-Emby-Authorization", authVal)
        if (account.accessToken.isNotBlank()) put("X-Emby-Token", account.accessToken)
    }

    /**
     * Image URL carrying the auth as a query parameter: the UI loads images itself, so no
     * request of ours can add the Authorization header. Only call it when the item actually
     * declares the image tag, otherwise the server answers 404.
     */
    fun img(itemId: String, type: String = "Primary"): String =
        "$server/Items/$itemId/Images/$type?api_key=${account.accessToken}"

    // ----- HTTP -----

    /**
     * Authenticated GET on the server API. Network failures and non-2xx answers become clear
     * French errors; the token is in the header, never in the URL, so messages stay safe.
     */
    private suspend fun apiGet(path: String): JsonNode {
        val response = try {
            app.get("$server/$path", headers = authHeaders, timeout = 30)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            error("Serveur Jellyfin injoignable : vérifiez son adresse et qu'il est démarré.")
        }
        if (response.code !in 200..299) error("Le serveur Jellyfin a refusé la requête (HTTP ${response.code}).")
        return mapper.readTree(response.text)
    }

    // ----- Main page -----

    @Volatile private var mainPageCache: List<MainPageData>? = null
    private val mainPageMutex = Mutex()

    /**
     * [MainAPI.mainPage] is not suspend: the cache is warmed when the provider is registered
     * (BuiltinProviders.sync, on IO) via prepare(). If it is still cold here, the UI thread is
     * NEVER blocked on a network call: the cache is warmed in the background and the fallback row
     * is returned; the next display reads the warm cache.
     */
    private val backgroundScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private val fallbackMainPage = listOf(MainPageData("Reprise", "resume", true))

    override val mainPage: List<MainPageData>
        get() {
            mainPageCache?.let { return it }
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                backgroundScope.launch { loadMainPage() }
                return fallbackMainPage
            }
            return runBlocking(Dispatchers.IO) { loadMainPage() }
        }

    /** Warms the libraries cache off the UI thread (called by BuiltinProviders.sync on IO). */
    suspend fun prepare() {
        loadMainPage()
    }

    private suspend fun loadMainPage(): List<MainPageData> = mainPageMutex.withLock {
        mainPageCache?.let { return@withLock it }
        val pages = mutableListOf(MainPageData("Reprise", "resume", true))
        val loaded = runCatching {
            apiGet("Users/$uid/Views").get("Items").items().forEach { view ->
                val viewId = view.str("Id") ?: return@forEach
                val viewName = view.str("Name") ?: return@forEach
                pages += MainPageData(viewName, "view:$viewId", false)
            }
        }
        loaded.onFailure { Logger.info("Jellyfin ${account.name} : bibliothèques illisibles (${it.message})") }
        // On failure nothing is cached: the next home display tries the server again.
        if (loaded.isSuccess) mainPageCache = pages
        pages
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val (items, hasNext) = when {
            request.data == "resume" -> {
                val list = apiGet("Users/$uid/Items/Resume?Limit=20&MediaTypes=Video").get("Items").items()
                list.mapNotNull { it.toSearchResponse(fromResume = true) }.distinctBy { it.url } to false
            }
            request.data.startsWith("view:") -> {
                val viewId = request.data.removePrefix("view:")
                val list = apiGet(
                    "Users/$uid/Items?ParentId=$viewId&Recursive=true&IncludeItemTypes=Movie,Series" +
                        "&SortBy=DateCreated&SortOrder=Descending&Limit=$PAGE_SIZE&StartIndex=${(page - 1) * PAGE_SIZE}"
                ).get("Items").items()
                list.mapNotNull { it.toSearchResponse() } to (list.size == PAGE_SIZE)
            }
            else -> emptyList<SearchResponse>() to false
        }
        return newHomePageResponse(
            HomePageList(request.name, items, request.horizontalImages),
            hasNext = hasNext,
        )
    }

    // ----- Search -----

    /** Maps a Jellyfin item (including resumed Episodes -> parent Series) to a search response. */
    private fun JsonNode.toSearchResponse(fromResume: Boolean = false): SearchResponse? {
        val itemId = str("Id") ?: return null
        val title = str("Name") ?: return null
        val poster = if (get("ImageTags").str("Primary") != null) img(itemId) else null
        val year = int("ProductionYear")
        val rating = double("CommunityRating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        return when (str("Type")) {
            "Movie" -> newMovieSearchResponse(title, "$scheme/movie/$itemId", TvType.Movie, fix = false) {
                posterUrl = poster
                this.year = year
                score = rating
            }
            "Series" -> newTvSeriesSearchResponse(title, "$scheme/show/$itemId", TvType.TvSeries, fix = false) {
                posterUrl = poster
                this.year = year
                score = rating
            }
            // /Users/{uid}/Items/Resume returns Episode objects for TV series in progress.
            "Episode" -> if (!fromResume) null else {
                val seriesId = str("SeriesId") ?: return null
                val seriesName = str("SeriesName") ?: title
                val thumb = when {
                    get("ParentBackdropImageTags").items().isNotEmpty() -> "$server/Items/$seriesId/Images/Backdrop?api_key=${account.accessToken}"
                    get("ImageTags").str("Primary") != null -> img(itemId)
                    str("SeriesPrimaryImageTag") != null -> img(seriesId)
                    else -> null
                }
                newTvSeriesSearchResponse(seriesName, "$scheme/show/$seriesId", TvType.TvSeries, fix = false) {
                    posterUrl = thumb
                    this.year = year
                    score = rating
                }
            }
            else -> null
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val term = URLEncoder.encode(query, Charsets.UTF_8)
        return apiGet("Users/$uid/Items?searchTerm=$term&Recursive=true&IncludeItemTypes=Movie,Series&Limit=100")
            .get("Items").items().mapNotNull { it.toSearchResponse() }
    }

    // ----- Load -----

    override suspend fun load(url: String): LoadResponse? {
        val path = url.removePrefix("$scheme/")
        val kind = path.substringBefore('/')
        val itemId = path.substringAfter('/')
        val item = apiGet("Users/$uid/Items/$itemId")
        val title = item.str("Name") ?: itemId
        val poster = if (item.get("ImageTags").str("Primary") != null) img(itemId) else null
        val backdrop = if (item.get("BackdropImageTags").items().isNotEmpty())
            "$server/Items/$itemId/Images/Backdrop?api_key=${account.accessToken}" else null
        val plot = item.str("Overview")
        val year = item.int("ProductionYear")
        val tags = item.get("Genres").items().map { it.asText() }.filter { it.isNotBlank() }
        val rating = item.double("CommunityRating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        // RunTimeTicks are 100 ns units: 10 000 000 ticks = 1 s, then converted to minutes.
        val runtime = item.str("RunTimeTicks")?.toLongOrNull()?.div(10_000_000L)?.div(60)?.toInt()

        return when (kind) {
            "movie" -> newMovieLoadResponse(title, url, TvType.Movie, "jf|$itemId") {
                posterUrl = poster
                backgroundPosterUrl = backdrop
                this.plot = plot
                this.year = year
                duration = runtime
                this.tags = tags
                score = rating
            }
            "show" -> {
                val episodes = apiGet("Shows/$itemId/Episodes?userId=$uid").get("Items").items()
                    .sortedWith(compareBy({ it.int("ParentIndexNumber") ?: Int.MAX_VALUE }, { it.int("IndexNumber") ?: Int.MAX_VALUE }))
                    .mapNotNull { ep ->
                        val epId = ep.str("Id") ?: return@mapNotNull null
                        newEpisode("jf|$epId", {
                            name = ep.str("Name")
                            season = ep.int("ParentIndexNumber")
                            episode = ep.int("IndexNumber")
                            posterUrl = if (ep.get("ImageTags").str("Primary") != null) img(epId) else null
                            description = ep.str("Overview")
                            runTime = ep.str("RunTimeTicks")?.toLongOrNull()?.div(10_000_000L)?.div(60)?.toInt()
                        }, false)
                    }
                newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                    posterUrl = poster
                    backgroundPosterUrl = backdrop
                    this.plot = plot
                    this.year = year
                    this.tags = tags
                    score = rating
                }
            }
            else -> error("Type de contenu Jellyfin inconnu : $kind")
        }
    }

    // ----- Links -----

    /**
     * Intro/outro/recap timestamps of an episode:
     * 1. Jellyfin 10.10+ official `MediaSegments/{id}` API
     * 2. Modern Intro Skipper `Episode/{id}/IntroSkipperSegments`
     * 3. Legacy Intro Skipper `Episode/{id}/IntroTimestamps`
     */
    suspend fun skipSegments(itemId: String): List<SkipSegment> {
        // 1. Official Jellyfin 10.10+ MediaSegments API
        runCatching {
            val items = apiGet("MediaSegments/$itemId").get("Items").items()
            val native = items.mapNotNull { seg ->
                val kind = when (seg.str("Type")?.lowercase()) {
                    "intro" -> "op"
                    "outro", "credits" -> "ed"
                    "recap" -> "recap"
                    else -> return@mapNotNull null
                }
                val start = seg.path("StartTicks").asLong(-1L).takeIf { it >= 0L }?.div(10_000_000.0) ?: return@mapNotNull null
                val stop = seg.path("EndTicks").asLong(-1L).takeIf { it > 0L }?.div(10_000_000.0) ?: return@mapNotNull null
                if (stop <= start) null else SkipSegment(kind, start, stop)
            }.sortedBy { it.start }
            if (native.isNotEmpty()) return native
        }
        // 2. Modern Intro Skipper plugin endpoint
        runCatching {
            val node = apiGet("Episode/$itemId/IntroSkipperSegments")
            val modern = mutableListOf<SkipSegment>()
            fun parseBlock(kind: String, key: String) {
                val block = node.get(key) ?: return
                val start = block.path("IntroStart").asDouble(block.path("Start").asDouble(-1.0))
                val stop = block.path("IntroEnd").asDouble(block.path("End").asDouble(-1.0))
                if (start >= 0 && stop > start) modern += SkipSegment(kind, start, stop)
            }
            parseBlock("op", "Introduction")
            parseBlock("ed", "Credits")
            parseBlock("recap", "Recap")
            if (modern.isNotEmpty()) return modern.sortedBy { it.start }
        }
        // 3. Legacy Intro Skipper plugin endpoint
        return try {
            val node = apiGet("Episode/$itemId/IntroTimestamps")
            val segments = mutableListOf<SkipSegment>()
            fun add(kind: String, startKey: String, stopKey: String) {
                val start = node.path(startKey).asDouble(-1.0)
                val stop = node.path(stopKey).asDouble(-1.0)
                if (start >= 0 && stop > start) segments += SkipSegment(kind, start, stop)
            }
            add("op", "IntroStart", "IntroEnd")
            add("ed", "OutroStart", "OutroEnd")
            add("ed", "CreditsStart", "CreditsEnd")
            segments.sortedBy { it.start }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Logger.info("Timestamps Jellyfin indisponibles pour $itemId : ${t.message}")
            emptyList()
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val itemId = data.removePrefix("jf|")
        // Real Jellyfin metadata endpoint: Users/{uid}/Items/{itemId} carries MediaSources & MediaStreams.
        val mediaSources = runCatching {
            apiGet("Users/$uid/Items/$itemId").get("MediaSources").items()
        }.getOrDefault(emptyList())

        if (mediaSources.isEmpty()) {
            // Fallback when server returned no MediaSources array (older/custom servers).
            callback(newExtractorLink(name, "$brand · Direct Play",
                "$server/Videos/$itemId/stream?static=true&MediaSourceId=$itemId&api_key=${account.accessToken}",
                ExtractorLinkType.VIDEO) { quality = 1080 })
            callback(newExtractorLink(name, "$brand · HLS",
                "$server/Videos/$itemId/master.m3u8?MediaSourceId=$itemId&VideoCodec=h264&AudioCodec=aac&api_key=${account.accessToken}",
                ExtractorLinkType.M3U8) { quality = 1080 })
            return true
        }

        for (source in mediaSources) {
            val msId = source.str("Id") ?: itemId
            val streams = source.get("MediaStreams").items()
            val video = streams.firstOrNull { it.str("Type") == "Video" }
            val height = video?.int("Height") ?: 1080
            val quality = when {
                height >= 2000 -> 2160
                height >= 1400 -> 1440
                height >= 1000 -> 1080
                height >= 700 -> 720
                height >= 450 -> 480
                else -> 1080
            }
            val summary = mediaSourceSummary(source, streams, quality)
            val directLabel = listOf("$brand · Direct Play", summary).filter { it.isNotBlank() }.joinToString(" · ")
            callback(newExtractorLink(name, directLabel,
                "$server/Videos/$itemId/stream?static=true&MediaSourceId=$msId&api_key=${account.accessToken}",
                ExtractorLinkType.VIDEO) { this.quality = quality })
            callback(newExtractorLink(name, "$brand · HLS · ${if (quality >= 2160) "1080p" else "${quality}p"}",
                "$server/Videos/$itemId/master.m3u8?MediaSourceId=$msId&VideoCodec=h264&AudioCodec=aac&api_key=${account.accessToken}",
                ExtractorLinkType.M3U8) { this.quality = minOf(quality, 1080) })

            // External / text-deliverable subtitles from the real MediaStreams list.
            streams.filter { it.str("Type") == "Subtitle" }.forEach { stream ->
                val index = stream.int("Index") ?: return@forEach
                val codec = (stream.str("Codec") ?: "srt").lowercase()
                // Skip image-based subtitles (pgssub/dvdsub) for external HTTP text URLs: mpv reads embedded ones natively.
                if (codec in setOf("pgssub", "hdmv_pgs_subtitle", "dvdsub", "vobsub") && !stream.path("IsExternal").asBoolean(false)) return@forEach
                val ext = when (codec) {
                    "subrip", "srt" -> "srt"
                    "webvtt", "vtt" -> "vtt"
                    "ass", "ssa" -> "ass"
                    else -> "srt"
                }
                val label = stream.str("DisplayTitle") ?: stream.str("Language") ?: codec
                subtitleCallback(newSubtitleFile(label,
                    "$server/Videos/$itemId/$msId/Subtitles/$index/Stream.$ext?api_key=${account.accessToken}"))
            }
        }
        return true
    }

    private fun mediaSourceSummary(source: JsonNode, streams: List<JsonNode>, quality: Int): String {
        val parts = mutableListOf<String>()
        parts += if (quality >= 2160) "4K" else "${quality}p"
        val video = streams.firstOrNull { it.str("Type") == "Video" }
        val videoRange = listOfNotNull(video?.str("VideoRangeType"), video?.str("VideoRange"), video?.str("DisplayTitle")).joinToString(" ").lowercase()
        when {
            "dovi" in videoRange || "dolby" in videoRange -> parts += "Dolby Vision"
            "hdr10+" in videoRange || "hdr10plus" in videoRange -> parts += "HDR10+"
            "hdr" in videoRange -> parts += "HDR"
        }
        val audios = streams.filter { it.str("Type") == "Audio" }
        val primaryAudio = audios.firstOrNull()
        val hasAtmos = audios.any { (it.str("DisplayTitle") ?: "").contains("atmos", ignoreCase = true) }
        val channels = primaryAudio?.int("Channels")
        when {
            hasAtmos -> parts += "ATMOS"
            channels != null && channels >= 6 -> parts += "${primaryAudio.str("Codec")?.uppercase() ?: "5.1"} 5.1"
            primaryAudio?.str("Codec") != null -> parts += primaryAudio.str("Codec")!!.uppercase()
        }
        val langs = audios.mapNotNull { it.str("Language")?.lowercase() }.toSet()
        val hasFr = langs.any { it.startsWith("fr") }
        val hasOther = langs.any { !it.startsWith("fr") && it != "und" }
        when {
            hasFr && hasOther -> parts += "MULTI VF"
            hasFr -> parts += "VF"
        }
        val sizeBytes = source.path("Size").asLong(0L)
        if (sizeBytes > 0L) {
            val gb = sizeBytes / (1024.0 * 1024.0 * 1024.0)
            parts += if (gb >= 1.0) "%.1f Go".format(java.util.Locale.US, gb) else "${sizeBytes / (1024 * 1024)} Mo"
        }
        return parts.joinToString(" · ")
    }

    /** Super-aggregator lookup: resolves local Jellyfin Direct Play streams for titles opened from another provider. */
    suspend fun findLinksFor(
        title: String,
        year: Int?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val clean = com.moncloudi.providers.Cinemeta.cleanTitle(title)
        val wanted = com.moncloudi.core.Recommender.normalizedTitle(clean)
        if (wanted.isBlank()) return false
        val term = URLEncoder.encode(clean, Charsets.UTF_8)
        val typeFilter = if (isSeries) "Series" else "Movie"
        val hits = runCatching {
            apiGet("Users/$uid/Items?searchTerm=$term&Recursive=true&IncludeItemTypes=$typeFilter&Limit=15").get("Items").items()
        }.getOrDefault(emptyList())
        val matched = hits.firstOrNull { node ->
            com.moncloudi.core.Recommender.normalizedTitle(node.str("Name").orEmpty()) == wanted &&
                (year == null || node.int("ProductionYear")?.let { kotlin.math.abs(it - year) <= 1 } != false)
        } ?: return false
        val itemId = matched.str("Id") ?: return false
        if (!isSeries) {
            return loadLinks("jf|$itemId", false, subtitleCallback, callback)
        }
        if (season == null || episode == null) return false
        val eps = runCatching { apiGet("Shows/$itemId/Episodes?userId=$uid").get("Items").items() }.getOrDefault(emptyList())
        val epId = eps.firstOrNull { it.int("ParentIndexNumber") == season && it.int("IndexNumber") == episode }?.str("Id") ?: return false
        return loadLinks("jf|$epId", false, subtitleCallback, callback)
    }

    /** Jellyfin Trickplay tile metadata for timeline thumbnail previews, if generated on server. */
    data class TrickplaySpec(val itemId: String, val width: Int, val tileWidth: Int, val tileHeight: Int, val intervalMs: Int, val tileUrlTemplate: String)

    suspend fun trickplaySpec(itemId: String): TrickplaySpec? = runCatching {
        val item = apiGet("Users/$uid/Items/$itemId")
        val trickplay = item.get("Trickplay") ?: return@runCatching null
        val mediaNode = trickplay.fields().asSequence().firstOrNull()?.value ?: return@runCatching null
        val (widthKey, info) = mediaNode.fields().asSequence().firstOrNull() ?: return@runCatching null
        val width = widthKey.toIntOrNull() ?: info.int("Width") ?: return@runCatching null
        val tileW = info.int("TileWidth") ?: 10
        val tileH = info.int("TileHeight") ?: 10
        val interval = info.int("Interval") ?: 10_000
        TrickplaySpec(
            itemId = itemId,
            width = width,
            tileWidth = tileW,
            tileHeight = tileH,
            intervalMs = interval,
            tileUrlTemplate = "$server/Videos/$itemId/Trickplay/$width/{index}.jpg?api_key=${account.accessToken}",
        )
    }.getOrNull()
}
