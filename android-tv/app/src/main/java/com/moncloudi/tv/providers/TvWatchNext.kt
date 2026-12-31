package com.moncloudi.tv.providers

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.HistoryEntry
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import java.net.URLEncoder

/**
 * Publishes Continue Watching entries to Android TV / Google TV's native "Watch Next" launcher row
 * (`content://android.media.tv/watch_next_program`).
 * Safely guarded on non-TV phones/tablets, older Android APIs (< 26), and JVM unit tests.
 */
object TvWatchNext {
    private val WATCH_NEXT_URI: Uri = Uri.parse("content://android.media.tv/watch_next_program")

    fun syncEntry(
        context: Context?,
        entry: HistoryEntry,
        positionSec: Double,
        durationSec: Double,
    ) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (entry.item.type == TvType.Live || durationSec <= 30.0) return
        runCatching {
            val pm = context.packageManager
            val isTv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            if (!isTv) return
            val resolver = context.contentResolver
            val internalId = "${entry.item.apiName}|${entry.item.url}"
            val deepLink = "moncloudi://open?api=${URLEncoder.encode(entry.item.apiName, "UTF-8")}&url=${URLEncoder.encode(entry.item.url, "UTF-8")}"

            // If finished (> 90%), remove from Watch Next
            if (positionSec / durationSec >= 0.90) {
                resolver.delete(WATCH_NEXT_URI, "internal_provider_id = ?", arrayOf(internalId))
                return
            }

            val isEpisode = entry.item.type in setOf(TvType.TvSeries, TvType.Anime, TvType.AsianDrama, TvType.Cartoon)
            val values = ContentValues().apply {
                put("internal_provider_id", internalId)
                put("type", if (isEpisode) 3 else 0) // TYPE_TV_EPISODE = 3, TYPE_MOVIE = 0
                put("watch_next_type", 0) // WATCH_NEXT_TYPE_CONTINUE = 0
                put("title", entry.item.name)
                entry.episodeLabel?.let { put("short_description", it) }
                entry.item.posterUrl?.takeIf { it.startsWith("http") }?.let { put("poster_art_uri", it) }
                put("intent_uri", deepLink)
                put("duration_millis", (durationSec * 1000.0).toLong())
                put("last_playback_position_millis", (positionSec * 1000.0).toLong())
                put("last_engagement_time_utc_millis", System.currentTimeMillis())
                put("browsable", 1)
            }

            val updated = resolver.update(WATCH_NEXT_URI, values, "internal_provider_id = ?", arrayOf(internalId))
            if (updated == 0) {
                resolver.insert(WATCH_NEXT_URI, values)
            }
        }.onFailure { TvLogger.info("Watch Next ignoré : ${it.message}") }
    }

    fun syncContinueWatching(context: Context? = TvStore.appContext) {
        if (context == null) return
        val recent = TvStore.library.history.firstOrNull { it.item.type != TvType.Live && it.episodeData != null } ?: return
        val data = recent.episodeData ?: return
        val prog = TvStore.progressOf(recent.item.apiName, data) ?: return
        syncEntry(context, recent, prog.positionSec, prog.durationSec)
    }
}
