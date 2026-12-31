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

    /**
     * Redeems a one-time 6-digit encrypted LAN sync code from [peerUrl], decrypts the AES-256-GCM
     * envelope using [code], imports accounts/profiles/settings, and merges the library.
     */
    suspend fun importWithSyncCode(peerUrl: String, code: String): String = withContext(Dispatchers.IO) {
        val cleanCode = code.filter(Char::isDigit)
        if (cleanCode.length != 6) return@withContext "Le code doit contenir exactement 6 chiffres."
        val base = peerUrl.trim().trimEnd('/').let { if (!it.startsWith("http")) "http://$it" else it }
        val envelope = runCatching {
            val res = app.get("$base/api/sync/code/$cleanCode", timeout = 15, cacheTime = 0)
            if (res.code == 404) {
                runCatching { res.body.close() }
                return@withContext "Code invalide ou expiré."
            }
            if (res.code == 429) {
                runCatching { res.body.close() }
                return@withContext "Trop de tentatives : générez un nouveau code."
            }
            if (res.code != 200) {
                runCatching { res.body.close() }
                error("HTTP ${res.code}")
            }
            mapper.readValue(res.text, CompanionServer.EncryptedSyncEnvelope::class.java)
        }.getOrElse { return@withContext "Impossible de joindre $base : ${it.message}" }

        val decrypted = runCatching { CompanionServer.decryptWithCode(envelope, cleanCode) }
            .getOrElse { return@withContext "Déchiffrement refusé : code incorrect." }
        val root = runCatching { mapper.readTree(decrypted) }
            .getOrElse { return@withContext "Contenu synchronisé illisible." }

        // Merge accounts, profiles, IPTV, Stremio, media servers, and custom groups.
        val accountsNode = root.get("accounts")
        if (accountsNode != null && accountsNode.isObject) {
            applyAccountsNode(accountsNode)
        }
        // Merge library & taste snapshot.
        val snapshotNode = root.get("snapshot")
        if (snapshotNode != null && snapshotNode.isObject) {
            runCatching {
                val snap = mapper.treeToValue(snapshotNode, SyncSnapshot::class.java)
                FolderSync.mergeFrom(snap)
            }
        }
        runCatching { com.moncloudi.providers.BuiltinProviders.sync() }
        "Configuration et bibliothèque importées avec succès !"
    }

    internal fun applyAccountsNode(accounts: com.fasterxml.jackson.databind.JsonNode) {
        val refIptv = object : com.fasterxml.jackson.core.type.TypeReference<List<com.moncloudi.core.IptvAccount>>() {}
        val refStremio = object : com.fasterxml.jackson.core.type.TypeReference<List<com.moncloudi.core.StremioAddonEntry>>() {}
        val refMedia = object : com.fasterxml.jackson.core.type.TypeReference<List<com.moncloudi.core.MediaServerAccount>>() {}
        val refNuvio = object : com.fasterxml.jackson.core.type.TypeReference<List<com.moncloudi.core.NuvioRepoEntry>>() {}
        val refProfiles = object : com.fasterxml.jackson.core.type.TypeReference<List<com.moncloudi.core.Profile>>() {}
        val refTeams = object : com.fasterxml.jackson.core.type.TypeReference<Set<String>>() {}
        val refGroups = object : com.fasterxml.jackson.core.type.TypeReference<Map<String, List<String>>>() {}

        com.moncloudi.core.Store.updateSettings { st ->
            var next = st
            accounts.get("iptvAccounts")?.takeIf { it.isArray }?.let { node ->
                val incoming = mapper.convertValue(node, refIptv)
                val merged = (st.iptvAccounts + incoming).distinctBy { it.id.ifBlank { it.url } }
                next = next.copy(iptvAccounts = merged)
            }
            accounts.get("stremioAddons")?.takeIf { it.isArray }?.let { node ->
                val incoming = mapper.convertValue(node, refStremio)
                val merged = (st.stremioAddons + incoming).distinctBy { it.manifestUrl }
                next = next.copy(stremioAddons = merged)
            }
            accounts.get("mediaServerAccounts")?.takeIf { it.isArray }?.let { node ->
                val incoming = mapper.convertValue(node, refMedia)
                val merged = (st.mediaServerAccounts + incoming).distinctBy { it.id.ifBlank { it.serverUrl } }
                next = next.copy(mediaServerAccounts = merged)
            }
            accounts.get("nuvioRepos")?.takeIf { it.isArray }?.let { node ->
                val incoming = mapper.convertValue(node, refNuvio)
                val merged = (st.nuvioRepos + incoming).distinctBy { it.url }
                next = next.copy(nuvioRepos = merged)
            }
            accounts.get("profiles")?.takeIf { it.isArray && it.size() > 0 }?.let { node ->
                val incoming = mapper.convertValue(node, refProfiles)
                val merged = (st.profiles + incoming).distinctBy { it.id }
                next = next.copy(profiles = merged)
            }
            accounts.get("favoriteTeams")?.takeIf { it.isArray }?.let { node ->
                next = next.copy(favoriteTeams = st.favoriteTeams + mapper.convertValue(node, refTeams))
            }
            accounts.get("pinnedIptvCategories")?.takeIf { it.isArray }?.let { node ->
                next = next.copy(pinnedIptvCategories = st.pinnedIptvCategories + mapper.convertValue(node, refTeams))
            }
            accounts.get("hiddenIptvCategories")?.takeIf { it.isArray }?.let { node ->
                next = next.copy(hiddenIptvCategories = st.hiddenIptvCategories + mapper.convertValue(node, refTeams))
            }
            accounts.get("customChannelGroups")?.takeIf { it.isObject }?.let { node ->
                next = next.copy(customChannelGroups = st.customChannelGroups + mapper.convertValue(node, refGroups))
            }
            next
        }
    }
}
