package com.moncloudi.tv.providers

import com.fasterxml.jackson.module.kotlin.readValue
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.IptvType
import com.moncloudi.tv.core.MediaServerAccount
import com.moncloudi.tv.core.MediaServerKind
import com.moncloudi.tv.core.NuvioRepoEntry
import com.moncloudi.tv.core.Profile
import com.moncloudi.tv.core.StremioAccount
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.TvTrackerAccount
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 6-digit AES-256-GCM LAN Sync Encryption (PBKDF2WithHmacSHA256 key derivation + 12-byte random IV + 128-bit GCM tag).
 * Pure JVM crypto (no Android-only dependencies) — directly unit-testable and compatible with Desktop CompanionServer.
 */
object TvLanSyncCrypto {
    data class EncryptedEnvelope(
        val salt: String = "",
        val iv: String = "",
        val ciphertext: String = "",
    )

    private val rng = SecureRandom()
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 65_536

    fun generateSixDigitCode(): String = "%06d".format(rng.nextInt(1_000_000))

    private fun deriveKey(sixDigitCode: String, salt: ByteArray): SecretKeySpec {
        val clean = sixDigitCode.trim()
        require(clean.length == 6 && clean.all(Char::isDigit)) { "Le code de synchronisation doit comporter exactement 6 chiffres." }
        val spec = PBEKeySpec(clean.toCharArray(), salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    /** Desktop CompanionServer wire-compatible AES-256-GCM envelope (`{salt, iv, ciphertext}`). */
    fun encryptEnvelope(plaintext: String, sixDigitCode: String): EncryptedEnvelope {
        val salt = ByteArray(SALT_LEN).also(rng::nextBytes)
        val iv = ByteArray(IV_LEN).also(rng::nextBytes)
        val key = deriveKey(sixDigitCode, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return EncryptedEnvelope(
            salt = enc.encodeToString(salt),
            iv = enc.encodeToString(iv),
            ciphertext = enc.encodeToString(ciphertext),
        )
    }

    fun decryptEnvelope(envelope: EncryptedEnvelope, sixDigitCode: String): String {
        val dec = Base64.getDecoder()
        val salt = dec.decode(envelope.salt.trim())
        val iv = dec.decode(envelope.iv.trim())
        val ciphertext = dec.decode(envelope.ciphertext.trim())
        val key = deriveKey(sixDigitCode, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    fun encrypt(plaintext: String, sixDigitCode: String): String {
        val salt = ByteArray(SALT_LEN).also(rng::nextBytes)
        val iv = ByteArray(IV_LEN).also(rng::nextBytes)
        val key = deriveKey(sixDigitCode, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val out = ByteArray(SALT_LEN + IV_LEN + ciphertext.size)
        System.arraycopy(salt, 0, out, 0, SALT_LEN)
        System.arraycopy(iv, 0, out, SALT_LEN, IV_LEN)
        System.arraycopy(ciphertext, 0, out, SALT_LEN + IV_LEN, ciphertext.size)
        return Base64.getEncoder().encodeToString(out)
    }

    fun decrypt(encoded: String, sixDigitCode: String): String {
        val bytes = Base64.getDecoder().decode(encoded.trim())
        require(bytes.size > SALT_LEN + IV_LEN + 16) { "Charge utile chiffrée invalide." }
        val salt = bytes.copyOfRange(0, SALT_LEN)
        val iv = bytes.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
        val ciphertext = bytes.copyOfRange(SALT_LEN + IV_LEN, bytes.size)
        val key = deriveKey(sixDigitCode, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val plain = cipher.doFinal(ciphertext)
        return String(plain, Charsets.UTF_8)
    }

    fun buildConfigJson(): String {
        val s = TvStore.settings
        val bundle = mapOf(
            "profiles" to s.profiles,
            "currentProfile" to s.currentProfile,
            "theme" to s.theme,
            "primaryColor" to s.primaryColor,
            "stremioAccount" to s.stremioAccount,
            "stremioAddons" to s.stremioAddons,
            "nuvioRepos" to s.nuvioRepos,
            "iptvAccounts" to s.iptvAccounts,
            "mediaServerAccounts" to s.mediaServerAccounts,
            "traktAccount" to s.traktAccount,
            "simklAccount" to s.simklAccount,
            "favoriteTeams" to s.favoriteTeams,
            "sourcePreferences" to s.sourcePreferences,
            "preferredQuality" to s.preferredQuality,
        )
        return tvMapper.writeValueAsString(bundle)
    }

    fun mergeConfigJson(json: String): String {
        val outer = tvMapper.readTree(json)
        // Support both flat config JSON and Desktop CompanionServer's {"accounts": {...}, "snapshot": {...}} envelope
        val root = if (outer.has("accounts") && outer.path("accounts").isObject) outer.path("accounts") else outer
        var importedIptv = 0
        var importedStremio = 0
        var importedMedia = 0
        TvStore.updateSettings { s ->
            val remoteProfiles: List<Profile> = runCatching { tvMapper.readValue<List<Profile>>(root.path("profiles").toString()) }.getOrDefault(emptyList())
            val remoteIptv: List<IptvAccount> = runCatching { tvMapper.readValue<List<IptvAccount>>(root.path("iptvAccounts").toString()) }.getOrDefault(emptyList())
            val remoteMedia: List<MediaServerAccount> = runCatching { tvMapper.readValue<List<MediaServerAccount>>(root.path("mediaServerAccounts").toString()) }.getOrDefault(emptyList())
            val remoteStremio: List<StremioAddonEntry> = runCatching { tvMapper.readValue<List<StremioAddonEntry>>(root.path("stremioAddons").toString()) }.getOrDefault(emptyList())
            val remoteStremioAcc: StremioAccount? = runCatching {
                root.path("stremioAccount").takeIf { !it.isNull && !it.isMissingNode }?.let { tvMapper.treeToValue(it, StremioAccount::class.java) }
            }.getOrNull()
            val remoteNuvio: List<NuvioRepoEntry> = runCatching { tvMapper.readValue<List<NuvioRepoEntry>>(root.path("nuvioRepos").toString()) }.getOrDefault(emptyList())
            val remoteTrakt: TvTrackerAccount? = runCatching {
                root.path("traktAccount").takeIf { !it.isNull && !it.isMissingNode }?.let { tvMapper.treeToValue(it, TvTrackerAccount::class.java) }
            }.getOrNull()
            val remoteSimkl: TvTrackerAccount? = runCatching {
                root.path("simklAccount").takeIf { !it.isNull && !it.isMissingNode }?.let { tvMapper.treeToValue(it, TvTrackerAccount::class.java) }
            }.getOrNull()
            val remoteTeams: Set<String> = runCatching { tvMapper.readValue<Set<String>>(root.path("favoriteTeams").toString()) }.getOrDefault(emptySet())

            importedIptv = remoteIptv.size
            importedStremio = remoteStremio.size
            importedMedia = remoteMedia.size

            s.copy(
                profiles = if (remoteProfiles.isNotEmpty()) (s.profiles + remoteProfiles).distinctBy { it.id } else s.profiles,
                iptvAccounts = (s.iptvAccounts + remoteIptv).distinctBy { it.id.ifBlank { it.url } },
                mediaServerAccounts = (s.mediaServerAccounts + remoteMedia).distinctBy { it.id.ifBlank { it.serverUrl } },
                stremioAddons = (s.stremioAddons + remoteStremio).distinctBy { it.manifestUrl.lowercase() },
                stremioAccount = remoteStremioAcc ?: s.stremioAccount,
                nuvioRepos = (s.nuvioRepos + remoteNuvio).distinctBy { it.url.lowercase() },
                traktAccount = remoteTrakt ?: s.traktAccount,
                simklAccount = remoteSimkl ?: s.simklAccount,
                favoriteTeams = s.favoriteTeams + remoteTeams,
                theme = root.path("theme").asText().ifBlank { s.theme },
                primaryColor = root.path("primaryColor").asLong(s.primaryColor),
            )
        }
        return "Config synchronisée ($importedIptv IPTV, $importedStremio Stremio, $importedMedia serveur(s))"
    }
}

/**
 * Lightweight embedded LAN HTTP Setup & Sync Server running directly on Android TV (`java.net.ServerSocket`):
 * - Scan the QR code on TV with a phone browser to add IPTV (Xtream / M3U / Stalker), Stremio addons, Plex/Jellyfin/Emby
 * - Or transfer full configuration using a 6-digit AES-GCM encrypted sync code!
 */
object TvLanSetupServer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val executor = Executors.newCachedThreadPool { Thread(it, "tv-lan-setup").apply { isDaemon = true } }
    private val rng = SecureRandom()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var port: Int = 0
        private set
    @Volatile var syncCode: String = TvLanSyncCrypto.generateSixDigitCode()
        private set
    @Volatile var sessionToken: String = generateToken()
        private set
    @Volatile var lastEvent: String = ""
        private set

    private val failedAttempts = AtomicInteger(0)
    @Volatile private var lockedUntilMs: Long = 0L

    private fun generateToken(): String = ByteArray(16).also(rng::nextBytes).joinToString("") { "%02x".format(it) }

    val isRunning: Boolean get() = serverSocket?.isClosed == false

    fun lanIpAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    fun webUrl(): String? = if (!isRunning || port <= 0) null else "http://${lanIpAddress() ?: "127.0.0.1"}:$port/?token=$sessionToken"

    fun regenerateCode(): String {
        syncCode = TvLanSyncCrypto.generateSixDigitCode()
        failedAttempts.set(0)
        lockedUntilMs = 0L
        return syncCode
    }

    internal fun resetRateLimitForTest() {
        failedAttempts.set(0)
        lockedUntilMs = 0L
    }

    private fun isLocalAddress(addr: java.net.InetAddress?): Boolean =
        addr != null && (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress)

    private fun checkAndVerifySyncCode(candidate: String): Pair<Int, String>? {
        val now = System.currentTimeMillis()
        if (now < lockedUntilMs) {
            return 429 to """{"error":"Trop de tentatives. Réessayez dans une minute."}"""
        }
        val clean = candidate.trim()
        if (clean.length != 6 || clean != syncCode) {
            val count = failedAttempts.incrementAndGet()
            if (count >= 5) {
                lockedUntilMs = now + 60_000L
                syncCode = TvLanSyncCrypto.generateSixDigitCode()
                failedAttempts.set(0)
                return 429 to """{"error":"Trop de tentatives — code régénéré sur la TV."}"""
            }
            return 401 to """{"error":"Code à 6 chiffres incorrect"}"""
        }
        failedAttempts.set(0)
        return null
    }

    @Synchronized
    fun start(preferredPort: Int = 8788): String? {
        if (isRunning) return webUrl()
        if (syncCode.length != 6) syncCode = TvLanSyncCrypto.generateSixDigitCode()
        if (sessionToken.length < 16) sessionToken = generateToken()
        for (p in (preferredPort until preferredPort + 10) + 0) {
            val sock = runCatching { ServerSocket(p) }.getOrNull() ?: continue
            serverSocket = sock
            port = sock.localPort
            executor.submit { acceptLoop(sock) }
            TvLogger.info("Serveur Setup TV LAN démarré sur http://${lanIpAddress() ?: "127.0.0.1"}:$port/")
            return webUrl()
        }
        return null
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        port = 0
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: break
            executor.submit {
                runCatching { handleClient(client) }.onFailure { TvLogger.info("LAN setup req: ${it.message}") }
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = 10_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()

        fun readLine(): String? {
            val buf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8")
                if (b == '\n'.code) break
                if (b != '\r'.code) buf.write(b)
            }
            return buf.toString("UTF-8")
        }

        val requestLine = readLine() ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val rawPath = parts[1]
        val path = rawPath.substringBefore('?')
        val query = rawPath.substringAfter('?', "").split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

        val headers = HashMap<String, String>()
        while (true) {
            val h = readLine() ?: break
            if (h.isEmpty()) break
            val idx = h.indexOf(':')
            if (idx > 0) headers[h.substring(0, idx).trim().lowercase()] = h.substring(idx + 1).trim()
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 2 * 1024 * 1024) ?: 0
        val bodyBytes = ByteArray(contentLength)
        var offset = 0
        while (offset < contentLength) {
            val n = input.read(bodyBytes, offset, contentLength - offset)
            if (n <= 0) break
            offset += n
        }
        val bodyStr = String(bodyBytes, 0, offset, Charsets.UTF_8)

        fun respond(status: Int, statusText: String, contentType: String, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = buildString {
                append("HTTP/1.1 $status $statusText\r\n")
                append("Content-Type: $contentType; charset=utf-8\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(head.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }

        if (!isLocalAddress(socket.inetAddress)) {
            respond(403, "Forbidden", "application/json", """{"error":"Réseau local uniquement"}""")
            return
        }

        if (method == "OPTIONS") {
            respond(204, "No Content", "text/plain", "")
            return
        }

        val providedToken = headers["x-moncloudi-token"].orEmpty().ifBlank { query["token"].orEmpty() }
        val tokenAuthorized = sessionToken.isNotBlank() && providedToken == sessionToken

        when {
            (path == "/" || path == "/setup") && method == "GET" -> {
                if (!tokenAuthorized) {
                    respond(401, "Unauthorized", "text/html", "<!doctype html><html><body style='background:#0b0d14;color:#fff;font-family:sans-serif;padding:32px'><h2>Accès protégé</h2><p>Scannez le QR code affiché sur votre TV pour ouvrir la page de configuration sécurisée.</p></body></html>")
                    return
                }
                respond(200, "OK", "text/html", setupHtmlPage(sessionToken))
            }
            path == "/api/status" && method == "GET" -> {
                if (!tokenAuthorized) {
                    respond(401, "Unauthorized", "application/json", """{"error":"Jeton d'appairage requis"}""")
                    return
                }
                val s = TvStore.settings
                val statusJson = tvMapper.writeValueAsString(
                    mapOf(
                        "device" to "MonCloudi Android TV",
                        "iptvCount" to s.iptvAccounts.size,
                        "stremioCount" to s.stremioAddons.size,
                        "mediaServerCount" to s.mediaServerAccounts.size,
                        "syncCodeReady" to true,
                    ),
                )
                respond(200, "OK", "application/json", statusJson)
            }
            path.startsWith("/api/sync/code/") && method == "GET" -> {
                val code = path.removePrefix("/api/sync/code/").trim('/')
                checkAndVerifySyncCode(code)?.let { (st, err) ->
                    respond(st, if (st == 429) "Too Many Requests" else "Unauthorized", "application/json", err)
                    return
                }
                val envelope = TvLanSyncCrypto.encryptEnvelope(TvLanSyncCrypto.buildConfigJson(), code)
                respond(200, "OK", "application/json", tvMapper.writeValueAsString(envelope))
            }
            path == "/api/sync/export" && method == "GET" -> {
                val code = query["code"].orEmpty().trim()
                checkAndVerifySyncCode(code)?.let { (st, err) ->
                    respond(st, if (st == 429) "Too Many Requests" else "Unauthorized", "application/json", err)
                    return
                }
                val encrypted = TvLanSyncCrypto.encrypt(TvLanSyncCrypto.buildConfigJson(), code)
                respond(200, "OK", "application/json", tvMapper.writeValueAsString(mapOf("payload" to encrypted)))
            }
            path == "/api/sync/import" && method == "POST" -> {
                val node = runCatching { tvMapper.readTree(bodyStr) }.getOrNull()
                val code = node?.path("code")?.asText()?.trim().orEmpty()
                val payload = node?.path("payload")?.asText()?.trim().orEmpty()
                checkAndVerifySyncCode(code)?.let { (st, err) ->
                    respond(st, if (st == 429) "Too Many Requests" else "Unauthorized", "application/json", err)
                    return
                }
                if (payload.isBlank()) {
                    respond(400, "Bad Request", "application/json", """{"error":"Charge utile manquante"}""")
                    return
                }
                runCatching {
                    val plain = TvLanSyncCrypto.decrypt(payload, code)
                    val msg = TvLanSyncCrypto.mergeConfigJson(plain)
                    lastEvent = msg
                    scope.launch { BuiltinProviders.reload() }
                    respond(200, "OK", "application/json", tvMapper.writeValueAsString(mapOf("ok" to true, "message" to msg)))
                }.onFailure {
                    respond(400, "Bad Request", "application/json", """{"error":"Échec déchiffrement (code invalide ?)"}""")
                }
            }
            path == "/api/setup/iptv" && method == "POST" -> {
                if (!tokenAuthorized) {
                    respond(401, "Unauthorized", "application/json", """{"error":"Jeton d'appairage requis"}""")
                    return
                }
                val n = runCatching { tvMapper.readTree(bodyStr) }.getOrNull()
                val url = n?.path("url")?.asText()?.trim().orEmpty()
                if (url.isBlank()) {
                    respond(400, "Bad Request", "application/json", """{"error":"URL manquante"}""")
                    return
                }
                val typeStr = n?.path("type")?.asText("XTREAM")?.uppercase() ?: "XTREAM"
                val type = runCatching { IptvType.valueOf(typeStr) }.getOrDefault(IptvType.XTREAM)
                val acc = IptvAccount(
                    id = UUID.randomUUID().toString().take(8),
                    name = n?.path("name")?.asText()?.trim()?.ifBlank { "IPTV" } ?: "IPTV",
                    type = type,
                    url = url,
                    username = n?.path("username")?.asText()?.trim().orEmpty(),
                    password = n?.path("password")?.asText()?.trim().orEmpty(),
                    macAddress = n?.path("macAddress")?.asText()?.trim().orEmpty(),
                    enabled = true,
                )
                TvStore.updateSettings { st -> st.copy(iptvAccounts = st.iptvAccounts + acc) }
                lastEvent = "IPTV ajouté depuis le téléphone : ${acc.name}"
                scope.launch { BuiltinProviders.reload() }
                respond(200, "OK", "application/json", tvMapper.writeValueAsString(mapOf("ok" to true, "message" to "IPTV « ${acc.name} » ajouté !")))
            }
            path == "/api/setup/stremio" && method == "POST" -> {
                if (!tokenAuthorized) {
                    respond(401, "Unauthorized", "application/json", """{"error":"Jeton d'appairage requis"}""")
                    return
                }
                val n = runCatching { tvMapper.readTree(bodyStr) }.getOrNull()
                val rawUrl = n?.path("url")?.asText()?.trim().orEmpty()
                if (rawUrl.isBlank()) {
                    respond(400, "Bad Request", "application/json", """{"error":"URL manifest manquante"}""")
                    return
                }
                val normalized = StremioHub.normalizeManifestUrl(rawUrl)
                val name = n?.path("name")?.asText()?.trim()?.ifBlank { normalized } ?: normalized
                TvStore.updateSettings { st ->
                    st.copy(stremioAddons = st.stremioAddons.filterNot { it.manifestUrl.equals(normalized, true) } + StremioAddonEntry(normalized, name, true))
                }
                lastEvent = "Addon Stremio ajouté : $name"
                scope.launch { BuiltinProviders.reload() }
                respond(200, "OK", "application/json", tvMapper.writeValueAsString(mapOf("ok" to true, "message" to "Addon Stremio ajouté !")))
            }
            path == "/api/setup/media-server" && method == "POST" -> {
                if (!tokenAuthorized) {
                    respond(401, "Unauthorized", "application/json", """{"error":"Jeton d'appairage requis"}""")
                    return
                }
                val n = runCatching { tvMapper.readTree(bodyStr) }.getOrNull()
                val serverUrl = n?.path("serverUrl")?.asText()?.trim()?.trimEnd('/').orEmpty()
                val token = n?.path("token")?.asText()?.trim().orEmpty()
                if (serverUrl.isBlank() || token.isBlank()) {
                    respond(400, "Bad Request", "application/json", """{"error":"URL ou jeton manquant"}""")
                    return
                }
                val kind = runCatching { MediaServerKind.valueOf(n?.path("kind")?.asText("JELLYFIN")?.uppercase() ?: "JELLYFIN") }
                    .getOrDefault(MediaServerKind.JELLYFIN)
                val acc = MediaServerAccount(
                    id = UUID.randomUUID().toString().take(8),
                    kind = kind,
                    name = n?.path("name")?.asText()?.trim()?.ifBlank { kind.name } ?: kind.name,
                    serverUrl = serverUrl,
                    accessToken = token,
                    userId = n?.path("userId")?.asText()?.trim().orEmpty(),
                    userName = n?.path("userName")?.asText()?.trim().orEmpty(),
                    clientId = UUID.randomUUID().toString(),
                    enabled = true,
                )
                TvStore.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts + acc) }
                lastEvent = "Serveur ${kind.name} ajouté : ${acc.name}"
                scope.launch { BuiltinProviders.reload() }
                respond(200, "OK", "application/json", tvMapper.writeValueAsString(mapOf("ok" to true, "message" to "Serveur ${acc.name} ajouté !")))
            }
            else -> respond(404, "Not Found", "text/plain", "Not Found")
        }
    }

    private fun setupHtmlPage(token: String): String = """<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MonCloudi TV — Configuration Rapide</title>
<style>
body{background:#0b0d14;color:#f4f5fa;font-family:-apple-system,BlinkMacSystemFont,sans-serif;max-width:560px;margin:0 auto;padding:20px}
h1{font-size:22px;margin:0 0 6px} .sub{color:#a0a0a8;font-size:13px;margin-bottom:20px}
.card{background:#171a26;border:1px solid #2b3045;border-radius:14px;padding:16px;margin-bottom:16px}
h2{font-size:16px;margin:0 0 12px;color:#8c9eff}
input,select,textarea{width:100%;box-sizing:border-box;background:#0e1019;color:#fff;border:1px solid #30364f;border-radius:8px;padding:10px;margin-bottom:10px;font-size:14px}
button{width:100%;background:#3d50fa;color:#fff;border:0;border-radius:8px;padding:11px;font-size:15px;font-weight:600;cursor:pointer}
.msg{margin-top:8px;font-size:13px;color:#4caf50}
</style></head><body>
<h1>MonCloudi Android TV</h1>
<div class="sub">Configurez facilement votre TV depuis votre téléphone (réseau local uniquement).</div>

<div class="card"><h2>1. Ajouter un compte IPTV (Xtream / M3U / Stalker)</h2>
<select id="iptvType"><option value="XTREAM">Xtream Codes</option><option value="M3U">Playlist M3U</option><option value="STALKER">Portail Stalker / Ministra</option></select>
<input id="iptvName" placeholder="Nom (ex : Mon IPTV)">
<input id="iptvUrl" placeholder="URL serveur ou playlist .m3u">
<input id="iptvUser" placeholder="Identifiant (Xtream)">
<input id="iptvPass" placeholder="Mot de passe (Xtream)" type="password">
<input id="iptvMac" placeholder="Adresse MAC (Stalker ex : 00:1A:79:XX:XX:XX)">
<button onclick="send('/api/setup/iptv',{type:v('iptvType'),name:v('iptvName'),url:v('iptvUrl'),username:v('iptvUser'),password:v('iptvPass'),macAddress:v('iptvMac')},'m1')">Envoyer sur la TV</button>
<div id="m1" class="msg"></div></div>

<div class="card"><h2>2. Ajouter un addon Stremio</h2>
<input id="stName" placeholder="Nom de l'addon">
<input id="stUrl" placeholder="https://…/manifest.json ou stremio://…">
<button onclick="send('/api/setup/stremio',{name:v('stName'),url:v('stUrl')},'m2')">Ajouter sur la TV</button>
<div id="m2" class="msg"></div></div>

<div class="card"><h2>3. Ajouter un serveur Plex / Jellyfin / Emby</h2>
<select id="msKind"><option value="JELLYFIN">Jellyfin</option><option value="EMBY">Emby</option><option value="PLEX">Plex</option></select>
<input id="msName" placeholder="Nom du serveur">
<input id="msUrl" placeholder="http://192.168.1.x:8096">
<input id="msToken" placeholder="Jeton API / X-Plex-Token">
<input id="msUid" placeholder="User ID (Jellyfin / Emby)">
<button onclick="send('/api/setup/media-server',{kind:v('msKind'),name:v('msName'),serverUrl:v('msUrl'),token:v('msToken'),userId:v('msUid')},'m3')">Ajouter sur la TV</button>
<div id="m3" class="msg"></div></div>

<div class="card"><h2>4. Transfert chiffré par code à 6 chiffres</h2>
<input id="syncCode" placeholder="Code à 6 chiffres affiché sur la TV" maxlength="6">
<textarea id="syncPayload" rows="3" placeholder="Collez ici un bloc chiffré AES-GCM…"></textarea>
<button onclick="send('/api/sync/import',{code:v('syncCode'),payload:v('syncPayload')},'m4')">Importer sur la TV</button>
<div id="m4" class="msg"></div></div>

<script>
const TOKEN='${token}';
const v=id=>document.getElementById(id).value.trim();
async function send(url,data,msgId){
  const el=document.getElementById(msgId); el.textContent='Envoi…';
  try{
    const r=await fetch(url,{method:'POST',headers:{'Content-Type':'application/json','X-MonCloudi-Token':TOKEN},body:JSON.stringify(data)});
    const j=await r.json(); el.textContent=j.message||j.error||'OK';
  }catch(e){ el.textContent='Erreur : '+e; }
}
</script></body></html>"""
}
