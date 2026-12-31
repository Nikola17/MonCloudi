package com.moncloudi.tv.providers

import com.fasterxml.jackson.databind.JsonNode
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
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.moncloudi.tv.core.MediaServerAccount
import com.moncloudi.tv.core.SkipSegment
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

private fun JsonNode?.str(key: String): String? = this?.get(key)?.takeIf { !it.isNull }?.asText()?.takeIf { it.isNotBlank() }
private fun JsonNode?.int(key: String): Int? = this?.get(key)?.takeIf { it.isInt || it.isLong }?.asInt()
private fun JsonNode?.dbl(key: String): Double? = this?.get(key)?.takeIf { it.isNumber }?.asDouble()
private fun JsonNode?.arr(): List<JsonNode> = if (this != null && isArray) toList() else emptyList()
private fun normTitle(raw: String): String =
    TvEnrichment.cleanTitle(raw).lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/** Plex PIN + Server discovery client for Android TV. */
object TvPlexClient {
    private const val TV_BASE = "https://plex.tv/api/v2"
    data class Pin(val id: String, val code: String)
    data class Server(val name: String, val url: String, val local: Boolean, val alternateUrls: List<String> = emptyList())

    private fun headers(clientId: String, token: String? = null) = buildMap {
        put("X-Plex-Product", "MonCloudi TV")
        put("X-Plex-Client-Identifier", clientId)
        put("Accept", "application/json")
        if (!token.isNullOrBlank()) put("X-Plex-Token", token)
    }

    suspend fun createPin(clientId: String): Pin = withContext(Dispatchers.IO) {
        val resp = app.post(
            "$TV_BASE/pins?strong=true",
            requestBody = "{}".toRequestBody("application/json".toMediaType()),
            headers = headers(clientId),
            timeout = 20,
        )
        if (resp.code !in 200..299) error("plex.tv HTTP ${resp.code}")
        val root = tvMapper.readTree(resp.text)
        Pin(root.str("id") ?: error("id absent"), root.str("code") ?: error("code absent"))
    }

    suspend fun pollPin(clientId: String, pinId: String): String? = withContext(Dispatchers.IO) {
        val resp = app.get("$TV_BASE/pins/$pinId", headers = headers(clientId), timeout = 15, cacheTime = 0)
        if (resp.code == 404) error("Code expiré")
        if (resp.code !in 200..299) return@withContext null
        tvMapper.readTree(resp.text).str("authToken")
    }

    suspend fun servers(token: String, clientId: String): List<Server> = withContext(Dispatchers.IO) {
        val resp = app.get("$TV_BASE/resources?includeHttps=1&includeRelay=1", headers = headers(clientId, token), timeout = 20, cacheTime = 0)
        if (resp.code !in 200..299) error("plex.tv HTTP ${resp.code}")
        val root = tvMapper.readTree(resp.text)
        val items = if (root.isArray) root.toList() else root.get("items").arr()
        val hdrs = headers(clientId, token)
        coroutineScope {
            items.mapNotNull { item ->
                if (item.str("provides")?.contains("server") != true) return@mapNotNull null
                val name = item.str("name") ?: return@mapNotNull null
                val conns = item.get("connections").arr().mapNotNull { c ->
                    val uri = c.str("uri")?.trimEnd('/') ?: return@mapNotNull null
                    Triple(uri, c.path("local").asBoolean(false), c.path("relay").asBoolean(false))
                }.distinctBy { it.first }.sortedWith(
                    compareByDescending<Triple<String, Boolean, Boolean>> { it.second }
                        .thenBy { it.third }
                        .thenByDescending { it.first.startsWith("https://", true) },
                )
                if (conns.isEmpty()) return@mapNotNull null
                val probed = conns.map { c ->
                    async {
                        val ok = withTimeoutOrNull(1_600) {
                            runCatching { app.get("${c.first}/identity", headers = hdrs, timeout = 2, cacheTime = 0).code in 200..499 }.getOrDefault(false)
                        } == true
                        c to ok
                    }
                }.awaitAll()
                val best = probed.firstOrNull { it.second }?.first ?: conns.first()
                Server(name, best.first, best.second, conns.map { it.first }.filter { it != best.first })
            }
        }
    }

    suspend fun userName(token: String, clientId: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val r = app.get("$TV_BASE/user", headers = headers(clientId, token), timeout = 12, cacheTime = 0)
            if (r.code !in 200..299) null else tvMapper.readTree(r.text).let { it.str("username") ?: it.str("title") }
        }.getOrNull()
    }
}

