package com.moncloudi.tv.providers

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.moncloudi.tv.core.ExternalSubtitle
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

object BuiltinProviders {
    private val mutex = Mutex()
    private val managed = mutableListOf<MainAPI>()

    suspend fun reload() = mutex.withLock {
        val next = mutableListOf<MainAPI>()
        for (acc in TvStore.settings.iptvAccounts.filter { it.enabled && it.url.isNotBlank() }) {
            next += IptvProvider(acc)
        }
        next += StremioHub.syncFromStore()

        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.removeAll(managed.toSet())
            managed.clear()
            managed += next
            APIHolder.allProviders.addAll(next)
        }
        TvPluginManager.notifyProvidersChanged()
    }
}

object TvLinkResolver {
    private const val RESOLVE_TIMEOUT_MS = 60_000L

    suspend fun resolve(api: MainAPI, data: String, isLive: Boolean = false): Pair<List<PlayableLink>, List<ExternalSubtitle>> =
        withContext(Dispatchers.IO) {
            val links = Collections.synchronizedList(mutableListOf<PlayableLink>())
            val subs = Collections.synchronizedList(mutableListOf<ExternalSubtitle>())
            val completed = runCatching {
                withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                    api.loadLinks(
                        data = data,
                        isCasting = false,
                        subtitleCallback = { sub ->
                            if (sub.url.startsWith("http")) {
                                subs += ExternalSubtitle(label = sub.lang, url = sub.url, lang = sub.lang)
                            }
                        },
                        callback = { link ->
                            if (link.url.startsWith("http")) {
                                val mime = when (link.type) {
                                    ExtractorLinkType.M3U8 -> "application/x-mpegURL"
                                    ExtractorLinkType.DASH -> "application/dash+xml"
                                    else -> null
                                }
                                links += PlayableLink(
                                    name = listOf(link.source, link.name).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                                    url = link.url,
                                    quality = link.quality,
                                    headers = link.headers,
                                    referer = link.referer,
                                    isLive = isLive,
                                    mimeType = mime,
                                )
                            }
                        },
                    )
                }
            }.getOrNull()
            if (completed == null) {
                TvLogger.error("Résolution liens ${api.name} : timeout ${RESOLVE_TIMEOUT_MS} ms ou erreur")
            }

            val pref = TvStore.settings.preferredQuality
            val sorted = links.distinctBy { it.url }.sortedWith(
                compareByDescending<PlayableLink> {
                    if (pref != null && it.quality > 0 && it.quality <= pref) 1 else 0
                }.thenByDescending { it.quality },
            )
            sorted to subs.distinctBy { it.url }
        }
}
