package com.moncloudi.sync

import com.moncloudi.cast.CastProxy
import com.moncloudi.core.IptvAccount
import com.moncloudi.core.IptvType
import com.moncloudi.core.Logger
import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.MediaServerKind
import com.moncloudi.core.Store
import com.moncloudi.core.StremioAddonEntry
import com.moncloudi.core.compactJson
import com.moncloudi.core.mapper
import com.moncloudi.player.Playable
import com.moncloudi.player.RemoteControl
import com.moncloudi.player.TorrentEngine
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.BuiltinProviders
import com.moncloudi.providers.IptvProvider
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Companion server: the PC exposes its library sync, its providers (.cs3 extensions, torrents)
 * and watch-party rooms on the local network, so other screens (another PC, Android TV,
 * LAN clients) can use them. Reuses the remote-control infrastructure: local network only,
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
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** AES-256-GCM encrypted payload transported by the one-time 6-digit LAN sync code. */
    data class EncryptedSyncEnvelope(
        val salt: String = "",
        val iv: String = "",
        val ciphertext: String = "",
    )

    private data class PendingSyncCode(
        val envelope: EncryptedSyncEnvelope,
        val expiresAt: Long,
    )

    private val syncCodes = ConcurrentHashMap<String, PendingSyncCode>()
    private val failedCodeAttempts = AtomicInteger(0)
    @Volatile private var lastFailedAttemptAt = 0L
    private const val SYNC_CODE_TTL_MS = 10 * 60_000L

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
        syncCodes.clear()
    }

    /** Address of this server on the local network. */
    fun address(): String? {
        val port = port ?: return null
        val host = RemoteControl.lanAddress() ?: return null
        return "http://$host:$port"
    }

    /** Pairing URI carried by the QR code: everything the other screen needs to connect. */
    fun pairingUri(): String? = address()?.let { CompanionClient.pairingUri(it, Store.settings.companionToken) }

    /** URL of the LAN Web Config & Playlist Editor (open on phone browser on same Wi-Fi). */
    fun setupUrl(): String? = address()?.let { addr ->
        val tok = Store.settings.companionToken
        if (tok.isNotBlank()) "$addr/setup?token=$tok" else "$addr/setup"
    }

    // ----- Encrypted 6-Digit LAN Sync Code (AES-256-GCM + PBKDF2-HMAC-SHA256) -----

    private fun deriveAesKey(code: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(code.trim().toCharArray(), salt, 65_536, 256)
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    /** Encrypts [plaintext] with AES-256-GCM derived from the 6-digit [code]. Pure (unit tested). */
    fun encryptWithCode(plaintext: String, code: String): EncryptedSyncEnvelope {
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = deriveAesKey(code, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return EncryptedSyncEnvelope(
            salt = enc.encodeToString(salt),
            iv = enc.encodeToString(iv),
            ciphertext = enc.encodeToString(encrypted),
        )
    }

    /** Decrypts [envelope] with AES-256-GCM using the 6-digit [code]. Throws on wrong code. Pure (unit tested). */
    fun decryptWithCode(envelope: EncryptedSyncEnvelope, code: String): String {
        val dec = Base64.getDecoder()
        val salt = dec.decode(envelope.salt)
        val iv = dec.decode(envelope.iv)
        val ciphertext = dec.decode(envelope.ciphertext)
        val key = deriveAesKey(code, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(ciphertext)
        return String(plain, Charsets.UTF_8)
    }

    /** Creates a one-time 6-digit LAN sync code valid for 10 minutes carrying accounts, profiles, and library. */
    fun createSyncCode(): String {
        val now = System.currentTimeMillis()
        syncCodes.entries.removeIf { it.value.expiresAt <= now }
        val code = "%06d".format(random.nextInt(1_000_000))
        val payload = mapOf(
            "accounts" to accountsBundle(),
            "snapshot" to FolderSync.snapshot(),
        )
        val envelope = encryptWithCode(compactJson(payload), code)
        syncCodes[code] = PendingSyncCode(envelope, now + SYNC_CODE_TTL_MS)
        failedCodeAttempts.set(0)
        return code
    }

    private fun authorized(exchange: HttpExchange): Boolean {
        val token = Store.settings.companionToken
        return token.isNotBlank() && exchange.requestHeaders.getFirst("X-MonCloudi-Token") == token
    }

    private fun serve(exchange: HttpExchange) {
        if (!RemoteControl.isLocal(exchange.remoteAddress.address)) {
            return reply(exchange, 403, "text/plain", "Réseau local uniquement")
        }
        // CORS preflight: LAN web clients send OPTIONS before requests carrying X-MonCloudi-Token.
        if (exchange.requestMethod.equals("OPTIONS", ignoreCase = true)) {
            return reply(exchange, 204, "text/plain", "")
        }
        val path = exchange.requestURI.path
        val query = exchange.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }

        // LAN Web Config & Playlist Editor page (no token header required on HTML GET; JS sends X-MonCloudi-Token)
        if ((path == "/setup" || path == "/setup/") && exchange.requestMethod == "GET") {
            return reply(exchange, 200, "text/html; charset=utf-8", setupHtmlPage())
        }
        // One-time 6-digit encrypted sync code redemption: the 6-digit code IS the one-time secret & AES-GCM key.
        if (path.startsWith("/api/sync/code/") && path != "/api/sync/code/create" && exchange.requestMethod == "GET") {
            return redeemSyncCode(exchange, path.removePrefix("/api/sync/code/").trim('/'))
        }

        if (path.startsWith("/api/") && !authorized(exchange)) {
            return reply(exchange, 401, "application/json", """{"error":"token"}""")
        }
        when {
            path == "/api/sync/code/create" && exchange.requestMethod == "POST" -> {
                val code = createSyncCode()
                reply(exchange, 200, "application/json", compactJson(mapOf("code" to code, "expiresInSec" to (SYNC_CODE_TTL_MS / 1000L))))
            }
            path == "/api/sync/bundle" && exchange.requestMethod == "GET" ->
                reply(exchange, 200, "application/json", compactJson(FolderSync.snapshot()))
            path == "/api/sync/accounts" && exchange.requestMethod == "GET" ->
                reply(exchange, 200, "application/json", compactJson(accountsBundle()))
            path == "/api/sync/merge" && exchange.requestMethod == "POST" -> merge(exchange)
            path == "/api/setup/state" && exchange.requestMethod == "GET" ->
                runBlocking { reply(exchange, 200, "application/json", compactJson(setupState())) }
            path.startsWith("/api/setup/") && exchange.requestMethod == "POST" ->
                handleSetupPost(exchange, path)
            path == "/api/bridge/providers" && exchange.requestMethod == "GET" ->
                reply(exchange, 200, "application/json", compactJson(providers()))
            path.startsWith("/api/bridge/") && exchange.requestMethod == "GET" ->
                runBlocking { bridge(exchange, path, query) }
            path.startsWith("/api/watchparty/") -> watchParty(exchange, path)
            else -> reply(exchange, 404, "text/plain", "")
        }
    }

    private fun redeemSyncCode(exchange: HttpExchange, code: String) {
        val now = System.currentTimeMillis()
        if (now - lastFailedAttemptAt > 60_000L) failedCodeAttempts.set(0)
        if (failedCodeAttempts.get() >= 5) {
            return reply(exchange, 429, "application/json", """{"error":"too_many_attempts"}""")
        }
        val entry = syncCodes.remove(code.trim())
        if (entry == null || entry.expiresAt <= now) {
            lastFailedAttemptAt = now
            failedCodeAttempts.incrementAndGet()
            return reply(exchange, 404, "application/json", """{"error":"invalid_or_expired"}""")
        }
        reply(exchange, 200, "application/json", compactJson(entry.envelope))
    }

    /** Full configuration bundle for 1-click LAN sync to other devices (PC & Android TV). */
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
            "favoriteTeams" to s.favoriteTeams,
            "pinnedIptvCategories" to s.pinnedIptvCategories,
            "hiddenIptvCategories" to s.hiddenIptvCategories,
            "customChannelGroups" to s.customChannelGroups,
        )
    }

    // ----- LAN Web Config & Playlist Editor API -----

    private suspend fun setupState(): Map<String, Any?> {
        val s = Store.settings
        val iptvProviders = PluginManager.providers.filterIsInstance<IptvProvider>()
        val loadedChannels = iptvProviders.flatMap { prov ->
            runCatching { prov.channels() }.getOrDefault(emptyList()).map { ch ->
                mapOf(
                    "provider" to prov.account.name,
                    "name" to ch.name,
                    "category" to ch.category,
                    "url" to ch.url,
                    "key" to IptvProvider.channelKey(ch.name),
                )
            }
        }
        val categories = loadedChannels.map { it["category"] as String }.distinct().sorted()
        val duplicateGroups = loadedChannels.groupBy { it["key"] as String }
            .filter { (k, list) -> k.isNotBlank() && list.size > 1 }
            .size
        return mapOf(
            "iptvAccounts" to s.iptvAccounts,
            "stremioAddons" to s.stremioAddons,
            "mediaServerAccounts" to s.mediaServerAccounts.map { ms ->
                mapOf(
                    "id" to ms.id,
                    "kind" to ms.kind.name,
                    "name" to ms.name,
                    "serverUrl" to ms.serverUrl,
                    "userName" to ms.userName,
                    "enabled" to ms.enabled,
                )
            },
            "pinnedIptvCategories" to s.pinnedIptvCategories.sorted(),
            "hiddenIptvCategories" to s.hiddenIptvCategories.sorted(),
            "customChannelGroups" to s.customChannelGroups,
            "categories" to categories,
            "channelCount" to loadedChannels.size,
            "duplicateGroups" to duplicateGroups,
            "channelsSample" to loadedChannels.take(250),
        )
    }

    private fun handleSetupPost(exchange: HttpExchange, path: String) {
        val body = runCatching { mapper.readTree(exchange.requestBody.readBytes()) }.getOrNull()
            ?: return reply(exchange, 400, "application/json", """{"error":"invalid_json"}""")
        val action = body.path("action").asText("")
        when (path) {
            "/api/setup/iptv" -> {
                when (action) {
                    "add", "update" -> {
                        val id = body.path("id").asText("").ifBlank { UUID.randomUUID().toString().take(8) }
                        val type = runCatching { IptvType.valueOf(body.path("type").asText("XTREAM").uppercase()) }.getOrDefault(IptvType.XTREAM)
                        val url = body.path("url").asText("").trim()
                        if (url.isBlank()) return reply(exchange, 400, "application/json", """{"error":"url_required"}""")
                        val account = IptvAccount(
                            id = id,
                            name = body.path("name").asText("").trim().ifBlank { type.name },
                            type = type,
                            url = if (!url.startsWith("http")) "http://$url" else url,
                            username = body.path("username").asText("").trim(),
                            password = body.path("password").asText(""),
                            macAddress = body.path("macAddress").asText("").trim().uppercase(),
                            enabled = body.path("enabled").asBoolean(true),
                            hiddenKeywords = body.path("hiddenKeywords").asText("").trim(),
                        )
                        Store.updateSettings { st ->
                            val exists = st.iptvAccounts.any { it.id == id }
                            val list = if (exists) st.iptvAccounts.map { if (it.id == id) account else it } else st.iptvAccounts + account
                            st.copy(iptvAccounts = list)
                        }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    "toggle" -> {
                        val id = body.path("id").asText("")
                        val enabled = body.path("enabled").asBoolean(true)
                        Store.updateSettings { st ->
                            st.copy(iptvAccounts = st.iptvAccounts.map { if (it.id == id) it.copy(enabled = enabled) else it })
                        }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    "delete" -> {
                        val id = body.path("id").asText("")
                        Store.updateSettings { st -> st.copy(iptvAccounts = st.iptvAccounts.filterNot { it.id == id }) }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    else -> return reply(exchange, 400, "application/json", """{"error":"unknown_action"}""")
                }
                reply(exchange, 200, "application/json", """{"ok":true}""")
            }
            "/api/setup/stremio" -> {
                when (action) {
                    "add" -> {
                        val manifestUrl = body.path("manifestUrl").asText("").trim()
                        if (manifestUrl.isBlank()) return reply(exchange, 400, "application/json", """{"error":"url_required"}""")
                        val name = body.path("name").asText("").trim().ifBlank { manifestUrl.substringAfter("://").substringBefore("/") }
                        Store.updateSettings { st ->
                            if (st.stremioAddons.any { it.manifestUrl == manifestUrl }) st
                            else st.copy(stremioAddons = st.stremioAddons + StremioAddonEntry(manifestUrl, name, true))
                        }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    "toggle" -> {
                        val manifestUrl = body.path("manifestUrl").asText("")
                        val enabled = body.path("enabled").asBoolean(true)
                        Store.updateSettings { st ->
                            st.copy(stremioAddons = st.stremioAddons.map { if (it.manifestUrl == manifestUrl) it.copy(enabled = enabled) else it })
                        }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    "delete" -> {
                        val manifestUrl = body.path("manifestUrl").asText("")
                        Store.updateSettings { st -> st.copy(stremioAddons = st.stremioAddons.filterNot { it.manifestUrl == manifestUrl }) }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    else -> return reply(exchange, 400, "application/json", """{"error":"unknown_action"}""")
                }
                reply(exchange, 200, "application/json", """{"ok":true}""")
            }
            "/api/setup/mediaserver" -> {
                when (action) {
                    "add" -> {
                        val kind = runCatching { MediaServerKind.valueOf(body.path("kind").asText("JELLYFIN").uppercase()) }.getOrDefault(MediaServerKind.JELLYFIN)
                        val serverUrl = body.path("serverUrl").asText("").trim().trimEnd('/')
                        val token = body.path("accessToken").asText("").trim()
                        val userId = body.path("userId").asText("").trim()
                        val userName = body.path("userName").asText("").trim()
                        val name = body.path("name").asText("").trim().ifBlank { kind.name }
                        if (serverUrl.isBlank()) return reply(exchange, 400, "application/json", """{"error":"url_required"}""")
                        val account = MediaServerAccount(
                            id = UUID.randomUUID().toString().take(8),
                            kind = kind,
                            name = name,
                            serverUrl = if (!serverUrl.startsWith("http")) "http://$serverUrl" else serverUrl,
                            accessToken = token,
                            userId = userId,
                            userName = userName,
                            clientId = UUID.randomUUID().toString(),
                            enabled = true,
                        )
                        Store.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts + account) }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    "toggle" -> {
                        val id = body.path("id").asText("")
                        val enabled = body.path("enabled").asBoolean(true)
                        Store.updateSettings { st ->
                            st.copy(mediaServerAccounts = st.mediaServerAccounts.map { if (it.id == id) it.copy(enabled = enabled) else it })
                        }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    "delete" -> {
                        val id = body.path("id").asText("")
                        Store.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts.filterNot { it.id == id }) }
                        bgScope.launch { BuiltinProviders.sync() }
                    }
                    else -> return reply(exchange, 400, "application/json", """{"error":"unknown_action"}""")
                }
                reply(exchange, 200, "application/json", """{"ok":true}""")
            }
            "/api/setup/channels" -> {
                when (action) {
                    "pinCategory" -> Store.togglePinnedIptvCategory(body.path("category").asText(""))
                    "hideCategory" -> Store.toggleHiddenIptvCategory(body.path("category").asText(""))
                    "saveGroup" -> {
                        val name = body.path("name").asText("").trim()
                        val urls = body.path("urls").map { it.asText() }.filter { it.isNotBlank() }
                        if (name.isNotBlank()) {
                            Store.updateSettings { st -> st.copy(customChannelGroups = st.customChannelGroups + (name to urls)) }
                        }
                    }
                    "deleteGroup" -> {
                        val name = body.path("name").asText("").trim()
                        Store.updateSettings { st -> st.copy(customChannelGroups = st.customChannelGroups - name) }
                    }
                    "deduplicate" -> {
                        val groupName = body.path("groupName").asText("Sans doublons").ifBlank { "Sans doublons" }
                        val deduped = runBlocking {
                            val all = PluginManager.providers.filterIsInstance<IptvProvider>().flatMap { p ->
                                runCatching { p.channels() }.getOrDefault(emptyList())
                            }
                            all.groupBy { IptvProvider.channelKey(it.name).ifBlank { it.name.lowercase() } }
                                .values.map { copies ->
                                    copies.maxByOrNull { ch ->
                                        val n = ch.name.lowercase()
                                        when {
                                            "4k" in n || "uhd" in n -> 3
                                            "fhd" in n -> 2
                                            "hd" in n -> 1
                                            else -> 0
                                        }
                                    }!!.url
                                }
                        }
                        Store.updateSettings { st ->
                            st.copy(customChannelGroups = st.customChannelGroups + (groupName to deduped))
                        }
                        return reply(exchange, 200, "application/json", compactJson(mapOf("ok" to true, "kept" to deduped.size)))
                    }
                    else -> return reply(exchange, 400, "application/json", """{"error":"unknown_action"}""")
                }
                reply(exchange, 200, "application/json", """{"ok":true}""")
            }
            else -> reply(exchange, 404, "application/json", """{"error":"not_found"}""")
        }
    }

    /** Self-contained mobile-friendly LAN Web Config & IPTV Playlist Editor served at `GET /setup`. */
    internal fun setupHtmlPage(): String = """<!DOCTYPE html>
<html lang="fr">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MonCloudi — Configuration Web &amp; Playlist</title>
<style>
:root{--bg:#0b0c12;--card:#151722;--hi:#1f2233;--pri:#3d50fa;--txt:#f2f3f8;--mut:#9aa0b4;--ok:#4caf50;--err:#e5484d}
*{box-sizing:border-box}body{margin:0;font-family:system-ui,-apple-system,Segoe UI,sans-serif;background:var(--bg);color:var(--txt);padding:16px}
.wrap{max-width:780px;margin:0 auto}h1{font-size:22px;margin:0 0 4px}.sub{color:var(--mut);font-size:13px;margin:0 0 16px}
.tabs{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:14px}.tab{background:var(--card);border:1px solid #2a2e42;color:var(--txt);padding:8px 14px;border-radius:10px;cursor:pointer;font-weight:600;font-size:13px}
.tab.active{background:var(--pri);border-color:var(--pri)}.card{background:var(--card);border:1px solid #24283b;border-radius:12px;padding:14px;margin-bottom:12px}
input,select{width:100%;padding:9px 11px;border-radius:8px;border:1px solid #2e334a;background:#0f111a;color:var(--txt);margin:4px 0 8px;font-size:14px}
button{background:var(--pri);color:#fff;border:none;padding:9px 14px;border-radius:8px;cursor:pointer;font-weight:600;font-size:13px}
button.sec{background:var(--hi);color:var(--txt)}button.del{background:var(--err)}
.row{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:8px 0;border-bottom:1px solid #222638}.row:last-child{border:none}
.pill{font-size:11px;padding:3px 8px;border-radius:6px;background:var(--hi);color:var(--mut)}.msg{padding:10px;border-radius:8px;margin-bottom:10px;display:none;font-size:13px}
.msg.ok{display:block;background:#16311d;color:#9ee6a8}.msg.err{display:block;background:#3a1619;color:#ff9c9c}
.panel{display:none}.panel.active{display:block}.grid{display:grid;grid-template-columns:1fr 1fr;gap:8px}@media(max-width:560px){.grid{grid-template-columns:1fr}}
</style></head>
<body><div class="wrap">
<h1>MonCloudi · Configuration Web LAN</h1>
<p class="sub">Ajoutez vos comptes IPTV (Xtream / M3U / Stalker), addons Stremio, serveurs Plex/Jellyfin/Emby et gérez vos playlists directement depuis votre téléphone.</p>
<div id="msg" class="msg"></div>
<div class="tabs">
  <button class="tab active" onclick="showTab('iptv',this)">IPTV</button>
  <button class="tab" onclick="showTab('stremio',this)">Stremio</button>
  <button class="tab" onclick="showTab('media',this)">Plex / Jellyfin / Emby</button>
  <button class="tab" onclick="showTab('channels',this)">Éditeur Chaînes</button>
</div>
<div id="iptv" class="panel active">
  <div class="card"><h3>Ajouter un compte IPTV</h3>
    <div class="grid">
      <div><label>Type</label><select id="iptvType" onchange="toggleIptvFields()"><option value="XTREAM">Xtream Codes</option><option value="M3U">Playlist M3U</option><option value="STALKER">Portail Stalker / Ministra</option></select></div>
      <div><label>Nom</label><input id="iptvName" placeholder="Mon IPTV"></div>
    </div>
    <label>URL du serveur / playlist / portail</label><input id="iptvUrl" placeholder="http://serveur:8080">
    <div id="xtreamFields" class="grid">
      <div><label>Utilisateur</label><input id="iptvUser"></div>
      <div><label>Mot de passe</label><input id="iptvPass" type="password"></div>
    </div>
    <div id="stalkerFields" style="display:none"><label>Adresse MAC</label><input id="iptvMac" placeholder="00:1A:79:XX:XX:XX"></div>
    <button onclick="addIptv()">Ajouter le compte IPTV</button>
  </div>
  <div class="card"><h3>Comptes configurés</h3><div id="iptvList"></div></div>
</div>
<div id="stremio" class="panel">
  <div class="card"><h3>Ajouter un addon Stremio</h3>
    <input id="stName" placeholder="Nom (optionnel)">
    <input id="stUrl" placeholder="https://.../manifest.json">
    <button onclick="addStremio()">Ajouter l'addon</button>
  </div>
  <div class="card"><h3>Addons Stremio</h3><div id="stremioList"></div></div>
</div>
<div id="media" class="panel">
  <div class="card"><h3>Ajouter un serveur multimédia</h3>
    <div class="grid">
      <div><label>Type</label><select id="msKind"><option value="JELLYFIN">Jellyfin</option><option value="EMBY">Emby</option><option value="PLEX">Plex</option></select></div>
      <div><label>Nom</label><input id="msName" placeholder="NAS Maison"></div>
    </div>
    <input id="msUrl" placeholder="http://192.168.1.10:8096">
    <div class="grid">
      <div><label>Token d'accès</label><input id="msToken"></div>
      <div><label>User ID (Jellyfin/Emby)</label><input id="msUid"></div>
    </div>
    <button onclick="addMedia()">Ajouter le serveur</button>
  </div>
  <div class="card"><h3>Serveurs connectés</h3><div id="mediaList"></div></div>
</div>
<div id="channels" class="panel">
  <div class="card"><h3>Déduplication &amp; Catégories IPTV</h3>
    <p id="chStats" class="sub"></p>
    <button onclick="deduplicate()">Créer un groupe « Sans doublons » (meilleure qualité)</button>
  </div>
  <div class="card"><h3>Catégories (Épingler / Masquer)</h3><div id="catList"></div></div>
</div>
</div>
<script>
const params=new URLSearchParams(location.search);
let TOKEN=params.get('token')||localStorage.getItem('mc_token')||'';
if(TOKEN)localStorage.setItem('mc_token',TOKEN);
function showTab(id,el){document.querySelectorAll('.panel').forEach(p=>p.classList.remove('active'));document.querySelectorAll('.tab').forEach(t=>t.classList.remove('active'));document.getElementById(id).classList.add('active');el.classList.add('active');}
function toggleIptvFields(){const t=document.getElementById('iptvType').value;document.getElementById('xtreamFields').style.display=t==='XTREAM'?'grid':'none';document.getElementById('stalkerFields').style.display=t==='STALKER'?'block':'none';}
function flash(text,ok=true){const m=document.getElementById('msg');m.textContent=text;m.className='msg '+(ok?'ok':'err');setTimeout(()=>m.className='msg',4000);}
async function api(path,body){const opts={method:body?'POST':'GET',headers:{'X-MonCloudi-Token':TOKEN,'Content-Type':'application/json'}};if(body)opts.body=JSON.stringify(body);const r=await fetch(path,opts);if(r.status===401){TOKEN=prompt('Jeton MonCloudi (affiché sur le PC) :')||'';localStorage.setItem('mc_token',TOKEN);return api(path,body);}return r.json();}
function esc(s){return (s||'').replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));}
async function refresh(){
  const s=await api('/api/setup/state');
  document.getElementById('iptvList').innerHTML=(s.iptvAccounts||[]).map(a=>`<div class="row"><div><b>${'$'}{esc(a.name)}</b> <span class="pill">${'$'}{esc(a.type)}</span><div class="sub" style="margin:2px 0 0">${'$'}{esc(a.url)}</div></div><div><button class="sec" onclick="post('/api/setup/iptv',{action:'toggle',id:'${'$'}{esc(a.id)}',enabled:${'$'}{!a.enabled}})">${'$'}{a.enabled?'Actif':'Inactif'}</button> <button class="del" onclick="post('/api/setup/iptv',{action:'delete',id:'${'$'}{esc(a.id)}'})">Suppr.</button></div></div>`).join('')||'<p class="sub">Aucun compte IPTV.</p>';
  document.getElementById('stremioList').innerHTML=(s.stremioAddons||[]).map(a=>`<div class="row"><div><b>${'$'}{esc(a.name||a.manifestUrl)}</b><div class="sub" style="margin:2px 0 0">${'$'}{esc(a.manifestUrl)}</div></div><button class="del" onclick="post('/api/setup/stremio',{action:'delete',manifestUrl:'${'$'}{esc(a.manifestUrl)}'})">Suppr.</button></div>`).join('')||'<p class="sub">Aucun addon Stremio.</p>';
  document.getElementById('mediaList').innerHTML=(s.mediaServerAccounts||[]).map(a=>`<div class="row"><div><b>${'$'}{esc(a.name)}</b> <span class="pill">${'$'}{esc(a.kind)}</span><div class="sub" style="margin:2px 0 0">${'$'}{esc(a.serverUrl)}</div></div><button class="del" onclick="post('/api/setup/mediaserver',{action:'delete',id:'${'$'}{esc(a.id)}'})">Suppr.</button></div>`).join('')||'<p class="sub">Aucun serveur configuré.</p>';
  document.getElementById('chStats').textContent=`${'$'}{s.channelCount||0} chaînes chargées · ${'$'}{s.duplicateGroups||0} chaîne(s) en doublon détectée(s)`;
  const pinned=new Set(s.pinnedIptvCategories||[]),hidden=new Set(s.hiddenIptvCategories||[]);
  document.getElementById('catList').innerHTML=(s.categories||[]).slice(0,120).map(c=>`<div class="row"><span>${'$'}{esc(c)}</span><div><button class="sec" onclick="post('/api/setup/channels',{action:'pinCategory',category:${'$'}{JSON.stringify(c)}})">${'$'}{pinned.has(c)?'📌 Épinglée':'Épingler'}</button> <button class="sec" onclick="post('/api/setup/channels',{action:'hideCategory',category:${'$'}{JSON.stringify(c)}})">${'$'}{hidden.has(c)?'Masquée':'Masquer'}</button></div></div>`).join('')||'<p class="sub">Chargez un compte IPTV pour gérer ses catégories.</p>';
}
async function post(p,b){const r=await api(p,b);if(r.ok){flash('Modifications enregistrées !');refresh();}else flash('Erreur : '+(r.error||'?'),false);}
function addIptv(){post('/api/setup/iptv',{action:'add',type:iptvType.value,name:iptvName.value,url:iptvUrl.value,username:iptvUser.value,password:iptvPass.value,macAddress:iptvMac.value});}
function addStremio(){post('/api/setup/stremio',{action:'add',name:stName.value,manifestUrl:stUrl.value});}
function addMedia(){post('/api/setup/mediaserver',{action:'add',kind:msKind.value,name:msName.value,serverUrl:msUrl.value,accessToken:msToken.value,userId:msUid.value});}
async function deduplicate(){const r=await api('/api/setup/channels',{action:'deduplicate'});if(r.ok){flash(`Groupe « Sans doublons » créé (${'$'}{r.kept} chaînes uniques) !`);refresh();}}
refresh();
</script></body></html>"""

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
     * Resolved links of a title, ready for TV players (Android TV ExoPlayer / LAN clients):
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
