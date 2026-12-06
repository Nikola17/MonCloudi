package com.moncloudi.tv.providers

import com.fasterxml.jackson.databind.JsonNode
import com.moncloudi.tv.core.StremioAccount
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Stremio account authentication & addon collection sync for Android TV.
 * Supports both QR/code pairing (`link.stremio.com`) and email/password login (`api.strem.io`).
 */
object TvStremioAccountClient {
    private const val API_BASE = "https://api.strem.io/api"
    private const val LINK_BASE = "https://link.stremio.com/api/v2"
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    data class LinkSession(
        val code: String,
        val link: String,
        val qrcodeUrl: String,
    )

    data class RemoteAddon(
        val manifestUrl: String,
        val id: String,
        val name: String,
    )

    data class MergeResult(
        val merged: List<StremioAddonEntry>,
        val added: Int,
        val updated: Int,
        val removed: Int,
        val totalRemote: Int,
    )

    fun normalizeManifestUrl(raw: String): String = StremioHub.normalizeManifestUrl(raw)

    fun isSyncableAddon(transportUrl: String, addonId: String): Boolean {
        val url = transportUrl.trim()
        if (url.isBlank()) return false
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://") && !lower.startsWith("stremio://")) return false
        if (lower.contains("://127.0.0.1") || lower.contains("://localhost") || lower.contains("://[::1]")) return false
        if (addonId.equals("org.stremio.local", ignoreCase = true)) return false
        return true
    }

    fun parseAddonCollection(root: JsonNode): List<RemoteAddon> {
        val addonsNode = root.path("result").path("addons")
        if (!addonsNode.isArray) return emptyList()
        val seen = LinkedHashSet<String>()
        val list = mutableListOf<RemoteAddon>()
        for (item in addonsNode) {
            val transport = item.path("transportUrl").asText("").trim()
            val manifest = item.path("manifest")
            val id = manifest.path("id").asText("").trim()
            if (!isSyncableAddon(transport, id)) continue
            val normalized = normalizeManifestUrl(transport)
            val key = normalized.lowercase()
            if (!seen.add(key)) continue
            val name = manifest.path("name").asText("").trim().ifBlank { id.ifBlank { normalized } }
            list += RemoteAddon(manifestUrl = normalized, id = id, name = name)
        }
        return list
    }

    fun mergeAddons(existing: List<StremioAddonEntry>, remote: List<RemoteAddon>): MergeResult {
        val existingByKey = existing.associateBy { normalizeManifestUrl(it.manifestUrl).lowercase() }
        val remoteByKey = remote.associateBy { it.manifestUrl.lowercase() }

        var added = 0
        var updated = 0
        var removed = 0
        val out = mutableListOf<StremioAddonEntry>()
        val emitted = HashSet<String>()

        for (entry in existing) {
            val key = normalizeManifestUrl(entry.manifestUrl).lowercase()
            if (key in remoteByKey) {
                val r = remoteByKey.getValue(key)
                if (emitted.add(key)) {
                    val upgraded = entry.copy(
                        manifestUrl = r.manifestUrl,
                        name = r.name.ifBlank { entry.name },
                        fromAccount = true,
                    )
                    if (upgraded != entry) updated++
                    out += upgraded
                }
            } else if (!entry.fromAccount) {
                if (emitted.add(key)) out += entry
            } else {
                removed++
            }
        }

        for (r in remote) {
            val key = r.manifestUrl.lowercase()
            if (emitted.add(key)) {
                val prev = existingByKey[key]
                out += StremioAddonEntry(
                    manifestUrl = r.manifestUrl,
                    name = r.name,
                    enabled = prev?.enabled ?: true,
                    fromAccount = true,
                )
                added++
            }
        }

        return MergeResult(merged = out, added = added, updated = updated, removed = removed, totalRemote = remote.size)
    }

    private fun extractApiError(node: JsonNode): String? {
        val err = node.path("error")
        if (err.isMissingNode || err.isNull) return null
        val code = err.path("code").asInt(0)
        val msg = err.path("message").asText("").trim()
        return when (code) {
            1 -> "Session Stremio expirée — reconnectez-vous."
            2 -> "Compte Stremio introuvable (vérifiez l'adresse e-mail)."
            3 -> "Mot de passe Stremio incorrect."
            else -> msg.ifBlank { "Erreur API Stremio (code $code)" }
        }
    }

