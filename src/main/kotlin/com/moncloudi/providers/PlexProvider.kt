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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLEncoder

private const val PAGE_SIZE = 60

/**
 * Un serveur Plex personnel ([MediaServerAccount]) exposé comme un provider CloudStream :
 * « Reprise » suit les visionnages en cours, chaque bibliothèque devient une rangée de
 * l'accueil, et la lecture se fait en Direct Play sur le serveur.
 *
 * Le jeton d'accès circule dans les en-têtes X-Plex-Token et dans les URL d'images et de
 * fichiers (exigé par Plex pour ces ressources) : il n'apparaît jamais dans les messages
 * journalisés — seuls le contexte français et la classe de l'exception y figurent.
 */
class PlexProvider(val account: MediaServerAccount) : MainAPI() {
    override var name = "Plex · ${account.name}"
    override var mainUrl = account.serverUrl
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val scheme = "plex://${account.id}"
    private val candidateServers: List<String> =
        (listOf(account.serverUrl) + account.alternateUrls).map { it.trimEnd('/') }.filter { it.isNotBlank() }.distinct()
    @Volatile private var activeServer: String = candidateServers.firstOrNull() ?: account.serverUrl.trimEnd('/')
    private val server get() = activeServer

    /** En-têtes envoyés sur chaque requête au serveur. */
    private val plexHeaders = mapOf(
        "X-Plex-Token" to account.accessToken,
        "X-Plex-Client-Identifier" to account.clientId,
        "X-Plex-Product" to "MonCloudi",
        "Accept" to "application/json",
    )

    /**
     * URL absolue et authentifiée d'un chemin relatif du serveur (image, fichier, sous-titre) :
     * Plex attend le jeton dans l'URL pour ces ressources-là.
     */
    private fun authUrl(path: String): String =
        "$server$path" + (if (path.contains("?")) "&" else "?") + "X-Plex-Token=" + account.accessToken

    /** Poster ou image de fond : chemin relatif du serveur, authentifié ; null si absent. */
    fun img(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { authUrl(it) }

    // ----- Accueil : « Reprise » + une rangée par bibliothèque, lus une fois puis en cache -----

    private val mainPageMutex = Mutex()

    // Le getter `mainPage` de MainAPI n'est pas suspend : le cache est chauffé à l'enregistrement
    // du provider (BuiltinProviders.sync, sur IO) via prepare(). Si le cache est encore froid ici,
    // on ne bloque JAMAIS le thread UI sur un appel réseau : on chauffe en arrière-plan et on
    // retourne la rangée de repli ; le prochain affichage lira le cache chaud.
    private val backgroundScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    @Volatile
    private var cachedMainPage: List<MainPageData>? = null

    private val fallbackMainPage = listOf(MainPageData("Reprise", "continue", true))

    override val mainPage: List<MainPageData>
        get() {
            cachedMainPage?.let { return it }
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                backgroundScope.launch { mainPageOrLoad() }
                return fallbackMainPage
            }
            return runBlocking { mainPageOrLoad() }
        }

    /** Warms the sections cache off the UI thread (called by BuiltinProviders.sync on IO). */
    suspend fun prepare() {
        mainPageOrLoad()
    }

    private suspend fun mainPageOrLoad(): List<MainPageData> = mainPageMutex.withLock {
        cachedMainPage?.let { return@withLock it }
        val loaded = try {
            fetchMainPage()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Sans le message de l'exception : il pourrait contenir une URL authentifiée.
            Logger.error("Plex ${account.name} : sections illisibles (${t.javaClass.simpleName})")
            null
        }
        // En cas d'échec rien n'est mis en cache : « Recharger » réessaiera. La rangée
        // « Reprise » reste proposée pour que l'erreur s'affiche rangée par rangée.
        if (loaded != null) cachedMainPage = loaded
        loaded ?: listOf(MainPageData("Reprise", "continue", true))
    }

