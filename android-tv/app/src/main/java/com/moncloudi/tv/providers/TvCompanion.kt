package com.moncloudi.tv.providers

import com.fasterxml.jackson.module.kotlin.readValue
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
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.moncloudi.tv.core.HistoryEntry
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.MediaServerAccount
import com.moncloudi.tv.core.NuvioRepoEntry
import com.moncloudi.tv.core.Profile
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.StremioAccount
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.WatchProgress
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder

/**
 * Companion LAN client for Android TV:
 * 1. Pulls full accounts, profiles, Stremio, IPTV, Plex, Jellyfin, Nuvio repos + library from MonCloudi PC.
 * 2. Exposes PC `.cs3` / torrent providers over LAN via [TvBridgeProvider].
 */
object TvCompanionClient {
    private fun hdrs(token: String) = mapOf("X-MonCloudi-Token" to token)

    suspend fun listBridgeProviders(hostUrl: String, token: String): List<TvBridgeProvider> = withContext(Dispatchers.IO) {
        if (hostUrl.isBlank() || token.isBlank()) return@withContext emptyList()
        val base = hostUrl.trim().trimEnd('/')
        val resp = runCatching { app.get("$base/api/bridge/providers", headers = hdrs(token), timeout = 5, cacheTime = 0) }.getOrNull()
            ?: return@withContext emptyList()
        if (resp.code != 200) return@withContext emptyList()
        tvMapper.readTree(resp.text).mapNotNull { n ->
            val pName = n.path("name").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val hasMain = n.path("hasMainPage").asBoolean(true)
            TvBridgeProvider(base, token, pName, hasMain)
        }
    }

    /** Pulls both accounts/profiles AND library from the paired PC CompanionServer in 1 click. */
    suspend fun syncFromPc(hostUrl: String, token: String): String = withContext(Dispatchers.IO) {
        val base = hostUrl.trim().trimEnd('/')
        require(base.startsWith("http")) { "Adresse du PC invalide (ex : http://192.168.1.10:8787)" }
        require(token.isNotBlank()) { "Jeton d'appairage manquant" }

        // 1. Pull accounts & profiles
        val accResp = app.get("$base/api/sync/accounts", headers = hdrs(token), timeout = 10, cacheTime = 0)
        if (accResp.code == 401) error("Jeton refusé par le PC (HTTP 401)")
        if (accResp.code != 200) error("Le PC a répondu HTTP ${accResp.code}")
        val accJson = tvMapper.readTree(accResp.text)
        TvStore.updateSettings { s ->
            val remoteProfiles: List<Profile> = runCatching { tvMapper.readValue<List<Profile>>(accJson.path("profiles").toString()) }.getOrDefault(emptyList())
            val remoteIptv: List<IptvAccount> = runCatching { tvMapper.readValue<List<IptvAccount>>(accJson.path("iptvAccounts").toString()) }.getOrDefault(emptyList())
            val remoteMedia: List<MediaServerAccount> = runCatching { tvMapper.readValue<List<MediaServerAccount>>(accJson.path("mediaServerAccounts").toString()) }.getOrDefault(emptyList())
            val remoteStremio: List<StremioAddonEntry> = runCatching { tvMapper.readValue<List<StremioAddonEntry>>(accJson.path("stremioAddons").toString()) }.getOrDefault(emptyList())
            val remoteStremioAcc: StremioAccount? = runCatching {
                accJson.path("stremioAccount").takeIf { !it.isNull && !it.isMissingNode }?.let { tvMapper.treeToValue(it, StremioAccount::class.java) }
            }.getOrNull()
            val remoteNuvio: List<NuvioRepoEntry> = runCatching { tvMapper.readValue<List<NuvioRepoEntry>>(accJson.path("nuvioRepos").toString()) }.getOrDefault(emptyList())

            s.copy(
                companionHostUrl = base,
                companionToken = token.trim(),
                profiles = if (remoteProfiles.isNotEmpty()) (s.profiles + remoteProfiles).distinctBy { it.id } else s.profiles,
                iptvAccounts = (s.iptvAccounts + remoteIptv).distinctBy { it.id },
                mediaServerAccounts = (s.mediaServerAccounts + remoteMedia).distinctBy { it.id },
                stremioAddons = (s.stremioAddons + remoteStremio).distinctBy { it.manifestUrl.lowercase() },
                stremioAccount = remoteStremioAcc ?: s.stremioAccount,
                nuvioRepos = (s.nuvioRepos + remoteNuvio).distinctBy { it.url.lowercase() },
                theme = accJson.path("theme").asText().ifBlank { s.theme },
                primaryColor = accJson.path("primaryColor").asLong(s.primaryColor),
            )
        }

        // 2. Pull library snapshot (favorites, history, watched, progress)
        runCatching {
            val libResp = app.get("$base/api/sync/bundle", headers = hdrs(token), timeout = 12, cacheTime = 0)
            if (libResp.code == 200) {
                val libNode = tvMapper.readTree(libResp.text).path("library")
                val favs = libNode.path("favorites").mapNotNull { f ->
                    val u = f.path("url").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    SavedItem(
                        apiName = f.path("apiName").asText(),
                        name = f.path("name").asText(),
                        url = u,
                        posterUrl = f.path("posterUrl").asText().ifBlank { null },
                        type = runCatching { TvType.valueOf(f.path("type").asText()) }.getOrDefault(TvType.Movie),
                        year = f.path("year").takeIf { it.isInt }?.asInt(),
                    )
                }
                val hist = libNode.path("history").mapNotNull { h ->
                    val it = h.path("item")
                    val u = it.path("url").asText().takeIf { s -> s.isNotBlank() } ?: return@mapNotNull null
                    HistoryEntry(
                        item = SavedItem(it.path("apiName").asText(), it.path("name").asText(), u, it.path("posterUrl").asText().ifBlank { null }),
                        episodeLabel = h.path("episodeLabel").asText().ifBlank { null },
                        episodeData = h.path("episodeData").asText().ifBlank { null },
                        watchedAt = h.path("timestamp").asLong(System.currentTimeMillis()),
                    )
                }
                val watched = libNode.path("watched").map { it.asText() }.toSet()
                val prog = buildMap {
                    libNode.path("progress").fields().forEach { (k, v) ->
                        put(k, WatchProgress(v.path("position").asDouble(0.0), v.path("duration").asDouble(0.0), v.path("updatedAt").asLong(0L)))
                    }
                }
                TvStore.mergeLibraryFromRemote(favs, hist, watched, prog)
            }
        }
        BuiltinProviders.reload()
        "Synchronisé avec MonCloudi PC (comptes, profils et bibliothèque)"
    }

