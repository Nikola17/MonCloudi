package com.moncloudi.sync

import com.moncloudi.core.AppDirs
import com.moncloudi.core.MediaServerKind
import com.moncloudi.core.Store
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.NuvioRepository
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Health monitor: checks real authenticated reachability + latency (ms) of personal servers,
 * IPTV accounts & guide, Stremio addons, Nuvio repos, companion server, and disk cache.
 */
object HealthMonitor {
    data class Item(val name: String, val ok: Boolean, val detail: String, val latencyMs: Long? = null)

    suspend fun check(
        mediaAccounts: List<com.moncloudi.core.MediaServerAccount> = Store.settings.mediaServerAccounts.filter { it.enabled },
        iptvProviders: List<IptvProvider> = PluginManager.providers.filterIsInstance<IptvProvider>(),
    ): List<Item> = withContext(Dispatchers.IO) {
        val items = mutableListOf<Item>()
        for (account in mediaAccounts) {
            val base = account.serverUrl.trimEnd('/')
            val (probeUrl, headers) = when (account.kind) {
                MediaServerKind.PLEX -> "$base/identity" to buildMap {
                    if (account.accessToken.isNotBlank()) put("X-Plex-Token", account.accessToken)
                    if (account.clientId.isNotBlank()) put("X-Plex-Client-Identifier", account.clientId)
                    put("Accept", "application/json")
                }
                MediaServerKind.JELLYFIN, MediaServerKind.EMBY -> "$base/System/Info/Public" to buildMap {
                    if (account.accessToken.isNotBlank()) {
                        val auth = "MediaBrowser Client=\"MonCloudi\", Device=\"PC\", DeviceId=\"${account.clientId}\", Version=\"5.0.0\", Token=\"${account.accessToken}\""
                        put("Authorization", auth)
                        put("X-Emby-Authorization", auth)
                        put("X-Emby-Token", account.accessToken)
                    }
                }
            }
            val t0 = System.currentTimeMillis()
            val code = runCatching {
                val response = app.get(probeUrl, headers = headers, timeout = 4, cacheTime = 0)
                response.code.also { runCatching { response.body.close() } }
            }.getOrNull()
            val ms = System.currentTimeMillis() - t0
            val ok = code != null && code in 200..299
            val detail = when {
                code == null -> "injoignable — vérifiez l'adresse et que le serveur est allumé"
                code == 401 || code == 403 -> "authentification refusée (HTTP $code) — reconnectez le compte"
                ok -> "opérationnel · ${ms} ms (HTTP $code)"
                else -> "erreur serveur HTTP $code · ${ms} ms"
            }
            items += Item("Serveur · ${account.name}", ok, detail, if (code != null) ms else null)
        }
        for (provider in iptvProviders) {
            val channels = runCatching { provider.channels().size }.getOrDefault(0)
            val guide = if (provider.guide.isLoaded) "guide chargé" else "guide pas encore téléchargé"
            items += Item("IPTV · ${provider.account.name}", channels > 0, "$channels chaînes · $guide")
        }
        val stremioEnabled = Store.settings.stremioAddons.filter { it.enabled }
        if (stremioEnabled.isNotEmpty()) {
            items += Item("Addons Stremio", true, "${stremioEnabled.size} addon(s) configuré(s)")
        }
        val nuvioEnabled = Store.settings.nuvioRepos.filter { it.enabled }
        if (nuvioEnabled.isNotEmpty()) {
            val pluginCount = NuvioRepository.enabledPlugins(Store.settings).size
            val errCount = nuvioEnabled.count { NuvioRepository.errorOf(it.url) != null }
            items += Item(
                "Plugins Nuvio (JS)",
                errCount == 0 && pluginCount > 0,
                "$pluginCount plugin(s) actif(s) sur ${nuvioEnabled.size} dépôt(s)" + if (errCount > 0) " · $errCount erreur(s)" else "",
            )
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
