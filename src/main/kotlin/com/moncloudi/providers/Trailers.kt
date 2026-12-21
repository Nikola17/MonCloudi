package com.moncloudi.providers

import com.moncloudi.core.OnDemand

import com.moncloudi.core.AppDirs
import com.moncloudi.core.Logger
import com.moncloudi.core.Recommender
import com.moncloudi.core.mapper
import com.moncloudi.core.readJsonFile
import com.moncloudi.core.writeJsonFile
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Trailers: the YouTube video given by the extension, or the one Cinemeta (Stremio's catalog)
 * lists for the same title; yt-dlp turns it into a stream mpv can play.
 */
object Trailers {
    private val isWindows = System.getProperty("os.name").lowercase().contains("win")

    private val cacheFile: File get() = File(AppDirs.cache, "trailers.json")
    /** "title|year" -> YouTube id, or "" when there is none. */
    private val ids: MutableMap<String, String> by lazy { readJsonFile<MutableMap<String, String>>(cacheFile) { mutableMapOf() } }
    private val streams = mutableMapOf<String, Pair<BannerStreams, Long>>()
    /** "language:title|year" -> every known trailer/bonus id, best first (details page tab). */
    private val idLists = mutableMapOf<String, List<String>>()

    private val youtubePattern = Regex("""(?:youtube(?:-nocookie)?\.com/(?:watch\?(?:.*&)?v=|embed/|shorts/|v/)|youtu\.be/)([\w-]{11})""")

    fun youtubeIdOf(url: String?): String? = url?.let { youtubePattern.find(it)?.groupValues?.get(1) }

    fun youtubeUrl(id: String) = "https://www.youtube.com/watch?v=$id"

    internal fun clearCache() {
        synchronized(ids) { ids.clear() }
        cacheFile.delete()
        Cinemeta.clearCache()
    }

    /** YouTube id of the trailer, or null when none is known. */
    suspend fun youtubeId(response: LoadResponse): String? {
        response.trailers.firstNotNullOfOrNull { youtubeIdOf(it.extractorUrl) }?.let { return it }
        val key = Recommender.normalizedTitle(response.name) + "|" + (response.year ?: "")
        synchronized(ids) { ids[key] }?.let { return it.ifEmpty { null } }
        val found = try {
            withContext(Dispatchers.IO) { searchCinemeta(response) }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Logger.info("Bande-annonce introuvable pour ${response.name} : ${t.message}")
            return null
        }
        synchronized(ids) {
            ids[key] = found.orEmpty()
            runCatching { writeJsonFile(cacheFile, ids) }
        }
        return found
    }

    private suspend fun searchCinemeta(response: LoadResponse): String? {
        val details = Cinemeta.meta(response) ?: return null
        return details.path("trailerStreams").firstNotNullOfOrNull { it.path("ytId").asText().takeIf { s -> s.length == 11 } }
            ?: details.path("trailers").firstNotNullOfOrNull { it.path("source").asText().takeIf { s -> s.length == 11 } }
    }

    /** How a dubbed trailer is searched and recognised on YouTube, per interface language. */
    internal data class LanguageHints(
        val query: String,
        val markers: List<String>,
        val excluded: List<String>,
        val tmdb: String,
        /** One of them must be in the video title: a trailer, not an excerpt or a review. */
        val trailerWords: List<String>,
    )

    private val notTrailer = listOf("extrait", "clip", "critique", "film complet", "reaction", "review", "explained", "making of")

    internal val languageHints = mapOf(
        "fr" to LanguageHints(
            "bande annonce vf", listOf("vf", "francais", "francaise", "french", "version francaise"),
            listOf("vost", "vostfr", "sous-titre", "sous titre") + notTrailer, "fr", listOf("bande annonce", "trailer", "teaser"),
        ),
        "es" to LanguageHints(
            "trailer español", listOf("espanol", "castellano", "latino", "doblado"),
            listOf("subtitulado", "vose", "sub espanol", "pelicula completa") + notTrailer, "es", listOf("trailer", "avance", "teaser"),
        ),
        "de" to LanguageHints("trailer deutsch", listOf("deutsch", "german"), listOf("omu", "untertitel", "ganzer film") + notTrailer, "de", listOf("trailer", "teaser")),
        "it" to LanguageHints("trailer italiano", listOf("italiano", "ita"), listOf("sub ita", "sottotitoli", "film completo") + notTrailer, "it", listOf("trailer", "teaser")),
        "pt" to LanguageHints("trailer dublado", listOf("dublado", "portugues", "dub"), listOf("legendado", "leg", "filme completo") + notTrailer, "pt", listOf("trailer", "teaser")),
        "ar" to LanguageHints("إعلان مدبلج", listOf("مدبلج", "عربي", "arabic"), listOf("مترجم") + notTrailer, "ar", listOf("إعلان", "اعلان", "trailer")),
    )

    /** Lower case without accents, keeping non-latin letters (Arabic markers). */
    private fun fold(text: String) = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    internal data class SearchEntry(val id: String, val title: String, val durationSeconds: Double?)

    /**
     * The first YouTube result that is clearly a trailer of [filmTitle] in the wanted language:
     * the title words are all there, a language marker is present, no subtitled marker, short video.
     */
    internal fun pickLocalized(entries: List<SearchEntry>, filmTitle: String, language: String): String? =
        localizedCandidates(entries, filmTitle, language).firstOrNull()

    /** Every result that passes [pickLocalized]'s checks, in the search order. */
    internal fun localizedCandidates(entries: List<SearchEntry>, filmTitle: String, language: String): List<String> {
        val hints = languageHints[language] ?: return emptyList()
        val wanted = Recommender.normalizedTitle(Cinemeta.cleanTitle(filmTitle)).split(' ').filter { it.isNotBlank() }
        return entries.filter { entry ->
            val words = " " + fold(entry.title) + " "
            val latin = " " + Recommender.normalizedTitle(entry.title) + " "
            entry.id.length == 11 &&
                (entry.durationSeconds == null || entry.durationSeconds in 20.0..360.0) &&
                wanted.all { " $it " in latin } &&
                hints.markers.any { " ${fold(it)} " in words } &&
                hints.trailerWords.any { " ${fold(it)} " in words } &&
                hints.excluded.none { " ${fold(it)} " in words }
        }.map { it.id }.distinct()
    }

    /**
     * Trailer in the interface language when one is found (TMDB with a key, otherwise a checked
     * YouTube search), else the original version ([youtubeId]).
     */
    suspend fun localizedYoutubeId(response: LoadResponse, language: String = com.moncloudi.core.Store.settings.language): String? =
        localizedTrailer(response, language)?.first

    /** Same as [localizedYoutubeId], also reporting whether the trailer is dubbed in [language]. */
    suspend fun localizedTrailer(response: LoadResponse, language: String = com.moncloudi.core.Store.settings.language): Pair<String, Boolean>? {
        val hints = languageHints[language]
        if (hints != null) {
            val key = "$language:" + Recommender.normalizedTitle(response.name) + "|" + (response.year ?: "")
            val cached = synchronized(ids) { ids[key] }
            val found = cached ?: try {
                withContext(Dispatchers.IO) { tmdbLocalized(response, hints) ?: youtubeLocalized(response, language) }.orEmpty()
                    .also { id -> synchronized(ids) { ids[key] = id; runCatching { writeJsonFile(cacheFile, ids) } } }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Logger.info("Bande-annonce ($language) introuvable pour ${response.name} : ${t.message}")
                ""
            }
            if (found.isNotEmpty()) return found to true
        }
        return youtubeId(response)?.let { it to false }
    }

    private suspend fun tmdbLocalized(response: LoadResponse, hints: LanguageHints): String? =
        tmdbVideoIds(response, hints).firstOrNull()

    /** Every YouTube video TMDB lists for the title (trailers first, then teasers, featurettes…). */
    private suspend fun tmdbVideoIds(response: LoadResponse, hints: LanguageHints): List<String> {
        val key = com.moncloudi.core.Store.settings.tmdbApiKey.trim().ifEmpty { return emptyList() }
        val meta = runCatching { Cinemeta.meta(response) }.getOrNull()
        val id = meta?.path("moviedb_id")?.asInt(0)?.takeIf { it > 0 } ?: return emptyList()
        val type = if (Cinemeta.typeOf(response) == "movie") "movie" else "tv"
        val videos = mapper.readTree(app.get("${Enrichment.tmdbBase}/$type/$id/videos?api_key=$key&language=${hints.tmdb}", timeout = 15).text)
            .path("results").filter { it.path("site").asText() == "YouTube" && it.path("key").asText().length == 11 }
        val rank = mapOf("Trailer" to 0, "Teaser" to 1, "Featurette" to 2, "Clip" to 3)
        return videos.sortedBy { rank[it.path("type").asText()] ?: 9 }.map { it.path("key").asText() }.distinct()
    }

    /**
     * Every localized trailer/bonus of a title (YouTube ids, best first): TMDB videos when a key
     * is configured, else a checked YouTube search, plus the original-version trailer. Used by
     * the "Bandes-annonces & Bonus" tab of the details page.
     */
    suspend fun localizedTrailerIds(
        response: LoadResponse,
        language: String = com.moncloudi.core.Store.settings.language,
        max: Int = 6,
    ): List<String> = withContext(Dispatchers.IO) {
        val cacheKey = "$language:" + Recommender.normalizedTitle(response.name) + "|" + (response.year ?: "")
        synchronized(idLists) { idLists[cacheKey] }?.let { return@withContext it }
        val found = try {
            val hints = languageHints[language]
            val localized = if (hints == null) emptyList() else {
                tmdbVideoIds(response, hints).ifEmpty {
                    localizedCandidates(youtubeSearchEntries(response, language), Cinemeta.cleanTitle(response.name), language)
                }
            }
            (localized + listOfNotNull(youtubeId(response))).distinct().take(max)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Logger.info("Bandes-annonces ($language) introuvables pour ${response.name} : ${t.message}")
            listOfNotNull(youtubeId(response))
        }
        synchronized(idLists) { idLists[cacheKey] = found }
        found
    }

    /** The raw YouTube search results for a localized trailer query (yt-dlp `ytsearch8:`). */
    private suspend fun youtubeSearchEntries(response: LoadResponse, language: String): List<SearchEntry> {
        val hints = languageHints[language] ?: return emptyList()
        val ytDlp = ytDlpOrDownload() ?: return emptyList()
        val title = Cinemeta.cleanTitle(response.name)
        val query = listOfNotNull(title, response.year?.toString(), hints.query).joinToString(" ")
        val process = ProcessBuilder(
            ytDlp, "--encoding", "utf-8", "--flat-playlist", "--no-warnings", "--print", "%(id)s\t%(duration)s\t%(title)s", "ytsearch8:$query",
        ).redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply { environment()["PYTHONIOENCODING"] = "utf-8" }
            .start()
        // A few short lines: they fit in the pipe buffer, so wait first (with a timeout).
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return emptyList()
        }
        val output = process.inputStream.bufferedReader().readText()
        return output.lineSequence().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) null else SearchEntry(parts[0].trim(), parts[2].trim(), parts[1].trim().toDoubleOrNull())
        }.toList()
    }

    private suspend fun youtubeLocalized(response: LoadResponse, language: String): String? {
        if (languageHints[language] == null) return null
        val title = Cinemeta.cleanTitle(response.name)
        val entries = youtubeSearchEntries(response, language)
        // Search results can be blocked in the country or removed: keep the first one that plays
        // (its streams stay cached for the banner).
        return localizedCandidates(entries, title, language).take(3).firstOrNull { bannerStreams(it) != null }
    }

    /** yt-dlp shipped with the app, downloaded by it, or installed on the system. */
    fun ytDlp(): String? {
        val exe = if (isWindows) "yt-dlp.exe" else "yt-dlp"
        System.getProperty("compose.application.resources.dir")?.let { File(it, "yt-dlp/$exe") }?.takeIf { it.isFile }
            ?.let { return com.moncloudi.core.Bundled.runnable(it).path }
        OnDemand.installed(OnDemand.Tool.YTDLP)?.let { return it.path }
        return System.getenv("PATH")?.split(File.pathSeparator)?.map { File(it, exe) }?.firstOrNull { it.isFile }?.path
    }

    /** yt-dlp, downloaded the first time a trailer is wanted (and refreshed when old: YouTube changes). */
    suspend fun ytDlpOrDownload(): String? {
        if (OnDemand.outdated(OnDemand.Tool.YTDLP)) {
            runCatching { OnDemand.ensure(OnDemand.Tool.YTDLP, refresh = true) }.onFailure { Logger.info("yt-dlp : ${it.message}") }
        }
        ytDlp()?.let { return it }
        return runCatching { OnDemand.ensure(OnDemand.Tool.YTDLP).path }.onFailure { Logger.info("yt-dlp : ${it.message}") }.getOrNull()
    }

    /** One adaptive video quality tier available for a trailer. */
    data class VideoVariant(
        val height: Int,
        val bitrateKbps: Int,
        val url: String,
        val hasAudio: Boolean = false,
        val fps: Double = 24.0,
    )

    /** Streams of a trailer for the home banner: adaptive video tiers, separate audio, native fps and duration. */
    data class BannerStreams(
        val video: String,
        val audio: String?,
        val height: Int = 720,
        val durationSeconds: Double? = null,
        val variants: List<VideoVariant> = emptyList(),
        val youtubeId: String? = null,
        val dubbed: Boolean = false,
        val fps: Double = 24.0,
    ) {
        /** Picks the highest available tier up to [maxHeight] (or lowest available if all exceed it). */
        fun selectMaxHeight(maxHeight: Int): BannerStreams {
            if (variants.isEmpty()) return this
            val chosen = variants.filter { it.height <= maxHeight }.maxByOrNull { it.height }
                ?: variants.minByOrNull { it.height }
                ?: return this
            return copy(
                video = chosen.url,
                height = chosen.height,
                fps = chosen.fps,
                audio = audio ?: if (chosen.hasAudio) chosen.url else null,
            )
        }

        /** Next lower quality tier for automatic slow-connection fallback, or null if already at lowest. */
        fun lowerThan(currentHeight: Int): BannerStreams? {
            val lower = variants.filter { it.height < currentHeight }.maxByOrNull { it.height } ?: return null
            return copy(
                video = lower.url,
                height = lower.height,
                fps = lower.fps,
                audio = audio ?: if (lower.hasAudio) lower.url else null,
            )
        }

        /** Available height options for the banner quality picker (highest first). */
        fun availableHeights(): List<Int> = variants.map { it.height }.distinct().sortedDescending()
    }

    /**
     * Adaptive quality cap (1080 -> 720 -> 480 -> 360) automatically stepped down on slow connections
     * so trailers always start and play smoothly, and stepped back up when playback is rock-solid.
     */
    @Volatile
    var adaptiveMaxHeight: Int = 1080
        internal set

    fun reportSlowPlayback(currentHeight: Int): Int? {
        val next = listOf(1080, 720, 480, 360).firstOrNull { it < currentHeight } ?: return null
        adaptiveMaxHeight = minOf(adaptiveMaxHeight, next)
        Logger.info("Bande-annonce : débit faible détecté, bascule automatique en ${next}p")
        return next
    }

    fun reportSmoothPlayback(currentHeight: Int) {
        if (currentHeight >= adaptiveMaxHeight && adaptiveMaxHeight < 1080) {
            adaptiveMaxHeight = when {
                adaptiveMaxHeight < 480 -> 480
                adaptiveMaxHeight < 720 -> 720
                else -> 1080
            }
        }
    }

    /** Parses all adaptive HTTPS video tiers (1080p/720p/480p/360p) + best audio from `yt-dlp -J` JSON. */
    internal fun parseJsonFormats(root: com.fasterxml.jackson.databind.JsonNode, youtubeId: String): BannerStreams? {
        val formats = root.path("formats").toList()
        if (formats.isEmpty()) return null
        val duration = root.path("duration").asDouble(0.0).takeIf { it > 0.0 }

        fun bucketOf(height: Int): Int = when {
            height >= 900 -> 1080
            height >= 640 -> 720
            height >= 420 -> 480
            else -> 360
        }

        fun codecRank(vcodec: String): Int = when {
            vcodec.startsWith("avc1") -> 3 // H.264: fast decode everywhere
            vcodec.startsWith("vp9") || vcodec.startsWith("vp09") -> 2
            else -> 1
        }

        val httpFormats = formats.filter { f ->
            val url = f.path("url").asText()
            val proto = f.path("protocol").asText().lowercase()
            url.startsWith("http") && (proto.isEmpty() || proto == "https" || proto == "http")
        }

        val bestAudio = httpFormats
            .filter { it.path("vcodec").asText("none") == "none" && it.path("acodec").asText("none") != "none" }
            .sortedWith(
                compareByDescending<com.fasterxml.jackson.databind.JsonNode> {
                    val ext = it.path("ext").asText().lowercase()
                    val acodec = it.path("acodec").asText().lowercase()
                    when {
                        ext == "m4a" || acodec.startsWith("mp4a") -> 3
                        acodec.startsWith("opus") -> 2
                        else -> 1
                    }
                }.thenByDescending { it.path("abr").asDouble(it.path("tbr").asDouble(0.0)) },
            )
            .firstOrNull()?.path("url")?.asText()

        val videoCandidates = httpFormats.filter { f ->
            val vc = f.path("vcodec").asText("none")
            val h = f.path("height").asInt(0)
            vc != "none" && h in 240..1080
        }

        val variants = videoCandidates
            .groupBy { bucketOf(it.path("height").asInt()) }
            .mapNotNull { (bucket, group) ->
                val chosen = group.sortedWith(
                    compareByDescending<com.fasterxml.jackson.databind.JsonNode> { codecRank(it.path("vcodec").asText()) }
                        // Prefer <=30 fps cinema streams over 60 fps duplicates (halves decode & network load for banners).
                        .thenByDescending { val f = it.path("fps").asDouble(24.0); if (f <= 31.0) 1 else 0 }
                        .thenByDescending { it.path("height").asInt(0) }
                        .thenByDescending { it.path("tbr").asDouble(0.0) },
                ).firstOrNull() ?: return@mapNotNull null
                val rawFps = chosen.path("fps").asDouble(0.0).takeIf { it in 15.0..65.0 } ?: 24.0
                VideoVariant(
                    height = bucket,
                    bitrateKbps = chosen.path("tbr").asInt(0),
                    url = chosen.path("url").asText(),
                    hasAudio = chosen.path("acodec").asText("none") != "none",
                    fps = rawFps,
                )
            }
            .sortedByDescending { it.height }

        if (variants.isEmpty()) return null
        val top = variants.first()
        return BannerStreams(
            video = top.url,
            audio = bestAudio ?: if (top.hasAudio) top.url else null,
            height = top.height,
            durationSeconds = duration,
            variants = variants,
            youtubeId = youtubeId,
            fps = top.fps,
        )
    }

    /** Direct adaptive streams (up to 1080p, auto-scaling down to 360p on slow connections) for the home banner. */
    suspend fun bannerStreams(youtubeId: String, preferredMaxHeight: Int? = null): BannerStreams? = withContext(Dispatchers.IO) {
        val targetHeight = preferredMaxHeight ?: adaptiveMaxHeight
        synchronized(streams) { streams[youtubeId] }
            ?.takeIf { System.currentTimeMillis() - it.second < 3600_000L }
            ?.let { return@withContext it.first.selectMaxHeight(targetHeight) }
        val ytDlp = ytDlpOrDownload() ?: return@withContext null

        // Single `-J` call returns all quality tiers (1080p/720p/480p/360p) + best audio + duration.
        val parsed = runCatching {
            val process = ProcessBuilder(
                ytDlp, "-J", "--no-warnings", "--no-playlist", "--skip-download",
                youtubeUrl(youtubeId),
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val out = process.inputStream.bufferedReader().readText()
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                null
            } else {
                out.takeIf { it.startsWith("{") }?.let { parseJsonFormats(mapper.readTree(it), youtubeId) }
            }
        }.getOrNull()

        val result = parsed ?: fallbackDirectStreams(ytDlp, youtubeId, targetHeight)
        if (result == null) {
            Logger.info("yt-dlp n'a pas trouvé la bande-annonce $youtubeId")
            return@withContext null
        }
        synchronized(streams) { streams[youtubeId] = result to System.currentTimeMillis() }
        result.selectMaxHeight(targetHeight)
    }

    private fun fallbackDirectStreams(ytDlp: String, youtubeId: String, maxHeight: Int): BannerStreams? {
        val process = ProcessBuilder(
            ytDlp, "-g", "--no-warnings", "--no-playlist",
            "-f", "bv*[height<=$maxHeight][vcodec^=avc1]+ba[ext=m4a]/bv*[height<=$maxHeight]+ba/b[height<=$maxHeight]/b",
            youtubeUrl(youtubeId),
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!process.waitFor(45, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        val urls = process.inputStream.bufferedReader().readText().lineSequence().map { it.trim() }.filter { it.startsWith("http") }.toList()
        if (urls.isEmpty()) return null
        return BannerStreams(
            video = urls[0],
            audio = urls.getOrNull(1) ?: urls[0],
            height = maxHeight,
            variants = listOf(VideoVariant(maxHeight, 0, urls[0], urls.size == 1)),
            youtubeId = youtubeId,
        )
    }
}
