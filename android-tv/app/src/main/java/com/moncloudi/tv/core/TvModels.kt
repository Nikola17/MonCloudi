package com.moncloudi.tv.core

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType

// Mapper compact (pas d'INDENT_OUTPUT) : les écritures disque fréquentes (library, settings) ne paient plus le pretty-print.
val tvMapper = jacksonObjectMapper()
    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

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
    val blockUnrated: Boolean = false,
    val hiddenProviders: Set<String> = emptySet(),
)

enum class IptvType { XTREAM, M3U, STALKER }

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
    val macAddress: String = "",
) {
    val hiddenKeywordList: List<String>
        get() = hiddenKeywords.split(',', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}

data class StremioAccount(
    val email: String = "",
    val authKey: String = "",
    val userId: String = "",
    val lastSyncAt: Long = 0,
) {
    val connected: Boolean get() = authKey.isNotBlank()
}

data class StremioAddonEntry(
    val manifestUrl: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val fromAccount: Boolean = false,
)

enum class MediaServerKind { PLEX, JELLYFIN, EMBY }

data class TvTrackerAccount(
    val clientId: String = "",
    val clientSecret: String = "",
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiresAt: Long = 0L,
    val userName: String? = null,
) {
    val connected: Boolean get() = !accessToken.isNullOrBlank()
}

data class TvProgramReminder(
    val id: String = "",
    val apiName: String = "",
    val channelId: String = "",
    val channelName: String = "",
    val channelLogo: String? = null,
    val streamUrl: String = "",
    val programTitle: String = "",
    val startMs: Long = 0L,
    val stopMs: Long = 0L,
)

data class OfflineDownloadEntry(
    val id: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val posterUrl: String? = null,
    val filePath: String = "",
    val sourceUrl: String = "",
    val isRecording: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val sizeBytes: Long = 0L,
    val durationSec: Double = 0.0,
    val status: String = "COMPLETED",
)

data class LiveEpgSlot(
    val channelIndex: Int,
    val channelName: String,
    val group: String,
    val logo: String? = null,
    val currentTitle: String? = null,
    val currentTime: String? = null,
    val nextTitle: String? = null,
    val progress: Float = 0f,
)

data class MediaServerAccount(
    val id: String = "",
    val kind: MediaServerKind = MediaServerKind.PLEX,
    val name: String = "",
    val serverUrl: String = "",
    val alternateUrls: List<String> = emptyList(),
    val accessToken: String = "",
    val userId: String = "",
    val userName: String = "",
    val clientId: String = "",
    val enabled: Boolean = true,
)

data class NuvioRepoEntry(
    val url: String = "",
    val name: String = "",
    val enabled: Boolean = true,
)

data class SourcePreferences(
    val preferLocalServers: Boolean = true,
    val preferredLanguages: List<String> = listOf("VF", "VFF", "MULTI", "VOSTFR"),
    val excludeCamTs: Boolean = true,
    val maxFileSizeGb: Double = 0.0,
    val prefetchOnDetailsOpen: Boolean = true,
)

data class SkipSegment(val kind: String, val start: Double, val stop: Double)

/** Mirror of Desktop Settings so Android TV matches PC 1:1. */
data class TvSettings(
    val repositories: List<RepositoryEntry> = emptyList(),
    val installedPlugins: List<InstalledPlugin> = emptyList(),
    val stremioAddons: List<StremioAddonEntry> = emptyList(),
    val stremioAccount: StremioAccount? = null,
    val iptvAccounts: List<IptvAccount> = emptyList(),
    val mediaServerAccounts: List<MediaServerAccount> = emptyList(),
    val nuvioRepos: List<NuvioRepoEntry> = emptyList(),
    val disabledNuvioPlugins: List<String> = emptyList(),
    val homeProvider: String? = null,
    val autoUpdatePlugins: Boolean = true,

    // Général & Pont PC LAN
    val language: String = "fr",
    val searchHistoryEnabled: Boolean = true,
    val checkAppUpdates: Boolean = true,
    val companionHostUrl: String = "",
    val companionToken: String = "",

    // Lecteur & Sous-titres (parité PC)
    val preferredQuality: Int? = null, // null = meilleure
    val sourcePreferences: SourcePreferences = SourcePreferences(),
    val autoPlayBestSource: Boolean = true,
    val autoPlayNextEpisode: Boolean = true,
    val resumePlayback: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val nightAudioMode: Boolean = false,
    val autoFrameRate: Boolean = false,
    val statsForNerds: Boolean = false,
    val audioLanguages: String = "fr,fre,fra,french",
    val subtitleLanguages: String = "fr,fre,fra,french",
    val subtitleSize: Int = 55, // 35..80 mapped onto ExoPlayer fractional text size
    val subtitleColor: Long = 0xFFFFFFFF,
    val subtitleOutlineColor: Long = 0xFF000000,
    val subtitleBackground: Int = 0, // 0..100 %
    val subtitleBold: Boolean = false,
    val subtitleDelaySec: Float = 0.0f,

    // Fournisseurs
    val providerLanguages: Set<String> = emptySet(),
    val preferredMedia: Set<String> = emptySet(),
    val nsfw: Boolean = false,

    // Disposition (exact 6 PC themes + 10 PC primary accent colors)
    val theme: String = "black", // "black", "dark", "gray", "navy", "wine", "forest"
    val primaryColor: Long = 0xFF3D50FA,
    val showHero: Boolean = true,
    val showCast: Boolean = true,
    val ambientGlow: Boolean = true,
    val showSourceSwitcher: Boolean = true,

    // Comptes & Sécurité
    val tmdbApiKey: String = "",
    val parentalPin: String? = null,
    val profiles: List<Profile> = listOf(Profile()),
    val currentProfile: String = "default",
    val askProfileAtStartup: Boolean = true,

    // v5.0 Trackers, Navigation, Lecteur Pro, Sports, IPTV Pro & Hors-ligne
    val traktAccount: TvTrackerAccount? = null,
    val simklAccount: TvTrackerAccount? = null,
    val updateChannel: String = "stable", // "stable" | "beta"
    val startupScreen: String = "home", // "home" | "guide" | "sports" | "calendar" | "library" | "downloads" | "search"
    val preferBingeGroup: Boolean = true,
    val stillWatchingEpisodes: Int = 0, // 0 = off, 2..6
    val networkBufferPreset: String = "balanced", // "low" | "balanced" | "large"
    val audioDelayMs: Long = 0L,
    val autoSkipDeadChannels: Boolean = true,
    val favoriteTeams: Set<String> = emptySet(),
    val sportsAntiSpoiler: Boolean = false,
    val pinnedIptvCategories: Set<String> = emptySet(),
    val hiddenIptvCategories: Set<String> = emptySet(),
    val customChannelGroups: Map<String, List<String>> = emptyMap(),
    val programReminders: List<TvProgramReminder> = emptyList(),
    val offlineDownloads: List<OfflineDownloadEntry> = emptyList(),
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

enum class WatchStatus(val label: String) {
    WATCHING("En cours"),
    PLAN_TO_WATCH("À voir"),
    ON_HOLD("En pause"),
    DROPPED("Abandonné"),
    COMPLETED("Terminé"),
}

data class StatusEntry(
    val item: SavedItem = SavedItem(),
    val status: WatchStatus = WatchStatus.WATCHING,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class UserCollection(
    val id: String = "",
    val name: String = "",
    val items: List<SavedItem> = emptyList(),
    val modifiedAt: Long = System.currentTimeMillis(),
)

data class LibraryData(
    val favorites: List<SavedItem> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val watched: Set<String> = emptySet(),
    val progress: Map<String, WatchProgress> = emptyMap(),
    val statuses: Map<String, StatusEntry> = emptyMap(),
    val collections: List<UserCollection> = emptyList(),
    val playQueue: List<SavedItem> = emptyList(),
    val channelFavorites: List<SavedItem> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val preferredSources: Map<String, String> = emptyMap(),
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

data class PlayerEpisode(
    val label: String,
    val title: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

data class PlayerChannel(
    val name: String,
    val group: String? = null,
)

data class PlaySession(
    val title: String,
    val subtitle: String? = null,
    val director: String? = null,
    val imdbId: String? = null,
    val season: Int? = null,
    val episodeNumber: Int? = null,
    val apiName: String,
    val itemUrl: String,
    val posterUrl: String? = null,
    val type: TvType = TvType.Movie,
    val episodeData: String,
    val links: List<PlayableLink>,
    val initialSourceIndex: Int = 0,
    val subtitles: List<ExternalSubtitle> = emptyList(),
    val isLive: Boolean = false,
    val resumeFromSec: Double = 0.0,
    val nextEpisodeTitle: String? = null,
    val nextEpisode: (() -> Unit)? = null,
    val episodes: List<PlayerEpisode> = emptyList(),
    val currentEpisodeIndex: Int = -1,
    val onPickEpisode: ((Int) -> Unit)? = null,
    val channels: List<PlayerChannel> = emptyList(),
    val currentChannelIndex: Int = -1,
    val onPickChannel: ((Int) -> Unit)? = null,
    val onPrevChannel: (() -> Unit)? = null,
    val onNextChannel: (() -> Unit)? = null,
    val liveProgramLabel: String? = null,
    val skipSegments: List<SkipSegment> = emptyList(),
    val bingeGroupHint: String? = null,
    val consecutiveAutoPlayCount: Int = 0,
    val onAutoNextEpisode: ((Int) -> Unit)? = null,
    val onPrefetchNextEpisode: (suspend () -> Unit)? = null,
    val onLastChannel: (() -> Unit)? = null,
    val liveEpgSlots: List<LiveEpgSlot> = emptyList(),
    val onRefreshLiveEpg: (suspend () -> List<LiveEpgSlot>)? = null,
)

data class ProfileStats(
    val totalWatchMinutes: Long,
    val watchedCount: Int,
    val historyCount: Int,
    val favoritesCount: Int,
    val collectionsCount: Int,
    val moviesCount: Int,
    val seriesCount: Int,
    val animeCount: Int,
    val topProviders: List<Pair<String, Int>>,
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