    /**
     * Pulls an AES-256-GCM encrypted config bundle from a Desktop PC (`GET /api/sync/code/{code}` with `{salt, iv, ciphertext}`)
     * or another Android TV peer (`GET /api/sync/export?code={code}`) using its 6-digit sync code.
     */
    suspend fun syncWithSixDigitCode(hostUrl: String, sixDigitCode: String): String = withContext(Dispatchers.IO) {
        val base = hostUrl.trim().trimEnd('/')
        val code = sixDigitCode.trim()
        require(base.startsWith("http")) { "Adresse invalide (ex : http://192.168.1.20:8787)" }
        require(code.length == 6 && code.all(Char::isDigit)) { "Entrez un code à 6 chiffres" }

        // 1. Try Desktop CompanionServer & Android TV unified `/api/sync/code/{code}` envelope endpoint first
        val envResp = runCatching { app.get("$base/api/sync/code/$code", timeout = 10, cacheTime = 0) }.getOrNull()
        val plain = if (envResp != null && envResp.code == 200) {
            val node = tvMapper.readTree(envResp.text)
            if (node.has("salt") && node.has("iv") && node.has("ciphertext")) {
                TvLanSyncCrypto.decryptEnvelope(
                    TvLanSyncCrypto.EncryptedEnvelope(
                        salt = node.path("salt").asText(),
                        iv = node.path("iv").asText(),
                        ciphertext = node.path("ciphertext").asText(),
                    ),
                    code,
                )
            } else {
                TvLanSyncCrypto.decrypt(node.path("payload").asText(), code)
            }
        } else {
            val resp = app.get("$base/api/sync/export?code=$code", timeout = 10, cacheTime = 0)
            if (resp.code == 401) error("Code à 6 chiffres incorrect")
            if (resp.code != 200) error("Réponse HTTP ${resp.code}")
            val payload = tvMapper.readTree(resp.text).path("payload").asText().ifBlank { error("Charge utile absente") }
            TvLanSyncCrypto.decrypt(payload, code)
        }
        val msg = TvLanSyncCrypto.mergeConfigJson(plain)
        BuiltinProviders.reload()
        msg
    }
}

