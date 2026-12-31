package com.moncloudi.providers

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.app
import com.moncloudi.core.Logger
import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.mapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Reports playback progress back to the personal media servers (Plex / Jellyfin) so "Continue
 * watching" / "Reprise" stays in sync with what is actually watched in MonCloudi.
 * Best-effort only: every call is wrapped so a server hiccup never affects playback.
 * Tokens are never logged.
 */
object MediaServerSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Jellyfin requires a PlaySessionId per playback: one per item, forgotten when stopped. */
    private val jellyfinSessions = ConcurrentHashMap<String, String>()

    /**
     * Reports the current position of the playing item. [api] identifies the account (the provider
     * instance), [data] is the loadLinks payload ("plex|{ratingKey}" / "jf|{itemId}"),
     * [state] is "playing", "paused" or "stopped".
     */
    fun report(api: MainAPI, data: String, positionSec: Double?, durationSec: Double?, state: String) {
        val account = when (api) {
            is PlexProvider -> api.account
            is JellyfinProvider -> api.account
            else -> return
        }
        if (!account.enabled || account.accessToken.isBlank()) return
        val itemId = data.substringAfter('|', "").substringBefore('|')
        if (itemId.isBlank()) return
        scope.launch {
            runCatching {
                when (api) {
                    is PlexProvider -> reportPlex(account, itemId, positionSec, durationSec, state)
                    is JellyfinProvider -> reportJellyfin(account, itemId, positionSec, durationSec, state)
                    else -> Unit
                }
            }.onFailure { Logger.info("Synchro ${account.kind} : ${it.message}") }
        }
    }

    private fun plexHeaders(account: MediaServerAccount) = mapOf(
        "X-Plex-Token" to account.accessToken,
        "X-Plex-Client-Identifier" to account.clientId,
        "X-Plex-Product" to "MonCloudi",
    )

    private fun jellyfinHeaders(account: MediaServerAccount) = buildMap {
        val auth = "MediaBrowser Client=\"MonCloudi\", Device=\"PC\", DeviceId=\"${account.clientId}\", Version=\"5.0.0\", Token=\"${account.accessToken}\""
        put("Authorization", auth)
        put("X-Emby-Authorization", auth)
        if (account.accessToken.isNotBlank()) put("X-Emby-Token", account.accessToken)
        put("Content-Type", "application/json")
    }

    /** Plex timeline: GET /:/timeline?ratingKey=…&key=/library/metadata/…&state=…&time=…&duration=… (ms). */
    private suspend fun reportPlex(account: MediaServerAccount, ratingKey: String, pos: Double?, dur: Double?, state: String) {
        val encKey = URLEncoder.encode("/library/metadata/$ratingKey", Charsets.UTF_8)
        val url = buildString {
            append(account.serverUrl.trimEnd('/')).append("/:/timeline?ratingKey=").append(URLEncoder.encode(ratingKey, Charsets.UTF_8))
            append("&key=").append(encKey)
            append("&identifier=com.plexapp.plugins.library")
            append("&state=").append(state)
            if (pos != null) append("&time=").append((pos * 1000).toLong())
            if (dur != null) append("&duration=").append((dur * 1000).toLong())
        }
        app.get(url, headers = plexHeaders(account), timeout = 10).body.close()
    }

    /** Jellyfin sessions: /Sessions/Playing, then /Progress every report, /Stopped at the end. */
    private suspend fun reportJellyfin(account: MediaServerAccount, itemId: String, pos: Double?, dur: Double?, state: String) {
        val server = account.serverUrl.trimEnd('/')
        val headers = jellyfinHeaders(account)
        val jsonType = "application/json".toMediaType()
        val ticks = ((pos ?: 0.0) * 10_000_000).toLong()
        if (state == "stopped") {
            val sessionId = jellyfinSessions.remove(itemId) ?: UUID.randomUUID().toString()
            val body = mapper.writeValueAsString(
                mapOf("ItemId" to itemId, "PlaySessionId" to sessionId, "PositionTicks" to ticks, "IsPaused" to false),
            )
            runCatching { app.post("$server/Sessions/Playing/Stopped", requestBody = body.toRequestBody(jsonType), headers = headers, timeout = 10).body.close() }
            return
        }
        val sessionId = jellyfinSessions.getOrPut(itemId) {
            val id = UUID.randomUUID().toString()
            val start = mapper.writeValueAsString(
                mapOf("ItemId" to itemId, "PlaySessionId" to id, "Client" to "MonCloudi", "DeviceName" to "PC", "PlayMethod" to "DirectPlay"),
            )
            runCatching { app.post("$server/Sessions/Playing", requestBody = start.toRequestBody(jsonType), headers = headers, timeout = 10).body.close() }
            id
        }
        val body = mapper.writeValueAsString(
            mapOf(
                "ItemId" to itemId,
                "PlaySessionId" to sessionId,
                "PositionTicks" to ticks,
                "IsPaused" to (state == "paused"),
                "PlayMethod" to "DirectPlay",
            ),
        )
        app.post("$server/Sessions/Playing/Progress", requestBody = body.toRequestBody(jsonType), headers = headers, timeout = 10).body.close()
    }
}