/** Native Plex provider for Android TV (Reprise including episodes, libraries, Direct Play + HLS, markers, super-aggregator). */
class TvPlexProvider(val account: MediaServerAccount) : MainAPI() {
    override var name = "Plex · ${account.name}"
    override var mainUrl = account.serverUrl.trimEnd('/')
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val scheme = "plex://${account.id}"
    private val candidates = (listOf(account.serverUrl) + account.alternateUrls).map { it.trimEnd('/') }.filter { it.isNotBlank() }.distinct()
    @Volatile private var activeServer = candidates.firstOrNull() ?: mainUrl
    private val headers = mapOf(
        "X-Plex-Token" to account.accessToken,
        "X-Plex-Client-Identifier" to account.clientId,
        "X-Plex-Product" to "MonCloudi TV",
        "Accept" to "application/json",
    )

    private fun authUrl(path: String): String =
        "$activeServer$path" + (if ('?' in path) "&" else "?") + "X-Plex-Token=${account.accessToken}"

    private fun img(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let(::authUrl)

    private suspend fun getJson(path: String): JsonNode {
        val order = (listOf(activeServer) + candidates).distinct()
        for (base in order) {
            val resp = runCatching { app.get("$base$path", headers = headers, timeout = 15, cacheTime = 0) }.getOrNull() ?: continue
            if (resp.code in 200..299) {
                activeServer = base
                return tvMapper.readTree(resp.text)
            }
        }
        error("Serveur Plex « ${account.name} » injoignable")
    }

    @Volatile private var cachedPages: List<MainPageData>? = null
    private val mutex = Mutex()

    suspend fun prepare() = mutex.withLock {
        if (cachedPages != null) return@withLock
        runCatching {
            val dirs = getJson("/library/sections").get("MediaContainer")?.get("Directory").arr()
            cachedPages = buildList {
                add(MainPageData("Reprise", "continue", true))
                dirs.forEach { d ->
                    val k = d.str("key") ?: return@forEach
                    val t = d.str("title") ?: return@forEach
                    add(MainPageData(t, "section:$k", false))
                }
            }
        }
    }

    override val mainPage: List<MainPageData>
        get() = cachedPages ?: listOf(MainPageData("Reprise", "continue", true))

    private fun JsonNode.toSearch(fromContinue: Boolean = false): SearchResponse? {
        val rk = str("ratingKey") ?: return null
        val title = str("title") ?: return null
        val year = str("year")?.toIntOrNull()
        val sc = dbl("rating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        return when (str("type")) {
            "movie" -> newMovieSearchResponse(title, "$scheme/movie/$rk", TvType.Movie, fix = false) {
                posterUrl = img(str("thumb")); this.year = year; score = sc
            }
            "show" -> newTvSeriesSearchResponse(title, "$scheme/show/$rk", TvType.TvSeries, fix = false) {
                posterUrl = img(str("thumb")); this.year = year; score = sc
            }
            "episode" -> if (!fromContinue) null else {
                val showKey = str("grandparentRatingKey") ?: return null
                val showTitle = str("grandparentTitle") ?: title
                newTvSeriesSearchResponse(showTitle, "$scheme/show/$showKey", TvType.TvSeries, fix = false) {
                    posterUrl = img(str("art")) ?: img(str("thumb")) ?: img(str("grandparentThumb"))
                    this.year = year; score = sc
                }
            }
            else -> null
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        var hasNext = false
        val items = when {
            request.data == "continue" -> {
                val mc = getJson("/hubs/continueWatching").get("MediaContainer")
                val meta = mc?.get("Metadata").arr().ifEmpty { mc?.get("Hub").arr().flatMap { it.get("Metadata").arr() } }
                meta.mapNotNull { it.toSearch(fromContinue = true) }.distinctBy { it.url }
            }
            request.data.startsWith("section:") -> {
                val key = request.data.removePrefix("section:")
                val meta = getJson("/library/sections/$key/all?start=${(page - 1) * 60}&size=60").get("MediaContainer")?.get("Metadata").arr()
                hasNext = meta.size == 60
                meta.mapNotNull { it.toSearch() }
            }
            else -> emptyList()
        }
        return newHomePageResponse(HomePageList(request.name, items, request.horizontalImages), hasNext = hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val enc = URLEncoder.encode(query, "UTF-8")
        return getJson("/search?query=$enc").get("MediaContainer")?.get("Metadata").arr().take(80).mapNotNull { it.toSearch() }
    }

    override suspend fun load(url: String): LoadResponse? {
        val path = url.removePrefix("$scheme/")
        val kind = path.substringBefore("/")
        val rk = path.substringAfter("/")
        val meta = getJson("/library/metadata/$rk").get("MediaContainer")?.get("Metadata").arr().firstOrNull() ?: return null
        return if (kind == "movie") {
            newMovieLoadResponse(meta.str("title") ?: "Film", url, TvType.Movie, "plex|$rk") {
                posterUrl = img(meta.str("thumb"))
                backgroundPosterUrl = img(meta.str("art"))
                plot = meta.str("summary")
                year = meta.str("year")?.toIntOrNull()
                duration = meta.str("duration")?.toLongOrNull()?.div(60_000)?.toInt()
                tags = meta.get("Genre").arr().mapNotNull { it.str("tag") }
                score = meta.dbl("rating")?.takeIf { it > 0 }?.let { Score.from10(it) }
            }
        } else {
            val leaves = getJson("/library/metadata/$rk/allLeaves").get("MediaContainer")?.get("Metadata").arr()
            val eps = leaves.sortedWith(compareBy({ it.int("parentIndex") ?: Int.MAX_VALUE }, { it.int("index") ?: Int.MAX_VALUE }))
                .mapNotNull { ep ->
                    val ek = ep.str("ratingKey") ?: return@mapNotNull null
                    newEpisode("plex|$ek", {
                        name = ep.str("title")
                        season = ep.int("parentIndex")
                        episode = ep.int("index")
                        posterUrl = img(ep.str("thumb"))
                        description = ep.str("summary")
                    }, false)
                }
            newTvSeriesLoadResponse(meta.str("title") ?: "Série", url, TvType.TvSeries, eps) {
                posterUrl = img(meta.str("thumb"))
                backgroundPosterUrl = img(meta.str("art"))
                plot = meta.str("summary")
                year = meta.str("year")?.toIntOrNull()
                tags = meta.get("Genre").arr().mapNotNull { it.str("tag") }
                score = meta.dbl("rating")?.takeIf { it > 0 }?.let { Score.from10(it) }
            }
        }
    }

    suspend fun skipSegments(ratingKey: String): List<SkipSegment> = runCatching {
        val meta = getJson("/library/metadata/$ratingKey?includeMarkers=1").get("MediaContainer")?.get("Metadata").arr().firstOrNull()
        val mNode = meta?.get("Markers")
        val markers = if (mNode?.isArray == true) mNode.arr() else mNode?.get("Marker").arr()
        markers.mapNotNull { m ->
            val kind = when (m.str("type")) {
                "intro" -> "op"
                "credits" -> "ed"
                else -> return@mapNotNull null
            }
            val s = m.dbl("startTimeOffset")?.div(1000.0) ?: return@mapNotNull null
            val e = m.dbl("endTimeOffset")?.div(1000.0) ?: return@mapNotNull null
            if (s < 0 || e <= s) null else SkipSegment(kind, s, e)
        }.sortedBy { it.start }
    }.getOrDefault(emptyList())

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val rk = data.substringAfter('|')
        val meta = getJson("/library/metadata/$rk").get("MediaContainer")?.get("Metadata").arr().firstOrNull() ?: return false
        var emitted = false
        for (media in meta.get("Media").arr()) {
            val q = when (media.str("videoResolution")?.lowercase()) {
                "4k", "2160" -> 2160; "1440" -> 1440; "1080" -> 1080; "720" -> 720; "480" -> 480; else -> 1080
            }
            val part = media.get("Part").arr().firstOrNull() ?: continue
            val key = part.str("key") ?: continue
            val streams = part.get("Stream").arr()
            val tags = buildList {
                add(if (q >= 2160) "4K" else "${q}p")
                val v = streams.firstOrNull { it.str("streamType") == "1" }
                if (v?.path("DOVIPresent")?.asBoolean(false) == true) add("Dolby Vision")
                else if ((v?.str("displayTitle") ?: "").contains("hdr", true)) add("HDR")
                val langs = streams.filter { it.str("streamType") == "2" }.mapNotNull { it.str("languageCode")?.lowercase() }
                if (langs.any { it.startsWith("fr") }) add(if (langs.size > 1) "MULTI VF" else "VF")
                val sz = part.str("size")?.toLongOrNull() ?: 0L
                if (sz > 0L) add(String.format(Locale.US, "%.1f Go", sz / (1024.0 * 1024.0 * 1024.0)))
            }
            callback(newExtractorLink(name, "Plex · Direct Play · ${tags.joinToString(" · ")}", authUrl(key), ExtractorLinkType.VIDEO) { quality = q })
            emitted = true
            streams.filter { it.str("streamType") == "3" }.forEach { st ->
                val sk = st.str("key") ?: return@forEach
                subtitleCallback(newSubtitleFile(st.str("displayTitle") ?: st.str("language") ?: "FR", authUrl(sk)))
            }
        }
        if (emitted) {
            val hls = "/video/:/transcode/universal/start.m3u8?path=${URLEncoder.encode("/library/metadata/$rk", "UTF-8")}&protocol=hls&directPlay=0&directStream=1&X-Plex-Client-Identifier=${URLEncoder.encode(account.clientId, "UTF-8")}"
            callback(newExtractorLink(name, "Plex · HLS Transcode · 1080p", authUrl(hls), ExtractorLinkType.M3U8) { quality = 1080 })
        }
        return emitted
    }

    suspend fun findLinksFor(title: String, year: Int?, isSeries: Boolean, season: Int?, episode: Int?, subCb: (SubtitleFile) -> Unit, cb: (ExtractorLink) -> Unit): Boolean {
        val wanted = normTitle(title)
        val enc = URLEncoder.encode(TvEnrichment.cleanTitle(title), "UTF-8")
        val hits = runCatching { getJson("/search?query=$enc").get("MediaContainer")?.get("Metadata").arr() }.getOrDefault(emptyList())
        val matched = hits.firstOrNull { n ->
            n.str("type") == (if (isSeries) "show" else "movie") &&
                normTitle(n.str("title").orEmpty()) == wanted &&
                (year == null || n.str("year")?.toIntOrNull()?.let { abs(it - year) <= 1 } != false)
        } ?: return false
        val rk = matched.str("ratingKey") ?: return false
        if (!isSeries) return loadLinks("plex|$rk", false, subCb, cb)
        if (season == null || episode == null) return false
        val leaves = runCatching { getJson("/library/metadata/$rk/allLeaves").get("MediaContainer")?.get("Metadata").arr() }.getOrDefault(emptyList())
        val epKey = leaves.firstOrNull { it.int("parentIndex") == season && it.int("index") == episode }?.str("ratingKey") ?: return false
        return loadLinks("plex|$epKey", false, subCb, cb)
    }
}

/** Jellyfin/Emby client: LAN UDP discovery (port 7359), Quick Connect, and user/pass auth. */
object TvJellyfinClient {
    data class Auth(val token: String, val userId: String, val userName: String, val serverName: String)
    data class DiscoveredServer(val name: String, val address: String)
    data class QuickConnectSession(val code: String, val secret: String)

    private fun hdr(clientId: String) = "MediaBrowser Client=\"MonCloudi TV\", Device=\"Android TV\", DeviceId=\"$clientId\", Version=\"4.6.0\""

    suspend fun discoverLanServers(timeoutMs: Int = 1_500): List<DiscoveredServer> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredServer>()
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 400
                listOf("Who is JellyfinServer?", "who is EmbyServer?").forEach { probe ->
                    val payload = probe.toByteArray()
                    runCatching { sock.send(DatagramPacket(payload, payload.size, InetAddress.getByName("255.255.255.255"), 7359)) }
                }
                val end = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val node = tvMapper.readTree(String(pkt.data, 0, pkt.length))
                        val addr = node.str("Address")?.trimEnd('/') ?: continue
                        found[addr] = DiscoveredServer(node.str("Name") ?: addr, addr)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        found.values.toList()
    }

    suspend fun serverName(serverUrl: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val r = app.get("${serverUrl.trim().trimEnd('/')}/System/Info/Public", timeout = 8)
            if (r.code in 200..299) tvMapper.readTree(r.text).str("ServerName") else null
        }.getOrNull()
    }

