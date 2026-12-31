package com.moncloudi.tv.providers

import android.util.Base64
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newLiveStreamLoadResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.IptvType
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class IptvChannel(
    val id: String,
    val name: String,
    val group: String,
    val logo: String?,
    val streamUrl: String,
    val type: TvType,
    val streamId: String? = null,
    val containerExt: String? = null,
    val epgId: String? = null,
    val tvArchive: Int = 0,
    val tvArchiveDuration: Int = 0,
    val stalkerCmd: String? = null,
    val isRadio: Boolean = false,
) {
    val supportsCatchup: Boolean get() = tvArchive > 0 && !streamId.isNullOrBlank()
}

data class EpgProgram(
    val title: String,
    val description: String? = null,
    val start: String? = null,
    val end: String? = null,
)

class IptvProvider(val account: IptvAccount) : MainAPI() {
    override var name = "IPTV · ${account.name.ifBlank { "IPTV" }}"
    override var mainUrl = account.url.trimEnd('/')
    override var lang = "fr"
    override val hasMainPage = true
    override val supportedTypes = buildSet {
        if (account.showLive) add(TvType.Live)
        if (account.showMovies) add(TvType.Movie)
        if (account.showSeries) add(TvType.TvSeries)
    }.ifEmpty { setOf(TvType.Live) }

    private val loadMutex = Mutex()
    @Volatile private var allItems: List<IptvChannel>? = null
    @Volatile private var m3uGuideUrl: String? = null
    @Volatile private var stalkerToken: String? = null

    val guide = EpgStore(account.id.ifBlank { Integer.toHexString(account.url.hashCode()) })

    private val nsfwWords = listOf("xxx", "adult", "18+", "+18", "porn", "erotic", "hentai", "for adults")

    private fun isHidden(text: String): Boolean {
        val lower = text.lowercase()
        val keywords = account.hiddenKeywordList
        if (keywords.any { it in lower }) return true
        if (!TvStore.settings.nsfw || TvStore.profile.kids) {
            if (nsfwWords.any { it in lower }) return true
        }
        return false
    }

    private fun headersMap(): Map<String, String> =
        if (account.userAgent.isNotBlank()) mapOf("User-Agent" to account.userAgent) else emptyMap()

    private fun stalkerHeaders(token: String? = stalkerToken): Map<String, String> = buildMap {
        val mac = account.macAddress.trim().uppercase().ifBlank { "00:1A:79:00:00:00" }
        val encodedMac = URLEncoder.encode(mac, "UTF-8")
        put("Cookie", "mac=$encodedMac; stb_lang=fr; timezone=Europe/Paris")
        put("User-Agent", account.userAgent.ifBlank { "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3" })
        put("X-User-Agent", "Model: MAG250; Link: WiFi")
        put("Accept", "application/json, text/plain, */*")
        if (!token.isNullOrBlank()) put("Authorization", "Bearer $token")
    }

    private fun xtreamUrl(action: String, extra: String = ""): String {
        val u = URLEncoder.encode(account.username, "UTF-8")
        val p = URLEncoder.encode(account.password, "UTF-8")
        return "$mainUrl/player_api.php?username=$u&password=$p&action=$action$extra"
    }

    private fun epgFeedUrl(): String? = when (account.type) {
        IptvType.XTREAM -> {
            val u = URLEncoder.encode(account.username, "UTF-8")
            val p = URLEncoder.encode(account.password, "UTF-8")
            "$mainUrl/xmltv.php?username=$u&password=$p"
        }
        IptvType.M3U -> m3uGuideUrl
        IptvType.STALKER -> null
    }

    fun buildCatchupUrl(ch: IptvChannel, startMs: Long, stopMs: Long): String? {
        if (account.type != IptvType.XTREAM || !ch.supportsCatchup) return null
        val sid = ch.streamId ?: return null
        val durationMin = (((stopMs - startMs) / 60_000L).toInt()).coerceIn(5, 360)
        return buildXtreamCatchupUrl(
            baseUrl = mainUrl,
            username = account.username,
            password = account.password,
            streamId = sid,
            startMs = startMs,
            durationMinutes = durationMin,
            ext = "ts",
        )
    }

