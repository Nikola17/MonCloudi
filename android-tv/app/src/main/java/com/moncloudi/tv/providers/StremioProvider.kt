package com.moncloudi.tv.providers

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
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
)

class StremioAddon(val manifestUrl: String, val manifest: StremioManifest) {
    val baseUrl: String = manifestUrl.substringBeforeLast("/manifest.json").trimEnd('/')
    val key: String = manifestUrl.trim().trimEnd('/').lowercase()
    val name: String = manifest.name.ifBlank { manifest.id }

    fun supports(resource: String, type: String? = null): Boolean {
        if (resource !in manifest.resources) return false
        return type == null || manifest.types.isEmpty() || type in manifest.types
    }

    suspend fun catalog(cat: StremioCatalog, query: String? = null): List<JsonNode> = withContext(Dispatchers.IO) {
        val url = if (query != null) {
            val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            "$baseUrl/catalog/${cat.type}/${cat.id}/search=$encoded.json"
        } else {
            "$baseUrl/catalog/${cat.type}/${cat.id}.json"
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
            val searchRequired = (searchExtra?.path("isRequired")?.asBoolean() == true) || "search" in extraRequired
            StremioCatalog(
                type = type,
                id = id,
                name = c.path("name").asText().ifBlank { "$type · $id" },
                searchable = searchable,
                searchRequired = searchRequired,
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

    suspend fun syncFromStore(): List<MainAPI> {
        loaded.clear()
        val providers = mutableListOf<MainAPI>()
        for (entry in TvStore.settings.stremioAddons.filter { it.enabled }) {
            try {
                val url = normalizeManifestUrl(entry.manifestUrl)
                val manifest = fetchManifest(url)
                val addon = StremioAddon(url, manifest)
                loaded[addon.key] = addon
                if (addon.manifest.catalogs.isNotEmpty() || addon.supports("stream")) {
                    providers += StremioApiProvider(addon)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                TvLogger.error("Addon Stremio ${entry.name}", t)
            }
        }
        return providers
    }

    suspend fun allStreamsFor(type: String, id: String, primary: StremioAddon): List<Pair<StremioAddon, JsonNode>> = coroutineScope {
        // Parallèle : le temps total est borné par le timeout par addon (30 s) au lieu de N × 25 s séquentiels.
        val ordered = (listOf(primary) + addons.filter { it.key != primary.key }).filter { it.supports("stream", type) }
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
}

class StremioApiProvider(val addon: StremioAddon) : MainAPI() {
    override var name = addon.name
    override var mainUrl = addon.baseUrl
    override var lang = "fr"
    override val hasMainPage = addon.manifest.catalogs.any { !it.searchRequired }
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    private fun toTvType(stremioType: String): TvType = when (stremioType.lowercase()) {
        "series" -> TvType.TvSeries
        "anime" -> TvType.Anime
        else -> TvType.Movie
    }

    private fun parseSearchItem(node: JsonNode, fallbackType: String): SearchResponse? {
        val id = node.path("id").asText().takeIf { it.isNotBlank() } ?: return null
        val title = node.path("name").asText().takeIf { it.isNotBlank() } ?: return null
        val type = node.path("type").asText().ifBlank { fallbackType }
        val poster = node.path("poster").asText().takeIf { it.startsWith("http") }
        val url = "stremio://${addon.key}/$type/$id"
        return if (type == "series" || type == "anime") {
            newTvSeriesSearchResponse(title, url, toTvType(type)) { this.posterUrl = poster }
        } else {
            newMovieSearchResponse(title, url, TvType.Movie) { this.posterUrl = poster }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val lists = mutableListOf<HomePageList>()
        for (cat in addon.manifest.catalogs.filter { !it.searchRequired }.take(8)) {
            val items = runCatching { addon.catalog(cat) }.getOrDefault(emptyList())
                .mapNotNull { parseSearchItem(it, cat.type) }
                .take(30)
            if (items.isNotEmpty()) {
                lists += HomePageList(cat.name, items)
            }
        }
        return newHomePageResponse(lists, false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val results = mutableListOf<SearchResponse>()
        val seen = mutableSetOf<String>()
        for (cat in addon.manifest.catalogs.filter { it.searchable }.take(6)) {
            val items = runCatching { addon.catalog(cat, query) }.getOrDefault(emptyList())
                .mapNotNull { parseSearchItem(it, cat.type) }
            for (item in items) {
                if (seen.add(item.url)) results += item
            }
        }
        return results
    }

    override suspend fun load(url: String): LoadResponse? {
        val parts = url.removePrefix("stremio://${addon.key}/").split("/", limit = 2)
        if (parts.size < 2) return null
        val type = parts[0]
        val id = parts[1]

        val meta = runCatching { if (addon.supports("meta", type)) addon.meta(type, id) else null }.getOrNull()
            ?: runCatching {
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
        for ((srcAddon, s) in StremioHub.allStreamsFor(type, id, addon)) {
            val streamUrl = s.path("url").asText().takeIf { it.startsWith("http") } ?: continue
            val nameParts = listOfNotNull(
                s.path("name").asText().takeIf { it.isNotBlank() },
                s.path("title").asText().takeIf { it.isNotBlank() },
                s.path("description").asText().takeIf { it.isNotBlank() },
            ).joinToString(" · ").replace("\n", " ").ifBlank { srcAddon.name }
            if (TvSmartPicker.isErrorPlaceholder(nameParts, streamUrl)) continue
            val filename = s.path("behaviorHints").path("filename").asText("")
            val qualityHint = "$nameParts $filename"
            val quality = parseQuality(qualityHint)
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

    companion object {
        fun parseQuality(label: String): Int = when {
            Regex("2160|4K|UHD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 2160
            Regex("1440|2K", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 1440
            Regex("1080|FHD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 1080
            Regex("720|HD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 720
            Regex("480|SD", RegexOption.IGNORE_CASE).containsMatchIn(label) -> 480
            else -> 0
        }
    }
}
