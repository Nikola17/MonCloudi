package com.moncloudi.sync

import com.moncloudi.core.Logger
import com.moncloudi.core.mapper
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Client side of the companion server: pairing URIs (QR code), two-way library sync with the
 * other computer, and watch-party room polling. Every request carries the shared token in the
 * `X-MonCloudi-Token` header; the token never travels in a URL.
 */
object CompanionClient {
    private const val SCHEME = "moncloudi://companion"

    /** Pairing URI carried by the QR code: address of the server + shared token. */
    fun pairingUri(url: String, token: String): String =
        "$SCHEME?url=${URLEncoder.encode(url, Charsets.UTF_8)}&token=${URLEncoder.encode(token, Charsets.UTF_8)}"

    /** Reads a pairing URI back into (server address, token); null when malformed. */
    fun parsePairing(uri: String): Pair<String, String>? {
        if (!uri.startsWith("$SCHEME?")) return null
        val params = uri.substringAfter('?').split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
        val url = params["url"]?.takeIf { it.startsWith("http") } ?: return null
        val token = params["token"]?.takeIf { it.isNotBlank() } ?: return null
        return url.trimEnd('/') to token
    }

    private fun headers(token: String) = mapOf("X-MonCloudi-Token" to token)

    /** Pulls the peer's snapshot, merges it locally, pushes the merged result back. Short status. */
    suspend fun syncWith(peerUrl: String, token: String): String = withContext(Dispatchers.IO) {
        val base = peerUrl.trimEnd('/')
        val remote = runCatching {
            val response = app.get("$base/api/sync/bundle", headers = headers(token), timeout = 15)
            if (response.code != 200) {
                runCatching { response.body.close() }
                error("HTTP ${response.code}")
            }
            mapper.readValue(response.text, SyncSnapshot::class.java)
        }.getOrElse { return@withContext "Impossible de lire ${base} : ${it.message}" }
        val merged = FolderSync.mergeFrom(remote)
        val pushed = runCatching {
            val response = app.post(
                "$base/api/sync/merge",
                headers = headers(token) + ("Content-Type" to "application/json"),
                requestBody = mapper.writeValueAsString(merged).toRequestBody("application/json".toMediaType()),
                timeout = 15,
            )
            (response.code == 200).also { runCatching { response.body.close() } }
        }.getOrDefault(false)
        if (pushed) "Synchronisé avec ${remote.device.ifBlank { "l'autre ordinateur" }}" 
        else "Fusionné localement, mais le renvoi a échoué"
    }

    /** Current state of a watch-party room on the peer, or null when unreachable / empty. */
    suspend fun roomState(peerUrl: String, token: String, room: String): WatchParty.RoomState? = withContext(Dispatchers.IO) {
        runCatching {
            val response = app.get(
                "${peerUrl.trimEnd('/')}/api/watchparty/${URLEncoder.encode(room, Charsets.UTF_8)}",
                headers = headers(token),
                timeout = 8,
            )
            if (response.code != 200) {
                runCatching { response.body.close() }
                return@runCatching null
            }
            mapper.readValue(response.text, WatchParty.RoomState::class.java)
        }.onFailure { Logger.info("Watch Party : salon illisible (${it.message})") }.getOrNull()
    }
}
