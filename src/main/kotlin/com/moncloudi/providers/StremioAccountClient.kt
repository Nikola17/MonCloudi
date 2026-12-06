package com.moncloudi.providers

import com.fasterxml.jackson.databind.JsonNode
import com.moncloudi.core.Logger
import com.moncloudi.core.Store
import com.moncloudi.core.StremioAccount
import com.moncloudi.core.StremioAddonEntry
import com.moncloudi.sync.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * Stremio account authentication & addon collection synchronization client.
 *
 * Uses Stremio's official API (`api.strem.io` and `link.stremio.com`):
 * - Email/password sign-in (`POST /api/login`)
 * - QR / 4-character pairing code sign-in (`GET link.stremio.com/api/v2/create` + `/read`)
 * - Addon collection pull (`POST /api/addonCollectionGet`)
 * - Clean session sign-out (`POST /api/logout`)
 */
object StremioAccountClient {
    private const val API_BASE = "https://api.strem.io/api"
    private const val LINK_BASE = "https://link.stremio.com/api/v2"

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

    /** Normalizes any Stremio addon transport URL (`stremio://` → `https://`, ensures `/manifest.json`). */
    fun normalizeManifestUrl(raw: String): String {
        val trimmed = raw.trim().replaceFirst(Regex("^stremio://", RegexOption.IGNORE_CASE), "https://")
        return if (trimmed.endsWith("/manifest.json", ignoreCase = true)) trimmed else trimmed.trimEnd('/') + "/manifest.json"
    }

    /** Filters out device-local Stremio built-in addons (e.g. `127.0.0.1` / `org.stremio.local`) that cannot work remotely. */
    fun isSyncableAddon(transportUrl: String, addonId: String): Boolean {
        val url = transportUrl.trim()
        if (url.isBlank()) return false
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://") && !lower.startsWith("stremio://")) return false
        if (lower.contains("://127.0.0.1") || lower.contains("://localhost") || lower.contains("://[::1]")) return false
        if (addonId.equals("org.stremio.local", ignoreCase = true)) return false
        return true
    }

    /** Parses the JSON response of `addonCollectionGet` into syncable [RemoteAddon] entries. */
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

