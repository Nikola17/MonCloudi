package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.StremioAddonEntry
import com.moncloudi.core.mapper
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
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newLiveStreamLoadResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** A Stremio addon manifest, reduced to what the app uses. */
class StremioAddon(val manifestUrl: String, val manifest: JsonNode) {
    val base = manifestUrl.substringBefore("/manifest.json").trimEnd('/')
    val id: String = manifest.str("id") ?: manifestUrl
    /** Unique key per configured addon instance (two configs of the same addon share [id]). */
    val key: String = "$id#${Integer.toHexString(manifestUrl.hashCode())}"
    val name: String = manifest.str("name") ?: id
    /** "The Movie Database Addon": its search catalog answers even when its configuration hides it. */
    val isTmdb: Boolean get() = id == "tmdb-addon"

    private val resources: List<Pair<String, JsonNode?>> = manifest.get("resources").items().map {
        if (it.isTextual) it.asText() to null else (it.str("name") ?: "") to it
    }

    /** Whether the addon answers [resource] requests for this type/id (multiple resource entries supported). */
    fun supports(resource: String, type: String, id: String): Boolean {
        val entries = resources.filter { it.first == resource }
        if (entries.isEmpty()) return false
        return entries.any { (_, node) ->
            val types = (node?.get("types") ?: manifest.get("types")).items().map { it.asText() }
            val prefixes = (node?.get("idPrefixes") ?: manifest.get("idPrefixes")).items().map { it.asText() }
            (types.isEmpty() || type in types) && (prefixes.isEmpty() || prefixes.any { id.startsWith(it) })
        }
    }

    data class Catalog(
        val type: String,
        val id: String,
        val name: String,
        val searchable: Boolean,
        val requiresExtra: Boolean,
        val genres: Boolean = false,
        val defaultExtra: String? = null,
    )

    val catalogs: List<Catalog> = manifest.get("catalogs").items().map { cat ->
        val extras = cat.get("extra").items()
        val legacyRequired = cat.get("extraRequired").items().map { it.asText() }
        val searchable = extras.any { it.str("name") == "search" } ||
            cat.get("extraSupported").items().any { it.asText() == "search" }
        val searchReq = extras.any { it.str("name") == "search" && it.get("isRequired")?.asBoolean() == true } ||
            "search" in legacyRequired
        val requiredNonSearch = extras.filter { it.get("isRequired")?.asBoolean() == true && it.str("name") != "search" }
        var defaultExtra: String? = null
        var unresolvableReq = searchReq || legacyRequired.any { it != "genre" && it != "skip" }
        if (!unresolvableReq && requiredNonSearch.isNotEmpty()) {
            val parts = mutableListOf<String>()
            for (ex in requiredNonSearch) {
                val exName = ex.str("name").orEmpty()
                val firstOpt = ex.get("options").items().firstOrNull()?.asText()?.takeIf { it.isNotBlank() }
                if (exName.isNotBlank() && firstOpt != null) {
                    parts += "$exName=${IptvProvider.pathEnc(firstOpt)}"
                } else {
                    unresolvableReq = true
                    break
                }
            }
            if (!unresolvableReq && parts.isNotEmpty()) defaultExtra = parts.joinToString("&")
        }
        val genres = extras.any { it.str("name") == "genre" } || cat.get("genres").items().isNotEmpty()
        Catalog(cat.str("type") ?: "movie", cat.str("id") ?: "", cat.str("name") ?: name, searchable, unresolvableReq, genres, defaultExtra)
    }

    suspend fun get(path: String): JsonNode = mapper.readTree(app.get("$base/$path", timeout = 30).text)

    companion object {
        suspend fun fetch(manifestUrl: String): StremioAddon {
            val url = manifestUrl.trim().replace(Regex("^stremio://"), "https://")
                .let { if (it.endsWith("manifest.json")) it else it.trimEnd('/') + "/manifest.json" }
            return StremioAddon(url, mapper.readTree(app.get(url, timeout = 30).text))
        }
    }
}

/**
 * All Stremio addons as one CloudStream provider: catalogs become home rows,
 * metadata gives the details page, and every stream addon is asked for links.
 */
