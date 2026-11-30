package com.moncloudi.core

import com.lagradost.cloudstream3.SearchResponse
import com.moncloudi.plugins.PluginManager
import com.moncloudi.plugins.SearchGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Watches "Ma liste" for titles whose provider is gone (removed extension, dead site) and looks
 * for them in the other installed providers; the first match shows a desktop notification,
 * once per title.
 */
object Availability {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val CHECK_EVERY = 6 * 3600_000L

    /** Called for each title found elsewhere, to show a desktop notification (title, provider found). */
    @Volatile
    var onAvailable: ((SavedItem, String) -> Unit)? = null

    fun start() {
        scope.launch {
            delay(2 * 60_000L) // let the extensions load first
            while (true) {
                if (Store.settings.checkNewEpisodes) runCatching { checkAll() }.onFailure { Logger.error("Disponibilité", it) }
                delay(CHECK_EVERY)
            }
        }
    }

    fun key(item: SavedItem) = "${item.apiName}|${item.url}"

    suspend fun checkAll() = coroutineScope {
        val providers = PluginManager.providers
        val missing = Store.library.favorites
            .filter { providers.none { api -> api.name == it.apiName } }
            .filter { key(it) !in Store.library.availableFound }
        if (missing.isEmpty()) return@coroutineScope
        Logger.info("Disponibilité : ${missing.size} favori(s) sans source, recherche ailleurs…")
        missing.take(20).map { item -> async { search(item, providers) } }.awaitAll()
    }

    /** Looks for [item] in the other providers; records and notifies the first match. */
    private suspend fun search(item: SavedItem, providers: List<com.lagradost.cloudstream3.MainAPI>) {
        val clean = com.moncloudi.providers.Cinemeta.cleanTitle(item.name)
        val wanted = Recommender.normalizedTitle(clean)
        val family = Recommender.family(item.type)
        providers.filter { it.name != item.apiName }.take(12).forEach { api ->
            val results = runCatching { SearchGate.backgroundSearch(api, clean, yieldToUser = false) }.getOrNull() ?: return@forEach
            val match = matchOf(results, wanted, family) ?: return@forEach
            Store.updateLibrary { lib ->
                lib.copy(availableFound = lib.availableFound + (key(item) to System.currentTimeMillis()))
            }
            Logger.info("Disponibilité : « ${item.name} » trouvé sur ${match.apiName}")
            if (Store.settings.newEpisodeNotifications) runCatching { onAvailable?.invoke(item, match.apiName) }
            return
        }
    }

    private fun matchOf(results: List<SearchResponse>, wanted: String, family: String?): SearchResponse? =
        results.firstOrNull { cand ->
            Recommender.normalizedTitle(cand.name) == wanted &&
                (family == null || Recommender.family(cand.type?.name) in setOf(family, null))
        }
}