    /**
     * Merges [remote] account addons into the user's [existing] addon list:
     * - Preserves manually-added local addons (`fromAccount == false`).
     * - Preserves each addon's `enabled` toggle across re-syncs.
     * - Removes old `fromAccount == true` entries deleted on the Stremio account.
     */
    fun mergeAddons(existing: List<StremioAddonEntry>, remote: List<RemoteAddon>): MergeResult {
        val existingByKey = existing.associateBy { normalizeManifestUrl(it.manifestUrl).lowercase() }
        val remoteByKey = remote.associateBy { it.manifestUrl.lowercase() }

        var added = 0
        var updated = 0
        var removed = 0
        val out = mutableListOf<StremioAddonEntry>()
        val emitted = HashSet<String>()

        // 1. Keep local manual addons (unless superseded by an identical URL from the account).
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

        // 2. Append new addons from the Stremio account in account order.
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

        return MergeResult(
            merged = out,
            added = added,
            updated = updated,
            removed = removed,
            totalRemote = remote.size,
        )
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

    /** Authenticates with Stremio email + password and returns the session account. */
    suspend fun login(email: String, password: String): StremioAccount {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.isBlank()) {
            throw IllegalArgumentException("Veuillez saisir votre e-mail et votre mot de passe Stremio.")
        }
        val payload = mapOf(
            "type" to "Login",
            "email" to cleanEmail,
            "password" to password,
            "facebook" to false,
        )
        val resp = Http.call("POST", "$API_BASE/login", body = Http.jsonBody(payload))
        extractApiError(resp.body)?.let { throw IllegalStateException(it) }
        val result = resp.body.path("result")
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

    /** Creates a temporary 4-character pairing session on `link.stremio.com`. */
    suspend fun createLinkCode(): LinkSession {
        val resp = Http.call("GET", "$LINK_BASE/create?type=Create")
        extractApiError(resp.body)?.let { throw IllegalStateException(it) }
        val res = resp.body.path("result")
        val code = res.path("code").asText("").trim()
        val link = res.path("link").asText("").trim()
        val qr = res.path("qrcode").asText("").trim()
        if (code.isBlank() || link.isBlank()) {
            throw IllegalStateException("Impossible de générer le code de liaison Stremio.")
        }
        return LinkSession(code = code, link = link, qrcodeUrl = qr)
    }

    /**
     * Polls `link.stremio.com` once for [code].
     * Returns the user's `authKey` once confirmed on their phone/browser, or `null` while still pending.
     */
    suspend fun pollLinkCode(code: String): String? {
        val enc = URLEncoder.encode(code.trim(), Charsets.UTF_8)
        val resp = Http.call("GET", "$LINK_BASE/read?type=Read&code=$enc")
        val err = resp.body.path("error")
        if (!err.isMissingNode && !err.isNull) {
            val errCode = err.path("code").asInt(0)
            // Code 101 ("Invalid or expired token") is returned while waiting for user confirmation.
            if (errCode == 101 || errCode == 102) return null
            throw IllegalStateException(err.path("message").asText("Erreur de liaison Stremio"))
        }
        val key = resp.body.path("result").path("authKey").asText("").trim()
        return key.takeIf { it.isNotBlank() }
    }

    /** Fetches profile details (`email`, `_id`) for an `authKey` returned by QR link login. */
    suspend fun fetchUser(authKey: String): StremioAccount {
        val payload = mapOf("type" to "GetUser", "authKey" to authKey)
        val resp = Http.call("POST", "$API_BASE/getUser", body = Http.jsonBody(payload))
        extractApiError(resp.body)?.let { throw IllegalStateException(it) }
        val res = resp.body.path("result")
        return StremioAccount(
            email = res.path("email").asText("").ifBlank { "Compte Stremio" },
            authKey = authKey,
            userId = res.path("_id").asText(""),
            lastSyncAt = 0L,
        )
    }

    /** Fetches the user's complete addon collection from Stremio servers. */
    suspend fun fetchAddonCollection(authKey: String): List<RemoteAddon> {
        val payload = mapOf("type" to "AddonCollectionGet", "authKey" to authKey, "update" to true)
        val resp = Http.call("POST", "$API_BASE/addonCollectionGet", body = Http.jsonBody(payload))
        extractApiError(resp.body)?.let { throw IllegalStateException(it) }
        return parseAddonCollection(resp.body)
    }

    /** Pulls the remote addon collection, merges it into [Store], and reloads active providers. */
    suspend fun syncAccount(account: StremioAccount): MergeResult {
        val remote = fetchAddonCollection(account.authKey)
        val result = mergeAddons(Store.settings.stremioAddons, remote)
        val syncedAccount = account.copy(lastSyncAt = System.currentTimeMillis())
        Store.updateSettings {
            it.copy(
                stremioAccount = syncedAccount,
                stremioAddons = result.merged,
            )
        }
        withContext(Dispatchers.IO) { BuiltinProviders.sync() }
        Logger.info("Compte Stremio synchronisé (${syncedAccount.email}) : ${result.totalRemote} addon(s) (+${result.added}, -${result.removed})")
        return result
    }

    /** Logs out from Stremio (best-effort API call) and clears local credentials. */
    suspend fun logout(removeSyncedAddons: Boolean = false) {
        val current = Store.settings.stremioAccount
        if (current != null && current.authKey.isNotBlank()) {
            runCatching {
                Http.call("POST", "$API_BASE/logout", body = Http.jsonBody(mapOf("type" to "Logout", "authKey" to current.authKey)))
            }
        }
        Store.updateSettings { st ->
            st.copy(
                stremioAccount = null,
                stremioAddons = if (removeSyncedAddons) st.stremioAddons.filterNot { it.fromAccount } else st.stremioAddons.map { it.copy(fromAccount = false) },
            )
        }
        if (removeSyncedAddons) {
            withContext(Dispatchers.IO) { BuiltinProviders.sync() }
        }
    }
}
