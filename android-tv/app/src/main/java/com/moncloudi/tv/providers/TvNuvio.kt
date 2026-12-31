package com.moncloudi.tv.providers

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.app
import com.moncloudi.tv.core.NuvioRepoEntry
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.SourcePreferences
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvSettings
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class TvNuvioPlugin(
    val repoUrl: String,
    val id: String,
    val name: String,
    val entryUrl: String,
    val types: List<String>,
    val languages: List<String>,
    val script: String,
) {
    val key: String get() = "$repoUrl|$id"
    fun supports(mediaType: String): Boolean {
        val norm = mediaType.lowercase()
        val lowered = types.map { it.lowercase() }
        return lowered.isEmpty() || norm in lowered ||
            (norm == "series" && "tv" in lowered) ||
            (norm == "tv" && "series" in lowered) ||
            (norm == "movie" && "film" in lowered)
    }
}

/** Fetches & caches Nuvio JS repositories (manifest.json + scraper scripts) on Android TV. */
object TvNuvioRepository {
    private val cache = ConcurrentHashMap<String, List<TvNuvioPlugin>>()
    private val errors = ConcurrentHashMap<String, String>()

    fun normalize(url: String): String {
        val t = url.trim().trimEnd('/')
        return if (t.endsWith(".json", ignoreCase = true)) t else "$t/manifest.json"
    }

    fun cached(repoUrl: String): List<TvNuvioPlugin> = cache[normalize(repoUrl)].orEmpty()
    fun errorOf(repoUrl: String): String? = errors[normalize(repoUrl)]

    suspend fun fetch(repoUrl: String): List<TvNuvioPlugin> = withContext(Dispatchers.IO) {
        val manifestUrl = normalize(repoUrl)
        val resp = app.get(manifestUrl, timeout = 15)
        require(resp.code in 200..299) { "HTTP ${resp.code}" }
        val root = tvMapper.readTree(resp.text)
        val entries = when {
            root.isArray -> root.toList()
            else -> (root.get("providers") ?: root.get("plugins") ?: root.get("scrapers"))?.takeIf { it.isArray }?.toList().orEmpty()
        }
        require(entries.isNotEmpty()) { "Aucun plugin trouvé dans ce dépôt" }
        val base = URL(manifestUrl)
        val list = entries.mapNotNull { e ->
            val ep = listOf("entry", "url", "file", "script").firstNotNullOfOrNull { k -> e.get(k)?.takeIf { !it.isNull }?.asText()?.takeIf { it.isNotBlank() } }
                ?: return@mapNotNull null
            val id = e.get("id")?.asText()?.takeIf { it.isNotBlank() } ?: e.get("name")?.asText() ?: ep
            val name = e.get("name")?.asText()?.takeIf { it.isNotBlank() } ?: id
            fun strList(n: JsonNode?) = when {
                n == null || n.isNull -> emptyList()
                n.isArray -> n.map { it.asText() }.filter { it.isNotBlank() }
                n.isTextual -> listOf(n.asText())
                else -> emptyList()
            }
            val entryUrl = runCatching { URL(base, ep).toString() }.getOrNull() ?: return@mapNotNull null
            val script = runCatching { app.get(entryUrl, timeout = 15).takeIf { it.code in 200..299 }?.text }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TvNuvioPlugin(manifestUrl, id, name, entryUrl, strList(e.get("types") ?: e.get("type")), strList(e.get("languages") ?: e.get("langs")), script)
        }
        require(list.isNotEmpty()) { "Aucun script téléchargé" }
        cache[manifestUrl] = list
        errors.remove(manifestUrl)
        list
    }

    suspend fun sync(repos: List<NuvioRepoEntry>) {
        repos.filter { it.enabled }.forEach { r ->
            runCatching { fetch(r.url) }.onFailure { errors[normalize(r.url)] = it.message ?: "Erreur" }
        }
    }

    fun enabledPlugins(settings: TvSettings = TvStore.settings): List<TvNuvioPlugin> {
        val disabled = settings.disabledNuvioPlugins.toSet()
        return settings.nuvioRepos.filter { it.enabled }.flatMap { cached(it.url) }.filter { it.key !in disabled }
    }
}

/**
 * Sandboxed V8 Nuvio JS engine for Android TV powered by Android's native system Chromium WebView
 * (full ES2023 async/await + CommonJS module.exports + OkHttp CORS-free fetch bridge, 0 KB APK overhead).
 */
