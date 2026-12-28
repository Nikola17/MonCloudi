package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.Store
import com.moncloudi.core.mapper
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Nuvio plugins as a stream source for every title (the "super-aggregator" leg): when a movie or
 * episode is resolved, each enabled plugin's `getStreams(tmdbId, mediaType, season, episode)` runs
 * in the [NuvioEngine] sandbox and its streams join the other providers' links.
 *
 * Plugins have no catalog of their own: the target is identified from the page being played
 * (IMDb id in the URL, else Cinemeta), and the TMDB id is resolved through Cinemeta's
 * `moviedb_id` (zero configuration, cached).
 */
object NuvioProvider {

    /** What a plugin needs to be called for one title. */
    data class Target(val tmdbId: String, val mediaType: String, val season: Int?, val episode: Int?)

    /** IMDb id ("tt…") carried by a page address or playable data, when there is one. */
    internal fun extractImdbId(vararg values: String?): String? =
        values.filterNotNull().firstNotNullOfOrNull { Regex("tt\\d{5,}").find(it)?.value }

    /**
     * Identifies the title of a details page for the Nuvio contract, or null when it cannot be
     * resolved (live channels, unidentified titles). [data] is the playable data of the episode
     * or movie (Stremio pages carry the IMDb id there). Cinemeta lookups are cached on disk.
     */
    suspend fun resolveTarget(response: LoadResponse, data: String?, season: Int?, episode: Int?, isLive: Boolean): Target? {
        if (isLive) return null
        val cinemetaType = Cinemeta.typeOf(response)
        val imdbId = extractImdbId(response.url, data)
            ?: Cinemeta.imdbId(response)
            ?: return null
        val tmdbId = Cinemeta.meta(cinemetaType, imdbId)?.path("moviedb_id")?.asInt(0)?.takeIf { it > 0 }
            ?: return null
        // Nuvio JS scrapers follow the TMDB convention: "movie" or "tv" (not "series").
        val nuvioMediaType = if (cinemetaType == "series") "tv" else cinemetaType
        return Target(tmdbId.toString(), nuvioMediaType, season, episode)
    }

    /** HTTP bridge given to the sandbox: the app's own client, 15 s timeouts, any method. */
    private val bridge = NuvioEngine.FetchBridge { url, method, headersJson, body ->
        runBlocking {
            val headers = runCatching { mapper.readTree(headersJson) }.getOrNull()
                ?.takeIf { it.isObject }
                ?.fields()?.asSequence()
                ?.associate { (k, v) -> k to v.asText() }
                .orEmpty()
            val response = if (method.equals("GET", ignoreCase = true)) {
                app.get(url, headers = headers, timeout = 15)
            } else {
                // Scrapers essentially use GET and POST; other verbs go out as POST.
                app.post(
                    url,
                    headers = headers,
                    requestBody = (body ?: "").toRequestBody("application/json; charset=utf-8".toMediaType()),
                    timeout = 15,
                )
            }
            val responseHeaders = response.headers.names().associate { name ->
                name.lowercase() to (response.headers[name] ?: "")
            }
            NuvioEngine.FetchResponse(response.code, response.text, responseHeaders)
        }
    }

    /**
     * Runs every enabled plugin that supports the title's type and emits their streams through
     * [callback]. Returns true when at least one link was emitted. A failing plugin is logged and
     * skipped; the others still answer.
     */
    suspend fun runPlugins(
        target: Target,
        plugins: List<NuvioPlugin>,
        callback: (ExtractorLink) -> Unit,
    ): Boolean = coroutineScope {
        val usable = plugins.filter { it.supports(target.mediaType) }
        if (usable.isEmpty()) return@coroutineScope false
        val results = usable.map { plugin ->
            async {
                plugin to runCatching {
                    NuvioEngine.getStreams(plugin.script, bridge, target.tmdbId, target.mediaType, target.season, target.episode)
                }.onFailure { Logger.error("Nuvio ${plugin.name}", it) }.getOrDefault(emptyList())
            }
        }.awaitAll()
        var emitted = false
        results.forEach { (plugin, streams) ->
            streams.forEach { stream ->
                if (stream.url.isBlank()) return@forEach
                val type = when {
                    stream.url.startsWith("magnet:", ignoreCase = true) -> ExtractorLinkType.MAGNET
                    stream.url.contains(".m3u8", ignoreCase = true) -> ExtractorLinkType.M3U8
                    stream.url.contains(".mpd", ignoreCase = true) -> ExtractorLinkType.DASH
                    else -> ExtractorLinkType.VIDEO
                }
                val label = listOf("Nuvio", plugin.name, stream.name).filter { it.isNotBlank() }.joinToString(" · ")
                callback(newExtractorLink("Nuvio", label, stream.url, type) {
                    this.quality = stream.quality ?: Qualities.Unknown.value
                    this.headers = stream.headers
                })
                emitted = true
            }
        }
        emitted
    }

    /**
     * The aggregator entry point used by [LinkResolver]: identifies the title, then runs the
     * enabled plugins. No-op (false) when no Nuvio repo is configured.
     */
    suspend fun loadLinks(
        response: LoadResponse,
        data: String?,
        season: Int?,
        episode: Int?,
        isLive: Boolean,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val plugins = NuvioRepository.enabledPlugins(Store.settings)
        if (plugins.isEmpty()) return false
        val target = try {
            resolveTarget(response, data, season, episode, isLive)
        } catch (t: Throwable) {
            Logger.info("Nuvio : titre non identifié (${t.message})")
            null
        } ?: return false
        return runPlugins(target, plugins, callback)
    }
}
