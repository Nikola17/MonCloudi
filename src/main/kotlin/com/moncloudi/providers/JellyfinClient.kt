package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.mapper
import com.lagradost.cloudstream3.app
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Minimal Jellyfin/Emby API client for the settings screen: validates a server URL and logs a
 * user in with username/password. The access token is never logged, and no request URL carries
 * it here (authentication goes through the Authorization header only).
 */
object JellyfinClient {

    /** Successful login, ready to fill a [com.moncloudi.core.MediaServerAccount]. */
    data class Auth(val token: String, val userId: String, val userName: String, val serverName: String)

    /** Normalizes a typed URL: trims spaces and removes the trailing slash. */
    private fun normalize(serverUrl: String): String = serverUrl.trim().trimEnd('/')

    /** Client identification header, without token (login) — the provider adds the token itself. */
    private fun authHeader(clientId: String): String =
        "MediaBrowser Client=\"MonCloudi\", Device=\"PC\", DeviceId=\"$clientId\", Version=\"4.0.0\""

    /**
     * Public server name at the given address, or null when unreachable: used to validate the
     * URL before asking for credentials. Unauthenticated, best-effort call.
     */
    suspend fun serverName(serverUrl: String): String? = runCatching {
        val response = app.get("${normalize(serverUrl)}/System/Info/Public", timeout = 10)
        if (response.code !in 200..299) return@runCatching null
        mapper.readTree(response.text).str("ServerName")
    }.onFailure { Logger.info("Jellyfin : serveur injoignable (${it.message})") }.getOrNull()

    /**
     * Logs in against /Users/AuthenticateByName and returns the token and user details.
     * Throws a clear French error on failure (bad credentials, unreachable server…); the
     * settings screen displays [Throwable.message] as-is.
     */
    suspend fun authenticate(serverUrl: String, clientId: String, username: String, password: String): Auth {
        val server = normalize(serverUrl)
        require(server.isNotEmpty()) { "Adresse du serveur vide." }
        val body = mapper.writeValueAsString(mapOf("Username" to username, "Pw" to password))
            .toRequestBody("application/json".toMediaType())
        val response = try {
            app.post(
                "$server/Users/AuthenticateByName",
                requestBody = body,
                headers = mapOf("Authorization" to authHeader(clientId)),
                timeout = 15,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            error("Serveur injoignable : vérifiez l'adresse et que Jellyfin est démarré.")
        }
        if (response.code == 401) error("Identifiant ou mot de passe incorrect.")
        if (response.code !in 200..299) error("Connexion refusée par le serveur (HTTP ${response.code}).")
        val root = try {
            mapper.readTree(response.text)
        } catch (e: Throwable) {
            error("Réponse illisible du serveur Jellyfin.")
        }
        return Auth(
            token = root.str("AccessToken") ?: error("Le serveur n'a pas retourné de token d'accès."),
            userId = root.get("User").str("Id") ?: error("Le serveur n'a pas retourné l'identifiant utilisateur."),
            userName = root.get("User").str("Name") ?: username,
            serverName = root.str("ServerId") ?: "",
        )
    }
}
