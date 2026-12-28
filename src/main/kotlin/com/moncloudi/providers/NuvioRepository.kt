package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.NuvioRepoEntry
import com.moncloudi.core.Settings
import com.moncloudi.core.mapper
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.coroutineScope
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** One JavaScript scraper of a Nuvio repository, script downloaded and ready to run. */
class NuvioPlugin(
    val repoUrl: String,
    val id: String,
    val name: String,
    val entryUrl: String,
    val types: List<String>,
    val languages: List<String>,
    val script: String,
) {
    /** Unique key in the settings ("repoUrl|pluginId"). */
    val key: String get() = "$repoUrl|$id"

    /** Whether this plugin handles the given media type ("movie" / "tv" / "series"); empty types = all. */
    fun supports(mediaType: String): Boolean {
        val norm = mediaType.lowercase()
        val lowered = types.map { it.lowercase() }
        return lowered.isEmpty() ||
            norm in lowered ||
            (norm == "series" && "tv" in lowered) ||
            (norm == "tv" && "series" in lowered) ||
            (norm == "movie" && "film" in lowered)
    }
}

/**
 * Nuvio repositories: a `manifest.json` lists JavaScript scrapers (`providers[].entry`), each
 * downloaded once and kept in memory. Plugins run later through [NuvioEngine].
 */
object NuvioRepository {
    private val cache = ConcurrentHashMap<String, List<NuvioPlugin>>()
    private val failures = ConcurrentHashMap<String, String>()

    /** Plugins already downloaded for this repo (null when never fetched). */
    fun cached(repoUrl: String): List<NuvioPlugin>? = cache[normalize(repoUrl)]

    /** Last fetch error of this repo, for the settings page. */
    fun errorOf(repoUrl: String): String? = failures[normalize(repoUrl)]

    /** Empties every cache (tests). */
    internal fun clearAll() {
        cache.clear()
        failures.clear()
    }

    /** "https://host/repo" -> "https://host/repo/manifest.json" (a .json address is kept as is). */
    fun normalize(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        return if (trimmed.endsWith(".json", ignoreCase = true)) trimmed else "$trimmed/manifest.json"
    }

    /**
     * Downloads a repo manifest and every plugin script. Throws when the manifest is invalid;
     * a single broken plugin script is logged and skipped, the others still load.
     */
    suspend fun fetch(repoUrl: String): List<NuvioPlugin> = coroutineScope {
        val manifestUrl = normalize(repoUrl)
        val manifestResponse = app.get(manifestUrl, timeout = 20)
        if (manifestResponse.code !in 200..299) {
            runCatching { manifestResponse.body.close() }
            throw IllegalArgumentException("HTTP ${manifestResponse.code} sur $manifestUrl")
        }
        val root = mapper.readTree(manifestResponse.text)
        val entries = when {
            root.isArray -> root.items()
            else -> (root.get("providers") ?: root.get("plugins") ?: root.get("scrapers")).items()
        }
        require(entries.isNotEmpty()) { "Ce dépôt ne liste aucun plugin (providers[].entry)." }
        val repoName = root.str("name") ?: URL(manifestUrl).host
        val base = URL(manifestUrl)
        val plugins = entries.mapNotNull { entry ->
            val entryPath = entry.str("entry") ?: entry.str("url") ?: entry.str("file") ?: entry.str("script")
                ?: return@mapNotNull null
            val id = entry.str("id") ?: entry.str("name") ?: entryPath
            val name = entry.str("name") ?: id
            fun stringList(node: JsonNode?): List<String> = when {
                node == null || node.isNull -> emptyList()
                node.isArray -> node.items().map { it.asText() }.filter { it.isNotBlank() }
                node.isTextual -> listOf(node.asText())
                else -> emptyList()
            }
            val types = stringList(entry.get("types") ?: entry.get("type"))
            val languages = stringList(entry.get("languages") ?: entry.get("langs"))
            val entryUrl = runCatching { URL(base, entryPath).toString() }.getOrNull() ?: return@mapNotNull null
            val script = try {
                val response = app.get(entryUrl, timeout = 20)
                if (response.code !in 200..299) {
                    runCatching { response.body.close() }
                    Logger.info("Nuvio $repoName/$name : HTTP ${response.code} sur $entryUrl, plugin ignoré")
                    return@mapNotNull null
                }
                response.text
            } catch (t: Throwable) {
                Logger.error("Nuvio $repoName/$name : script illisible", t)
                return@mapNotNull null
            }
            if (script.isBlank()) {
                Logger.info("Nuvio $repoName/$name : script vide, ignoré")
                return@mapNotNull null
            }
            NuvioPlugin(manifestUrl, id, name, entryUrl, types, languages, script)
        }
        require(plugins.isNotEmpty()) { "Aucun script de ce dépôt n'a pu être téléchargé." }
        cache[manifestUrl] = plugins
        failures.remove(manifestUrl)
        Logger.info("Nuvio $repoName : ${plugins.size} plugin(s) chargé(s)")
        plugins
    }

    /** Refreshes every enabled repo; failures are remembered for the UI, never thrown. */
    suspend fun sync(repos: List<NuvioRepoEntry>) {
        repos.filter { it.enabled }.forEach { repo ->
            try {
                fetch(repo.url)
            } catch (t: Throwable) {
                failures[normalize(repo.url)] = t.message ?: t.toString()
                Logger.error("Dépôt Nuvio ${repo.url}", t)
            }
        }
        // Drop the caches of repos that were removed or disabled.
        val live = repos.filter { it.enabled }.map { normalize(it.url) }.toSet()
        cache.keys.retainAll(live)
        failures.keys.retainAll(live)
    }

    /** All enabled plugins of the enabled repos, minus the ones the user switched off. */
    fun enabledPlugins(settings: Settings): List<NuvioPlugin> {
        val disabled = settings.disabledNuvioPlugins.toSet()
        return settings.nuvioRepos.filter { it.enabled }
            .flatMap { cached(it.url).orEmpty() }
            .filter { it.key !in disabled }
    }
}
