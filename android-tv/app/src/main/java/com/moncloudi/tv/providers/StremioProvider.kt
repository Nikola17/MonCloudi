package com.moncloudi.tv.providers

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.Episode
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
import com.moncloudi.tv.core.ExternalSubtitle
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class StremioManifest(
    val id: String,
    val name: String,
    val description: String?,
    val resources: List<String>,
    val types: List<String>,
    val catalogs: List<StremioCatalog>,
)

data class StremioCatalog(
    val type: String,
    val id: String,
    val name: String,
    val searchable: Boolean,
    val searchRequired: Boolean,
    val defaultExtra: String? = null,
)

class StremioAddon(val manifestUrl: String, val manifest: StremioManifest) {
    val baseUrl: String = manifestUrl.substringBeforeLast("/manifest.json").trimEnd('/')
    val key: String = manifestUrl.trim().trimEnd('/').lowercase()
    val name: String = manifest.name.ifBlank { manifest.id }

    fun supports(resource: String, type: String? = null): Boolean {
        if (resource !in manifest.resources) return false
        return type == null || manifest.types.isEmpty() || type in manifest.types
    }

    suspend fun catalog(cat: StremioCatalog, query: String? = null, skip: Int = 0): List<JsonNode> = withContext(Dispatchers.IO) {
        val encId = URLEncoder.encode(cat.id, "UTF-8").replace("+", "%20")
        val extras = mutableListOf<String>()
        if (query != null) {
            extras += "search=" + URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        } else {
            cat.defaultExtra?.takeIf { it.isNotBlank() }?.let { extras += it }
            if (skip > 0) extras += "skip=$skip"
        }
        val url = if (extras.isNotEmpty()) {
            "$baseUrl/catalog/${cat.type}/$encId/${extras.joinToString("&")}.json"
        } else {
            "$baseUrl/catalog/${cat.type}/$encId.json"
        }
        val text = app.get(url, timeout = 20).text
        tvMapper.readTree(text).path("metas").toList()
    }

    suspend fun meta(type: String, id: String): JsonNode? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val text = app.get("$baseUrl/meta/$type/$encoded.json", timeout = 20).text
        tvMapper.readTree(text).path("meta").takeIf { !it.isMissingNode && !it.isNull }
    }

    suspend fun streams(type: String, id: String): List<JsonNode> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val text = app.get("$baseUrl/stream/$type/$encoded.json", timeout = 25).text
        tvMapper.readTree(text).path("streams").toList()
    }

    suspend fun subtitles(type: String, id: String): List<JsonNode> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val text = app.get("$baseUrl/subtitles/$type/$encoded.json", timeout = 15).text
        tvMapper.readTree(text).path("subtitles").toList()
    }
}

object StremioHub {
    private const val STREAM_TIMEOUT_MS = 30_000L
    private val loaded = ConcurrentHashMap<String, StremioAddon>()

    val addons: List<StremioAddon> get() = loaded.values.toList()

    fun normalizeManifestUrl(input: String): String {
        val trimmed = input.trim().replaceFirst(Regex("^stremio://"), "https://")
        return if (trimmed.endsWith("/manifest.json")) trimmed else trimmed.trimEnd('/') + "/manifest.json"
    }