    suspend fun quickConnectInitiate(serverUrl: String, clientId: String): QuickConnectSession = withContext(Dispatchers.IO) {
        val srv = serverUrl.trim().trimEnd('/')
        val r = app.post("$srv/QuickConnect/Initiate", requestBody = "{}".toRequestBody("application/json".toMediaType()), headers = mapOf("Authorization" to hdr(clientId)), timeout = 12)
        if (r.code !in 200..299) error("Quick Connect indisponible (HTTP ${r.code})")
        val root = tvMapper.readTree(r.text)
        QuickConnectSession(root.str("Code") ?: error("Code absent"), root.str("Secret") ?: error("Secret absent"))
    }

    suspend fun pollQuickConnect(serverUrl: String, clientId: String, secret: String): Auth? = withContext(Dispatchers.IO) {
        val srv = serverUrl.trim().trimEnd('/')
        val check = runCatching {
            app.get("$srv/QuickConnect/Connect?secret=${URLEncoder.encode(secret, "UTF-8")}", headers = mapOf("Authorization" to hdr(clientId)), timeout = 8, cacheTime = 0)
        }.getOrNull() ?: return@withContext null
        if (check.code !in 200..299 || !tvMapper.readTree(check.text).path("Authenticated").asBoolean(false)) return@withContext null
        val body = tvMapper.writeValueAsString(mapOf("Secret" to secret)).toRequestBody("application/json".toMediaType())
        val authRes = app.post("$srv/Users/AuthenticateWithQuickConnect", requestBody = body, headers = mapOf("Authorization" to hdr(clientId)), timeout = 12)
        if (authRes.code !in 200..299) error("HTTP ${authRes.code}")
        val root = tvMapper.readTree(authRes.text)
        Auth(
            token = root.str("AccessToken") ?: error("Token absent"),
            userId = root.get("User").str("Id") ?: error("UserId absent"),
            userName = root.get("User").str("Name") ?: "",
            serverName = serverName(srv) ?: "Jellyfin",
        )
    }

