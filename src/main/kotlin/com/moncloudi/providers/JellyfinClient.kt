package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.mapper
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URLEncoder

/**
 * Jellyfin/Emby API client for the settings screen: LAN UDP auto-discovery (port 7359),
 * passwordless Quick Connect, and username/password login. Tokens travel only in headers and
 * are never logged.
 */
object JellyfinClient {

    /** Successful login, ready to fill a [com.moncloudi.core.MediaServerAccount]. */
    data class Auth(val token: String, val userId: String, val userName: String, val serverName: String)

    /** A Jellyfin server discovered on the local network via UDP broadcast (port 7359). */
    data class DiscoveredServer(val name: String, val address: String, val id: String = "")

    /** Pending Quick Connect code (shown to the user while polling). */
    data class QuickConnectSession(val code: String, val secret: String)

    /** Normalizes a typed URL: trims spaces and removes the trailing slash. */
    private fun normalize(serverUrl: String): String = serverUrl.trim().trimEnd('/')

    /** Client identification headers for Jellyfin and Emby (both Authorization & X-Emby-Authorization). */
    private fun authHeaders(clientId: String, isEmby: Boolean = false): Map<String, String> {
        val value = "MediaBrowser Client=\"MonCloudi\", Device=\"PC\", DeviceId=\"$clientId\", Version=\"5.0.0\""
        return if (isEmby) mapOf("X-Emby-Authorization" to value, "Authorization" to value)
        else mapOf("Authorization" to value, "X-Emby-Authorization" to value)
    }