    suspend fun fetchManifest(url: String): StremioManifest = withContext(Dispatchers.IO) {
        val normalized = normalizeManifestUrl(url)
        val root = tvMapper.readTree(app.get(normalized, timeout = 20).text)
        val resources = root.path("resources").mapNotNull { node ->
            when {
                node.isTextual -> node.asText()
                node.isObject -> node.path("name").asText().takeIf { it.isNotBlank() }
                else -> null
            }
        }
        val types = root.path("types").mapNotNull { it.asText().takeIf { s -> s.isNotBlank() } }
        val catalogs = root.path("catalogs").mapNotNull { c ->
            val type = c.path("type").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val id = c.path("id").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val extras = c.path("extra").toList()
            val searchExtra = extras.firstOrNull { it.path("name").asText() == "search" }
            val extraSupported = c.path("extraSupported").map { it.asText() }
            val extraRequired = c.path("extraRequired").map { it.asText() }
            val searchable = searchExtra != null || "search" in extraSupported
            val searchReq = (searchExtra?.path("isRequired")?.asBoolean() == true) || "search" in extraRequired
            val reqNonSearch = extras.filter { it.path("isRequired").asBoolean() && it.path("name").asText() != "search" }
            var defaultExtra: String? = null
            var unresolvable = searchReq || extraRequired.any { it != "genre" && it != "skip" }
            if (!unresolvable && reqNonSearch.isNotEmpty()) {
                val parts = mutableListOf<String>()
                for (ex in reqNonSearch) {
                    val exName = ex.path("name").asText("")
                    val firstOpt = ex.path("options").firstOrNull()?.asText()?.takeIf { it.isNotBlank() }
                    if (exName.isNotBlank() && firstOpt != null) {
                        parts += "$exName=" + URLEncoder.encode(firstOpt, "UTF-8").replace("+", "%20")
                    } else {
                        unresolvable = true
                        break
                    }
                }
                if (!unresolvable && parts.isNotEmpty()) defaultExtra = parts.joinToString("&")
            }
            StremioCatalog(
                type = type,
                id = id,
                name = c.path("name").asText().ifBlank { "$type · $id" },
                searchable = searchable,
                searchRequired = unresolvable,
                defaultExtra = defaultExtra,
            )
        }
        StremioManifest(
            id = root.path("id").asText("addon"),
            name = root.path("name").asText("Addon Stremio"),
            description = root.path("description").asText().takeIf { it.isNotBlank() },
            resources = resources,
            types = types,
            catalogs = catalogs,
        )
    }

    fun displayNameFor(account: com.moncloudi.tv.core.StremioAccount?): String {
        val raw = account?.takeIf { it.authKey.isNotBlank() }?.email?.trim().orEmpty()
        if (raw.isBlank()) return "Compte Stremio"
        val user = raw.substringBefore("@").trim().ifBlank { raw }
        return "Compte Stremio ($user)"
    }

    suspend fun syncFromStore(): List<MainAPI> = coroutineScope {
        loaded.clear()
        val enabled = TvStore.settings.stremioAddons.filter { it.enabled }
        val fetched = enabled.map { entry ->
            async {
                try {
                    val url = normalizeManifestUrl(entry.manifestUrl)
                    val manifest = fetchManifest(url)
                    StremioAddon(url, manifest)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    TvLogger.error("Addon Stremio ${entry.name}", t)
                    null
                }
            }
        }.awaitAll().filterNotNull()
        fetched.forEach { loaded[it.key] = it }
        if (fetched.isEmpty()) emptyList()
        else listOf(StremioAccountProvider(fetched, displayNameFor(TvStore.settings.stremioAccount)))
    }

    suspend fun allStreamsFor(type: String, id: String, primary: StremioAddon? = null): List<Pair<StremioAddon, JsonNode>> = coroutineScope {
        // Parallèle : le temps total est borné par le timeout par addon (30 s) au lieu de N × 25 s séquentiels.
        val ordered = (listOfNotNull(primary) + addons.filter { primary == null || it.key != primary.key }).filter { it.supports("stream", type) }
        ordered.map { addon ->
            async {
                withTimeoutOrNull(STREAM_TIMEOUT_MS) {
                    runCatching { addon.streams(type, id) }.getOrDefault(emptyList())
                }.orEmpty().map { addon to it }
            }
        }.awaitAll().flatten()
    }

    suspend fun allSubtitlesFor(type: String, id: String): List<JsonNode> {
        val results = mutableListOf<JsonNode>()
        for (addon in addons.filter { it.supports("subtitles", type) }) {
            runCatching { addon.subtitles(type, id) }.getOrDefault(emptyList()).forEach { results.add(it) }
        }
        return results
    }