    suspend fun authenticate(serverUrl: String, clientId: String, user: String, pass: String): Auth = withContext(Dispatchers.IO) {
        val srv = serverUrl.trim().trimEnd('/')
        val body = tvMapper.writeValueAsString(mapOf("Username" to user, "Pw" to pass)).toRequestBody("application/json".toMediaType())
        val authHdr = hdr(clientId)
        val r = app.post(
            "$srv/Users/AuthenticateByName",
            requestBody = body,
            headers = mapOf("Authorization" to authHdr, "X-Emby-Authorization" to authHdr),
            timeout = 15,
        )
        if (r.code == 401) error("Identifiant ou mot de passe incorrect")
        if (r.code !in 200..299) error("HTTP ${r.code}")
        val root = tvMapper.readTree(r.text)
        Auth(
            token = root.str("AccessToken") ?: error("Token absent"),
            userId = root.get("User").str("Id") ?: error("UserId absent"),
            userName = root.get("User").str("Name") ?: user,
            serverName = serverName(srv) ?: "Jellyfin",
        )
    }
}

/** Native Jellyfin / Emby provider for Android TV. */
class TvJellyfinProvider(val account: MediaServerAccount) : MainAPI() {
    private val isEmby = account.kind == com.moncloudi.tv.core.MediaServerKind.EMBY
    private val brand = if (isEmby) "Emby" else "Jellyfin"
    override var name = "$brand · ${account.name}"
    override var mainUrl = account.serverUrl.trimEnd('/')
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val scheme = if (isEmby) "emby://${account.id}" else "jellyfin://${account.id}"
    private val server = account.serverUrl.trimEnd('/')
    private val uid = account.userId
    private val authHeaderValue = "MediaBrowser Client=\"MonCloudi TV\", Device=\"Android TV\", DeviceId=\"${account.clientId}\", Version=\"5.0.0\", Token=\"${account.accessToken}\""
    private val headers = mapOf(
        "Authorization" to authHeaderValue,
        "X-Emby-Authorization" to authHeaderValue,
        "X-Emby-Token" to account.accessToken,
    )

