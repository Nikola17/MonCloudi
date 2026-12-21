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
    override var name = "Jellyfin · ${account.name}"
    override var mainUrl = account.serverUrl.trimEnd('/')
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val scheme = "jellyfin://${account.id}"
    private val server get() = account.serverUrl.trimEnd('/')
    private val uid = account.userId

    /** Header sent with every API request; the token must never end up in a log message. */
    private val authHeaders = mapOf(
        "Authorization" to "MediaBrowser Client=\"MonCloudi\", Device=\"PC\", DeviceId=\"${account.clientId}\", Version=\"4.0.0\", Token=\"${account.accessToken}\"",
    )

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
                val list = apiGet("Users/$uid/Items/Resume?Limit=20").get("Items").items()
                list.mapNotNull { it.toSearchResponse() } to false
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

    /** Maps a Jellyfin item to a search response; null for the types the app does not show. */
    private fun JsonNode.toSearchResponse(): SearchResponse? {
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
     * Intro/outro timestamps of an episode (Intro Skipper plugin), in seconds.
     * Best-effort: without the plugin the server answers 404 and there is simply nothing
     * to skip; a failure here must never break playback.
     */
    suspend fun skipSegments(itemId: String): List<SkipSegment> = try {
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

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val itemId = data.removePrefix("jf|")
        // Both links carry the token as api_key: the player loads them without our headers.
        // Direct Play first (the file as stored), transcoded HLS as a fallback when the
        // player cannot read the original codec.
        callback(newExtractorLink(name, "Jellyfin · Direct Play",
            "$server/Videos/$itemId/stream?static=true&MediaSourceId=$itemId&api_key=${account.accessToken}",
            ExtractorLinkType.VIDEO) { quality = 2160 })
        callback(newExtractorLink(name, "Jellyfin · HLS",
            "$server/Videos/$itemId/master.m3u8?MediaSourceId=$itemId&VideoCodec=h264&AudioCodec=aac&api_key=${account.accessToken}",
            ExtractorLinkType.M3U8) { quality = 1080 })
        // Subtitles are best-effort: a failure here must never break playback.
        runCatching {
            val streams = apiGet("Items/$itemId/MediaSources").get("MediaSources").items()
                .firstOrNull()?.get("MediaStreams")?.items().orEmpty()
            streams.filter { it.str("Type") == "Subtitle" }.forEach { stream ->
                val index = stream.int("Index") ?: return@forEach
                val codec = stream.str("Codec") ?: "srt"
                val label = stream.str("Language") ?: stream.str("Codec") ?: "?"
                subtitleCallback(newSubtitleFile(label,
                    "$server/Videos/$itemId/$itemId/Subtitles/$index/Stream.$codec?api_key=${account.accessToken}"))
            }
        }.onFailure { Logger.info("Jellyfin ${account.name} : sous-titres indisponibles (${it.message})") }
        return true
    }
}