    /**
     * Free zero-config online subtitle lookup (OpenSubtitles v3 public Stremio addon + enabled Stremio subtitle addons).
     * Prioritizes user's preferred subtitle languages (FR first by default, then EN).
     */
    suspend fun fetchOnlineSubtitles(
        type: String,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
    ): List<ExternalSubtitle> = withContext(Dispatchers.IO) {
        val cleanImdb = imdbId.trim()
        if (!cleanImdb.startsWith("tt")) return@withContext emptyList()
        val stremioType = if (type == "series" || type == "anime") "series" else "movie"
        val queryId = if (stremioType == "series" && !cleanImdb.contains(":") && season != null && episode != null) {
            "$cleanImdb:$season:$episode"
        } else {
            cleanImdb
        }
        val encoded = URLEncoder.encode(queryId, "UTF-8").replace("+", "%20")
        val collected = mutableListOf<ExternalSubtitle>()

        // 1. Public OpenSubtitles v3 Stremio endpoint (free, zero API key)
        runCatching {
            val text = app.get("https://opensubtitles-v3.strem.io/subtitles/$stremioType/$encoded.json", timeout = 12).text
            tvMapper.readTree(text).path("subtitles").forEach { s ->
                val url = s.path("url").asText().takeIf { it.startsWith("http") } ?: return@forEach
                val lang = s.path("lang").asText("Sous-titre").trim().ifBlank { "Sous-titre" }
                collected += ExternalSubtitle(label = "$lang · OpenSubtitles", url = url, lang = lang)
            }
        }

        // 2. Installed Stremio subtitle addons
        runCatching {
            allSubtitlesFor(stremioType, queryId).forEach { s ->
                val url = s.path("url").asText().takeIf { it.startsWith("http") } ?: return@forEach
                val lang = s.path("lang").asText("Sous-titre").trim().ifBlank { "Sous-titre" }
                collected += ExternalSubtitle(label = "$lang · Stremio", url = url, lang = lang)
            }
        }

        val prefLangs = TvStore.settings.subtitleLanguages
            .split(',')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("fr", "fre", "fra", "french") }

        collected
            .distinctBy { it.url }
            .sortedBy { sub ->
                val l = sub.lang.lowercase()
                when {
                    prefLangs.any { l == it || l.startsWith(it) } -> 0
                    l == "en" || l == "eng" || l.startsWith("english") -> 1
                    else -> 2
                }
            }
            .take(30)
    }
}

/**
 * Single unified Stremio Account provider on Android TV (1:1 parity with Desktop PC):
 * aggregates ALL browsable catalogs across ALL enabled Stremio addons onto one Home page,
 * and shows as "Compte Stremio (<nom utilisateur>)" in the provider picker.
 */