object TvNuvioEngine {
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal fun parseQuality(node: JsonNode?, fallbackText: String = ""): Int {
        if (node != null && node.isNumber) return node.asInt().coerceAtLeast(0)
        val text = "${node?.asText().orEmpty()} $fallbackText".lowercase()
        return when {
            "2160" in text || "4k" in text || "uhd" in text -> 2160
            "1440" in text -> 1440
            "1080" in text -> 1080
            "720" in text -> 720
            "480" in text -> 480
            else -> 0
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun runPlugin(plugin: TvNuvioPlugin, tmdbId: String, mediaType: String, season: Int?, episode: Int?): List<PlayableLink> {
        val ctx = appContext ?: return emptyList()
        val deferred = CompletableDeferred<String>()
        val mainHandler = Handler(Looper.getMainLooper())
        var webViewRef: WebView? = null

        val bridge = object {
            @JavascriptInterface
            fun fetchSync(url: String, method: String, headersJson: String, body: String): String = runBlocking(Dispatchers.IO) {
                runCatching {
                    val hdrs = runCatching { tvMapper.readTree(headersJson) }.getOrNull()?.takeIf { it.isObject }
                        ?.fields()?.asSequence()?.associate { (k, v) -> k to v.asText() }.orEmpty()
                    val resp = if (method.equals("GET", true)) {
                        app.get(url, headers = hdrs, timeout = 12)
                    } else {
                        app.post(url, headers = hdrs, requestBody = body.toRequestBody("application/json; charset=utf-8".toMediaType()), timeout = 12)
                    }
                    val respHdrs = resp.headers.names().associate { it.lowercase() to (resp.headers[it] ?: "") }
                    tvMapper.writeValueAsString(mapOf("status" to resp.code, "body" to resp.text, "headers" to respHdrs))
                }.getOrElse {
                    tvMapper.writeValueAsString(mapOf("status" to 500, "body" to (it.message ?: ""), "headers" to emptyMap<String, String>()))
                }
            }

            @JavascriptInterface
            fun onResult(json: String) {
                deferred.complete(json)
            }

            @JavascriptInterface
            fun onError(msg: String) {
                TvLogger.info("Nuvio TV ${plugin.name}: $msg")
                deferred.complete("[]")
            }
        }

        val scriptB64 = Base64.encodeToString(plugin.script.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val html = """<!doctype html><html><head><meta charset="utf-8"><script>
            var module = { exports: {} };
            var exports = module.exports;
            window.fetch = async function(url, opts) {
                opts = opts || {};
                var h = opts.headers || {};
                var raw = MonCloudiBridge.fetchSync(String(url), String(opts.method || 'GET'), JSON.stringify(h), opts.body != null ? String(opts.body) : '');
                var res = JSON.parse(raw);
                return {
                    ok: res.status >= 200 && res.status < 300,
                    status: res.status,
                    url: String(url),
                    headers: { get: function(n) { return res.headers[String(n).toLowerCase()] || null; } },
                    text: async function() { return res.body; },
                    json: async function() { return JSON.parse(res.body); }
                };
            };
            (async function() {
                try {
                    var src = decodeURIComponent(escape(atob('$scriptB64')));
                    (0, eval)(src);
                    var fn = (typeof getStreams === 'function') ? getStreams
                        : (module.exports && typeof module.exports.getStreams === 'function') ? module.exports.getStreams
                        : (typeof module.exports === 'function') ? module.exports
                        : (exports && typeof exports.getStreams === 'function') ? exports.getStreams : null;
                    if (!fn) { MonCloudiBridge.onError('getStreams manquant'); return; }
                    var r = await fn(${tvMapper.writeValueAsString(tmdbId)}, ${tvMapper.writeValueAsString(mediaType)}, ${season ?: "null"}, ${episode ?: "null"});
                    MonCloudiBridge.onResult(JSON.stringify(r || []));
                } catch (e) {
                    MonCloudiBridge.onError(String(e && e.stack || e));
                }
            })();
        </script></head><body></body></html>"""

        mainHandler.post {
            runCatching {
                val wv = WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    addJavascriptInterface(bridge, "MonCloudiBridge")
                }
                webViewRef = wv
                wv.loadDataWithBaseURL("https://nuvio.local/", html, "text/html", "utf-8", null)
            }.onFailure { deferred.complete("[]") }
        }

        val json = withTimeoutOrNull(14_000) { deferred.await() } ?: "[]"
        mainHandler.post {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
        }
        return parseStreams(plugin.name, json)
    }

    internal fun parseStreams(pluginName: String, json: String): List<PlayableLink> = runCatching {
        val root = tvMapper.readTree(json)
        val arr = if (root.isArray) root else root.get("streams")?.takeIf { it.isArray } ?: return@runCatching emptyList()
        arr.mapNotNull { item ->
            val url = item.get("url")?.asText()?.takeIf { it.startsWith("http", true) } ?: return@mapNotNull null
            val rawName = item.get("name")?.asText()?.trim().orEmpty()
            val rawTitle = (item.get("title")?.asText() ?: item.get("description")?.asText())?.replace('\n', ' ')?.trim().orEmpty()
            val label = listOf("Nuvio", pluginName, rawName, rawTitle).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            val hdrNode = item.get("headers") ?: item.get("behaviorHints")?.get("proxyHeaders")?.get("request")
            val hdrs = hdrNode?.takeIf { it.isObject }?.fields()?.asSequence()?.associate { (k, v) -> k to v.asText() }.orEmpty()
            val mime = when {
                url.contains(".m3u8", true) -> "application/x-mpegURL"
                url.contains(".mpd", true) -> "application/dash+xml"
                else -> null
            }
            PlayableLink(name = label, url = url, quality = parseQuality(item.get("quality"), label), headers = hdrs, mimeType = mime)
        }
    }.getOrDefault(emptyList())

    suspend fun resolveFor(response: LoadResponse, data: String, season: Int?, episode: Int?, isLive: Boolean): List<PlayableLink> {
        if (isLive) return emptyList()
        val plugins = TvNuvioRepository.enabledPlugins()
        if (plugins.isEmpty()) return emptyList()
        val isSeries = season != null || episode != null || response.type.name in setOf("TvSeries", "Anime", "Cartoon", "AsianDrama", "OVA")
        val mediaType = if (isSeries) "tv" else "movie"
        val cinemetaType = if (isSeries) "series" else "movie"
        val imdb = Regex("tt\\d{5,}").find("${response.url} $data")?.value
            ?: TvEnrichment.findImdbId(response) ?: return emptyList()
        val tmdbId = runCatching {
            val meta = tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/meta/$cinemetaType/$imdb.json", timeout = 10).text).path("meta")
            meta.path("moviedb_id").asInt(0).takeIf { it > 0 }?.toString()
        }.getOrNull() ?: return emptyList()
        return coroutineScope {
            plugins.filter { it.supports(mediaType) }.map { p ->
                async(Dispatchers.IO) { runCatching { runPlugin(p, tmdbId, mediaType, season, episode) }.getOrDefault(emptyList()) }
            }.awaitAll().flatten()
        }
    }
}

/** Smart Source Picker for Android TV — 1:1 scoring parity with Desktop SmartPicker. */
object TvSmartPicker {
    private val camTs = Regex("(?i)\\b(cam|camrip|hdcam|hdts|hdtc|telesync|telecine|tc|dvdscr|scr|workprint)\\b")
    private val sizePat = Regex("(?i)\\b(\\d+(?:[.,]\\d+)?)\\s*(gb|go|mb|mo)\\b")
    private val errorPlaceholderUrl = Regex("(?i)(/static/videos/error|/error\\.(mp4|mkv|webm|m3u8)|no[_-]?result|not[_-]?found\\.(mp4|m3u8)|placeholder\\.(mp4|m3u8))")
    private val errorPlaceholderTitle = Regex("(?i)(aucun r[ée]sultat|no results? found|no streams? found|aucune source|invalid api key|api key invalid|cl[ée] api invalide|abonnement expir[ée]|subscription expired|rate limit|erreur de configuration|compte non configur[ée]|error\\.mp4)")

    fun qualityRank(link: PlayableLink): Int = if (link.quality <= 0) 719 else link.quality
    fun isLocalServer(link: PlayableLink): Boolean =
        link.name.startsWith("Plex ·") || link.name.startsWith("Jellyfin ·") || link.name.startsWith("Emby ·")
    fun isCamTs(link: PlayableLink): Boolean = camTs.containsMatchIn(link.name)
    fun isErrorPlaceholder(name: String, url: String): Boolean =
        errorPlaceholderUrl.containsMatchIn(url) || errorPlaceholderTitle.containsMatchIn(name)
    fun isErrorPlaceholder(link: PlayableLink): Boolean = isErrorPlaceholder(link.name, link.url)

    fun fileSizeGb(link: PlayableLink): Double? {
        val m = sizePat.find(link.name) ?: return null
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        return if (m.groupValues[2].lowercase().startsWith("g")) v else v / 1024.0
    }

    fun score(link: PlayableLink, prefs: SourcePreferences = TvStore.settings.sourcePreferences, qualityCap: Int? = TvStore.settings.preferredQuality): Int {
        if (isErrorPlaceholder(link)) return -500
        var score = 0
        if (prefs.preferLocalServers && isLocalServer(link)) score += 100
        val tagIdx = prefs.preferredLanguages.indexOfFirst { tag ->
            tag.isNotBlank() && Regex("(?i)\\b${Regex.escape(tag)}\\b").containsMatchIn(link.name)
        }
        if (tagIdx >= 0) score += (40 - tagIdx * 5).coerceAtLeast(25)
        val rank = qualityRank(link)
        val target = (qualityCap ?: 2160).coerceAtLeast(144)
        score += if (rank >= target) 30 else (rank * 30 / target).coerceIn(0, 29)
        if (prefs.excludeCamTs && isCamTs(link)) score -= 100
        if (prefs.maxFileSizeGb > 0.0) {
            val gb = fileSizeGb(link)
            if (gb != null && gb > prefs.maxFileSizeGb) score -= 80
        }
        score += rank / 100
        return score
    }

    fun sort(links: List<PlayableLink>): List<PlayableLink> {
        val prefs = TvStore.settings.sourcePreferences
        val cap = TvStore.settings.preferredQuality
        return links.filterNot(::isErrorPlaceholder).distinctBy { it.url }.sortedWith(
            compareByDescending<PlayableLink> { if (cap == null || qualityRank(it) <= cap) 1 else 0 }
                .thenByDescending { score(it, prefs, cap) },
        )
    }
}