class StremioProvider(
    private val addons: List<StremioAddon>,
    /** Searched and asked for details pages, but no home rows nor streams: Cinemeta when it is not in the list. */
    private val searchOnly: List<StremioAddon> = emptyList(),
    displayName: String = "Compte Stremio",
) : MainAPI() {
    override var name = displayName
    override var mainUrl = "stremio://"
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Live, TvType.Anime)

    override val mainPage: List<MainPageData> = run {
        val seen = HashSet<String>()
        val distinctAddonIds = addons.filter { a -> a.catalogs.any { !it.requiresExtra } }.map { it.id }.toSet().size
        addons.flatMap { addon ->
            addon.catalogs.filter { !it.requiresExtra }.mapNotNull { cat ->
                // Avoid duplicate home rows when two configs of the same addon expose the exact same catalog id.
                val dedupKey = "${addon.id}|${cat.type}|${cat.id}|${cat.defaultExtra.orEmpty()}"
                if (!seen.add(dedupKey)) return@mapNotNull null
                val suffix = if (distinctAddonIds > 1) " (${addon.name})" else ""
                val label = "${cat.name} · ${typeLabel(cat.type)}$suffix"
                val data = if (cat.defaultExtra != null) {
                    "${addon.key}|${cat.type}|${cat.id}|${cat.defaultExtra}"
                } else {
                    "${addon.key}|${cat.type}|${cat.id}"
                }
                MainPageData(label, data, false)
            }
        }
    }

    private fun typeLabel(type: String) = when (type) {
        "movie" -> "Films"
        "series" -> "Séries"
        "tv", "channel" -> "TV"
        "anime" -> "Animés"
        else -> type
    }

    private fun tvType(type: String) = when (type) {
        "movie" -> TvType.Movie
        "series" -> TvType.TvSeries
        "anime" -> TvType.Anime
        "tv", "channel" -> TvType.Live
        else -> TvType.Others
    }

    private fun addon(keyOrId: String) =
        addons.firstOrNull { it.key == keyOrId }
            ?: searchOnly.firstOrNull { it.key == keyOrId }
            ?: addons.firstOrNull { it.id == keyOrId }
            ?: searchOnly.firstOrNull { it.id == keyOrId }

    /** Whether one of the addons gives streams of [type] ("movie", "series") for IMDb ids: a catalog alone has no video. */
    fun canStream(type: String) = addons.any { it.supports("stream", type, "tt0000000") }

    private fun JsonNode.toSearchResponse(source: StremioAddon): SearchResponse? {
        val id = str("id") ?: return null
        val type = str("type") ?: "movie"
        val title = str("name") ?: return null
        val url = "stremio://$type/${IptvProvider.enc(id)}?addon=${IptvProvider.enc(source.key)}"
        val rating = double("imdbRating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        val year = str("releaseInfo")?.take(4)?.toIntOrNull()
        return when (tvType(type)) {
            TvType.Live -> newLiveSearchResponse(title, url, TvType.Live, fix = false) { posterUrl = str("poster") }
            TvType.Movie -> newMovieSearchResponse(title, url, TvType.Movie, fix = false) {
                posterUrl = str("poster"); score = rating; this.year = year
            }
            else -> newTvSeriesSearchResponse(title, url, tvType(type), fix = false) {
                posterUrl = str("poster"); score = rating; this.year = year
            }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val parts = request.data.split("|", limit = 4)
        val addonKey = parts[0]
        val type = parts[1]
        val catalogId = parts[2]
        val defaultExtra = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
        val source = addon(addonKey) ?: error("Addon introuvable")
        val skip = (page - 1) * 100
        val encCat = IptvProvider.pathEnc(catalogId)
        val extras = buildList {
            if (defaultExtra != null) add(defaultExtra)
            if (skip > 0) add("skip=$skip")
        }
        val path = if (extras.isNotEmpty()) {
            "catalog/$type/$encCat/${extras.joinToString("&")}.json"
        } else {
            "catalog/$type/$encCat.json"
        }
        val metas = source.get(path).get("metas").items()
        return newHomePageResponse(
            HomePageList(request.name, metas.mapNotNull { it.toSearchResponse(source) }, false),
            hasNext = metas.size >= 50,
        )
    }

    /** A catalog asked for a search. */
    private data class SearchCatalog(val addon: StremioAddon, val type: String, val id: String)

    /**
     * Where a search is asked, best first: the addons' own search catalogs; the TMDB addon's, even
     * when its configuration turned search off (its "tmdb.search" catalog answers anyway, with
     * titles in the configured language); then Cinemeta, which the Stremio app always has.
     */
    private fun searchCatalogs(): List<SearchCatalog> {
        val seen = HashSet<Triple<String, String, String>>()
        val declared = addons.flatMap { addon ->
            addon.catalogs.filter { it.searchable }.mapNotNull { cat ->
                if (!seen.add(Triple(addon.id, cat.type, cat.id))) return@mapNotNull null
                SearchCatalog(addon, cat.type, cat.id)
            }
        }
        val tmdb = addons.filter { it.isTmdb && it.catalogs.none { cat -> cat.searchable } }
            .distinctBy { it.id }
            .flatMap { addon -> listOf("movie", "series").map { SearchCatalog(addon, it, "tmdb.search") } }
        val cinemeta = searchOnly.flatMap { addon -> addon.catalogs.filter { it.searchable }.map { SearchCatalog(addon, it.type, it.id) } }
        return declared + tmdb + cinemeta
    }

    override suspend fun search(query: String): List<SearchResponse> = coroutineScope {
        val answers = searchCatalogs().map { cat ->
            async {
                val path = "catalog/${cat.type}/${IptvProvider.pathEnc(cat.id)}/search=${IptvProvider.pathEnc(query)}.json"
                // Some addons (French Stream) answer an empty list to the first search of a title
                // while they look it up, then the results: asked again a moment later.
                var metas = emptyList<JsonNode>()
                for (wait in SEARCH_RETRIES_MS) {
                    if (wait > 0) kotlinx.coroutines.delay(wait)
                    metas = try {
                        cat.addon.get(path).get("metas").items()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    if (metas.isNotEmpty()) break
                }
                cat to metas
            }
        }.awaitAll()
        // The same title from several addons once: same page, or same IMDb id (the TMDB addon gives
        // it next to its own id). The first addon wins (French titles of TMDB before Cinemeta's).
        val urls = HashSet<String>()
        val imdbIds = HashSet<String>()
        answers.flatMap { (cat, metas) ->
            metas.mapNotNull { node ->
                val response = node.toSearchResponse(cat.addon) ?: return@mapNotNull null
                val imdb = (node.str("imdb_id") ?: node.str("id"))?.takeIf { it.startsWith("tt") }
                if (!urls.add(response.url.substringBefore("?"))) return@mapNotNull null
                if (imdb != null && !imdbIds.add(imdb)) return@mapNotNull null
                response
            }
        }
    }


    override suspend fun load(url: String): LoadResponse? {
        val path = url.removePrefix("stremio://")
        val type = path.substringBefore("/")
        val id = IptvProvider.dec(path.substringAfter("/").substringBefore("?"))
        val preferred = addon(IptvProvider.dec(url.substringAfter("addon=", "")))
        val sources = listOfNotNull(preferred) + (addons + searchOnly).filter { it != preferred }
        val meta = sources.filter { it.supports("meta", type, id) }.firstNotNullOfOrNull { addon ->
            try {
                addon.get("meta/$type/${IptvProvider.pathEnc(id)}.json").get("meta")?.takeIf { !it.isNull }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        } ?: error("Aucun addon ne fournit la fiche de ce titre (ajoutez Cinemeta).")

        val title = meta.str("name") ?: id
        val poster = meta.str("poster")
        val background = meta.str("background")
        val description = meta.str("description")
        val year = meta.str("releaseInfo")?.take(4)?.toIntOrNull() ?: meta.str("year")?.take(4)?.toIntOrNull()
        val genres = meta.get("genres").items().map { it.asText() }.ifEmpty { meta.get("genre").items().map { it.asText() } }
        val rating = meta.double("imdbRating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        val runtime = meta.str("runtime")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
        val videos = meta.get("videos").items()
        val recs = similar(type, id, genres, preferred)

        return when {
            tvType(type) == TvType.Live -> newLiveStreamLoadResponse(title, url, "$type|$id") {
                posterUrl = poster; plot = description
            }
            videos.isEmpty() || type == "movie" -> newMovieLoadResponse(title, url, tvType(type), "$type|${streamId(meta, id)}") {
                posterUrl = poster; backgroundPosterUrl = background; plot = description
                this.year = year; tags = genres; score = rating; duration = runtime
                recommendations = recs
            }
            else -> {
                val episodes = videos.sortedWith(compareBy({ it.int("season") ?: 0 }, { it.int("episode") ?: it.int("number") ?: 0 }))
                    .filter { (it.int("season") ?: 1) > 0 } // season 0 = specials
                    .map { video ->
                        val epSeason = video.int("season")
                        val epNumber = video.int("episode") ?: video.int("number")
                        val epId = episodeStreamId(meta, video.str("id").orEmpty(), epSeason, epNumber)
                        newEpisode("$type|$epId", {
                            name = video.str("name") ?: video.str("title")
                            season = epSeason
                            episode = epNumber
                            posterUrl = video.str("thumbnail")
                            this.description = video.str("overview") ?: video.str("description")
                        }, false)
                    }
                newTvSeriesLoadResponse(title, url, tvType(type), episodes) {
                    posterUrl = poster; backgroundPosterUrl = background; plot = description
                    this.year = year; tags = genres; score = rating
                    recommendations = recs
                }
            }
        }
    }

    /** Id to ask the stream addons for: the IMDb one when the meta gives it ("tmdb:…" pages of the TMDB addon). */
    private fun streamId(meta: JsonNode, id: String): String =
        meta.str("imdb_id")?.takeIf { !id.startsWith("tt") && Regex("tt\\d+").matches(it) } ?: id

    /** Episode id for stream addons: converts `tmdb:123:1:2` / `fs:123:1:2` to `tt1234567:1:2` when `imdb_id` is known. */
    internal fun episodeStreamId(meta: JsonNode, videoId: String, season: Int?, episode: Int?): String {
        if (videoId.startsWith("tt")) return videoId
        val imdb = meta.str("imdb_id")?.takeIf { Regex("tt\\d+").matches(it) }
        if (imdb != null && season != null && episode != null) return "$imdb:$season:$episode"
        return videoId.ifBlank { listOfNotNull(imdb, season, episode).joinToString(":") }
    }

    /** Titles of the same genre from a catalog that can filter by genre (e.g. Cinemeta). */
    private suspend fun similar(type: String, id: String, genres: List<String>, preferred: StremioAddon?): List<SearchResponse> {
        val genre = genres.firstOrNull() ?: return emptyList()
        val sources = listOfNotNull(preferred) + addons.filter { it != preferred }
        for (addon in sources) {
            val catalog = addon.catalogs.firstOrNull { it.type == type && it.genres } ?: continue
            val metas = try {
                addon.get("catalog/$type/${IptvProvider.pathEnc(catalog.id)}/genre=${IptvProvider.pathEnc(genre)}.json").get("metas").items()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: continue
            return metas.filter { it.str("id") != id }.take(20).mapNotNull { it.toSearchResponse(addon) }
        }
        return emptyList()
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean = coroutineScope {
        val type = data.substringBefore("|")
        val id = data.substringAfter("|")
        val encodedId = IptvProvider.pathEnc(id)
        val subtitleJobs = addons.filter { it.supports("subtitles", type, id) }.map { addon ->
            async {
                try {
                    addon.get("subtitles/$type/$encodedId.json").get("subtitles").items().forEach { sub ->
                        val url = sub.str("url") ?: return@forEach
                        subtitleCallback(newSubtitleFile(sub.str("lang") ?: "?", url))
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                }
            }
        }
        val streamJobs = addons.filter { it.supports("stream", type, id) }.map { addon ->
            async {
                val streams = try {
                    addon.get("stream/$type/$encodedId.json").get("streams").items()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Logger.error("Stremio ${addon.name} : flux indisponibles", t)
                    emptyList()
                }
                streams.forEach { stream -> emitStream(addon, stream, subtitleCallback, callback) }
            }
        }
        (subtitleJobs + streamJobs).awaitAll()
        true
    }

    private suspend fun emitStream(
        addon: StremioAddon,
        stream: JsonNode,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        val label = listOfNotNull(stream.str("name"), stream.str("title") ?: stream.str("description"))
            .joinToString(" · ").replace('\n', ' ').take(120)
        val filename = stream.get("behaviorHints")?.str("filename").orEmpty()
        val text = "$label $filename".lowercase()
        val quality = when {
            "2160" in text || "4k" in text || "uhd" in text -> Qualities.P2160.value
            "1440" in text -> Qualities.P1440.value
            "1080" in text -> Qualities.P1080.value
            "720" in text -> Qualities.P720.value
            "480" in text -> Qualities.P480.value
            else -> Qualities.Unknown.value
        }
        stream.get("subtitles").items().forEach { sub ->
            sub.str("url")?.let { subtitleCallback(newSubtitleFile(sub.str("lang") ?: "?", it)) }
        }
        val url = stream.str("url")
        val infoHash = stream.str("infoHash")
        when {
            url != null -> {
                if (com.moncloudi.player.SmartPicker.isErrorPlaceholder(label, url)) {
                    Logger.info("Stremio ${addon.name} : vidéo d'erreur ignorée ($label)")
                    return
                }
                val linkType = when {
                    url.startsWith("magnet:", ignoreCase = true) -> ExtractorLinkType.MAGNET
                    url.contains(".m3u8", ignoreCase = true) -> ExtractorLinkType.M3U8
                    url.contains(".mpd", ignoreCase = true) -> ExtractorLinkType.DASH
                    else -> ExtractorLinkType.VIDEO
                }
                callback(newExtractorLink(addon.name, label.ifBlank { addon.name }, url, linkType) {
                    this.quality = quality
                    headers = stream.get("behaviorHints")?.get("proxyHeaders")?.get("request")?.fields()?.asSequence()
                        ?.associate { it.key to it.value.asText() }.orEmpty()
                })
            }
            // Torrents play through the bundled torrent engine: the magnet carries the trackers and the file index.
            infoHash != null -> {
                val trackers = stream.get("sources").items().mapNotNull { it.asText().removePrefix("tracker:").takeIf { t -> "://" in t } }
                val magnet = buildString {
                    append("magnet:?xt=urn:btih:").append(infoHash)
                    trackers.forEach { append("&tr=").append(java.net.URLEncoder.encode(it, Charsets.UTF_8)) }
                    stream.get("fileIdx")?.takeIf { it.isInt }?.let { append("&moncloudi_index=").append(it.asInt()) }
                }
                callback(newExtractorLink(addon.name, "$label (torrent)", magnet, ExtractorLinkType.MAGNET) {
                    this.quality = quality
                })
            }
        }
    }

    companion object {
        /** Waits before each try of a search catalog that answered nothing. */
        internal var SEARCH_RETRIES_MS = listOf(0L, 1_500L, 3_000L)

        const val CINEMETA_ID = "com.linvo.cinemeta"

        val presets = listOf(
            "Cinemeta (catalogues films et séries)" to "https://v3-cinemeta.strem.io/manifest.json",
            "OpenSubtitles (sous-titres)" to "https://opensubtitles-v3.strem.io/manifest.json",
        )

        fun displayNameFor(account: com.moncloudi.core.StremioAccount?): String {
            val raw = account?.takeIf { it.authKey.isNotBlank() }?.email?.trim().orEmpty()
            if (raw.isBlank()) return "Compte Stremio"
            val user = raw.substringBefore("@").trim().ifBlank { raw }
            return "Compte Stremio ($user)"
        }

        suspend fun create(
            entries: List<StremioAddonEntry>,
            account: com.moncloudi.core.StremioAccount? = null,
        ): StremioProvider? {
            val addons = coroutineScope {
                entries.filter { it.enabled }.map { entry ->
                    async {
                        runCatching { StremioAddon.fetch(entry.manifestUrl) }
                            .onFailure { Logger.error("Addon Stremio ${entry.manifestUrl}", it) }
                            .getOrNull()
                    }
                }.awaitAll().filterNotNull()
            }
            if (addons.isEmpty()) return null
            // Like the Stremio app, which always has Cinemeta: its search, even when not in the list.
            val cinemeta = if (addons.none { it.id == CINEMETA_ID }) {
                runCatching { StremioAddon.fetch("${Cinemeta.base}/manifest.json") }
                    .onFailure { Logger.info("Cinemeta indisponible pour la recherche Stremio : ${it.message}") }
                    .getOrNull()
            } else null
            return StremioProvider(addons, listOfNotNull(cinemeta), displayNameFor(account))
        }
    }
}
