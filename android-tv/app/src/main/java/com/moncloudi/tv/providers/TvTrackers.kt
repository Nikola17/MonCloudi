package com.moncloudi.tv.providers

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.TvTrackerAccount
import com.moncloudi.tv.core.WatchStatus
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class TrackerDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Long,
    val intervalSec: Long,
)

/**
 * Trakt & Simkl TV-native tracking engine:
 * - Device-code / PIN OAuth flow (large TV code + QR code)
 * - Automatic token refresh (Trakt)
 * - Real-time playback scrobbling (start / pause / stop)
 * - One-click "Synchroniser maintenant" merging watched marks & watchlists with [TvStore]
 */
object TvTrackers {
    private const val TRAKT_API = "https://api.trakt.tv"
    private const val SIMKL_API = "https://api.simkl.com"
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun traktHeaders(acc: TvTrackerAccount): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("trakt-api-version", "2")
        put("trakt-api-key", acc.clientId.trim())
        acc.accessToken?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
    }

    private fun simklHeaders(acc: TvTrackerAccount): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("simkl-api-key", acc.clientId.trim())
        acc.accessToken?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
    }

    private fun callJson(method: String, url: String, headers: Map<String, String>, payload: Any? = null): Pair<Int, JsonNode> {
        val reqBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val body = payload?.let { tvMapper.writeValueAsString(it).toRequestBody(jsonType) }
        when (method.uppercase()) {
            "POST" -> reqBuilder.post(body ?: "{}".toRequestBody(jsonType))
            else -> reqBuilder.get()
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val node = runCatching { tvMapper.readTree(raw) }.getOrElse { tvMapper.createObjectNode() }
            return resp.code to node
        }
    }

    // ======================== TRAKT ========================

    suspend fun startTraktDeviceAuth(clientId: String): TrackerDeviceCode = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        require(cleanId.isNotEmpty()) { "Indiquez votre Client ID Trakt." }
        val (code, node) = callJson(
            "POST",
            "$TRAKT_API/oauth/device/code",
            traktHeaders(TvTrackerAccount(clientId = cleanId)),
            mapOf("client_id" to cleanId),
        )
        if (code !in 200..299) error("Trakt HTTP $code : vérifiez le Client ID.")
        val deviceCode = node.path("device_code").asText().ifBlank { error("device_code absent") }
        val userCode = node.path("user_code").asText().ifBlank { error("user_code absent") }
        val url = node.path("verification_url").asText("https://trakt.tv/activate").ifBlank { "https://trakt.tv/activate" }
        TrackerDeviceCode(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUrl = url,
            expiresInSec = node.path("expires_in").asLong(600L),
            intervalSec = node.path("interval").asLong(5L).coerceAtLeast(2L),
        )
    }

    /** Returns authenticated [TvTrackerAccount] once approved, null while pending, or throws on error/expiry. */
    suspend fun pollTraktDeviceToken(clientId: String, clientSecret: String, deviceCode: String): TvTrackerAccount? = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        val base = TvTrackerAccount(clientId = cleanId, clientSecret = cleanSecret)
        val (code, node) = callJson(
            "POST",
            "$TRAKT_API/oauth/device/token",
            traktHeaders(base),
            mapOf("code" to deviceCode, "client_id" to cleanId, "client_secret" to cleanSecret),
        )
        when (code) {
            200 -> {
                val token = node.path("access_token").asText().ifBlank { error("Jeton Trakt absent") }
                val refresh = node.path("refresh_token").asText().ifBlank { null }
                val createdAt = node.path("created_at").asLong(System.currentTimeMillis() / 1000L)
                val expiresIn = node.path("expires_in").asLong(86_400L)
                val logged = base.copy(
                    accessToken = token,
                    refreshToken = refresh,
                    expiresAt = (createdAt + expiresIn) * 1000L,
                )
                val (_, me) = runCatching { callJson("GET", "$TRAKT_API/users/settings", traktHeaders(logged)) }
                    .getOrDefault(0 to tvMapper.createObjectNode())
                val userName = me.path("user").path("username").asText().ifBlank { null }
                logged.copy(userName = userName)
            }
            400, 429 -> null // pending authorization
            404 -> error("Code Trakt invalide.")
            409 -> error("Ce code Trakt a déjà été utilisé.")
            410 -> error("Code Trakt expiré — recommencez.")
            418 -> error("Autorisation refusée sur Trakt.")
            else -> error("Erreur Trakt HTTP $code")
        }
    }

    private fun refreshTraktIfNeeded(account: TvTrackerAccount): TvTrackerAccount {
        val now = System.currentTimeMillis()
        if (account.expiresAt <= 0L || account.expiresAt - now > 3_600_000L || account.refreshToken.isNullOrBlank()) {
            return account
        }
        return runCatching {
            val (code, node) = callJson(
                "POST",
                "$TRAKT_API/oauth/token",
                traktHeaders(account.copy(accessToken = null)),
                mapOf(
                    "refresh_token" to account.refreshToken,
                    "client_id" to account.clientId,
                    "client_secret" to account.clientSecret,
                    "redirect_uri" to "urn:ietf:wg:oauth:2.0:oob",
                    "grant_type" to "refresh_token",
                ),
            )
            if (code !in 200..299) return account
            val fresh = account.copy(
                accessToken = node.path("access_token").asText().ifBlank { account.accessToken },
                refreshToken = node.path("refresh_token").asText().ifBlank { account.refreshToken },
                expiresAt = (node.path("created_at").asLong(now / 1000L) + node.path("expires_in").asLong(86_400L)) * 1000L,
            )
            TvStore.updateSettings { it.copy(traktAccount = fresh) }
            fresh
        }.getOrDefault(account)
    }

    private fun buildScrobblePayload(
        title: String,
        imdbId: String?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        progressPercent: Float,
    ): Map<String, Any> {
        val clamped = progressPercent.coerceIn(0f, 100f)
        val ids = buildMap<String, Any> {
            imdbId?.takeIf { it.startsWith("tt") }?.let { put("imdb", it) }
        }
        return if (!isSeries) {
            val movie = buildMap<String, Any> {
                put("title", title)
                if (ids.isNotEmpty()) put("ids", ids)
            }
            mapOf("movie" to movie, "progress" to clamped)
        } else {
            val show = buildMap<String, Any> {
                put("title", title)
                if (ids.isNotEmpty()) put("ids", ids)
            }
            val ep = mapOf("season" to (season ?: 1), "number" to (episode ?: 1))
            mapOf("show" to show, "episode" to ep, "progress" to clamped)
        }
    }

    suspend fun syncTraktNow(account: TvTrackerAccount): String = withContext(Dispatchers.IO) {
        require(account.connected) { "Compte Trakt non connecté" }
        val active = refreshTraktIfNeeded(account)
        val hdrs = traktHeaders(active)

        // 1. Pull watched movies & shows
        var imported = 0
        val (mCode, moviesNode) = callJson("GET", "$TRAKT_API/sync/watched/movies", hdrs)
        if (mCode in 200..299 && moviesNode.isArray) {
            moviesNode.take(200).forEach { entry ->
                val m = entry.path("movie")
                val imdb = m.path("ids").path("imdb").asText().takeIf { it.startsWith("tt") } ?: return@forEach
                val key = "Trakt|$imdb"
                if (key !in TvStore.library.watched) {
                    TvStore.setWatched("Trakt", imdb, true)
                    imported++
                }
            }
        }
        val (sCode, showsNode) = callJson("GET", "$TRAKT_API/sync/watched/shows", hdrs)
        if (sCode in 200..299 && showsNode.isArray) {
            showsNode.take(120).forEach { entry ->
                val show = entry.path("show")
                val imdb = show.path("ids").path("imdb").asText().takeIf { it.startsWith("tt") } ?: return@forEach
                entry.path("seasons").forEach { sNode ->
                    val sNum = sNode.path("number").asInt(1)
                    sNode.path("episodes").forEach { eNode ->
                        val eNum = eNode.path("number").asInt(0)
                        if (eNum > 0) {
                            val epKey = "$imdb:$sNum:$eNum"
                            if ("Trakt|$epKey" !in TvStore.library.watched) {
                                TvStore.setWatched("Trakt", epKey, true)
                                imported++
                            }
                        }
                    }
                }
            }
        }

        // 2. Push local finished history items with IMDb IDs
        val pushMovies = mutableListOf<Map<String, Any>>()
        val pushShows = mutableListOf<Map<String, Any>>()
        TvStore.library.history.take(40).forEach { h ->
            val imdb = Regex("tt\\d{5,}").find("${h.item.url} ${h.episodeData.orEmpty()}")?.value ?: return@forEach
            val watched = h.episodeData?.let { TvStore.isWatched(h.item.apiName, it) } == true
            if (!watched) return@forEach
            if (h.item.type in setOf(TvType.TvSeries, TvType.Anime, TvType.AsianDrama, TvType.Cartoon)) {
                val se = Regex("S(\\d+)[^0-9]+E(\\d+)", RegexOption.IGNORE_CASE).find(h.episodeLabel.orEmpty())
                if (se != null) {
                    pushShows += mapOf(
                        "title" to h.item.name,
                        "ids" to mapOf("imdb" to imdb),
                        "seasons" to listOf(mapOf("number" to se.groupValues[1].toInt(), "episodes" to listOf(mapOf("number" to se.groupValues[2].toInt())))),
                    )
                }
            } else {
                pushMovies += mapOf("title" to h.item.name, "ids" to mapOf("imdb" to imdb))
            }
        }
        var pushed = 0
        if (pushMovies.isNotEmpty() || pushShows.isNotEmpty()) {
            val payload = buildMap<String, Any> {
                if (pushMovies.isNotEmpty()) put("movies", pushMovies)
                if (pushShows.isNotEmpty()) put("shows", pushShows)
            }
            val (pCode, pNode) = callJson("POST", "$TRAKT_API/sync/history", hdrs, payload)
            if (pCode in 200..299) {
                pushed = pNode.path("added").let { it.path("movies").asInt(0) + it.path("episodes").asInt(0) }
            }
        }
        "Trakt synchronisé : $imported reçu(s), $pushed envoyé(s)"
    }

    // ======================== SIMKL ========================

    suspend fun startSimklPinAuth(clientId: String): TrackerDeviceCode = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        require(cleanId.isNotEmpty()) { "Indiquez votre Client ID Simkl." }
        val (code, node) = callJson(
            "GET",
            "$SIMKL_API/oauth/pin?client_id=$cleanId",
            simklHeaders(TvTrackerAccount(clientId = cleanId)),
        )
        if (code !in 200..299) error("Simkl HTTP $code : vérifiez le Client ID.")
        val userCode = node.path("user_code").asText().ifBlank { error("Code PIN Simkl absent") }
        val url = node.path("verification_url").asText("https://simkl.com/pin").ifBlank { "https://simkl.com/pin" }
        TrackerDeviceCode(
            deviceCode = userCode,
            userCode = userCode,
            verificationUrl = url,
            expiresInSec = node.path("expires_in").asLong(900L),
            intervalSec = node.path("interval").asLong(5L).coerceAtLeast(3L),
        )
    }

    suspend fun pollSimklPinToken(clientId: String, userCode: String): TvTrackerAccount? = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        val base = TvTrackerAccount(clientId = cleanId)
        val (code, node) = callJson(
            "GET",
            "$SIMKL_API/oauth/pin/$userCode?client_id=$cleanId",
            simklHeaders(base),
        )
        if (code !in 200..299) return@withContext null
        val result = node.path("result").asText()
        val token = node.path("access_token").asText()
        if (result == "OK" && token.isNotBlank()) {
            val logged = base.copy(accessToken = token)
            val (_, me) = runCatching { callJson("POST", "$SIMKL_API/users/settings", simklHeaders(logged), emptyMap<String, Any>()) }
                .getOrDefault(0 to tvMapper.createObjectNode())
            val userName = me.path("user").path("name").asText().ifBlank { null }
            logged.copy(userName = userName)
        } else {
            null
        }
    }

    suspend fun syncSimklNow(account: TvTrackerAccount): String = withContext(Dispatchers.IO) {
        require(account.connected) { "Compte Simkl non connecté" }
        val hdrs = simklHeaders(account)
        var imported = 0
        for ((kind, key) in listOf("shows" to "show", "anime" to "show", "movies" to "movie")) {
            val (code, node) = runCatching { callJson("GET", "$SIMKL_API/sync/all-items/$kind/watching", hdrs) }
                .getOrDefault(0 to tvMapper.createObjectNode())
            if (code !in 200..299) continue
            node.path(kind).take(80).forEach { entry ->
                val media = entry.path(key)
                val title = media.path("title").asText().ifBlank { return@forEach }
                val imdb = media.path("ids").path("imdb").asText().takeIf { it.startsWith("tt") } ?: return@forEach
                val poster = media.path("poster").asText().takeIf { it.isNotBlank() }?.let { "https://simkl.in/posters/${it}_m.jpg" }
                val tvType = when (kind) {
                    "movies" -> TvType.Movie
                    "anime" -> TvType.Anime
                    else -> TvType.TvSeries
                }
                val item = SavedItem(
                    apiName = "Simkl",
                    name = title,
                    url = "simkl://$kind/$imdb",
                    posterUrl = poster,
                    type = tvType,
                    year = media.path("year").asInt(0).takeIf { it > 0 },
                )
                if (TvStore.statusOf(item.apiName, item.url) == null) {
                    TvStore.setStatus(item, WatchStatus.WATCHING)
                    imported++
                }
            }
        }
        "Simkl synchronisé : $imported titre(s) en cours importé(s)"
    }

    // ======================== SCROBBLING (PLAYER HOOKS) ========================

    /** Non-blocking scrobble dispatched to both connected Trakt & Simkl accounts on playback start / pause / stop. */
    fun scrobble(
        action: String, // "start" | "pause" | "stop"
        title: String,
        imdbId: String?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        progressPercent: Float,
    ) {
        val trakt = TvStore.settings.traktAccount?.takeIf { it.connected }
        val simkl = TvStore.settings.simklAccount?.takeIf { it.connected }
        if (trakt == null && simkl == null) return
        val payload = buildScrobblePayload(title, imdbId, isSeries, season, episode, progressPercent)

        scope.launch {
            if (trakt != null) {
                runCatching {
                    val active = refreshTraktIfNeeded(trakt)
                    callJson("POST", "$TRAKT_API/scrobble/$action", traktHeaders(active), payload)
                }.onFailure { TvLogger.info("Trakt scrobble ($action): ${it.message}") }
            }
            if (simkl != null) {
                runCatching {
                    callJson("POST", "$SIMKL_API/scrobble/$action", simklHeaders(simkl), payload)
                    if (action == "stop" && progressPercent >= 85f) {
                        val ids = buildMap<String, Any> { imdbId?.takeIf { it.startsWith("tt") }?.let { put("imdb", it) } }
                        val item = buildMap<String, Any> {
                            put("title", title)
                            if (ids.isNotEmpty()) put("ids", ids)
                            if (isSeries && episode != null) {
                                put("seasons", listOf(mapOf("number" to (season ?: 1), "episodes" to listOf(mapOf("number" to episode)))))
                            }
                        }
                        val histBody = if (isSeries) mapOf("shows" to listOf(item)) else mapOf("movies" to listOf(item))
                        callJson("POST", "$SIMKL_API/sync/history", simklHeaders(simkl), histBody)
                    }
                }.onFailure { TvLogger.info("Simkl scrobble ($action): ${it.message}") }
            }
        }
    }
}
