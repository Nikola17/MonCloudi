package com.moncloudi.sync

import com.moncloudi.cast.CastProxy
import com.moncloudi.core.Logger
import com.moncloudi.core.Store
import com.moncloudi.core.compactJson
import com.moncloudi.core.mapper
import com.moncloudi.player.Playable
import com.moncloudi.player.RemoteControl
import com.moncloudi.player.TorrentEngine
import com.moncloudi.plugins.PluginManager
import com.moncloudi.ui.yearOrNull
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TorrentLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Companion server: the PC exposes its library sync, its providers (.cs3 extensions, torrents)
 * and watch-party rooms on the local network, so the other screens (another PC, Android TV,
 * Samsung TV) can use them. Reuses the remote-control infrastructure: local network only,
 * token carried by the pairing QR code, never logged (CrashReport redacts it).
 *
 * Routes (all behind the `X-MonCloudi-Token` header):
 * - `GET  /api/sync/bundle`            this computer's snapshot (library + tastes)
 * - `POST /api/sync/merge`             merge a remote snapshot, answer the merged one
 * - `GET  /api/bridge/providers`       the loaded providers
 * - `GET  /api/bridge/home?provider=`  home rows of a provider
 * - `GET  /api/bridge/search?provider=&q=`  search results
 * - `GET  /api/bridge/details?provider=&url=`  details of a title
 * - `GET  /api/bridge/streams?provider=&data=`  resolved stream URLs, ready for a TV player
 * - `GET/POST /api/watchparty/{room}`  watch-party room state
 */
object CompanionServer {
    private val random = SecureRandom()

    @Volatile private var server: HttpServer? = null
    val running get() = server != null
    val port: Int? get() = server?.address?.port

    /** Watch-party rooms, shared with [WatchParty] and the HTTP routes. */
    val rooms = ConcurrentHashMap<String, WatchParty.RoomState>()

    fun applySettings() {
        if (Store.settings.companionEnabled) start() else stop()
    }

    @Synchronized
    fun start(preferredPort: Int = Store.settings.companionPort): Int? {
        server?.let { return it.address.port }
        if (Store.settings.companionToken.isBlank()) {
            val token = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
            Store.updateSettings { it.copy(companionToken = token) }
        }
        for (candidate in (preferredPort until preferredPort + 10) + 0) {
            val created = runCatching { HttpServer.create(InetSocketAddress(candidate), 0) }.getOrNull() ?: continue
            created.executor = Executors.newFixedThreadPool(4) { Thread(it, "companion").apply { isDaemon = true } }
            created.createContext("/") { exchange ->
                runCatching { serve(exchange) }.onFailure {
                    Logger.error("Pont PC", it)
                    exchange.close()
                }
            }
            created.start()
            server = created
            Logger.info("Pont PC sur le port ${created.address.port}")
            return created.address.port
        }
        Logger.info("Pont PC : aucun port disponible")
        return null
    }

    @Synchronized
    fun stop() {
        server?.stop(0)
        server = null
        rooms.clear()
    }

    /** Address of this server on the local network. */
    fun address(): String? {
        val port = port ?: return null
        val host = RemoteControl.lanAddress() ?: return null
        return "http://$host:$port"
    }

    /** Pairing URI carried by the QR code: everything the other screen needs to connect. */
    fun pairingUri(): String? = address()?.let { CompanionClient.pairingUri(it, Store.settings.companionToken) }

    private fun authorized(exchange: HttpExchange): Boolean {
        val token = Store.settings.companionToken
        return token.isNotBlank() && exchange.requestHeaders.getFirst("X-MonCloudi-Token") == token
    }

    private fun serve(exchange: HttpExchange) {
        if (!RemoteControl.isLocal(exchange.remoteAddress.address)) {
            return reply(exchange, 403, "text/plain", "Réseau local uniquement")
        }
        // CORS preflight: TV browsers / Samsung Tizen WebView send OPTIONS before requests carrying X-MonCloudi-Token.
        if (exchange.requestMethod.equals("OPTIONS", ignoreCase = true)) {
            return reply(exchange, 204, "text/plain", "")
        }
        val path = exchange.requestURI.path
        val query = exchange.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
        if (path.startsWith("/api/") && !authorized(exchange)) {
            return reply(exchange, 401, "application/json", """{"error":"token"}""")
        }
        when {
            path == "/api/sync/bundle" && exchange.requestMethod == "GET" ->
                reply(exchange, 200, "application/json", compactJson(FolderSync.snapshot()))
            path == "/api/sync/accounts" && exchange.requestMethod == "GET" ->
                reply(exchange, 200, "application/json", compactJson(accountsBundle()))
            path == "/api/sync/merge" && exchange.requestMethod == "POST" -> merge(exchange)
            path == "/api/bridge/providers" && exchange.requestMethod == "GET" ->
                reply(exchange, 200, "application/json", compactJson(providers()))
            path.startsWith("/api/bridge/") && exchange.requestMethod == "GET" ->
                runBlocking { bridge(exchange, path, query) }
            path.startsWith("/api/watchparty/") -> watchParty(exchange, path)
            else -> reply(exchange, 404, "text/plain", "")
        }
    }

