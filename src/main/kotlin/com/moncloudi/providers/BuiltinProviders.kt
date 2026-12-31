package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.Store
import com.moncloudi.plugins.PluginManager
import com.lagradost.cloudstream3.APIHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Providers built into the app (IPTV accounts, Stremio addons), registered next to the extensions. */
object BuiltinProviders {
    private const val SOURCE = "builtin"
    private val mutex = Mutex()

    /** Re-creates the IPTV and Stremio providers from the current settings. */
    suspend fun sync() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = synchronized(APIHolder.allProviders) {
                val matching = APIHolder.allProviders.filter { it.sourcePlugin == SOURCE }
                APIHolder.allProviders.removeAll(matching.toSet())
                matching
            }
            old.forEach { APIHolder.removePluginMapping(it) }
            PluginManager.notifyProvidersChanged()

            val settings = Store.settings
            settings.iptvAccounts.filter { it.enabled }.forEach { account ->
                val provider = IptvProvider(account)
                runCatching { provider.prepare() }.onFailure { Logger.error("IPTV ${account.name}", it) }
                register(provider)
            }
            StremioProvider.create(settings.stremioAddons, settings.stremioAccount)?.let(::register)
            // Warm the Nuvio plugin cache on IO so playback never waits on the manifest download.
            runCatching { NuvioRepository.sync(settings.nuvioRepos) }
                .onFailure { Logger.error("Dépôts Nuvio", it) }
            settings.mediaServerAccounts.filter { it.enabled }.forEach { account ->
                // Warm the home rows cache on IO so the UI never waits on the network.
                when (account.kind) {
                    com.moncloudi.core.MediaServerKind.PLEX -> {
                        val provider = PlexProvider(account)
                        runCatching { provider.prepare() }.onFailure { Logger.error("Plex ${account.name}", it) }
                        register(provider)
                    }
                    com.moncloudi.core.MediaServerKind.JELLYFIN,
                    com.moncloudi.core.MediaServerKind.EMBY -> {
                        val provider = JellyfinProvider(account)
                        val label = if (account.kind == com.moncloudi.core.MediaServerKind.EMBY) "Emby" else "Jellyfin"
                        runCatching { provider.prepare() }.onFailure { Logger.error("$label ${account.name}", it) }
                        register(provider)
                    }
                }
            }
        }
    }

    private fun register(provider: com.lagradost.cloudstream3.MainAPI) {
        provider.sourcePlugin = SOURCE
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.add(provider)
        }
        APIHolder.addPluginMapping(provider)
        PluginManager.notifyProvidersChanged()
    }
}