    /**
     * Broadcasts Jellyfin & Emby UDP discovery probes on port 7359 to auto-discover servers on LAN.
     * Best-effort: returns empty list if broadcast is unavailable or no server answers.
     */
    suspend fun discoverLanServers(timeoutMs: Int = 1_500, isEmby: Boolean = false): List<DiscoveredServer> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredServer>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val target = InetAddress.getByName("255.255.255.255")
                val probes = if (isEmby) listOf("who is EmbyServer?", "Who is JellyfinServer?") else listOf("Who is JellyfinServer?", "who is EmbyServer?")
                probes.forEach { probe ->
                    val payload = probe.toByteArray(Charsets.UTF_8)
                    socket.send(DatagramPacket(payload, payload.size, target, 7359))
                }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val node = runCatching { mapper.readTree(text) }.getOrNull() ?: continue
                        val address = node.str("Address")?.trimEnd('/') ?: continue
                        val name = node.str("Name") ?: address
                        val id = node.str("Id") ?: address
                        found[address] = DiscoveredServer(name = name, address = address, id = id)
                    } catch (_: java.net.SocketTimeoutException) {
                        // Keep listening until deadline.
                    }
                }
            }
        }
        found.values.toList()
    }

    /**
     * Public server name at the given address, or null when unreachable: used to validate the
     * URL before asking for credentials. Unauthenticated, best-effort call.
     */
    suspend fun serverName(serverUrl: String): String? = runCatching {
        val response = app.get("${normalize(serverUrl)}/System/Info/Public", timeout = 10)
        if (response.code !in 200..299) {
            runCatching { response.body.close() }
            return@runCatching null
        }
        mapper.readTree(response.text).str("ServerName")
    }.onFailure { Logger.info("Jellyfin : serveur injoignable (${it.message})") }.getOrNull()

    /** Initiates Jellyfin Quick Connect (returns 6-character code + secret). */
    suspend fun quickConnectInitiate(serverUrl: String, clientId: String): QuickConnectSession {
        val server = normalize(serverUrl)
        require(server.isNotEmpty()) { "Adresse du serveur vide." }
        val response = try {
            app.post(
                "$server/QuickConnect/Initiate",
                requestBody = "{}".toRequestBody("application/json".toMediaType()),
                headers = authHeaders(clientId),
                timeout = 15,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            error("Serveur Jellyfin injoignable : vérifiez son adresse.")
        }
        if (response.code == 401 || response.code == 404) {
            runCatching { response.body.close() }
            error("Quick Connect n'est pas activé sur ce serveur Jellyfin (activez-le dans Tableau de bord → Général).")
        }
        if (response.code !in 200..299) {
            runCatching { response.body.close() }
            error("Quick Connect refusé par le serveur (HTTP ${response.code}).")
        }
        val root = runCatching { mapper.readTree(response.text) }.getOrNull() ?: error("Réponse Quick Connect illisible.")
        val code = root.str("Code") ?: error("Code Quick Connect absent.")
        val secret = root.str("Secret") ?: error("Secret Quick Connect absent.")
        return QuickConnectSession(code = code, secret = secret)
    }

    /** Polls Quick Connect once; returns Auth as soon as the user approved the code, else null. */
    suspend fun pollQuickConnect(serverUrl: String, clientId: String, secret: String): Auth? {
        val server = normalize(serverUrl)
        val encoded = URLEncoder.encode(secret, Charsets.UTF_8)
        val check = runCatching {
            app.get("$server/QuickConnect/Connect?secret=$encoded", headers = authHeaders(clientId), timeout = 10, cacheTime = 0)
        }.getOrNull() ?: return null
        if (check.code !in 200..299) {
            runCatching { check.body.close() }
            return null
        }
        val node = runCatching { mapper.readTree(check.text) }.getOrNull() ?: return null
        if (!node.path("Authenticated").asBoolean(false)) return null

        val body = mapper.writeValueAsString(mapOf("Secret" to secret)).toRequestBody("application/json".toMediaType())
        val authRes = app.post(
            "$server/Users/AuthenticateWithQuickConnect",
            requestBody = body,
            headers = authHeaders(clientId),
            timeout = 15,
        )
        if (authRes.code !in 200..299) {
            runCatching { authRes.body.close() }
            error("Authentification Quick Connect refusée (HTTP ${authRes.code}).")
        }
        return parseAuth(server, mapper.readTree(authRes.text), fallbackUser = "")
    }

    /**
     * Logs in against /Users/AuthenticateByName and returns the token and user details.
     * Throws a clear French error on failure (bad credentials, unreachable server…); the
     * settings screen displays [Throwable.message] as-is.
     */
    suspend fun authenticate(serverUrl: String, clientId: String, username: String, password: String, isEmby: Boolean = false): Auth {
        val brand = if (isEmby) "Emby" else "Jellyfin"
        val server = normalize(serverUrl)
        require(server.isNotEmpty()) { "Adresse du serveur vide." }
        val body = mapper.writeValueAsString(mapOf("Username" to username, "Pw" to password))
            .toRequestBody("application/json".toMediaType())
        val response = try {
            app.post(
                "$server/Users/AuthenticateByName",
                requestBody = body,
                headers = authHeaders(clientId, isEmby),
                timeout = 15,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            error("Serveur injoignable : vérifiez l'adresse et que $brand est démarré.")
        }
        if (response.code == 401) {
            runCatching { response.body.close() }
            error("Identifiant ou mot de passe incorrect.")
        }
        if (response.code !in 200..299) {
            runCatching { response.body.close() }
            error("Connexion refusée par le serveur (HTTP ${response.code}).")
        }
        val root = try {
            mapper.readTree(response.text)
        } catch (e: Throwable) {
            error("Réponse illisible du serveur $brand.")
        }
        return parseAuth(server, root, fallbackUser = username, defaultBrand = brand)
    }

    private suspend fun parseAuth(server: String, root: com.fasterxml.jackson.databind.JsonNode, fallbackUser: String, defaultBrand: String = "Jellyfin"): Auth {
        val realName = serverName(server)?.takeIf { it.isNotBlank() }
            ?: runCatching { java.net.URI(server).host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: defaultBrand
        return Auth(
            token = root.str("AccessToken") ?: error("Le serveur n'a pas retourné de token d'accès."),
            userId = root.get("User").str("Id") ?: error("Le serveur n'a pas retourné l'identifiant utilisateur."),
            userName = root.get("User").str("Name") ?: fallbackUser,
            serverName = realName,
        )
    }
}