    /** Full configuration bundle for 1-click LAN sync to Android TV & Samsung TizenOS. */
    private fun accountsBundle(): Map<String, Any?> {
        val s = Store.settings
        return mapOf(
            "profiles" to s.profiles,
            "currentProfile" to s.currentProfile,
            "theme" to s.theme,
            "primaryColor" to s.primaryColor,
            "stremioAccount" to s.stremioAccount,
            "stremioAddons" to s.stremioAddons,
            "nuvioRepos" to s.nuvioRepos,
            "disabledNuvioPlugins" to s.disabledNuvioPlugins,
            "iptvAccounts" to s.iptvAccounts,
            "mediaServerAccounts" to s.mediaServerAccounts,
            "sourcePreferences" to s.sourcePreferences,
            "preferredQuality" to s.preferredQuality,
        )
    }

    /** Merges the posted snapshot into this computer and answers the merged snapshot. */
    private fun merge(exchange: HttpExchange) {
        val remote = runCatching {
            mapper.readValue(exchange.requestBody.readBytes(), SyncSnapshot::class.java)
        }.getOrNull()
        if (remote == null) return reply(exchange, 400, "application/json", """{"error":"body"}""")
        reply(exchange, 200, "application/json", compactJson(FolderSync.mergeFrom(remote)))
    }

    private fun providers(): List<Map<String, Any?>> = PluginManager.providers.map { api ->
        mapOf(
            "name" to api.name,
            "lang" to api.lang,
            "types" to api.supportedTypes.map { it.name },
            "hasMainPage" to api.hasMainPage,
        )
    }

    private fun item(it: com.lagradost.cloudstream3.SearchResponse): Map<String, Any?> = mapOf(
        "name" to it.name,
        "url" to it.url,
        "poster" to it.posterUrl,
        "type" to it.type?.name,
        "year" to it.yearOrNull(),
    )

    /** Executes a bridge route against a provider; errors become JSON, never a dropped connection. */
    private suspend fun bridge(exchange: HttpExchange, path: String, query: Map<String, String>) {
        val api = PluginManager.providers.firstOrNull { it.name == query["provider"].orEmpty() }
        if (api == null) return reply(exchange, 404, "application/json", """{"error":"provider"}""")
        val result = runCatching {
            when (path) {
                "/api/bridge/home" -> api.mainPage.mapIndexedNotNull { index, page ->
                    val response = runCatching {
                        api.getMainPage(1, MainPageRequest(page.name, page.data, page.horizontalImages))
                    }.getOrNull() ?: return@mapIndexedNotNull null
                    mapOf(
                        "index" to index,
                        "name" to page.name,
                        "horizontal" to page.horizontalImages,
                        "rows" to response.items.orEmpty().map { row ->
                            mapOf("name" to row.name, "items" to row.list.map(::item))
                        },
                    )
                }
                "/api/bridge/search" -> api.search(query["q"].orEmpty()).orEmpty().map(::item)
                "/api/bridge/details" -> details(api.load(query["url"].orEmpty()))
                "/api/bridge/streams" -> streams(exchange, api, query["data"].orEmpty(), forceProxy = query["proxy"] == "1")
                else -> return reply(exchange, 404, "text/plain", "")
            }
        }.getOrElse {
            return reply(exchange, 500, "application/json", compactJson(mapOf("error" to (it.message ?: it.javaClass.simpleName))))
        }
        reply(exchange, 200, "application/json", compactJson(result))
    }