/** Exposes a remote PC provider (.cs3 / torrent) natively inside Android TV via the PC Bridge. */
class TvBridgeProvider(
    private val hostUrl: String,
    private val token: String,
    private val remoteName: String,
    override val hasMainPage: Boolean = true,
) : MainAPI() {
    override var name = "Pont PC · $remoteName"
    override var mainUrl = hostUrl
    override var lang = "fr"
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime, TvType.Live)
    override val mainPage = listOf(MainPageData("Accueil · $remoteName", "home", false))
    private val hdrs = mapOf("X-MonCloudi-Token" to token)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val r = app.get("$hostUrl/api/bridge/home?provider=${enc(remoteName)}", headers = hdrs, timeout = 20, cacheTime = 0)
        val lists = mutableListOf<HomePageList>()
        tvMapper.readTree(r.text).forEach { p ->
            val horiz = p.path("horizontal").asBoolean(false)
            p.path("rows").forEach { row ->
                val items = row.path("items").mapNotNull { toItem(it) }
                if (items.isNotEmpty()) lists += HomePageList(row.path("name").asText(), items, horiz)
            }
        }
        return newHomePageResponse(lists, hasNext = false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val r = app.get("$hostUrl/api/bridge/search?provider=${enc(remoteName)}&q=${enc(query)}", headers = hdrs, timeout = 15, cacheTime = 0)
        return tvMapper.readTree(r.text).mapNotNull { toItem(it) }
    }

    override suspend fun load(url: String): LoadResponse? {
        val r = app.get("$hostUrl/api/bridge/details?provider=${enc(remoteName)}&url=${enc(url)}", headers = hdrs, timeout = 20, cacheTime = 0)
        val n = tvMapper.readTree(r.text)
        if (n.has("error")) return null
        val title = n.path("name").asText(url)
        val type = runCatching { TvType.valueOf(n.path("type").asText()) }.getOrDefault(TvType.Movie)
        val epsNode = n.path("episodes")
        return if (epsNode.isArray && epsNode.size() > 0) {
            val eps = epsNode.mapNotNull { ep ->
                val d = ep.path("data").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                newEpisode(d, {
                    name = ep.path("name").asText().ifBlank { null }
                    season = ep.path("season").takeIf { it.isInt }?.asInt()
                    episode = ep.path("episode").takeIf { it.isInt }?.asInt()
                    posterUrl = ep.path("poster").asText().ifBlank { null }
                    description = ep.path("description").asText().ifBlank { null }
                }, false)
            }
            newTvSeriesLoadResponse(title, url, type, eps) {
                posterUrl = n.path("poster").asText().ifBlank { null }
                backgroundPosterUrl = n.path("background").asText().ifBlank { null }
                plot = n.path("plot").asText().ifBlank { null }
                year = n.path("year").takeIf { it.isInt }?.asInt()
            }
        } else {
            newMovieLoadResponse(title, url, type, n.path("data").asText(url)) {
                posterUrl = n.path("poster").asText().ifBlank { null }
                backgroundPosterUrl = n.path("background").asText().ifBlank { null }
                plot = n.path("plot").asText().ifBlank { null }
                year = n.path("year").takeIf { it.isInt }?.asInt()
            }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val r = app.get("$hostUrl/api/bridge/streams?provider=${enc(remoteName)}&data=${enc(data)}&proxy=1", headers = hdrs, timeout = 30, cacheTime = 0)
        var emitted = false
        tvMapper.readTree(r.text).forEach { l ->
            val u = l.path("url").asText().takeIf { it.startsWith("http") } ?: return@forEach
            val type = when {
                u.contains(".m3u8", true) -> ExtractorLinkType.M3U8
                u.contains(".mpd", true) -> ExtractorLinkType.DASH
                else -> ExtractorLinkType.VIDEO
            }
            callback(newExtractorLink(name, "Pont PC · ${l.path("name").asText("Stream")}", u, type) {
                quality = l.path("quality").asInt(1080)
            })
            l.path("subtitles").forEach { sub ->
                val su = sub.path("url").asText().takeIf { it.startsWith("http") } ?: return@forEach
                subtitleCallback(newSubtitleFile(sub.path("lang").asText("FR"), su))
            }
            emitted = true
        }
        return emitted
    }

    private fun toItem(n: com.fasterxml.jackson.databind.JsonNode): SearchResponse? {
        val t = n.path("name").asText().takeIf { it.isNotBlank() } ?: return null
        val u = n.path("url").asText().takeIf { it.isNotBlank() } ?: return null
        val p = n.path("poster").asText().ifBlank { null }
        val y = n.path("year").takeIf { it.isInt }?.asInt()
        val type = runCatching { TvType.valueOf(n.path("type").asText()) }.getOrDefault(TvType.Movie)
        return when (type) {
            TvType.Live -> newLiveSearchResponse(t, u, type, fix = false) { posterUrl = p }
            TvType.Movie, TvType.AnimeMovie -> newMovieSearchResponse(t, u, type, fix = false) { posterUrl = p; year = y }
            else -> newTvSeriesSearchResponse(t, u, type, fix = false) { posterUrl = p; year = y }
        }
    }
}

