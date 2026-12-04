package com.moncloudi.tv.core

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType

val tvMapper = jacksonObjectMapper()
    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    .enable(SerializationFeature.INDENT_OUTPUT)

data class RepositoryEntry(
    val name: String = "",
    val url: String = "",
)

data class InstalledPlugin(
    val internalName: String = "",
    val name: String = "",
    val version: Int = 0,
    val url: String = "",
    val repositoryUrl: String? = null,
    val description: String? = null,
    val language: String? = null,
    val iconUrl: String? = null,
    val authors: List<String> = emptyList(),
)

data class Profile(
    val id: String = "default",
    val name: String = "Défaut",
    val color: Long = 0xFF3D50FA,
    val avatar: String = "classic_smile",
    val pin: String? = null,
    val kids: Boolean = false,
    val maxAge: Int = 12,
)

enum class IptvType { XTREAM, M3U }

data class IptvAccount(
    val id: String = "",
    val name: String = "",
    val type: IptvType = IptvType.XTREAM,
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = true,
    val userAgent: String = "",
    val showLive: Boolean = true,
    val showMovies: Boolean = true,
    val showSeries: Boolean = true,
    val hiddenKeywords: String = "",
) {
    val hiddenKeywordList: List<String>
        get() = hiddenKeywords.split(',', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}

data class StremioAddonEntry(
    val manifestUrl: String = "",
    val name: String = "",
    val enabled: Boolean = true,
)

data class TvSettings(
    val repositories: List<RepositoryEntry> = emptyList(),
    val installedPlugins: List<InstalledPlugin> = emptyList(),
    val stremioAddons: List<StremioAddonEntry> = emptyList(),
    val iptvAccounts: List<IptvAccount> = emptyList(),
    val homeProvider: String? = null,
    val preferredQuality: Int? = null, // null = best
    val autoPlayNextEpisode: Boolean = true,
    val resumePlayback: Boolean = true,
    val audioLanguages: String = "fr,fre,fra,french",
    val subtitleLanguages: String = "fr,fre,fra,french",
    val tmdbApiKey: String = "",
    val nsfw: Boolean = false,
    val profiles: List<Profile> = listOf(Profile()),
    val currentProfile: String = "default",
    val askProfileAtStartup: Boolean = true,
)

data class SavedItem(
    val apiName: String = "",
    val name: String = "",
    val url: String = "",
    val posterUrl: String? = null,
    val type: TvType = TvType.Movie,
    val year: Int? = null,
)

data class HistoryEntry(
    val item: SavedItem = SavedItem(),
    val episodeLabel: String? = null,
    val episodeData: String? = null,
    val watchedAt: Long = System.currentTimeMillis(),
)

data class WatchProgress(
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val fraction: Float get() = if (durationSec > 0) (positionSec / durationSec).coerceIn(0.0, 1.0).toFloat() else 0f
    val finished: Boolean get() = durationSec > 0 && positionSec / durationSec >= 0.90
}

data class LibraryData(
    val favorites: List<SavedItem> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val progress: Map<String, WatchProgress> = emptyMap(),
)

data class PlayableLink(
    val name: String,
    val url: String,
    val quality: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    val referer: String = "",
    val isLive: Boolean = false,
    val mimeType: String? = null,
)

data class ExternalSubtitle(
    val label: String,
    val url: String,
    val lang: String = "",
)

data class PlaySession(
    val title: String,
    val subtitle: String? = null,
    val apiName: String,
    val itemUrl: String,
    val posterUrl: String? = null,
    val type: TvType = TvType.Movie,
    val episodeData: String,
    val links: List<PlayableLink>,
    val subtitles: List<ExternalSubtitle> = emptyList(),
    val isLive: Boolean = false,
    val resumeFromSec: Double = 0.0,
    val nextEpisode: (() -> Unit)? = null,
)

fun LoadResponse.toSavedItem() = SavedItem(
    apiName = apiName,
    name = name,
    url = url,
    posterUrl = posterUrl,
    type = type,
    year = year,
)

fun SearchResponse.toSavedItem() = SavedItem(
    apiName = apiName,
    name = name,
    url = url,
    posterUrl = posterUrl,
    type = type ?: TvType.Movie,
)