class StremioAccountProvider(
    private val addons: List<StremioAddon>,
    displayName: String = "Compte Stremio",
) : MainAPI() {
    override var name = displayName
    override var mainUrl = "stremio://"
    override var lang = "fr"
    override val hasMainPage = addons.any { ad -> ad.manifest.catalogs.any { !it.searchRequired } }
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    private fun typeLabel(type: String) = when (type.lowercase()) {
        "movie" -> "Films"
        "series" -> "Séries"
        "anime" -> "Animés"
        "tv", "channel" -> "TV"
        else -> type
    }

    private fun toTvType(stremioType: String): TvType = when (stremioType.lowercase()) {
        "series" -> TvType.TvSeries
        "anime" -> TvType.Anime
        else -> TvType.Movie
    }

    override val mainPage: List<MainPageData> = run {
        val seen = HashSet<String>()
        val distinctAddonIds = addons.filter { a -> a.manifest.catalogs.any { !it.searchRequired } }.map { it.manifest.id }.toSet().size
        addons.flatMap { ad ->
            ad.manifest.catalogs.filter { !it.searchRequired }.mapNotNull { cat ->
                val dedup = "${ad.manifest.id}|${cat.type}|${cat.id}|${cat.defaultExtra.orEmpty()}"
                if (!seen.add(dedup)) return@mapNotNull null
                val suffix = if (distinctAddonIds > 1) " (${ad.name})" else ""
                val label = "${cat.name} · ${typeLabel(cat.type)}$suffix"
                MainPageData(label, "${ad.key}|${cat.type}|${cat.id}|${cat.defaultExtra.orEmpty()}", false)
            }
        }
    }

    private fun parseSearchItem(addon: StremioAddon, node: JsonNode, fallbackType: String): SearchResponse? {
        val id = node.path("id").asText().takeIf { it.isNotBlank() } ?: return null
        val title = node.path("name").asText().takeIf { it.isNotBlank() } ?: return null
        val type = node.path("type").asText().ifBlank { fallbackType }
        val poster = node.path("poster").asText().takeIf { it.startsWith("http") }
        val rating = node.path("imdbRating").asText().toDoubleOrNull()?.takeIf { it > 0 }?.let { Score.from10(it) }
        val year = node.path("releaseInfo").asText().take(4).toIntOrNull()
        val url = "stremio://${URLEncoder.encode(addon.key, "UTF-8")}/$type/$id"
        return if (type == "series" || type == "anime") {
            newTvSeriesSearchResponse(title, url, toTvType(type)) {
                this.posterUrl = poster
                this.score = rating
                this.year = year
            }
        } else {
            newMovieSearchResponse(title, url, TvType.Movie) {
                this.posterUrl = poster
                this.score = rating
                this.year = year
            }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val parts = request.data.split("|", limit = 4)
        if (parts.size < 3) return newHomePageResponse(emptyList(), false)
        val addonKey = parts[0]
        val type = parts[1]
        val catId = parts[2]
        val defaultExtra = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
        val source = addons.firstOrNull { it.key == addonKey } ?: return newHomePageResponse(emptyList(), false)
        val cat = source.manifest.catalogs.firstOrNull { it.type == type && it.id == catId }
            ?: StremioCatalog(type, catId, request.name, false, false, defaultExtra)
        val skip = (page - 1) * 100
        val items = runCatching { source.catalog(cat, null, skip) }.getOrDefault(emptyList())
            .mapNotNull { parseSearchItem(source, it, cat.type) }
        return newHomePageResponse(
            HomePageList(request.name, items),
            hasNext = items.size >= 50,
        )
    }

    override suspend fun search(query: String): List<SearchResponse> = coroutineScope {
        val seenCats = HashSet<String>()
        val jobs = addons.flatMap { ad ->
            ad.manifest.catalogs.filter { it.searchable }.mapNotNull { cat ->
                if (!seenCats.add("${ad.manifest.id}|${cat.type}|${cat.id}")) return@mapNotNull null
                async {
                    runCatching { ad.catalog(cat, query) }.getOrDefault(emptyList())
                        .mapNotNull { parseSearchItem(ad, it, cat.type) }
                }
            }
        }
        val seenUrls = mutableSetOf<String>()
        jobs.awaitAll().flatten().filter { seenUrls.add(it.url.substringAfter("/").lowercase()) }
    }

    override suspend fun load(url: String): LoadResponse? {
        val stripped = url.removePrefix("stremio://")
        val firstSlash = stripped.indexOf('/')
        if (firstSlash <= 0) return null
        val encAddonKey = stripped.substring(0, firstSlash)
        val addonKey = runCatching { java.net.URLDecoder.decode(encAddonKey, "UTF-8") }.getOrDefault(encAddonKey)
        val rest = stripped.substring(firstSlash + 1)
        val parts = rest.split("/", limit = 2)
        if (parts.size < 2) return null
        val type = parts[0]
        val id = parts[1]

        val preferred = addons.firstOrNull { it.key == addonKey }
        val metaCandidates = listOfNotNull(preferred) + addons.filter { it != preferred }
        val meta = metaCandidates.firstNotNullOfOrNull { ad ->
            if (ad.supports("meta", type)) runCatching { ad.meta(type, id) }.getOrNull() else null
        } ?: runCatching {
            if (id.startsWith("tt")) {
                val text = app.get("https://v3-cinemeta.strem.io/meta/$type/$id.json", timeout = 15).text
                tvMapper.readTree(text).path("meta").takeIf { !it.isMissingNode }
            } else null
        }.getOrNull()

        val title = meta?.path("name")?.asText()?.takeIf { it.isNotBlank() } ?: id
        val poster = meta?.path("poster")?.asText()?.takeIf { it.startsWith("http") }
        val bg = meta?.path("background")?.asText()?.takeIf { it.startsWith("http") } ?: poster
        val plot = meta?.path("description")?.asText()?.takeIf { it.isNotBlank() }
        val year = meta?.path("releaseInfo")?.asText()?.take(4)?.toIntOrNull()
            ?: meta?.path("year")?.asText()?.take(4)?.toIntOrNull()
        val genres = meta?.path("genres")?.mapNotNull { it.asText().takeIf { g -> g.isNotBlank() } }.orEmpty()
        val imdbId = meta?.path("imdb_id")?.asText()?.takeIf { it.startsWith("tt") }
            ?: id.takeIf { it.startsWith("tt") }

        val videos = meta?.path("videos")?.toList().orEmpty()
        if (type == "series" || type == "anime" || videos.isNotEmpty()) {
            val episodes: List<Episode> = videos.mapNotNull { v ->
                val epId = v.path("id").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val seasonNum = v.path("season").asInt(1).takeIf { it > 0 } ?: 1
                val epNum = v.path("episode").asInt(0).takeIf { it > 0 }
                    ?: v.path("number").asInt(0).takeIf { it > 0 }
                val streamId = if (imdbId != null && !epId.startsWith("tt") && epNum != null) {
                    "$imdbId:$seasonNum:$epNum"
                } else {
                    epId
                }
                newEpisode("$type|$streamId") {
                    this.name = v.path("title").asText().ifBlank { v.path("name").asText() }.ifBlank { null }
                    this.season = seasonNum
                    this.episode = epNum
                    this.posterUrl = v.path("thumbnail").asText().takeIf { it.startsWith("http") }
                    this.description = v.path("overview").asText().takeIf { it.isNotBlank() }
                }
            }.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 }))

            return newTvSeriesLoadResponse(title, url, toTvType(type), episodes) {
                this.posterUrl = poster
                this.backgroundPosterUrl = bg
                this.plot = plot
                this.year = year
                this.tags = genres
            }
        }

        val streamId = imdbId ?: id
        return newMovieLoadResponse(title, url, TvType.Movie, "$type|$streamId") {
            this.posterUrl = poster
            this.backgroundPosterUrl = bg
            this.plot = plot
            this.year = year
            this.tags = genres
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val parts = data.split("|", limit = 2)
        if (parts.size < 2) return false
        val type = parts[0]
        val id = parts[1]

        var found = false
        for ((srcAddon, s) in StremioHub.allStreamsFor(type, id, addons.firstOrNull())) {
            val streamUrl = s.path("url").asText().takeIf { it.startsWith("http") } ?: continue
            val nameParts = listOfNotNull(
                s.path("name").asText().takeIf { it.isNotBlank() },
                s.path("title").asText().takeIf { it.isNotBlank() },
                s.path("description").asText().takeIf { it.isNotBlank() },
            ).joinToString(" · ").replace("\n", " ").ifBlank { srcAddon.name }
            if (TvSmartPicker.isErrorPlaceholder(nameParts, streamUrl)) continue
            val filename = s.path("behaviorHints").path("filename").asText("")
            val qualityHint = "$nameParts $filename"
            val quality = StremioApiProvider.parseQuality(qualityHint)
            val reqHeaders = mutableMapOf<String, String>()
            s.path("behaviorHints").path("proxyHeaders").path("request").fields().forEach { (k, v) ->
                if (v.isTextual) reqHeaders[k] = v.asText()
            }
            val linkType = when {
                streamUrl.contains(".m3u8", ignoreCase = true) -> ExtractorLinkType.M3U8
                streamUrl.contains(".mpd", ignoreCase = true) -> ExtractorLinkType.DASH
                else -> ExtractorLinkType.VIDEO
            }
            callback(
                newExtractorLink(srcAddon.name, nameParts, streamUrl, linkType) {
                    this.quality = quality
                    this.headers = reqHeaders
                    this.referer = reqHeaders["Referer"] ?: reqHeaders["referer"] ?: ""
                },
            )
            found = true
            s.path("subtitles").forEach { sub ->
                val subUrl = sub.path("url").asText().takeIf { it.startsWith("http") } ?: return@forEach
                val lang = sub.path("lang").asText("Sous-titre")
                subtitleCallback(newSubtitleFile(lang, subUrl))
            }
        }

        for (sub in StremioHub.allSubtitlesFor(type, id)) {
            val subUrl = sub.path("url").asText().takeIf { it.startsWith("http") } ?: continue
            val lang = sub.path("lang").asText("Sous-titre")
            subtitleCallback(newSubtitleFile(lang, subUrl))
        }
        return found
    }
}

object StremioApiProvider {
    fun parseQuality(label: String): Int = when {
        Regex("2160|4K|UHD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 2160
        Regex("1440|2K", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 1440
        Regex("1080|FHD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 1080
        Regex("720|HD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 720
        Regex("480|SD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 480
        else -> 0
    }
}