/** Stale-While-Revalidate disk cache for instant Home startup on Android TV (preserving real apiName!). */
object TvHomeCache {
    data class CachedItem(val name: String = "", val url: String = "", val poster: String? = null, val type: String? = null, val year: Int? = null, val score10: Double? = null, val apiName: String? = null)
    data class CachedRow(val name: String = "", val horizontal: Boolean = false, val items: List<CachedItem> = emptyList())
    data class CachedPage(val index: Int = 0, val rows: List<CachedRow> = emptyList())
    data class CachedHome(val provider: String = "", val savedAt: Long = 0L, val pages: List<CachedPage> = emptyList())

    private fun file(provider: String): File = File(TvStore.cacheDir, "tv-home-${Integer.toHexString(provider.hashCode())}.json")

    fun write(provider: String, sections: Map<Int, List<HomePageList>>) {
        runCatching {
            val pages = sections.map { (idx, rows) ->
                CachedPage(idx, rows.map { r ->
                    CachedRow(r.name, r.isHorizontalImages, r.list.map {
                        CachedItem(it.name, it.url, it.posterUrl, it.type?.name, null, it.score?.toDouble(10), it.apiName)
                    })
                })
            }
            tvMapper.writeValue(file(provider), CachedHome(provider, System.currentTimeMillis(), pages))
        }
    }

    fun read(provider: String): Map<Int, List<HomePageList>>? = runCatching {
        val f = file(provider)
        if (!f.isFile) return@runCatching null
        val cached = tvMapper.readValue<CachedHome>(f)
        if (System.currentTimeMillis() - cached.savedAt > 7 * 24 * 3600_000L) return@runCatching null
        cached.pages.associate { p ->
            p.index to p.rows.map { r ->
                HomePageList(r.name, r.items.map { it.toSearchResponse(cached.provider) }, r.horizontal)
            }
        }
    }.getOrNull()

    private fun CachedItem.toSearchResponse(fallbackProvider: String): SearchResponse {
        val realName = apiName?.takeIf { it.isNotBlank() } ?: fallbackProvider
        val host = object : MainAPI() { override var name = realName }
        val t = runCatching { TvType.valueOf(type ?: "") }.getOrDefault(TvType.Movie)
        val sc = score10?.let { Score.from10(it) }
        return when (t) {
            TvType.Live -> host.newLiveSearchResponse(name, url, t, fix = false) { posterUrl = poster }
            TvType.Movie, TvType.AnimeMovie -> host.newMovieSearchResponse(name, url, t, fix = false) { posterUrl = poster; score = sc; year = this@toSearchResponse.year }
            else -> host.newTvSeriesSearchResponse(name, url, t, fix = false) { posterUrl = poster; score = sc; year = this@toSearchResponse.year }
        }
    }
}