    private suspend fun postJson(url: String, payload: Map<String, Any?>): JsonNode = withContext(Dispatchers.IO) {
        val body = tvMapper.writeValueAsString(payload).toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            runCatching { tvMapper.readTree(text) }.getOrElse { tvMapper.createObjectNode() }
        }
    }

    private suspend fun getJson(url: String): JsonNode = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            runCatching { tvMapper.readTree(text) }.getOrElse { tvMapper.createObjectNode() }
        }
    }

    suspend fun login(email: String, password: String): StremioAccount {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.isBlank()) {
            throw IllegalArgumentException("Veuillez saisir votre e-mail et votre mot de passe Stremio.")
        }
        val body = postJson(
            "$API_BASE/login",
            mapOf("type" to "Login", "email" to cleanEmail, "password" to password, "facebook" to false),
        )
        extractApiError(body)?.let { throw IllegalStateException(it) }
        val result = body.path("result")
        val authKey = result.path("authKey").asText("").trim()
        if (authKey.isBlank()) throw IllegalStateException("Réponse Stremio invalide (clé de session absente).")
        val user = result.path("user")
        return StremioAccount(
            email = user.path("email").asText(cleanEmail).ifBlank { cleanEmail },
            authKey = authKey,
            userId = user.path("_id").asText(""),
            lastSyncAt = 0L,
        )
    }

    suspend fun createLinkCode(): LinkSession {
        val body = getJson("$LINK_BASE/create?type=Create")
        extractApiError(body)?.let { throw IllegalStateException(it) }
        val res = body.path("result")
        val code = res.path("code").asText("").trim()
        val link = res.path("link").asText("").trim()
        val qr = res.path("qrcode").asText("").trim()
        if (code.isBlank() || link.isBlank()) {
            throw IllegalStateException("Impossible de générer le code de liaison Stremio.")
        }
        return LinkSession(code = code, link = link, qrcodeUrl = qr)
    }

    suspend fun pollLinkCode(code: String): String? {
        val enc = URLEncoder.encode(code.trim(), "UTF-8")
        val body = getJson("$LINK_BASE/read?type=Read&code=$enc")
        val err = body.path("error")
        if (!err.isMissingNode && !err.isNull) {
            val errCode = err.path("code").asInt(0)
            if (errCode == 101 || errCode == 102) return null
            throw IllegalStateException(err.path("message").asText("Erreur de liaison Stremio"))
        }
        val key = body.path("result").path("authKey").asText("").trim()
        return key.takeIf { it.isNotBlank() }
    }

    suspend fun fetchUser(authKey: String): StremioAccount {
        val body = postJson("$API_BASE/getUser", mapOf("type" to "GetUser", "authKey" to authKey))
        extractApiError(body)?.let { throw IllegalStateException(it) }
        val res = body.path("result")
        return StremioAccount(
            email = res.path("email").asText("").ifBlank { "Compte Stremio" },
            authKey = authKey,
            userId = res.path("_id").asText(""),
            lastSyncAt = 0L,
        )
    }

    suspend fun fetchAddonCollection(authKey: String): List<RemoteAddon> {
        val body = postJson(
            "$API_BASE/addonCollectionGet",
            mapOf("type" to "AddonCollectionGet", "authKey" to authKey, "update" to true),
        )
        extractApiError(body)?.let { throw IllegalStateException(it) }
        return parseAddonCollection(body)
    }

    suspend fun syncAccount(account: StremioAccount): MergeResult {
        val remote = fetchAddonCollection(account.authKey)
        val result = mergeAddons(TvStore.settings.stremioAddons, remote)
        val synced = account.copy(lastSyncAt = System.currentTimeMillis())
        TvStore.updateSettings {
            it.copy(
                stremioAccount = synced,
                stremioAddons = result.merged,
            )
        }
        BuiltinProviders.reload()
        TvLogger.info("Compte Stremio synchronisé (${synced.email}) : ${result.totalRemote} addon(s)")
        return result
    }

    suspend fun logout(removeSyncedAddons: Boolean = false) {
        val current = TvStore.settings.stremioAccount
        if (current != null && current.authKey.isNotBlank()) {
            runCatching { postJson("$API_BASE/logout", mapOf("type" to "Logout", "authKey" to current.authKey)) }
        }
        TvStore.updateSettings { st ->
            st.copy(
                stremioAccount = null,
                stremioAddons = if (removeSyncedAddons) st.stremioAddons.filterNot { it.fromAccount } else st.stremioAddons.map { it.copy(fromAccount = false) },
            )
        }
        if (removeSyncedAddons) BuiltinProviders.reload()
    }
}