    private fun img(id: String, type: String = "Primary") = "$server/Items/$id/Images/$type?api_key=${account.accessToken}"
    private suspend fun apiGet(path: String): JsonNode {
        val r = app.get("$server/$path", headers = headers, timeout = 20, cacheTime = 0)
        if (r.code !in 200..299) error("Jellyfin HTTP ${r.code}")
        return tvMapper.readTree(r.text)
    }

    @Volatile private var cachedPages: List<MainPageData>? = null
    private val mutex = Mutex()

    suspend fun prepare() = mutex.withLock {
        if (cachedPages != null) return@withLock
        runCatching {
            val views = apiGet("Users/$uid/Views").get("Items").arr()
            cachedPages = buildList {
                add(MainPageData("Reprise", "resume", true))
                views.forEach { v ->
                    val id = v.str("Id") ?: return@forEach
                    val title = v.str("Name") ?: return@forEach
                    add(MainPageData(title, "view:$id", false))
                }
            }
        }
    }

    override val mainPage: List<MainPageData>
        get() = cachedPages ?: listOf(MainPageData("Reprise", "resume", true))

    private fun JsonNode.toSearch(fromResume: Boolean = false): SearchResponse? {
        val id = str("Id") ?: return null
        val title = str("Name") ?: return null
        val poster = if (get("ImageTags").str("Primary") != null) img(id) else null
        val year = int("ProductionYear")
        val sc = dbl("CommunityRating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        return when (str("Type")) {
            "Movie" -> newMovieSearchResponse(title, "$scheme/movie/$id", TvType.Movie, fix = false) {
                posterUrl = poster; this.year = year; score = sc
            }
            "Series" -> newTvSeriesSearchResponse(title, "$scheme/show/$id", TvType.TvSeries, fix = false) {
                posterUrl = poster; this.year = year; score = sc
            }
            "Episode" -> if (!fromResume) null else {
                val sid = str("SeriesId") ?: return null
                val sName = str("SeriesName") ?: title
                val thumb = if (get("ImageTags").str("Primary") != null) img(id) else if (str("SeriesPrimaryImageTag") != null) img(sid) else null
                newTvSeriesSearchResponse(sName, "$scheme/show/$sid", TvType.TvSeries, fix = false) {
                    posterUrl = thumb; this.year = year; score = sc
                }
            }
            else -> null
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val (items, hasNext) = when {
            request.data == "resume" -> apiGet("Users/$uid/Items/Resume?Limit=20&MediaTypes=Video").get("Items").arr()
                .mapNotNull { it.toSearch(fromResume = true) }.distinctBy { it.url } to false
            request.data.startsWith("view:") -> {
                val vid = request.data.removePrefix("view:")
                val arr = apiGet("Users/$uid/Items?ParentId=$vid&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=DateCreated&SortOrder=Descending&Limit=60&StartIndex=${(page - 1) * 60}")
                    .get("Items").arr()
                arr.mapNotNull { it.toSearch() } to (arr.size == 60)
            }
            else -> emptyList<SearchResponse>() to false
        }
        return newHomePageResponse(HomePageList(request.name, items, request.horizontalImages), hasNext = hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val enc = URLEncoder.encode(query, "UTF-8")
        return apiGet("Users/$uid/Items?searchTerm=$enc&Recursive=true&IncludeItemTypes=Movie,Series&Limit=80")
            .get("Items").arr().mapNotNull { it.toSearch() }
    }

    override suspend fun load(url: String): LoadResponse? {
        val path = url.removePrefix("$scheme/")
        val kind = path.substringBefore('/')
        val id = path.substringAfter('/')
        val item = apiGet("Users/$uid/Items/$id")
        val title = item.str("Name") ?: id
        val poster = if (item.get("ImageTags").str("Primary") != null) img(id) else null
        val bg = if (item.get("BackdropImageTags").arr().isNotEmpty()) img(id, "Backdrop") else null
        val plot = item.str("Overview")
        val year = item.int("ProductionYear")
        val tags = item.get("Genres").arr().map { it.asText() }.filter { it.isNotBlank() }
        val rating = item.dbl("CommunityRating")?.takeIf { it > 0 }?.let { Score.from10(it) }
        val runtime = item.str("RunTimeTicks")?.toLongOrNull()?.div(600_000_000L)?.toInt()

        return if (kind == "movie") {
            newMovieLoadResponse(title, url, TvType.Movie, "jf|$id") {
                posterUrl = poster; backgroundPosterUrl = bg; this.plot = plot; this.year = year; duration = runtime; this.tags = tags; score = rating
            }
        } else {
            val eps = apiGet("Shows/$id/Episodes?userId=$uid").get("Items").arr()
                .sortedWith(compareBy({ it.int("ParentIndexNumber") ?: Int.MAX_VALUE }, { it.int("IndexNumber") ?: Int.MAX_VALUE }))
                .mapNotNull { ep ->
                    val eid = ep.str("Id") ?: return@mapNotNull null
                    newEpisode("jf|$eid", {
                        name = ep.str("Name")
                        season = ep.int("ParentIndexNumber")
                        episode = ep.int("IndexNumber")
                        posterUrl = if (ep.get("ImageTags").str("Primary") != null) img(eid) else null
                        description = ep.str("Overview")
                    }, false)
                }
            newTvSeriesLoadResponse(title, url, TvType.TvSeries, eps) {
                posterUrl = poster; backgroundPosterUrl = bg; this.plot = plot; this.year = year; this.tags = tags; score = rating
            }
        }
    }

    suspend fun skipSegments(itemId: String): List<SkipSegment> {
        runCatching {
            val native = apiGet("MediaSegments/$itemId").get("Items").arr().mapNotNull { seg ->
                val kind = when (seg.str("Type")?.lowercase()) {
                    "intro" -> "op"; "outro", "credits" -> "ed"; "recap" -> "recap"; else -> return@mapNotNull null
                }
                val s = seg.path("StartTicks").asLong(-1L).takeIf { it >= 0 }?.div(10_000_000.0) ?: return@mapNotNull null
                val e = seg.path("EndTicks").asLong(-1L).takeIf { it > 0 }?.div(10_000_000.0) ?: return@mapNotNull null
                if (e <= s) null else SkipSegment(kind, s, e)
            }.sortedBy { it.start }
            if (native.isNotEmpty()) return native
        }
        return runCatching {
            val node = apiGet("Episode/$itemId/IntroTimestamps")
            buildList {
                val iS = node.path("IntroStart").asDouble(-1.0); val iE = node.path("IntroEnd").asDouble(-1.0)
                if (iS >= 0 && iE > iS) add(SkipSegment("op", iS, iE))
                val oS = node.path("OutroStart").asDouble(-1.0); val oE = node.path("OutroEnd").asDouble(-1.0)
                if (oS >= 0 && oE > oS) add(SkipSegment("ed", oS, oE))
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val itemId = data.removePrefix("jf|")
        val sources = runCatching { apiGet("Users/$uid/Items/$itemId").get("MediaSources").arr() }.getOrDefault(emptyList())
        if (sources.isEmpty()) {
            callback(newExtractorLink(name, "$brand · Direct Play", "$server/Videos/$itemId/stream?static=true&MediaSourceId=$itemId&api_key=${account.accessToken}", ExtractorLinkType.VIDEO) { quality = 1080 })
            callback(newExtractorLink(name, "$brand · HLS", "$server/Videos/$itemId/master.m3u8?MediaSourceId=$itemId&VideoCodec=h264&AudioCodec=aac&api_key=${account.accessToken}", ExtractorLinkType.M3U8) { quality = 1080 })
            return true
        }
        for (src in sources) {
            val msId = src.str("Id") ?: itemId
            val streams = src.get("MediaStreams").arr()
            val v = streams.firstOrNull { it.str("Type") == "Video" }
            val h = v?.int("Height") ?: 1080
            val q = when { h >= 2000 -> 2160; h >= 1400 -> 1440; h >= 1000 -> 1080; h >= 700 -> 720; else -> 480 }
            val tags = buildList {
                add(if (q >= 2160) "4K" else "${q}p")
                val vr = listOfNotNull(v?.str("VideoRangeType"), v?.str("VideoRange")).joinToString(" ").lowercase()
                if ("dovi" in vr || "dolby" in vr) add("Dolby Vision") else if ("hdr" in vr) add("HDR")
                val langs = streams.filter { it.str("Type") == "Audio" }.mapNotNull { it.str("Language")?.lowercase() }
                if (langs.any { it.startsWith("fr") }) add(if (langs.size > 1) "MULTI VF" else "VF")
                val sz = src.path("Size").asLong(0L)
                if (sz > 0L) add(String.format(Locale.US, "%.1f Go", sz / (1024.0 * 1024.0 * 1024.0)))
            }
            callback(newExtractorLink(name, "$brand · Direct Play · ${tags.joinToString(" · ")}", "$server/Videos/$itemId/stream?static=true&MediaSourceId=$msId&api_key=${account.accessToken}", ExtractorLinkType.VIDEO) { quality = q })
            callback(newExtractorLink(name, "$brand · HLS · 1080p", "$server/Videos/$itemId/master.m3u8?MediaSourceId=$msId&VideoCodec=h264&AudioCodec=aac&api_key=${account.accessToken}", ExtractorLinkType.M3U8) { quality = minOf(q, 1080) })
            streams.filter { it.str("Type") == "Subtitle" }.forEach { st ->
                val idx = st.int("Index") ?: return@forEach
                val codec = (st.str("Codec") ?: "srt").lowercase()
                if (codec in setOf("pgssub", "hdmv_pgs_subtitle", "dvdsub", "vobsub") && !st.path("IsExternal").asBoolean(false)) return@forEach
                val ext = when (codec) { "webvtt", "vtt" -> "vtt"; "ass", "ssa" -> "ass"; else -> "srt" }
                subtitleCallback(newSubtitleFile(st.str("DisplayTitle") ?: st.str("Language") ?: "FR", "$server/Videos/$itemId/$msId/Subtitles/$idx/Stream.$ext?api_key=${account.accessToken}"))
            }
        }
        return true
    }

    suspend fun findLinksFor(title: String, year: Int?, isSeries: Boolean, season: Int?, episode: Int?, subCb: (SubtitleFile) -> Unit, cb: (ExtractorLink) -> Unit): Boolean {
        val clean = TvEnrichment.cleanTitle(title)
        val wanted = normTitle(clean)
        val enc = URLEncoder.encode(clean, "UTF-8")
        val hits = runCatching {
            apiGet("Users/$uid/Items?searchTerm=$enc&Recursive=true&IncludeItemTypes=${if (isSeries) "Series" else "Movie"}&Limit=15").get("Items").arr()
        }.getOrDefault(emptyList())
        val matched = hits.firstOrNull { n ->
            normTitle(n.str("Name").orEmpty()) == wanted && (year == null || n.int("ProductionYear")?.let { abs(it - year) <= 1 } != false)
        } ?: return false
        val id = matched.str("Id") ?: return false
        if (!isSeries) return loadLinks("jf|$id", false, subCb, cb)
        if (season == null || episode == null) return false
        val eps = runCatching { apiGet("Shows/$id/Episodes?userId=$uid").get("Items").arr() }.getOrDefault(emptyList())
        val epId = eps.firstOrNull { it.int("ParentIndexNumber") == season && it.int("IndexNumber") == episode }?.str("Id") ?: return false
        return loadLinks("jf|$epId", false, subCb, cb)
    }
}

/** Reports Android TV playback progress back to Plex & Jellyfin servers. */
object TvMediaServerSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jfSessions = ConcurrentHashMap<String, String>()

    fun report(api: MainAPI?, data: String, posSec: Double, durSec: Double, state: String) {
        val account = when (api) {
            is TvPlexProvider -> api.account
            is TvJellyfinProvider -> api.account
            else -> return
        }
        val itemId = data.substringAfter('|', "")
        if (itemId.isBlank() || account.accessToken.isBlank()) return
        scope.launch {
            runCatching {
                when (api) {
                    is TvPlexProvider -> {
                        val url = "${account.serverUrl.trimEnd('/')}/:/timeline?ratingKey=${URLEncoder.encode(itemId, "UTF-8")}" +
                            "&key=${URLEncoder.encode("/library/metadata/$itemId", "UTF-8")}&identifier=com.plexapp.plugins.library" +
                            "&state=$state&time=${(posSec * 1000).toLong()}&duration=${(durSec * 1000).toLong()}"
                        app.get(url, headers = mapOf("X-Plex-Token" to account.accessToken, "X-Plex-Client-Identifier" to account.clientId, "X-Plex-Product" to "MonCloudi TV"), timeout = 8)
                    }
                    is TvJellyfinProvider -> {
                        val srv = account.serverUrl.trimEnd('/')
                        val hdrs = mapOf(
                            "Authorization" to "MediaBrowser Client=\"MonCloudi TV\", Device=\"Android TV\", DeviceId=\"${account.clientId}\", Version=\"4.6.0\", Token=\"${account.accessToken}\"",
                            "Content-Type" to "application/json",
                        )
                        val ticks = (posSec * 10_000_000L).toLong()
                        val mediaType = "application/json".toMediaType()
                        if (state == "stopped") {
                            val sid = jfSessions.remove(itemId) ?: UUID.randomUUID().toString()
                            val body = tvMapper.writeValueAsString(mapOf("ItemId" to itemId, "PlaySessionId" to sid, "PositionTicks" to ticks, "IsPaused" to false))
                            app.post("$srv/Sessions/Playing/Stopped", requestBody = body.toRequestBody(mediaType), headers = hdrs, timeout = 8)
                        } else {
                            val sid = jfSessions.getOrPut(itemId) {
                                val id = UUID.randomUUID().toString()
                                val start = tvMapper.writeValueAsString(mapOf("ItemId" to itemId, "PlaySessionId" to id, "PlayMethod" to "DirectPlay"))
                                runCatching { app.post("$srv/Sessions/Playing", requestBody = start.toRequestBody(mediaType), headers = hdrs, timeout = 8) }
                                id
                            }
                            val body = tvMapper.writeValueAsString(mapOf("ItemId" to itemId, "PlaySessionId" to sid, "PositionTicks" to ticks, "IsPaused" to (state == "paused"), "PlayMethod" to "DirectPlay"))
                            app.post("$srv/Sessions/Playing/Progress", requestBody = body.toRequestBody(mediaType), headers = hdrs, timeout = 8)
                        }
                    }
                    else -> Unit
                }
            }.onFailure { TvLogger.info("Sync media server: ${it.message}") }
        }
    }
}
