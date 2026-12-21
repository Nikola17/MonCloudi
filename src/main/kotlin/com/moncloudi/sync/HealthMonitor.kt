package com.moncloudi.sync

import com.moncloudi.core.AppDirs
import com.moncloudi.core.Store
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Health monitor: a quick, readable status of everything MonCloudi depends on — media servers,
 * IPTV accounts and their guide, the companion server, the disk cache. Shown in the settings;
 * every check is best-effort and time-boxed so the page always answers.
 */
object HealthMonitor {
    data class Item(val name: String, val ok: Boolean, val detail: String)

    suspend fun check(
        mediaAccounts: List<com.moncloudi.core.MediaServerAccount> = Store.settings.mediaServerAccounts.filter { it.enabled },
        iptvProviders: List<IptvProvider> = PluginManager.providers.filterIsInstance<IptvProvider>(),
    ): List<Item> = withContext(Dispatchers.IO) {
        val items = mutableListOf<Item>()
        for (account in mediaAccounts) {
            val response = runCatching { app.get(account.serverUrl, timeout = 4) }.getOrNull()
            items += Item(
                "Serveur · ${account.name}",
                response != null,
                if (response != null) "répond (HTTP ${response.code})"
                else "injoignable — vérifiez l'adresse et que le serveur est allumé",
            )
        }
        for (provider in iptvProviders) {
            val channels = runCatching { provider.channels().size }.getOrDefault(0)
            val guide = if (provider.guide.isLoaded) "guide chargé" else "guide pas encore téléchargé"
            items += Item("IPTV · ${provider.account.name}", channels > 0, "$channels chaînes · $guide")
        }
        items += Item(
            "Pont PC (sync, TV, watch party)",
            CompanionServer.running,
            if (CompanionServer.running) "actif sur le port ${CompanionServer.port}"
            else "arrêté — activez-le dans Paramètres → Général",
        )
        val cacheMb = runCatching {
            AppDirs.cache.walkTopDown().filter { it.isFile }.map { it.length() }.sum() / 1024 / 1024
        }.getOrDefault(0L)
        items += Item("Cache disque", true, "$cacheMb Mo")
        items
    }
}
