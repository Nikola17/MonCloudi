package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.mapper
import com.lagradost.cloudstream3.app
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client de l'API plex.tv : liaison d'un compte par code (à valider sur plex.tv/link),
 * liste des serveurs du compte et nom du profil. Utilisé par l'écran des paramètres.
 *
 * Le jeton d'accès circule dans l'en-tête X-Plex-Token et n'apparaît jamais dans les
 * messages journalisés : seuls le contexte français et la classe de l'exception y figurent.
 */
object PlexClient {
    private const val TV_BASE = "https://plex.tv/api/v2"

    /** Code de liaison en attente d'être validé par l'utilisateur sur plex.tv/link. */
    data class Pin(val id: String, val code: String)

    /** Serveur Plex du compte ; [url] est la meilleure URI de connexion trouvée. */
    data class Server(val name: String, val url: String, val local: Boolean)

    /** En-têtes plex.tv : MonCloudi s'identifie, le jeton s'ajoute lorsqu'on le connaît. */
    private fun tvHeaders(clientId: String, token: String? = null): Map<String, String> = buildMap {
        put("X-Plex-Product", "MonCloudi")
        put("X-Plex-Client-Identifier", clientId)
        put("Accept", "application/json")
        if (!token.isNullOrBlank()) put("X-Plex-Token", token)
    }

    /**
     * Crée un code de liaison à afficher à l'utilisateur (validation sur plex.tv/link).
     * Lance une erreur française claire si plex.tv ne répond pas ou refuse la création.
     */
    suspend fun createPin(clientId: String): Pin {
        val response = try {
            // Corps JSON vide : plex.tv n'attend que les en-têtes et le paramètre strong.
            app.post(
                "$TV_BASE/pins?strong=true",
                requestBody = "{}".toRequestBody("application/json".toMediaType()),
                headers = tvHeaders(clientId),
                timeout = 30,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            throw IllegalStateException("Impossible de contacter plex.tv : vérifiez votre connexion internet.")
        }
        if (response.code !in 200..299) {
            throw IllegalStateException("plex.tv a refusé la création du code (HTTP ${response.code}).")
        }
        val root = runCatching { mapper.readTree(response.text) }.getOrNull()
            ?: throw IllegalStateException("Réponse illisible de plex.tv.")
        val id = root.str("id") ?: throw IllegalStateException("Réponse de plex.tv invalide (identifiant du code absent).")
        val code = root.str("code") ?: throw IllegalStateException("Réponse de plex.tv invalide (code absent).")
        return Pin(id, code)
    }

    /**
     * Interroge le code une fois : retourne le jeton d'accès quand l'utilisateur a validé
     * sur plex.tv/link, null tant que la validation est en attente. Lance une erreur
     * française si plex.tv ne répond pas ou si le code a expiré.
     */
    suspend fun pollPin(clientId: String, pinId: String): String? {
        val response = try {
            app.get("$TV_BASE/pins/$pinId", headers = tvHeaders(clientId), timeout = 30, cacheTime = 0)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            throw IllegalStateException("Impossible de contacter plex.tv : vérifiez votre connexion internet.")
        }
        when (response.code) {
            in 200..299 -> Unit
            404 -> throw IllegalStateException("Ce code de liaison a expiré : recommencez la liaison.")
            else -> throw IllegalStateException("plex.tv a répondu l'erreur HTTP ${response.code}.")
        }
        val root = runCatching { mapper.readTree(response.text) }.getOrNull() ?: return null
        return root.str("authToken")?.takeIf { it.isNotBlank() }
    }

    /**
     * Serveurs Plex du compte. Pour chacun, la meilleure URI parmi celles annoncées :
     * locale d'abord, puis sans relais, puis https préféré à http à égalité.
     */
    suspend fun servers(token: String, clientId: String): List<Server> {
        val response = try {
            app.get(
                "$TV_BASE/resources?includeHttps=1&includeRelay=1",
                headers = tvHeaders(clientId, token),
                timeout = 30,
                cacheTime = 0,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            throw IllegalStateException("Impossible de contacter plex.tv : vérifiez votre connexion internet.")
        }
        if (response.code !in 200..299) {
            throw IllegalStateException("plex.tv a refusé la liste des serveurs (HTTP ${response.code}) : le jeton est peut-être expiré, reconnectez le compte.")
        }
        val root = runCatching { mapper.readTree(response.text) }.getOrNull()
            ?: throw IllegalStateException("Réponse illisible de plex.tv.")
        // La réponse est un tableau JSON à la racine ; certaines réponses l'enveloppent dans "items".
        val items = if (root.isArray) root.toList() else root.get("items").items()
        return items.mapNotNull { item ->
            // "provides" liste les rôles de l'appareil ("server", "player"…) séparés par des virgules.
            if (item.str("provides")?.contains("server") != true) return@mapNotNull null
            val name = item.str("name") ?: return@mapNotNull null
            val best = item.get("connections").items().mapNotNull { c ->
                val uri = c.str("uri")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Connection(
                    uri = uri,
                    local = c.path("local").asBoolean(false),
                    relay = c.path("relay").asBoolean(false),
                    https = uri.startsWith("https://", ignoreCase = true),
                )
            }.sortedWith(
                compareByDescending<Connection> { it.local }
                    .thenBy { it.relay }
                    .thenByDescending { it.https },
            ).firstOrNull() ?: return@mapNotNull null
            Server(name = name, url = best.uri.trimEnd('/'), local = best.local)
        }
    }

    /**
     * Nom du profil plex.tv : username, sinon title, sinon l'email avant le @.
     * Best-effort : null si le profil est illisible.
     */
    suspend fun userName(token: String, clientId: String): String? {
        val root = try {
            val response = app.get("$TV_BASE/user", headers = tvHeaders(clientId, token), timeout = 30, cacheTime = 0)
            if (response.code !in 200..299) return null
            runCatching { mapper.readTree(response.text) }.getOrNull() ?: return null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Logger.info("Plex : profil illisible (${t.javaClass.simpleName})")
            return null
        }
        return root.str("username")
            ?: root.str("title")
            ?: root.str("email")?.substringBefore('@')?.takeIf { it.isNotBlank() }
    }

    /** Une URI de connexion parmi celles qu'annonce un serveur. */
    private data class Connection(val uri: String, val local: Boolean, val relay: Boolean, val https: Boolean)
}