    private suspend fun fetchMainPage(): List<MainPageData> {
        val directories = getJson("/library/sections").get("MediaContainer")?.get("Directory").items()
        return buildList {
            add(MainPageData("Reprise", "continue", true))
            directories.forEach { dir ->
                val key = dir.str("key") ?: return@forEach
                val title = dir.str("title") ?: return@forEach
                add(MainPageData(title, "section:$key", false))
            }
        }
    }

    // ----- MainAPI -----

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        var hasNext = false
        val items = when {
            request.data == "continue" -> {
                val container = getJson("/hubs/continueWatching").get("MediaContainer")
                // Suivant les versions du serveur, les éléments sont rangés directement dans
                // Metadata ou dans des Hub.
                val metadata = container?.get("Metadata").items().ifEmpty {
                    container?.get("Hub").items().flatMap { it.get("Metadata").items() }
                }
                metadata.mapNotNull { it.toSearchResponse(fromContinue = true) }.distinctBy { it.url }
            }
            request.data.startsWith("section:") -> {
                val key = request.data.removePrefix("section:")
                val metadata = getJson("/library/sections/$key/all?start=${(page - 1) * PAGE_SIZE}&size=$PAGE_SIZE")
                    .get("MediaContainer")?.get("Metadata").items()
                // Le serveur remplit chaque page : une page complète annonce la suivante.
                hasNext = metadata.size == PAGE_SIZE
                metadata.mapNotNull { it.toSearchResponse() }
            }
            else -> error("Rangée Plex inconnue : ${request.data}")
        }
        return newHomePageResponse(
            HomePageList(request.name, items, request.horizontalImages),
            hasNext = hasNext,
        )
    }

    /** Film, série ou épisode en cours Plex en réponse de recherche ; null pour la musique, etc. */
    private fun JsonNode.toSearchResponse(fromContinue: Boolean = false): SearchResponse? {
        val ratingKey = str("ratingKey") ?: return null
        val title = str("title") ?: return null
        val poster = img(str("thumb"))
        val year = str("year")?.toIntOrNull()
        val score = double("rating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        return when (str("type")) {
            "movie" -> newMovieSearchResponse(title, "$scheme/movie/$ratingKey", TvType.Movie, fix = false) {
                posterUrl = poster
                this.year = year
                this.score = score
            }
            "show" -> newTvSeriesSearchResponse(title, "$scheme/show/$ratingKey", TvType.TvSeries, fix = false) {
                posterUrl = poster
                this.year = year
                this.score = score
            }
            // /hubs/continueWatching renvoie les épisodes en cours pour les séries : on pointe vers la série parente.
            "episode" -> if (!fromContinue) null else {
                val showKey = str("grandparentRatingKey") ?: return null
                val showTitle = str("grandparentTitle") ?: title
                val epArt = img(str("art")) ?: img(str("thumb")) ?: img(str("grandparentThumb"))
                newTvSeriesSearchResponse(showTitle, "$scheme/show/$showKey", TvType.TvSeries, fix = false) {
                    posterUrl = epArt
                    this.year = year
                    this.score = score
                }
            }
            else -> null
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8)
        val metadata = getJson("/search?query=$encoded").get("MediaContainer")?.get("Metadata").items()
        // La recherche mélange films, séries, épisodes et musique : seuls films et séries restent.
        return metadata.take(100).mapNotNull { it.toSearchResponse() }
    }

    override suspend fun load(url: String): LoadResponse? {
        val path = url.removePrefix("$scheme/")
        val kind = path.substringBefore("/")
        val ratingKey = path.substringAfter("/")
        val meta = getJson("/library/metadata/$ratingKey").get("MediaContainer")?.get("Metadata").items()
            .firstOrNull() ?: error("Contenu introuvable sur le serveur Plex « ${account.name} ».")
        return when (kind) {
            "movie" -> loadMovie(meta, url, ratingKey)
            "show" -> loadShow(meta, url, ratingKey)
            else -> error("Type de contenu Plex non géré : $kind")
        }
    }

    /**
     * Intro/credits markers of an item (« includeMarkers »), converted to seconds.
     * Best-effort: a server without markers, or unreachable, simply gives nothing to skip
     * and must never break playback.
     */
    suspend fun skipSegments(ratingKey: String): List<SkipSegment> = try {
        val meta = getJson("/library/metadata/$ratingKey?includeMarkers=1")
            .get("MediaContainer")?.get("Metadata").items().firstOrNull()
        val markersNode = meta?.get("Markers")
        // Plex writes Marker as an object wrapping an array, but tolerate a direct array too.
        val markers = if (markersNode?.isArray == true) markersNode.items() else markersNode?.get("Marker").items()
        markers.mapNotNull { marker ->
            val kind = when (marker.str("type")) {
                "intro" -> "op"
                "credits" -> "ed"
                else -> return@mapNotNull null
            }
            // Plex gives offsets in milliseconds.
            val start = marker.double("startTimeOffset")?.div(1000.0) ?: return@mapNotNull null
            val stop = marker.double("endTimeOffset")?.div(1000.0) ?: return@mapNotNull null
            if (start < 0 || stop <= start) null else SkipSegment(kind, start, stop)
        }.sortedBy { it.start }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        Logger.info("Marqueurs Plex indisponibles pour $ratingKey : ${t.message}")
        emptyList()
    }

    private suspend fun loadMovie(meta: JsonNode, url: String, ratingKey: String): LoadResponse =
        newMovieLoadResponse(meta.str("title") ?: "Film", url, TvType.Movie, "plex|$ratingKey") {
            posterUrl = img(meta.str("thumb"))
            backgroundPosterUrl = img(meta.str("art"))
            plot = meta.str("summary")
            year = meta.str("year")?.toIntOrNull()
            // Plex donne les durées en millisecondes.
            duration = meta.str("duration")?.toLongOrNull()?.div(60_000)?.toInt()
            tags = meta.get("Genre").items().mapNotNull { it.str("tag") }
            score = meta.double("rating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        }

    private suspend fun loadShow(meta: JsonNode, url: String, ratingKey: String): LoadResponse {
        val leaves = getJson("/library/metadata/$ratingKey/allLeaves").get("MediaContainer")?.get("Metadata").items()
        val episodes = leaves
            .sortedWith(compareBy({ it.int("parentIndex") ?: Int.MAX_VALUE }, { it.int("index") ?: Int.MAX_VALUE }))
            .mapNotNull { ep ->
                val epKey = ep.str("ratingKey") ?: return@mapNotNull null
                newEpisode("plex|$epKey", {
                    name = ep.str("title")
                    season = ep.int("parentIndex")
                    episode = ep.int("index")
                    posterUrl = img(ep.str("thumb"))
                    description = ep.str("summary")
                    runTime = ep.str("duration")?.toLongOrNull()?.div(60_000)?.toInt()
                }, false)
            }
        return newTvSeriesLoadResponse(meta.str("title") ?: "Série", url, TvType.TvSeries, episodes) {
            posterUrl = img(meta.str("thumb"))
            backgroundPosterUrl = img(meta.str("art"))
            plot = meta.str("summary")
            year = meta.str("year")?.toIntOrNull()
            tags = meta.get("Genre").items().mapNotNull { it.str("tag") }
            score = meta.double("rating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val ratingKey = data.substringAfter('|')
        val meta = getJson("/library/metadata/$ratingKey").get("MediaContainer")?.get("Metadata").items()
            .firstOrNull() ?: return false
        var emitted = false
        for (media in meta.get("Media").items()) {
            val quality = qualityOf(media.str("videoResolution"))
            val part = media.get("Part").items().firstOrNull() ?: continue
            val key = part.str("key") ?: continue
            val badgeSummary = mediaLabelSummary(media, part, quality)
            val directName = listOf("Plex · Direct Play", badgeSummary).filter { it.isNotBlank() }.joinToString(" · ")
            callback(newExtractorLink(name, directName, authUrl(key), ExtractorLinkType.VIDEO) {
                this.quality = quality
            })
            emitted = true
            try {
                for (stream in part.get("Stream").items()) {
                    if (stream.str("streamType") != "3") continue
                    val streamKey = stream.str("key") ?: continue
                    val label = stream.str("displayTitle") ?: stream.str("language") ?: stream.str("languageCode") ?: "?"
                    subtitleCallback(newSubtitleFile(label, authUrl(streamKey)))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Logger.info("Plex ${account.name} : sous-titres illisibles (${t.javaClass.simpleName})")
            }
        }
        if (emitted) {
            // Repli HLS transcodé si le lecteur / la TV ne supporte pas le codec Direct Play.
            val hlsPath = "/video/:/transcode/universal/start.m3u8?path=${URLEncoder.encode("/library/metadata/$ratingKey", Charsets.UTF_8)}" +
                "&mediaIndex=0&partIndex=0&protocol=hls&directPlay=0&directStream=1&videoResolution=1920x1080" +
                "&X-Plex-Client-Identifier=${URLEncoder.encode(account.clientId, Charsets.UTF_8)}&X-Plex-Product=MonCloudi"
            callback(newExtractorLink(name, "Plex · HLS Transcode · 1080p", authUrl(hlsPath), ExtractorLinkType.M3U8) {
                this.quality = 1080
            })
        }
        return emitted
    }

    /** Formats resolution, HDR/DV, audio codec, language and file size for TechBadges & SmartPicker. */
    private fun mediaLabelSummary(media: JsonNode, part: JsonNode, quality: Int): String {
        val parts = mutableListOf<String>()
        parts += when {
            quality >= 2160 -> "4K"
            quality >= 1440 -> "1440p"
            quality >= 1080 -> "1080p"
            quality >= 720 -> "720p"
            else -> "${quality}p"
        }
        val streams = part.get("Stream").items()
        val video = streams.firstOrNull { it.str("streamType") == "1" }
        val hdr = listOfNotNull(video?.str("displayTitle"), video?.str("colorTrc"), video?.str("DOVIPresent")).joinToString(" ").lowercase()
        when {
            "dovi" in hdr || "dolby vision" in hdr || video?.path("DOVIPresent")?.asBoolean(false) == true -> parts += "Dolby Vision"
            "hdr10+" in hdr -> parts += "HDR10+"
            "hdr" in hdr || "smpte2084" in hdr -> parts += "HDR"
        }
        val audios = streams.filter { it.str("streamType") == "2" }
        val audioCodec = media.str("audioCodec")?.uppercase() ?: audios.firstOrNull()?.str("codec")?.uppercase()
        val audioChannels = media.int("audioChannels") ?: audios.firstOrNull()?.int("channels")
        val hasAtmos = audios.any { (it.str("displayTitle") ?: "").contains("atmos", ignoreCase = true) }
        when {
            hasAtmos -> parts += "ATMOS"
            audioChannels != null && audioChannels >= 6 -> parts += "${audioCodec ?: "5.1"} 5.1"
            audioCodec != null -> parts += audioCodec
        }
        val langs = audios.mapNotNull { (it.str("languageCode") ?: it.str("language"))?.lowercase() }.toSet()
        val hasFr = langs.any { it.startsWith("fr") }
        val hasOther = langs.any { !it.startsWith("fr") && it != "und" }
        when {
            hasFr && hasOther -> parts += "MULTI VF"
            hasFr -> parts += "VF"
        }
        val sizeBytes = part.str("size")?.toLongOrNull() ?: 0L
        if (sizeBytes > 0L) {
            val gb = sizeBytes / (1024.0 * 1024.0 * 1024.0)
            parts += if (gb >= 1.0) "%.1f Go".format(java.util.Locale.US, gb) else "${sizeBytes / (1024 * 1024)} Mo"
        }
        return parts.joinToString(" · ")
    }

    /**
     * Super-aggregator lookup: searches this Plex server for [title]/[year] and emits its Direct Play
     * links if found (giving local servers +100 priority in SmartPicker even when browsing Stremio/CloudStream).
     */
    suspend fun findLinksFor(
        title: String,
        year: Int?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val wanted = com.moncloudi.core.Recommender.normalizedTitle(com.moncloudi.providers.Cinemeta.cleanTitle(title))
        if (wanted.isBlank()) return false
        val encoded = URLEncoder.encode(com.moncloudi.providers.Cinemeta.cleanTitle(title), Charsets.UTF_8)
        val hits = runCatching { getJson("/search?query=$encoded").get("MediaContainer")?.get("Metadata").items() }.getOrDefault(emptyList())
        val expectedType = if (isSeries) "show" else "movie"
        val matched = hits.firstOrNull { node ->
            node.str("type") == expectedType &&
                com.moncloudi.core.Recommender.normalizedTitle(node.str("title").orEmpty()) == wanted &&
                (year == null || node.str("year")?.toIntOrNull()?.let { kotlin.math.abs(it - year) <= 1 } != false)
        } ?: return false
        val ratingKey = matched.str("ratingKey") ?: return false
        if (!isSeries) {
            return loadLinks("plex|$ratingKey", false, subtitleCallback, callback)
        }
        if (season == null || episode == null) return false
        val leaves = runCatching { getJson("/library/metadata/$ratingKey/allLeaves").get("MediaContainer")?.get("Metadata").items() }.getOrDefault(emptyList())
        val epKey = leaves.firstOrNull { it.int("parentIndex") == season && it.int("index") == episode }?.str("ratingKey") ?: return false
        return loadLinks("plex|$epKey", false, subtitleCallback, callback)
    }

    /** Trickplay / BIF timeline thumbnail URL for an item part (null if server has no media index). */
    suspend fun bifIndexUrl(ratingKey: String): String? = runCatching {
        val meta = getJson("/library/metadata/$ratingKey").get("MediaContainer")?.get("Metadata").items().firstOrNull()
        val partId = meta?.get("Media")?.items()?.firstOrNull()?.get("Part")?.items()?.firstOrNull()?.str("id") ?: return@runCatching null
        authUrl("/library/parts/$partId/indexes/sd")
    }.getOrNull()

    /** Résolution annoncée par Plex (« 4k », « 1080 »…) convertie en hauteur pour le lecteur. */
    private fun qualityOf(resolution: String?): Int = when (resolution?.lowercase()) {
        "4k", "2160" -> 2160
        "1440" -> 1440
        "1080" -> 1080
        "720" -> 720
        "480" -> 480
        else -> 1080
    }

    /** GET JSON authentifié sur le serveur avec bascule automatique vers les URL de repli ; erreur française claire si tout échoue. */
    private suspend fun getJson(path: String): JsonNode {
        val order = (listOf(activeServer) + candidateServers).distinct()
        var lastCode: Int? = null
        for (base in order) {
            val response = try {
                app.get("$base$path", headers = plexHeaders, timeout = 15, cacheTime = 0)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                continue
            }
            if (response.code in 200..299) {
                activeServer = base
                return runCatching { mapper.readTree(response.text) }.getOrNull()
                    ?: throw IllegalStateException("Le serveur Plex « ${account.name} » a renvoyé une réponse illisible.")
            }
            lastCode = response.code
        }
        if (lastCode != null) {
            throw IllegalStateException("Le serveur Plex « ${account.name} » a répondu l'erreur HTTP $lastCode.")
        }
        throw IllegalStateException("Serveur Plex « ${account.name} » injoignable : vérifiez son adresse et qu'il est allumé.")
    }
}