    private fun details(response: LoadResponse?): Map<String, Any?> {
        if (response == null) return mapOf("error" to "introuvable")
        val directData = when (response) {
            is MovieLoadResponse -> response.dataUrl
            is LiveStreamLoadResponse -> response.dataUrl
            is TorrentLoadResponse -> response.torrent
            else -> null
        }
        val episodes = when (response) {
            is TvSeriesLoadResponse -> response.episodes.map { ep ->
                mapOf(
                    "name" to ep.name,
                    "season" to ep.season,
                    "episode" to ep.episode,
                    "data" to ep.data,
                    "poster" to ep.posterUrl,
                    "description" to ep.description,
                )
            }
            is AnimeLoadResponse -> response.episodes.entries.flatMap { (dub, list) ->
                list.map { ep ->
                    mapOf(
                        "name" to ep.name,
                        "season" to ep.season,
                        "episode" to ep.episode,
                        "data" to ep.data,
                        "poster" to ep.posterUrl,
                        "description" to ep.description,
                        "dub" to dub.name,
                    )
                }
            }
            else -> null
        }
        return mapOf(
            "name" to response.name,
            "url" to response.url,
            "apiName" to response.apiName,
            "poster" to response.posterUrl,
            "background" to response.backgroundPosterUrl,
            "plot" to response.plot,
            "type" to response.type.name,
            "year" to response.year,
            "tags" to response.tags,
            "duration" to response.duration,
            "score" to response.score?.toDouble(10),
            "data" to directData,
            "episodes" to episodes,
        )
    }

    /**
     * Resolved links of a title, ready for TV players (Samsung AVPlay, Android TV ExoPlayer):
     * - Torrents are prepared via [TorrentEngine] and exposed over LAN HTTP via [CastProxy].
     * - Header-gated streams (Referer/Cookie/custom UA) or `proxy=1` requests are proxied via [CastProxy].
     */
    private suspend fun streams(
        exchange: HttpExchange,
        api: com.lagradost.cloudstream3.MainAPI,
        data: String,
        forceProxy: Boolean = false,
    ): List<Map<String, Any?>> {
        val links = mutableListOf<com.lagradost.cloudstream3.utils.ExtractorLink>()
        val subs = mutableListOf<SubtitleFile>()
        api.loadLinks(data, false, { subs += it }) { links += it }
        val clientHost = exchange.remoteAddress.address.hostAddress ?: "127.0.0.1"
        val subMaps = subs.distinctBy { it.url }.map { mapOf("lang" to it.lang, "url" to it.url) }
        return links.mapNotNull { link ->
            val resolvedUrl = when {
                TorrentEngine.isTorrent(link) -> {
                    if (!TorrentEngine.available) return@mapNotNull null
                    val localHttp = runCatching { TorrentEngine.prepare(link, Playable(data, null, api.name)) }.getOrNull()
                        ?: return@mapNotNull null
                    runCatching { CastProxy.publish(localHttp, emptyMap(), clientHost) }.getOrDefault(localHttp)
                }
                forceProxy || link.headers.isNotEmpty() || link.referer.isNotBlank() -> {
                    runCatching { CastProxy.publish(link.url, link.getAllHeaders(), clientHost) }.getOrDefault(link.url)
                }
                else -> link.url
            }
            mapOf(
                "name" to link.name,
                "url" to resolvedUrl,
                "originalUrl" to link.url,
                "quality" to link.quality,
                "type" to link.type.name,
                "headers" to link.getAllHeaders(),
                "subtitles" to subMaps,
            )
        }
    }

    /** Watch-party room: GET reads the state, POST updates it when it is newer. */
    private fun watchParty(exchange: HttpExchange, path: String) {
        val room = path.removePrefix("/api/watchparty/").trim('/').ifBlank { "salon" }
        when (exchange.requestMethod) {
            "GET" -> {
                val state = rooms[room]
                if (state == null) reply(exchange, 404, "application/json", """{"error":"room"}""")
                else reply(exchange, 200, "application/json", compactJson(state))
            }
            "POST" -> {
                val incoming = runCatching {
                    mapper.readValue(exchange.requestBody.readBytes(), WatchParty.RoomState::class.java)
                }.getOrNull()
                if (incoming == null) return reply(exchange, 400, "application/json", """{"error":"body"}""")
                val kept = rooms.merge(room, incoming) { current, new ->
                    if (new.updatedAt >= current.updatedAt) new else current
                }
                reply(exchange, 200, "application/json", compactJson(kept))
            }
            else -> reply(exchange, 405, "text/plain", "")
        }
    }

    internal fun reply(exchange: HttpExchange, code: Int, type: String, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", type)
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
        exchange.responseHeaders.add("Access-Control-Allow-Origin", "*")
        exchange.responseHeaders.add("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        exchange.responseHeaders.add("Access-Control-Allow-Headers", "Content-Type, X-MonCloudi-Token")
        exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }
}
