package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.ExternalSubtitle
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.PlayerEpisode
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.WatchStatus
import com.moncloudi.tv.core.toSavedItem
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.TvBingeMatcher
import com.moncloudi.tv.providers.TvDownloadManager
import com.moncloudi.tv.providers.TvEnriched
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvEpisodeExtra
import com.moncloudi.tv.providers.TvLinkResolver
import com.moncloudi.tv.providers.TvPerson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private fun DubStatus.frLabel() = when (this) {
    DubStatus.Dubbed -> "Doublé (VF)"
    DubStatus.Subbed -> "Sous-titré (VOSTFR)"
    else -> name
}

private fun episodesByDubOf(data: LoadResponse): Map<DubStatus?, List<Episode>> = when (data) {
    is AnimeLoadResponse -> data.episodes.mapKeys { it.key as DubStatus? }.filterValues { it.isNotEmpty() }
    is TvSeriesLoadResponse -> mapOf(null to data.episodes)
    else -> emptyMap()
}

private fun buildPlayerEpisodes(episodes: List<Episode>): List<PlayerEpisode> =
    episodes.mapIndexed { i, ep ->
        val s = ep.season
        val e = ep.episode ?: (i + 1)
        val code = if (s == 0) "Spécial $e" else "S${s ?: 1}E$e"
        PlayerEpisode(label = code, title = ep.name?.takeIf { it.isNotBlank() }, season = s, episode = e)
    }

suspend fun launchBestPlayback(
    api: MainAPI,
    response: LoadResponse,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
    episodeIndex: Int = 0,
    bingeGroupHint: String? = null,
    consecutiveAutoPlayCount: Int = 0,
) {
    val allEps = episodesByDubOf(response).values.firstOrNull().orEmpty()
    val playerEps = buildPlayerEpisodes(allEps)
    val safeEpIdx = if (allEps.isNotEmpty()) episodeIndex.coerceIn(0, allEps.lastIndex) else -1
    val activeEp = allEps.getOrNull(safeEpIdx)
    val (data, epLabel, isLive) = when {
        response is LiveStreamLoadResponse -> Triple(response.dataUrl, "En direct", true)
        response is MovieLoadResponse -> Triple(response.dataUrl, null, false)
        activeEp != null -> {
            val s = activeEp.season
            val e = activeEp.episode ?: (safeEpIdx + 1)
            val prefix = if (s == 0) "Spécial $e" else "S${s ?: 1}·E$e"
            Triple(activeEp.data, prefix + (activeEp.name?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""), false)
        }
        else -> {
            onToast("Aucune source lisible")
            return
        }
    }
    val (links, subs) = TvLinkResolver.resolve(api, data, isLive, response = response, season = activeEp?.season, episode = activeEp?.episode)
    if (links.isEmpty()) {
        onToast("Aucune source trouvée")
        return
    }
    val skipSegs = if (!isLive) TvLinkResolver.skipSegmentsFor(api, data) else emptyList()
    val enrichedQuick = if (!isLive) withTimeoutOrNull(1_500) { runCatching { TvEnrichment.of(response) }.getOrNull() } else null
    val isMovie = response is MovieLoadResponse || (allEps.isEmpty() && !isLive)
    val director = if (isMovie) enrichedQuick?.directors?.take(2)?.joinToString(", ")?.ifBlank { null } else null
    val imdbId = enrichedQuick?.imdbId ?: Regex("tt\\d{5,}").find(response.url)?.value ?: Regex("tt\\d{5,}").find(data)?.value
    val preferred = TvStore.preferredSource(api.name, response.url)
    val startIdx = when {
        !bingeGroupHint.isNullOrBlank() && TvStore.settings.preferBingeGroup ->
            TvBingeMatcher.findBestMatchIndex(links, bingeGroupHint, true)
        preferred != null -> links.indexOfFirst { it.name == preferred }.coerceAtLeast(0)
        else -> 0
    }
    val chosenBingeSig = links.getOrNull(startIdx)?.let { TvBingeMatcher.signatureOf(it) } ?: bingeGroupHint
    TvStore.recordHistory(response.toSavedItem(), epLabel, data)
    val resumeSec = if (!isLive && TvStore.settings.resumePlayback) {
        TvStore.progressOf(api.name, data)?.takeIf { !it.finished }?.positionSec ?: 0.0
    } else 0.0
    val nextEpObj = allEps.getOrNull(safeEpIdx + 1)
    val nextEpTitle = nextEpObj?.let { nxt ->
        "S${nxt.season ?: 1}·E${nxt.episode ?: (safeEpIdx + 2)}" + (nxt.name?.let { " · $it" } ?: "")
    }
    val nextEpManual: (() -> Unit)? = nextEpObj?.let {
        {
            TvAppScope.launch {
                launchBestPlayback(api, response, onPlaySession, onToast, safeEpIdx + 1, chosenBingeSig, 0)
            }
        }
    }
    val nextEpAuto: ((Int) -> Unit)? = nextEpObj?.let {
        { nextStreak ->
            TvAppScope.launch {
                launchBestPlayback(api, response, onPlaySession, onToast, safeEpIdx + 1, chosenBingeSig, nextStreak)
            }
        }
    }
    val prefetchNext: (suspend () -> Unit)? = nextEpObj?.let { nxt ->
        {
            TvLinkResolver.resolve(api, nxt.data, false, response = response, season = nxt.season, episode = nxt.episode)
        }
    }
    onPlaySession(
        PlaySession(
            title = response.name,
            subtitle = epLabel,
            director = director,
            imdbId = imdbId,
            season = activeEp?.season,
            episodeNumber = activeEp?.episode,
            apiName = api.name,
            itemUrl = response.url,
            posterUrl = response.posterUrl,
            type = response.type,
            episodeData = data,
            links = links,
            initialSourceIndex = startIdx,
            subtitles = subs,
            isLive = isLive,
            resumeFromSec = resumeSec,
            nextEpisodeTitle = nextEpTitle,
            nextEpisode = nextEpManual,
            episodes = playerEps,
            currentEpisodeIndex = safeEpIdx,
            onPickEpisode = if (allEps.size > 1) {
                { targetIdx ->
                    TvAppScope.launch { launchBestPlayback(api, response, onPlaySession, onToast, targetIdx, chosenBingeSig, 0) }
                }
            } else null,
            skipSegments = skipSegs,
            bingeGroupHint = chosenBingeSig,
            consecutiveAutoPlayCount = consecutiveAutoPlayCount,
            onAutoNextEpisode = nextEpAuto,
            onPrefetchNextEpisode = prefetchNext,
        ),
    )
}