    suspend fun ensureLoaded(): List<IptvChannel> {
        allItems?.let { return it }
        return loadMutex.withLock {
            allItems?.let { return@withLock it }
            val items = withContext(Dispatchers.IO) {
                when (account.type) {
                    IptvType.XTREAM -> loadXtream()
                    IptvType.M3U -> loadM3u()
                    IptvType.STALKER -> loadStalker()
                }
            }
            allItems = items
            TvLogger.info("IPTV ${account.name} : ${items.size} éléments chargés")
            items
        }
    }

    suspend fun liveChannels(): List<IptvChannel> =
        ensureLoaded().filter { it.type == TvType.Live && !isHidden("${it.group} ${it.name}") }

    /** Full XMLTV guide map keyed by lowercase channel epgId (matches Desktop `IptvProvider.loadGuide()`). */
    suspend fun loadGuide(): Map<String, List<TvProgramme>> {
        ensureLoaded()
        return guide.ensure(epgFeedUrl(), headersMap())
    }

    fun programmesFor(channel: IptvChannel, map: Map<String, List<TvProgramme>>): List<TvProgramme> {
        channel.epgId?.lowercase()?.let { id -> map[id]?.let { return it } }
        return map[channel.name.lowercase()] ?: emptyList()
    }

    suspend fun shortEpg(streamId: String): List<EpgProgram> = withContext(Dispatchers.IO) {
        if (account.type != IptvType.XTREAM) return@withContext emptyList()
        runCatching {
            val res = app.get(xtreamUrl("get_short_epg", "&stream_id=$streamId&limit=2"), headers = headersMap(), timeout = 10)
            if (res.code !in 200..299) return@withContext emptyList()
            tvMapper.readTree(res.text).path("epg_listings").mapNotNull { n ->
                val title = decodeB64(n.path("title").asText()).ifBlank { return@mapNotNull null }
                val desc = decodeB64(n.path("description").asText()).takeIf { it.isNotBlank() }
                EpgProgram(
                    title = title,
                    description = desc,
                    start = n.path("start").asText().takeIf { it.isNotBlank() },
                    end = n.path("end").asText().takeIf { it.isNotBlank() },
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeB64(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8).trim() }
            .getOrElse { raw.trim() }
    }

    private suspend fun fetchJson(url: String, customHeaders: Map<String, String> = headersMap()): JsonNode? = runCatching {
        val res = app.get(url, headers = customHeaders, timeout = 30)
        if (res.code !in 200..299) return null
        tvMapper.readTree(res.text)
    }.getOrNull()

    private suspend fun ensureStalkerToken(): String {
        stalkerToken?.takeIf { it.isNotBlank() }?.let { return it }
        val portal = normalizeStalkerPortalUrl(account.url)
        val hsResp = app.get("$portal?type=stb&action=handshake&token=&JsHttpRequest=1-xml", headers = stalkerHeaders(null), timeout = 20)
        val tok = parseStalkerHandshake(hsResp.text) ?: error("Stalker handshake refusé (vérifiez URL et MAC)")
        stalkerToken = tok
        // Profile registration activates the STB session on Ministra/Stalker servers
        runCatching {
            val macEnc = URLEncoder.encode(account.macAddress.trim().uppercase(), "UTF-8")
            app.get(
                "$portal?type=stb&action=get_profile&hd=1&stb_type=MAG250&sn=0000000000000&device_id=$macEnc&JsHttpRequest=1-xml",
                headers = stalkerHeaders(tok),
                timeout = 15,
            )
        }
        return tok
    }

    private suspend fun loadStalker(): List<IptvChannel> {
        val portal = normalizeStalkerPortalUrl(account.url)
        val tok = ensureStalkerToken()
        val hdrs = stalkerHeaders(tok)
        val genresText = runCatching {
            app.get("$portal?type=itv&action=get_genres&JsHttpRequest=1-xml", headers = hdrs, timeout = 20).text
        }.getOrDefault("")
        val genres = parseStalkerGenres(genresText)
        val chResp = app.get("$portal?type=itv&action=get_all_channels&JsHttpRequest=1-xml", headers = hdrs, timeout = 35)
        if (chResp.code !in 200..299) return emptyList()
        val baseOrigin = portal.substringBefore("/portal.php").substringBefore("/server/load.php").trimEnd('/')
        return parseStalkerChannels(chResp.text, genres, baseOrigin)
    }

    private suspend fun resolveStalkerLink(cmd: String): String? {
        val direct = cleanStalkerCmd(cmd)
        if (direct.startsWith("http", ignoreCase = true) && !cmd.contains("localhost", true) && !cmd.contains("127.0.0.1")) {
            // Try create_link first (required by tokenized portals), fall back to direct URL
            val portal = normalizeStalkerPortalUrl(account.url)
            val tok = runCatching { ensureStalkerToken() }.getOrNull()
            if (tok != null) {
                val encCmd = URLEncoder.encode(cmd, "UTF-8")
                val res = runCatching {
                    app.get("$portal?type=itv&action=create_link&cmd=$encCmd&series=&forced_storage=0&disable_ad=0&JsHttpRequest=1-xml", headers = stalkerHeaders(tok), timeout = 15)
                }.getOrNull()
                val created = res?.text?.let(::parseStalkerCreateLink)
                if (!created.isNullOrBlank()) return created
            }
            return direct
        }
        val portal = normalizeStalkerPortalUrl(account.url)
        val tok = ensureStalkerToken()
        val encCmd = URLEncoder.encode(cmd, "UTF-8")
        val res = app.get("$portal?type=itv&action=create_link&cmd=$encCmd&series=&forced_storage=0&disable_ad=0&JsHttpRequest=1-xml", headers = stalkerHeaders(tok), timeout = 15)
        return parseStalkerCreateLink(res.text)
    }

    private suspend fun loadXtream(): List<IptvChannel> {
        val result = mutableListOf<IptvChannel>()
        val u = URLEncoder.encode(account.username, "UTF-8")
        val p = URLEncoder.encode(account.password, "UTF-8")

        if (account.showLive) {
            val cats = fetchJson(xtreamUrl("get_live_categories"))?.associate {
                it.path("category_id").asText() to it.path("category_name").asText("TV en direct")
            }.orEmpty()
            fetchJson(xtreamUrl("get_live_streams"))?.forEach { n ->
                val id = n.path("stream_id").asText().takeIf { it.isNotBlank() } ?: return@forEach
                val title = n.path("name").asText().takeIf { it.isNotBlank() } ?: return@forEach
                val group = cats[n.path("category_id").asText()] ?: "TV en direct"
                val logo = n.path("stream_icon").asText().takeIf { it.startsWith("http") }
                val epgId = n.path("epg_channel_id").asText().takeIf { it.isNotBlank() }
                val archive = n.path("tv_archive").asInt(0)
                val archiveDur = n.path("tv_archive_duration").asInt(0)
                val streamType = n.path("stream_type").asText("").lowercase()
                val radio = streamType.contains("radio") || isRadioChannel(title, group)
                result += IptvChannel(
                    id = "live:$id",
                    name = title,
                    group = group,
                    logo = logo,
                    streamUrl = "$mainUrl/live/$u/$p/$id.m3u8",
                    type = TvType.Live,
                    streamId = id,
                    epgId = epgId,
                    tvArchive = archive,
                    tvArchiveDuration = archiveDur,
                    isRadio = radio,
                )
            }
        }

        if (account.showMovies) {
            val cats = fetchJson(xtreamUrl("get_vod_categories"))?.associate {
                it.path("category_id").asText() to it.path("category_name").asText("Films")
            }.orEmpty()
            fetchJson(xtreamUrl("get_vod_streams"))?.forEach { n ->
                val id = n.path("stream_id").asText().takeIf { it.isNotBlank() } ?: return@forEach
                val title = n.path("name").asText().takeIf { it.isNotBlank() } ?: return@forEach
                val ext = n.path("container_extension").asText("mp4").ifBlank { "mp4" }
                val group = cats[n.path("category_id").asText()] ?: "Films"
                val logo = n.path("stream_icon").asText().takeIf { it.startsWith("http") }
                result += IptvChannel(
                    id = "movie:$id",
                    name = title,
                    group = group,
                    logo = logo,
                    streamUrl = "$mainUrl/movie/$u/$p/$id.$ext",
                    type = TvType.Movie,
                    streamId = id,
                    containerExt = ext,
                )
            }
        }

        if (account.showSeries) {
            val cats = fetchJson(xtreamUrl("get_series_categories"))?.associate {
                it.path("category_id").asText() to it.path("category_name").asText("Séries")
            }.orEmpty()
            fetchJson(xtreamUrl("get_series"))?.forEach { n ->
                val id = n.path("series_id").asText().takeIf { it.isNotBlank() } ?: return@forEach
                val title = n.path("name").asText().takeIf { it.isNotBlank() } ?: return@forEach
                val group = cats[n.path("category_id").asText()] ?: "Séries"
                val logo = n.path("cover").asText().takeIf { it.startsWith("http") }
                result += IptvChannel(
                    id = "series:$id",
                    name = title,
                    group = group,
                    logo = logo,
                    streamUrl = "xtream-series:$id",
                    type = TvType.TvSeries,
                    streamId = id,
                )
            }
        }
        return result
    }

    private suspend fun loadM3u(): List<IptvChannel> {
        val result = mutableListOf<IptvChannel>()
        val res = app.get(account.url, headers = headersMap(), timeout = 45)
        if (res.code !in 200..299) return emptyList()
        val logoRx = Regex("""tvg-logo="([^"]+)"""")
        val groupRx = Regex("""group-title="([^"]+)"""")
        val idRx = Regex("""tvg-id="([^"]+)"""")
        val radioRx = Regex("""radio="true"""", RegexOption.IGNORE_CASE)
        val epgHeaderRx = Regex("""(?:url-tvg|x-tvg-url)="([^"]+)"""")
        var curName = ""
        var curGroup = "TV en direct"
        var curLogo: String? = null
        var curEpgId: String? = null
        var curRadio = false
        var idx = 0
        BufferedReader(InputStreamReader(res.body.byteStream(), Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine()?.trim() ?: break
                if (line.startsWith("#EXTM3U")) {
                    m3uGuideUrl = epgHeaderRx.find(line)?.groupValues?.getOrNull(1)?.split(',')?.firstOrNull()?.trim()?.takeIf { it.startsWith("http") }
                } else if (line.startsWith("#EXTINF")) {
                    curLogo = logoRx.find(line)?.groupValues?.getOrNull(1)?.takeIf { it.startsWith("http") }
                    curGroup = groupRx.find(line)?.groupValues?.getOrNull(1)?.ifBlank { "TV en direct" } ?: "TV en direct"
                    curEpgId = idRx.find(line)?.groupValues?.getOrNull(1)?.ifBlank { null }
                    curName = line.substringAfterLast(",", "").trim()
                    curRadio = radioRx.containsMatchIn(line) || isRadioChannel(curName, curGroup)
                } else if (line.startsWith("http")) {
                    val tvType = when {
                        line.contains("/movie/", true) -> TvType.Movie
                        line.contains("/series/", true) -> TvType.TvSeries
                        else -> TvType.Live
                    }
                    if ((tvType == TvType.Live && account.showLive) ||
                        (tvType == TvType.Movie && account.showMovies) ||
                        (tvType == TvType.TvSeries && account.showSeries)
                    ) {
                        result += IptvChannel(
                            id = "m3u:${idx++}",
                            name = curName.ifBlank { "Chaîne $idx" },
                            group = curGroup,
                            logo = curLogo,
                            streamUrl = line,
                            type = tvType,
                            epgId = curEpgId,
                            isRadio = curRadio,
                        )
                    }
                    curName = ""
                    curEpgId = null
                    curRadio = false
                }
            }
        }
        return result
    }

    private fun toSearchResponse(ch: IptvChannel): SearchResponse {
        val itemUrl = "iptv://${account.id}/${ch.id}"
        return when (ch.type) {
            TvType.Live -> newLiveSearchResponse(ch.name, itemUrl, TvType.Live) { posterUrl = ch.logo }
            TvType.TvSeries -> newTvSeriesSearchResponse(ch.name, itemUrl, TvType.TvSeries) { posterUrl = ch.logo }
            else -> newMovieSearchResponse(ch.name, itemUrl, TvType.Movie) { posterUrl = ch.logo }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val visible = ensureLoaded().filterNot { isHidden("${it.group} ${it.name}") }
        val lists = visible.groupBy { it.group }.entries
            .take(16)
            .map { (group, channels) ->
                HomePageList(group, channels.take(30).map(::toSearchResponse), channels.all { it.type == TvType.Live })
            }
        return newHomePageResponse(lists, false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return ensureLoaded()
            .asSequence()
            .filterNot { isHidden("${it.group} ${it.name}") }
            .filter { it.name.lowercase().contains(q) || it.group.lowercase().contains(q) }
            .take(60)
            .map(::toSearchResponse)
            .toList()
    }

    override suspend fun load(url: String): LoadResponse? {
        val id = url.removePrefix("iptv://${account.id}/")
        val ch = ensureLoaded().firstOrNull { it.id == id } ?: return null
        return when (ch.type) {
            TvType.Live -> {
                val nowProg = guide.currentProgramme(ch.epgId ?: ch.name)
                val nowText = nowProg?.let { "En cours : ${it.title}" + (it.description?.let { d -> "\n$d" } ?: "") }
                    ?: ch.streamId?.let { shortEpg(it).firstOrNull() }?.let { "En cours : ${it.title}" + (it.description?.let { d -> "\n$d" } ?: "") }
                newLiveStreamLoadResponse(ch.name, url, ch.streamUrl) {
                    posterUrl = ch.logo
                    backgroundPosterUrl = ch.logo
                    plot = nowText
                }
            }
            TvType.TvSeries -> if (account.type == IptvType.M3U) loadM3uEntryAsMovie(ch, url) else loadXtreamSeries(ch, url)
            else -> newMovieLoadResponse(ch.name, url, TvType.Movie, ch.streamUrl) {
                posterUrl = ch.logo
                backgroundPosterUrl = ch.logo
            }
        }
    }

    private suspend fun loadM3uEntryAsMovie(ch: IptvChannel, url: String): LoadResponse {
        val epMatch = Regex("""[Ss](\d{1,2})\s*[Ee](\d{1,3})""").find(ch.name)
        val epLabel = epMatch?.let { "S${it.groupValues[1].toInt()}·E${it.groupValues[2].toInt()}" }
        return newMovieLoadResponse(ch.name, url, TvType.Movie, ch.streamUrl) {
            posterUrl = ch.logo
            backgroundPosterUrl = ch.logo
            if (epLabel != null) plot = "Épisode $epLabel"
        }
    }

    private suspend fun loadXtreamSeries(ch: IptvChannel, url: String): LoadResponse {
        val sid = ch.streamId ?: return newTvSeriesLoadResponse(ch.name, url, TvType.TvSeries, emptyList())
        val root = fetchJson(xtreamUrl("get_series_info", "&series_id=$sid"))
        val info = root?.path("info")
        val u = URLEncoder.encode(account.username, "UTF-8")
        val p = URLEncoder.encode(account.password, "UTF-8")
        val episodesNode = root?.path("episodes")
        val episodes = mutableListOf<Episode>()

        fun parseEpisodeArray(arr: JsonNode, defaultSeason: Int) {
            for (ep in arr) {
                val epId = ep.path("id").asText().takeIf { it.isNotBlank() } ?: continue
                val ext = ep.path("container_extension").asText("mp4").ifBlank { "mp4" }
                val seasonNum = ep.path("season").asInt(defaultSeason).takeIf { it > 0 } ?: defaultSeason
                val epNum = ep.path("episode_num").asInt(0).takeIf { it > 0 }
                episodes += newEpisode("$mainUrl/series/$u/$p/$epId.$ext") {
                    this.name = ep.path("title").asText().takeIf { it.isNotBlank() }
                    this.season = seasonNum
                    this.episode = epNum
                    this.posterUrl = ep.path("info").path("movie_image").asText().takeIf { it.startsWith("http") }
                    this.description = ep.path("info").path("plot").asText().takeIf { it.isNotBlank() }
                }
            }
        }

        if (episodesNode != null) {
            if (episodesNode.isObject) {
                episodesNode.fields().forEach { (seasonKey, arr) ->
                    if (arr.isArray) parseEpisodeArray(arr, seasonKey.toIntOrNull() ?: 1)
                }
            } else if (episodesNode.isArray) {
                episodesNode.forEachIndexed { idx, arr ->
                    if (arr.isArray) parseEpisodeArray(arr, idx + 1)
                }
            }
        }

        val backdrop = info?.path("backdrop_path")?.let { b ->
            when {
                b.isArray -> b.firstOrNull()?.asText()?.takeIf { it.startsWith("http") }
                b.isTextual -> b.asText().takeIf { it.startsWith("http") }
                else -> null
            }
        }
        return newTvSeriesLoadResponse(
            ch.name,
            url,
            TvType.TvSeries,
            episodes.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 })),
        ) {
            posterUrl = info?.path("cover")?.asText()?.takeIf { it.startsWith("http") } ?: ch.logo
            backgroundPosterUrl = backdrop ?: posterUrl
            plot = info?.path("plot")?.asText()?.takeIf { it.isNotBlank() }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val resolvedData = if (data.startsWith("stalker-cmd:")) {
            val cmd = data.removePrefix("stalker-cmd:")
            runCatching { resolveStalkerLink(cmd) }.getOrNull() ?: return false
        } else {
            data
        }
        if (!resolvedData.startsWith("http")) return false
        val linkType = when {
            resolvedData.contains(".m3u8", ignoreCase = true) -> ExtractorLinkType.M3U8
            resolvedData.contains(".mpd", ignoreCase = true) -> ExtractorLinkType.DASH
            else -> ExtractorLinkType.VIDEO
        }
        val hdrs = if (account.type == IptvType.STALKER) stalkerHeaders() else headersMap()
        callback(
            newExtractorLink(name, "$name · Direct", resolvedData, linkType) {
                this.headers = hdrs
            },
        )
        if (account.type == IptvType.XTREAM && resolvedData.endsWith(".m3u8")) {
            val tsUrl = resolvedData.removeSuffix(".m3u8") + ".ts"
            callback(
                newExtractorLink(name, "$name · MPEG-TS", tsUrl, ExtractorLinkType.VIDEO) {
                    this.headers = hdrs
                },
            )
        }
        return true
    }

    companion object {
        private val catchupFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")

        fun isRadioChannel(name: String, group: String): Boolean {
            val hay = "$name $group".lowercase()
            return "radio" in hay || "fm " in hay || " fm" in hay || "webradio" in hay
        }

        /** Standard Xtream Codes timeshift / catch-up URL builder (unit tested). */
        fun buildXtreamCatchupUrl(
            baseUrl: String,
            username: String,
            password: String,
            streamId: String,
            startMs: Long,
            durationMinutes: Int,
            ext: String = "ts",
            zoneId: ZoneId = ZoneId.of("UTC"),
        ): String {
            val base = baseUrl.trim().trimEnd('/')
            val u = URLEncoder.encode(username, "UTF-8")
            val p = URLEncoder.encode(password, "UTF-8")
            val startStr = Instant.ofEpochMilli(startMs).atZone(zoneId).format(catchupFmt)
            val dur = durationMinutes.coerceAtLeast(1)
            return "$base/timeshift/$u/$p/$dur/$startStr/$streamId.$ext"
        }

        /** Normalizes a Stalker / Ministra portal URL to its `portal.php` or `server/load.php` endpoint. */
        fun normalizeStalkerPortalUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            return when {
                trimmed.endsWith(".php", ignoreCase = true) -> trimmed
                trimmed.endsWith("/c", ignoreCase = true) -> "${trimmed.dropLast(2)}/portal.php"
                trimmed.contains("/stalker_portal", ignoreCase = true) -> "$trimmed/server/load.php"
                else -> "$trimmed/portal.php"
            }
        }

        fun parseStalkerHandshake(json: String): String? = runCatching {
            tvMapper.readTree(json).path("js").path("token").asText().trim().takeIf { it.isNotEmpty() }
        }.getOrNull()

        fun parseStalkerGenres(json: String): Map<String, String> = runCatching {
            val js = tvMapper.readTree(json).path("js")
            if (!js.isArray) return emptyMap()
            js.associate { g ->
                g.path("id").asText() to g.path("title").asText("TV en direct").ifBlank { "TV en direct" }
            }
        }.getOrDefault(emptyMap())

        fun cleanStalkerCmd(rawCmd: String): String {
            val trimmed = rawCmd.trim()
            val prefixes = listOf("ffmpeg ", "ffrt ", "ffrt2 ", "ffrt3 ", "ffrt4 ", "auto ", "solution ")
            var out = trimmed
            for (p in prefixes) {
                if (out.startsWith(p, ignoreCase = true)) {
                    out = out.substring(p.length).trim()
                }
            }
            return out
        }

        fun parseStalkerCreateLink(json: String): String? = runCatching {
            val cmd = tvMapper.readTree(json).path("js").path("cmd").asText().trim()
            val cleaned = cleanStalkerCmd(cmd)
            cleaned.takeIf { it.startsWith("http", ignoreCase = true) || it.startsWith("rtmp", ignoreCase = true) }
        }.getOrNull()

        fun parseStalkerChannels(
            json: String,
            genres: Map<String, String>,
            portalOrigin: String = "",
        ): List<IptvChannel> = runCatching {
            val js = tvMapper.readTree(json).path("js")
            val dataNode = if (js.isArray) js else js.path("data")
            if (!dataNode.isArray) return emptyList()
            dataNode.mapNotNull { ch ->
                val id = ch.path("id").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val title = ch.path("name").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val cmd = ch.path("cmd").asText().trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val group = genres[ch.path("tv_genre_id").asText()] ?: "TV en direct"
                val rawLogo = ch.path("logo").asText().trim()
                val logo = when {
                    rawLogo.startsWith("http", true) -> rawLogo
                    rawLogo.isNotBlank() && portalOrigin.isNotBlank() -> "$portalOrigin/misc/logos/320/$rawLogo"
                    else -> null
                }
                val epgId = ch.path("xmltv_id").asText().takeIf { it.isNotBlank() }
                IptvChannel(
                    id = "stalker:$id",
                    name = title,
                    group = group,
                    logo = logo,
                    streamUrl = "stalker-cmd:$cmd",
                    type = TvType.Live,
                    streamId = id,
                    epgId = epgId,
                    tvArchive = ch.path("tv_archive").asInt(0),
                    tvArchiveDuration = ch.path("tv_archive_duration").asInt(0),
                    stalkerCmd = cmd,
                    isRadio = isRadioChannel(title, group),
                )
            }
        }.getOrDefault(emptyList())

        suspend fun test(account: IptvAccount): String {
            val provider = IptvProvider(account)
            val items = provider.ensureLoaded()
            val lives = items.count { it.type == TvType.Live }
            val movies = items.count { it.type == TvType.Movie }
            val series = items.count { it.type == TvType.TvSeries }
            return "$lives chaînes, $movies films, $series séries"
        }
    }
}