/**
 * Exact PC DetailsScreen mirror:
 * - 420 dp backdrop with vertical vignette + 200x300 poster + Display headline
 * - Rating ★, metadata, yellow IMDb badge, Director line, genre chips
 * - Complete PC action bar: Lire/Reprendre, Sources (manual server picker!), Favori, Statut, Lire ensuite, Collections
 * - Cross-addon sync ("Aussi dans vos addons")
 * - Full episodes support: Movie, TvSeries, Anime (VF / VOSTFR tabs!), seasons, episode thumbnails & descriptions, Watched toggle
 * - Circular Cast & Crew portraits -> ActorScreen
 * - Clickable "Similaires à « … »" poster row!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvDetailsScreen(
    route: TvRoute.Details,
    onBack: () -> Unit,
    onOpenDetails: (apiName: String, url: String, title: String, poster: String?) -> Unit,
    onOpenActor: (TvPerson) -> Unit,
    onSearchTitle: (String) -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val api = TvPluginManager.providers.firstOrNull { it.name == route.apiName }
    var details by remember(route) { mutableStateOf(TvDetailsCache.cached(route.apiName, route.url)) }
    var enriched by remember(route) { mutableStateOf<TvEnriched?>(null) }
    var crossMatches by remember(route) { mutableStateOf<List<SearchResponse>>(emptyList()) }
    var loading by remember(route) { mutableStateOf(details == null) }
    var resolving by remember { mutableStateOf(false) }

    // Manual source picker state (mirrors PC LinksDialog)
    var sourceDialogData by remember { mutableStateOf<Triple<String, String?, Pair<List<PlayableLink>, List<ExternalSubtitle>>>?>(null) }
    var showStatusDialog by remember { mutableStateOf(false) }
    var showCollectionsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(route) {
        if (details == null && api != null) {
            loading = true
            details = TvDetailsCache.load(api, route.url)
            loading = false
        }
        val loaded = details ?: return@LaunchedEffect
        if (loaded.type != TvType.Live) {
            launch { enriched = runCatching { TvEnrichment.of(loaded) }.getOrNull() }
            launch {
                val others = visibleTvProviders().filter { it.name != route.apiName }
                if (others.isEmpty()) return@launch
                val clean = TvEnrichment.cleanTitle(loaded.name)
                val wanted = normalizeTitle(clean)
                crossMatches = withContext(Dispatchers.IO) {
                    coroutineScope {
                        others.take(6).map { other ->
                            async {
                                withTimeoutOrNull(8_000) {
                                    runCatching { other.search(clean).orEmpty() }.getOrDefault(emptyList())
                                        .firstOrNull { normalizeTitle(TvEnrichment.cleanTitle(it.name)) == wanted }
                                }
                            }
                        }.awaitAll().filterNotNull()
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(CsColors.Background)) {
        val loaded = details
        if (loading) {
            LoadingBox("Chargement de « ${route.fallbackTitle.ifBlank { "la fiche" }} »…")
        } else if (loaded == null || api == null) {
            MessageBox("Impossible d'ouvrir « ${route.fallbackTitle} »", "Extension indisponible ou fiche introuvable.") {
                TvButton("Retour", onClick = onBack, primary = true)
            }
        } else {
            val saved = loaded.toSavedItem()
            val episodesByDub = remember(loaded) { episodesByDubOf(loaded) }
            var selectedDub by remember(loaded) { mutableStateOf(episodesByDub.keys.firstOrNull()) }
            val episodes = episodesByDub[selectedDub].orEmpty()
            val playerEpisodes = remember(episodes) { buildPlayerEpisodes(episodes) }
            val seasons = remember(episodes) { episodes.map { it.season }.distinct().sortedBy { it ?: Int.MAX_VALUE } }
            val lastWatched = TvStore.library.history.firstOrNull { it.item.apiName == loaded.apiName && it.item.url == loaded.url }
            var selectedSeason by remember(loaded, selectedDub) {
                mutableStateOf(
                    episodes.firstOrNull { it.data == lastWatched?.episodeData }?.season ?: seasons.firstOrNull(),
                )
            }
            val playBtnFocus = remember(loaded.url) { FocusRequester() }
            LaunchedEffect(loaded.url) {
                runCatching { playBtnFocus.requestFocus() }
            }
            val isMovie = loaded is MovieLoadResponse || (episodes.isEmpty() && loaded !is LiveStreamLoadResponse)
            val currentDirector = if (isMovie) enriched?.directors?.take(2)?.joinToString(", ")?.ifBlank { null } else null

            fun startPlay(
                dataUrl: String,
                epLabel: String?,
                chooseSource: Boolean,
                nextEp: Pair<String, () -> Unit>? = null,
                season: Int? = null,
                episode: Int? = null,
                episodeIndex: Int = -1,
                onPickEp: ((Int) -> Unit)? = null,
                bingeGroupHint: String? = null,
                consecutiveAutoPlayCount: Int = 0,
                onAutoNext: ((Int) -> Unit)? = null,
                onPrefetchNext: (suspend () -> Unit)? = null,
            ) {
                if (resolving) return
                val isLive = loaded is LiveStreamLoadResponse
                TvAppScope.launch {
                    resolving = true
                    try {
                        onToast("Recherche des sources…")
                        val (links, subs) = TvLinkResolver.resolve(api, dataUrl, isLive, response = loaded, season = season, episode = episode)
                        if (links.isEmpty()) {
                            onToast("Aucune source disponible")
                            return@launch
                        }
                        if (chooseSource || (!TvStore.settings.autoPlayBestSource && links.size > 1)) {
                            sourceDialogData = Triple(dataUrl, epLabel, links to subs)
                        } else {
                            val skipSegs = if (!isLive) TvLinkResolver.skipSegmentsFor(api, dataUrl) else emptyList()
                            val pref = TvStore.preferredSource(api.name, loaded.url)
                            val startIdx = when {
                                !bingeGroupHint.isNullOrBlank() && TvStore.settings.preferBingeGroup ->
                                    TvBingeMatcher.findBestMatchIndex(links, bingeGroupHint, true)
                                pref != null -> links.indexOfFirst { it.name == pref }.coerceAtLeast(0)
                                else -> 0
                            }
                            val activeBingeSig = links.getOrNull(startIdx)?.let { TvBingeMatcher.signatureOf(it) } ?: bingeGroupHint
                            TvStore.recordHistory(saved, epLabel, dataUrl)
                            val resumeSec = if (!isLive && TvStore.settings.resumePlayback) {
                                TvStore.progressOf(api.name, dataUrl)?.takeIf { !it.finished }?.positionSec ?: 0.0
                            } else 0.0
                            val imdb = enriched?.imdbId ?: Regex("tt\\d{5,}").find(loaded.url)?.value ?: Regex("tt\\d{5,}").find(dataUrl)?.value
                            onPlaySession(
                                PlaySession(
                                    title = loaded.name,
                                    subtitle = epLabel,
                                    director = if (isMovie) enriched?.directors?.take(2)?.joinToString(", ")?.ifBlank { null } else null,
                                    imdbId = imdb,
                                    season = season,
                                    episodeNumber = episode,
                                    apiName = api.name,
                                    itemUrl = loaded.url,
                                    posterUrl = loaded.posterUrl,
                                    type = loaded.type,
                                    episodeData = dataUrl,
                                    links = links,
                                    initialSourceIndex = startIdx,
                                    subtitles = subs,
                                    isLive = isLive,
                                    resumeFromSec = resumeSec,
                                    nextEpisodeTitle = nextEp?.first,
                                    nextEpisode = nextEp?.second,
                                    episodes = playerEpisodes,
                                    currentEpisodeIndex = episodeIndex,
                                    onPickEpisode = onPickEp,
                                    skipSegments = skipSegs,
                                    bingeGroupHint = activeBingeSig,
                                    consecutiveAutoPlayCount = consecutiveAutoPlayCount,
                                    onAutoNextEpisode = onAutoNext,
                                    onPrefetchNextEpisode = onPrefetchNext,
                                ),
                            )
                        }
                    } finally {
                        resolving = false
                    }
                }
            }

            fun playEpisodeAt(
                index: Int,
                chooseSource: Boolean = false,
                bingeGroupHint: String? = null,
                consecutiveAutoPlayCount: Int = 0,
            ) {
                val ep = episodes.getOrNull(index) ?: return
                val s = ep.season
                val epNum = ep.episode ?: (index + 1)
                val prefix = if (s == 0) "Spécial $epNum" else "S${s ?: 1}·E$epNum"
                val epLabel = prefix + (ep.name?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
                val nextEpObj = episodes.getOrNull(index + 1)
                val next = nextEpObj?.let { nxt ->
                    val nxtS = nxt.season
                    val nxtE = nxt.episode ?: (index + 2)
                    val nxtPrefix = if (nxtS == 0) "Spécial $nxtE" else "S${nxtS ?: 1}·E$nxtE"
                    val nxtLabel = nxtPrefix + (nxt.name?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                    nxtLabel to { playEpisodeAt(index + 1, false, bingeGroupHint, 0) }
                }
                val onAutoNext: ((Int) -> Unit)? = nextEpObj?.let {
                    { nextStreak -> playEpisodeAt(index + 1, false, bingeGroupHint, nextStreak) }
                }
                val onPrefetch: (suspend () -> Unit)? = nextEpObj?.let { nxt ->
                    { TvLinkResolver.resolve(api, nxt.data, false, response = loaded, season = nxt.season, episode = nxt.episode) }
                }
                val picker: ((Int) -> Unit)? = if (episodes.size > 1) { targetIdx -> playEpisodeAt(targetIdx, false, bingeGroupHint, 0) } else null
                startPlay(
                    dataUrl = ep.data,
                    epLabel = epLabel,
                    chooseSource = chooseSource,
                    nextEp = next,
                    season = s,
                    episode = epNum,
                    episodeIndex = index,
                    onPickEp = picker,
                    bingeGroupHint = bingeGroupHint,
                    consecutiveAutoPlayCount = consecutiveAutoPlayCount,
                    onAutoNext = onAutoNext,
                    onPrefetchNext = onPrefetch,
                )
            }

            fun downloadVod(dataUrl: String, epLabel: String?, season: Int? = null, episode: Int? = null) {
                TvAppScope.launch {
                    onToast("Préparation du téléchargement…")
                    val (links, _) = TvLinkResolver.resolve(api, dataUrl, false, response = loaded, season = season, episode = episode)
                    val best = links.firstOrNull()
                    if (best == null) {
                        onToast("Aucune source téléchargeable")
                        return@launch
                    }
                    TvDownloadManager.startVodDownload(
                        context = context,
                        title = loaded.name,
                        subtitle = epLabel,
                        posterUrl = loaded.posterUrl,
                        url = best.url,
                        headers = best.headers,
                    )
                    onToast("Téléchargement démarré : ${loaded.name}")
                }
            }

            // Pick smart start target (resume last watched episode or next unwatched, identical to PC PlayQueue.startIndex)
            val mainEpIndex = remember(episodes, lastWatched) {
                if (episodes.isEmpty()) -1
                else {
                    val idx = episodes.indexOfFirst { it.data == lastWatched?.episodeData }
                    when {
                        idx < 0 -> 0
                        TvStore.isWatched(loaded.apiName, episodes[idx].data) && idx + 1 < episodes.size -> idx + 1
                        else -> idx
                    }
                }
            }
            val mainDataUrl = when {
                loaded is LiveStreamLoadResponse -> loaded.dataUrl
                loaded is MovieLoadResponse -> loaded.dataUrl
                mainEpIndex >= 0 -> episodes[mainEpIndex].data
                else -> null
            }
            val mainProgress = mainDataUrl?.let { TvStore.progressOf(loaded.apiName, it)?.takeIf { p -> p.positionSec > 15 && !p.finished } }
            val mainEpShort = if (mainEpIndex >= 0) "S${episodes[mainEpIndex].season ?: 1}·E${episodes[mainEpIndex].episode ?: (mainEpIndex + 1)}" else null

            // Smart Source Picker prefetch on Details open (instant playback on click)
            var prefetchedSources by remember(loaded, mainDataUrl) { mutableStateOf<Pair<List<PlayableLink>, List<ExternalSubtitle>>?>(null) }
            LaunchedEffect(loaded, mainDataUrl) {
                if (!TvStore.settings.sourcePreferences.prefetchOnDetailsOpen || loaded is LiveStreamLoadResponse || mainDataUrl == null) return@LaunchedEffect
                val ep = episodes.getOrNull(mainEpIndex)
                prefetchedSources = runCatching {
                    TvLinkResolver.resolve(api, mainDataUrl, false, response = loaded, season = ep?.season, episode = ep?.episode)
                }.getOrNull()
            }

            // HBO Max style details tabs (Aperçu, Épisodes, Saga, Similaires, Distribution, Sources)
            var activeTab by remember(loaded) { mutableStateOf("overview") }
            val tabItems = buildList {
                add("overview" to "Aperçu")
                if (episodes.isNotEmpty() || episodesByDub.size > 1) add("episodes" to "Épisodes")
                if (enriched?.collection?.parts?.size?.let { it > 1 } == true) add("saga" to "Saga")
                if (enriched?.similar?.isNotEmpty() == true) add("similar" to "Similaires")
                if (enriched?.cast?.isNotEmpty() == true && TvStore.settings.showCast) add("cast" to "Distribution")
                if (mainDataUrl != null) add("sources" to "Sources")
            }
            val effectiveTab = if (tabItems.any { it.first == activeTab }) activeTab else "overview"

            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
                // Hero Header (exact PC layout + HBO Max Ambient Glow!)
                item(key = "header") {
                    Box(Modifier.fillMaxWidth()) {
                        val backdrop = loaded.backgroundPosterUrl ?: enriched?.background ?: loaded.posterUrl ?: route.fallbackPoster
                        AsyncImage(
                            model = backdrop,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxWidth().height(390.dp),
                        )
                        TvAmbientGlowBox(loaded.name, Modifier.fillMaxWidth().height(390.dp))
                        Box(
                            Modifier.fillMaxWidth().height(390.dp).background(
                                Brush.verticalGradient(listOf(CsColors.Background.copy(alpha = 0.50f), CsColors.Background)),
                            ),
                        )
                        Row(
                            modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 74.dp),
                            horizontalArrangement = Arrangement.spacedBy(28.dp),
                        ) {
                            AsyncImage(
                                model = loaded.posterUrl ?: route.fallbackPoster,
                                contentDescription = loaded.name,
                                contentScale = if (loaded is LiveStreamLoadResponse) ContentScale.Fit else ContentScale.Crop,
                                modifier = Modifier
                                    .width(190.dp)
                                    .height(285.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(CsColors.SurfaceHigh),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(loaded.name, style = MaterialTheme.typography.headlineLarge, color = Color.White)
                                val meta = listOfNotNull(
                                    tvTypeLabel(loaded.type),
                                    loaded.year?.toString(),
                                    loaded.duration?.let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" },
                                    loaded.contentRating,
                                    api.name,
                                )
                                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    loaded.score?.let { sc ->
                                        Icon(Icons.Default.Star, null, tint = CsColors.Gold, modifier = Modifier.size(18.dp))
                                        Text(" %.1f   ".format(sc.toDouble(10)), fontWeight = FontWeight.SemiBold, color = Color.White)
                                    }
                                    Text(meta.joinToString("  ·  "), color = CsColors.TextMuted, fontSize = 14.sp)
                                    enriched?.imdbRating?.let {
                                        androidx.compose.material3.Text(
                                            "IMDb $it",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.Black,
                                            modifier = Modifier
                                                .padding(start = 12.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(CsColors.Gold)
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                                enriched?.directors?.takeIf { it.isNotEmpty() }?.let {
                                    Text(
                                        TvI18n.tr("Réalisation : ") + it.joinToString(", "),
                                        color = CsColors.TextMuted,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                }
                                loaded.tags?.takeIf { it.isNotEmpty() }?.let { tags ->
                                    FlowRow(
                                        Modifier.padding(top = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        tags.take(6).forEach { tag ->
                                            Text(
                                                tag,
                                                fontSize = 12.sp,
                                                color = Color(0xFFE0E0E8),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(CsColors.SurfaceHigh.copy(alpha = 0.85f))
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }

                                // Complete PC action bar
                                FlowRow(
                                    modifier = Modifier.padding(top = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (mainDataUrl != null) {
                                        val playLabel = when {
                                            resolving -> "Chargement…"
                                            loaded is LiveStreamLoadResponse -> "Regarder en direct"
                                            mainProgress != null -> listOfNotNull("Reprendre", mainEpShort, "(${formatTimeSec(mainProgress.positionSec)})").joinToString(" ")
                                            mainEpShort != null -> "Lire $mainEpShort"
                                            else -> "Lire"
                                        }
                                        TvButton(
                                            label = playLabel,
                                            whiteHero = true,
                                            modifier = Modifier.focusRequester(playBtnFocus),
                                            onClick = {
                                                if (mainEpIndex >= 0) playEpisodeAt(mainEpIndex, false)
                                                else startPlay(mainDataUrl, if (loaded is LiveStreamLoadResponse) "En direct" else null, false)
                                            },
                                        ) { fg ->
                                            Icon(Icons.Default.PlayArrow, null, tint = fg, modifier = Modifier.size(19.dp))
                                            Spacer(Modifier.width(5.dp))
                                        }
                                        TvButton("Sources", onClick = {
                                            if (mainEpIndex >= 0) playEpisodeAt(mainEpIndex, true)
                                            else startPlay(mainDataUrl, if (loaded is LiveStreamLoadResponse) "En direct" else null, true)
                                        }) { fg ->
                                            Icon(Icons.Default.Tune, null, tint = fg, modifier = Modifier.size(17.dp))
                                            Spacer(Modifier.width(5.dp))
                                        }
                                        if (loaded !is LiveStreamLoadResponse) {
                                            TvButton("Télécharger", onClick = {
                                                val ep = episodes.getOrNull(mainEpIndex)
                                                downloadVod(mainDataUrl, mainEpShort, ep?.season, ep?.episode)
                                            }) { fg ->
                                                Icon(Icons.Default.Download, null, tint = fg, modifier = Modifier.size(17.dp))
                                                Spacer(Modifier.width(5.dp))
                                            }
                                        }
                                    }
                                    val isFav = TvStore.isFavorite(loaded.apiName, loaded.url)
                                    TvButton(if (isFav) "Favori" else "Ajouter aux favoris", onClick = {
                                        TvStore.toggleFavorite(saved)
                                        onToast(if (isFav) "Retiré des favoris" else "Ajouté aux favoris")
                                    }) { fg ->
                                        Icon(if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, tint = fg, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    val curStatus = TvStore.statusOf(loaded.apiName, loaded.url)
                                    TvButton(curStatus?.label ?: "Statut", onClick = { showStatusDialog = true })
                                    if (loaded !is LiveStreamLoadResponse) {
                                        val queued = TvStore.isQueued(loaded.apiName, loaded.url)
                                        TvButton(if (queued) "Dans la file" else "Lire ensuite", onClick = {
                                            TvStore.toggleQueued(saved)
                                            onToast(if (queued) "Retiré de « Lire ensuite »" else "Ajouté à « Lire ensuite »")
                                        }) { fg ->
                                            Icon(Icons.AutoMirrored.Filled.List, null, tint = fg, modifier = Modifier.size(17.dp))
                                            Spacer(Modifier.width(5.dp))
                                        }
                                    }
                                    TvButton("Collections", onClick = { showCollectionsDialog = true }) { fg ->
                                        Icon(Icons.Default.CollectionsBookmark, null, tint = fg, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(5.dp))
                                    }
                                }

                                // Cross-addon matches ("Aussi dans vos addons")
                                if (crossMatches.isNotEmpty()) {
                                    Row(
                                        Modifier.padding(top = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text("Aussi dans vos addons :", color = CsColors.TextMuted, fontSize = 13.sp)
                                        crossMatches.take(4).forEach { match ->
                                            TvFilterPill(match.apiName, selected = false, onClick = {
                                                onOpenDetails(match.apiName, match.url, match.name, match.posterUrl)
                                            })
                                        }
                                    }
                                }

                                // Synopsis
                                (loaded.plot?.takeIf { it.isNotBlank() } ?: enriched?.overview)?.let { synopsis ->
                                    Text(
                                        synopsis,
                                        color = Color(0xFFDDDDDD),
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 14.dp).widthIn(max = 860.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Details tabs row
                if (tabItems.size > 1) {
                    item(key = "details-tabs") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 36.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(tabItems, key = { it.first }) { (id, label) ->
                                TvFilterPill(label, selected = effectiveTab == id, onClick = { activeTab = id })
                            }
                        }
                    }
                }

                // Seasons, VF/VOSTFR DubStatus, and Episodes list (PC parity)
                if ((episodes.isNotEmpty() || episodesByDub.size > 1) && (effectiveTab == "overview" || effectiveTab == "episodes")) {
                    item(key = "episodes-controls") {
                        Column(Modifier.padding(horizontal = 36.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (episodesByDub.size > 1) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    episodesByDub.keys.forEach { st ->
                                        TvFilterPill(st?.frLabel() ?: "Tous", selected = selectedDub == st, onClick = { selectedDub = st })
                                    }
                                }
                            }
                            if (seasons.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(seasons) { s ->
                                        TvFilterPill(
                                            label = if (s != null) "Saison $s" else "Épisodes",
                                            selected = selectedSeason == s,
                                            onClick = { selectedSeason = s },
                                        )
                                    }
                                }
                            } else {
                                Text("${episodes.size} épisode${if (episodes.size > 1) "s" else ""}", style = MaterialTheme.typography.titleLarge, color = Color.White)
                            }
                        }
                    }

                    val visibleEps = episodes.withIndex().filter { seasons.size <= 1 || it.value.season == selectedSeason }
                    items(visibleEps, key = { "${selectedDub}/${it.index}/${it.value.data}" }) { (idx, ep) ->
                        val watched = TvStore.isWatched(loaded.apiName, ep.data)
                        val prog = TvStore.progressOf(loaded.apiName, ep.data)
                        val extra: TvEpisodeExtra? = enriched?.episode(ep.season, ep.episode ?: (idx + 1))
                        TvEpisodeListRow(
                            ep = ep,
                            number = ep.episode ?: (idx + 1),
                            fallbackThumb = loaded.backgroundPosterUrl ?: loaded.posterUrl,
                            extra = extra,
                            watched = watched,
                            progress = prog?.fraction,
                            onPlay = { playEpisodeAt(idx, false) },
                            onSources = { playEpisodeAt(idx, true) },
                            onDownload = {
                                val epLabel = "S${ep.season ?: 1}·E${ep.episode ?: (idx + 1)}"
                                downloadVod(ep.data, epLabel, ep.season, ep.episode ?: (idx + 1))
                            },
                            onToggleWatched = { TvStore.setWatched(loaded.apiName, ep.data, !watched) },
                        )
                    }
                }

                // Cast & Crew row (PC parity)
                val cast = enriched?.cast.orEmpty()
                if (cast.isNotEmpty() && TvStore.settings.showCast && (effectiveTab == "overview" || effectiveTab == "cast")) {
                    item(key = "cast") {
                        Spacer(Modifier.height(20.dp))
                        MediaRow("Acteurs et distribution", spacing = 18.dp) {
                            items(cast, key = { "${it.name}|${it.imdbId ?: it.tmdbId}" }) { person ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(114.dp)) {
                                    TvFocusBox(
                                        onClick = { onOpenActor(person) },
                                        shape = CircleShape,
                                        modifier = Modifier.size(96.dp),
                                        focusScale = 1.07f,
                                    ) {
                                        if (!person.photo.isNullOrBlank()) {
                                            AsyncImage(
                                                model = person.photo,
                                                contentDescription = person.name,
                                                contentScale = ContentScale.Crop,
                                                alignment = Alignment.TopCenter,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Text(person.name.take(2).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(person.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    person.role?.let {
                                        Text(it, color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                // Sagas / Franchise row (TMDB collections)
                val collection = enriched?.collection
                if (collection != null && collection.parts.size > 1 && (effectiveTab == "overview" || effectiveTab == "saga")) {
                    item(key = "saga") {
                        MediaRow("Dans la même saga · ${collection.name}") {
                            items(collection.parts, key = { "saga:${it.title}|${it.year}" }) { part ->
                                PosterCard(
                                    title = part.title,
                                    posterUrl = part.posterUrl,
                                    badge = part.year?.toString(),
                                    score = part.rating?.let { "%.1f".format(it).removeSuffix(",0").removeSuffix(".0") },
                                ) { onSearchTitle(part.title) }
                            }
                        }
                    }
                }

                // Direct Sources tab (clickable sources + TechBadges)
                if (effectiveTab == "sources" && mainDataUrl != null) {
                    item(key = "sources-tab") {
                        val links = prefetchedSources?.first.orEmpty()
                        val subs = prefetchedSources?.second.orEmpty()
                        Column(Modifier.padding(horizontal = 36.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Sources agrégées (${links.size})", style = MaterialTheme.typography.titleLarge, color = Color.White)
                            if (links.isEmpty()) {
                                Text("Recherche des sources multi-fournisseurs (Plex, Jellyfin, Stremio, Nuvio, CloudStream)…", color = CsColors.TextMuted, fontSize = 13.sp)
                            } else {
                                links.forEachIndexed { idx, link ->
                                    TvFocusBox(
                                        onClick = {
                                            TvStore.setPreferredSource(api.name, loaded.url, link.name)
                                            TvStore.recordHistory(saved, mainEpShort, mainDataUrl)
                                            val curEp = episodes.getOrNull(mainEpIndex)
                                            val imdb = enriched?.imdbId ?: Regex("tt\\d{5,}").find(loaded.url)?.value ?: Regex("tt\\d{5,}").find(mainDataUrl)?.value
                                            onPlaySession(
                                                PlaySession(
                                                    title = loaded.name,
                                                    subtitle = mainEpShort,
                                                    director = currentDirector,
                                                    imdbId = imdb,
                                                    season = curEp?.season,
                                                    episodeNumber = curEp?.episode,
                                                    apiName = api.name,
                                                    itemUrl = loaded.url,
                                                    posterUrl = loaded.posterUrl,
                                                    type = loaded.type,
                                                    episodeData = mainDataUrl,
                                                    links = links,
                                                    initialSourceIndex = idx,
                                                    subtitles = subs,
                                                    isLive = loaded is LiveStreamLoadResponse,
                                                    resumeFromSec = mainProgress?.positionSec ?: 0.0,
                                                    episodes = playerEpisodes,
                                                    currentEpisodeIndex = mainEpIndex,
                                                    onPickEpisode = if (episodes.size > 1) { targetIdx -> playEpisodeAt(targetIdx, false) } else null,
                                                ),
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Icon(Icons.Default.PlayArrow, null, tint = CsColors.Primary, modifier = Modifier.size(20.dp))
                                            Text(link.name, color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            TvTechBadgeRow(link.name)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Similar Titles row (PC parity!)
                val similar = enriched?.similar.orEmpty()
                if (similar.isNotEmpty() && (effectiveTab == "overview" || effectiveTab == "similar")) {
                    item(key = "similar") {
                        MediaRow("Similaires à « ${loaded.name} »") {
                            items(similar, key = { "${it.title}|${it.year}" }) { sim ->
                                PosterCard(
                                    title = sim.title,
                                    posterUrl = sim.posterUrl,
                                    badge = sim.year?.toString(),
                                    score = sim.rating?.let { "%.1f".format(it).removeSuffix(",0").removeSuffix(".0") },
                                    subtitle = sim.genres.take(2).joinToString(" · ").ifBlank { null },
                                ) {
                                    onSearchTitle(sim.title)
                                }
                            }
                        }
                    }
                }
            }

            // Manual Sources Picker Dialog (mirrors PC LinksDialog)
            sourceDialogData?.let { (dataUrl, epLabel, pair) ->
                val (links, subs) = pair
                AlertDialog(
                    onDismissRequest = { sourceDialogData = null },
                    title = { Text("Choisir une source (${links.size})") },
                    text = {
                        LazyColumn(Modifier.width(500.dp).height(320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(links) { idx, link ->
                                TvFocusBox(
                                    onClick = {
                                        sourceDialogData = null
                                        TvStore.setPreferredSource(api.name, loaded.url, link.name)
                                        TvStore.recordHistory(saved, epLabel, dataUrl)
                                        val isLive = loaded is LiveStreamLoadResponse
                                        val resumeSec = if (!isLive && TvStore.settings.resumePlayback) {
                                            TvStore.progressOf(api.name, dataUrl)?.takeIf { !it.finished }?.positionSec ?: 0.0
                                        } else 0.0
                                        val matchEpIdx = episodes.indexOfFirst { it.data == dataUrl }
                                        val matchEp = episodes.getOrNull(matchEpIdx)
                                        val imdb = enriched?.imdbId ?: Regex("tt\\d{5,}").find(loaded.url)?.value ?: Regex("tt\\d{5,}").find(dataUrl)?.value
                                        onPlaySession(
                                            PlaySession(
                                                title = loaded.name,
                                                subtitle = epLabel,
                                                director = currentDirector,
                                                imdbId = imdb,
                                                season = matchEp?.season,
                                                episodeNumber = matchEp?.episode,
                                                apiName = api.name,
                                                itemUrl = loaded.url,
                                                posterUrl = loaded.posterUrl,
                                                type = loaded.type,
                                                episodeData = dataUrl,
                                                links = links,
                                                initialSourceIndex = idx,
                                                subtitles = subs,
                                                isLive = isLive,
                                                resumeFromSec = resumeSec,
                                                episodes = playerEpisodes,
                                                currentEpisodeIndex = matchEpIdx,
                                                onPickEpisode = if (episodes.size > 1) { targetIdx -> playEpisodeAt(targetIdx, false) } else null,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(link.name, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (link.quality > 0) {
                                            Text("${link.quality}p", color = CsColors.Primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { sourceDialogData = null }) { Text("Fermer") } },
                )
            }

            // Watch Status Picker Dialog
            if (showStatusDialog) {
                val current = TvStore.statusOf(loaded.apiName, loaded.url)
                AlertDialog(
                    onDismissRequest = { showStatusDialog = false },
                    title = { Text("Statut de visionnage") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            WatchStatus.entries.forEach { st ->
                                TvButton(st.label, primary = current == st, modifier = Modifier.fillMaxWidth(), onClick = {
                                    TvStore.setStatus(saved, st)
                                    showStatusDialog = false
                                    onToast("Statut : ${st.label}")
                                })
                            }
                            if (current != null) {
                                TvButton("Retirer le statut", modifier = Modifier.fillMaxWidth(), onClick = {
                                    TvStore.setStatus(saved, null)
                                    showStatusDialog = false
                                })
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showStatusDialog = false }) { Text("Fermer") } },
                )
            }

            // Collections Dialog
            if (showCollectionsDialog) {
                var newName by remember { mutableStateOf("") }
                AlertDialog(
                    onDismissRequest = { showCollectionsDialog = false },
                    title = { Text("Collections") },
                    text = {
                        Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvStore.library.collections.forEach { col ->
                                val member = col.items.any { it.apiName == loaded.apiName && it.url == loaded.url }
                                TvFocusBox(
                                    onClick = { TvStore.toggleInCollection(col.id, saved) },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = member, onCheckedChange = { TvStore.toggleInCollection(col.id, saved) })
                                        Spacer(Modifier.width(8.dp))
                                        Text("${col.name} (${col.items.size})", color = Color.White)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = newName,
                                    onValueChange = { newName = it },
                                    placeholder = { Text("Nouvelle collection…") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                TvButton("Créer", primary = true, onClick = {
                                    if (newName.isNotBlank()) {
                                        val created = TvStore.createCollection(newName)
                                        TvStore.toggleInCollection(created.id, saved)
                                        newName = ""
                                    }
                                }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp))
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showCollectionsDialog = false }) { Text("Fermer") } },
                )
            }
        }

        // Top-left floating Back button (exact PC placement)
        TvFocusBox(
            onClick = onBack,
            shape = CircleShape,
            containerColor = CsColors.SurfaceHigh.copy(alpha = 0.85f),
            focusedColor = CsColors.Primary,
            modifier = Modifier.padding(18.dp).size(42.dp).align(Alignment.TopStart),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun TvEpisodeListRow(
    ep: Episode,
    number: Int,
    fallbackThumb: String?,
    extra: TvEpisodeExtra?,
    watched: Boolean,
    progress: Float?,
    onPlay: () -> Unit,
    onSources: () -> Unit,
    onDownload: () -> Unit,
    onToggleWatched: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 36.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TvFocusBox(
            onClick = onPlay,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp),
            containerColor = CsColors.Surface,
            focusScale = 1.02f,
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.width(156.dp).height(88.dp).clip(RoundedCornerShape(8.dp)).background(CsColors.SurfaceHigh)) {
                    AsyncImage(
                        model = ep.posterUrl ?: extra?.thumbnail ?: fallbackThumb,
                        contentDescription = ep.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (progress != null && progress > 0f) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                            color = CsColors.Primary,
                            trackColor = Color.Black.copy(alpha = 0.5f),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val title = ep.name?.takeIf { it.isNotBlank() } ?: extra?.title
                    Text(
                        text = "S${ep.season ?: 1}·E$number" + (title?.let { "  $it" } ?: ""),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (watched) CsColors.TextMuted else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    (ep.description?.takeIf { it.isNotBlank() } ?: extra?.overview)?.let { desc ->
                        Text(desc, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        TvFocusBox(
            onClick = onSources,
            shape = CircleShape,
            containerColor = CsColors.Surface,
            focusedColor = CsColors.Primary,
            modifier = Modifier.size(42.dp),
        ) {
            Icon(Icons.Default.Tune, "Sources", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        TvFocusBox(
            onClick = onDownload,
            shape = CircleShape,
            containerColor = CsColors.Surface,
            focusedColor = CsColors.Primary,
            modifier = Modifier.size(42.dp),
        ) {
            Icon(Icons.Default.Download, "Télécharger", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        TvFocusBox(
            onClick = onToggleWatched,
            shape = CircleShape,
            containerColor = CsColors.Surface,
            focusedColor = CsColors.Primary,
            modifier = Modifier.size(42.dp),
        ) {
            Icon(Icons.Default.CheckCircle, "Vu", tint = if (watched) CsColors.Good else CsColors.TextMuted, modifier = Modifier.size(20.dp))
        }
    }
}

internal fun normalizeTitle(raw: String): String =
    java.text.Normalizer.normalize(raw.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
