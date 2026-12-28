package com.moncloudi.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.HistoryEntry
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.toSavedItem
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.TvEnrichment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Exact PC HomeScreen mirror:
 * 1. Full-bleed HeroCarousel (up to 6 featured items, auto-rotation, D-Pad prev/next + dots, white Lecture button, Plus d'infos, + Ma liste)
 * 2. Floating top tabs overlaid on the hero (Accueil, Films, Séries, Animés, Direct + Guide TV pill)
 * 3. SourceSwitcherBar directly below the hero
 * 4. "Continuer à regarder" 16:9 widescreen row with real backdrops, remaining time, progress bar
 * 5. "Top 10" Netflix-style numbered row
 * 6. ALL provider mainPage sections + "Tout voir ›" -> CategoryScreen
 */
@Composable
fun TvHomeScreen(
    onOpenDetails: (apiName: String, url: String, title: String, poster: String?) -> Unit,
    onOpenCategory: (apiName: String, page: MainPageData) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenAddons: () -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val providers = visibleTvProviders().filter { it.hasMainPage }
    val scope = rememberCoroutineScope()

    if (providers.isEmpty()) {
        MessageBox(
            "Aucun addon configuré",
            "Ajoutez vos propres extensions CloudStream (.cs3), addons Stremio ou comptes IPTV dans l'onglet Addons.",
        ) {
            TvButton("Gérer mes addons", onClick = onOpenAddons, primary = true)
        }
        return
    }

    val selected = providers.firstOrNull { it.name == TvStore.settings.homeProvider } ?: providers.first()
    LaunchedEffect(selected.name, TvPluginManager.revision) {
        if (TvHomeState.loadedFor != selected.name) {
            TvHomeState.load(selected)
        }
    }

    val ordered = TvHomeState.sections.toSortedMap().flatMap { (index, lists) -> lists.map { index to it } }
    fun matches(section: HomePageList, tab: TvHomeTab): Boolean {
        val types = tab.types ?: return true
        val known = section.list.mapNotNull { it.type }
        return known.isNotEmpty() && known.count { it in types } * 2 >= known.size
    }

    val tabs = TvHomeTab.entries.filter { t -> t.types == null || ordered.any { matches(it.second, t) } }
    val activeTab = TvHomeState.homeTab.takeIf { it in tabs } ?: TvHomeTab.All
    var activeHub by remember { mutableStateOf<TvHubs.Hub?>(null) }
    var activeMood by remember { mutableStateOf<String?>(null) }
    val tabOrdered = ordered.filter { matches(it.second, activeTab) }
    val visible = tabOrdered.map { (idx, sec) ->
        val filtered = sec.list.filter { item ->
            TvMoods.matches(activeMood, item.name, item.yearOrNull(), item.score?.toDouble(10)?.takeIf { it > 0 }) &&
                (activeHub == null || activeHub!!.matchesItem(item.name, sec.name))
        }
        idx to HomePageList(sec.name, filtered, sec.isHorizontalImages)
    }.filter { it.second.list.isNotEmpty() }
    val hasIptv = TvPluginManager.providers.any { it is IptvProvider }

    val continueWatching = TvStore.library.history.filter { entry ->
        val data = entry.episodeData ?: return@filter false
        entry.item.type != TvType.Live && (!TvStore.isWatched(entry.item.apiName, data) || entry.episodeLabel != null)
    }.take(16)

    // Keep Hero visible even if a studio/mood filter matches zero local items.
    val featured = (visible.firstOrNull { !it.second.isHorizontalImages } ?: tabOrdered.firstOrNull { !it.second.isHorizontalImages })
        ?.second?.list?.take(6).orEmpty()
    val top10Items = visible.firstOrNull { !it.second.isHorizontalImages && it.second.list.size >= 5 }?.second?.list?.take(10).orEmpty()

    val switchSource: (MainAPI) -> Unit = { api ->
        TvStore.updateSettings { it.copy(homeProvider = api.name) }
        TvHomeState.homeTab = TvHomeTab.All
    }
    val onHubSelect: (TvHubs.Hub?) -> Unit = { chosen ->
        activeHub = chosen
        when (chosen?.providerKind) {
            "server" -> {
                val target = providers.firstOrNull { it is com.moncloudi.tv.providers.TvPlexProvider || it is com.moncloudi.tv.providers.TvJellyfinProvider }
                if (target != null) switchSource(target) else onToast("Aucun serveur Plex ou Jellyfin connecté (Addons → Serveurs)")
            }
            "iptv" -> {
                val target = providers.firstOrNull { it is IptvProvider }
                if (target != null) switchSource(target) else onToast("Aucun compte IPTV connecté")
            }
        }
        chosen?.tab?.let { TvHomeState.homeTab = it }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            ordered.isEmpty() && TvHomeState.loading -> LoadingBox("Chargement de ${selected.name}…")
            ordered.isEmpty() && TvHomeState.error != null -> {
                Column(Modifier.fillMaxSize()) {
                    if (providers.size > 1) {
                        SourceSwitcherBar(providers, selected) { api ->
                            TvStore.updateSettings { it.copy(homeProvider = api.name) }
                            TvHomeState.homeTab = TvHomeTab.All
                        }
                    }
                    MessageBox("Impossible de charger ${selected.name}", TvHomeState.error) {
                        TvButton("Réessayer", onClick = { scope.launch { TvHomeState.load(selected) } }, primary = true) {
                            Icon(Icons.Default.Refresh, null, tint = it, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                }
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 64.dp),
            ) {
                // 1. Full-bleed Hero Carousel + Floating Top Tabs (exact PC HomeScreen.kt)
                item(key = "hero") {
                    if (TvStore.settings.showHero && featured.isNotEmpty()) {
                        Box {
                            TvHeroCarousel(
                                api = selected,
                                items = featured,
                                height = 430.dp,
                                onOpenDetails = onOpenDetails,
                                onPlaySession = onPlaySession,
                                onToast = onToast,
                            )
                            TvHomeTopTabs(
                                tabs = tabs,
                                active = activeTab,
                                onSelect = { TvHomeState.homeTab = it },
                                onGuide = if (hasIptv) onOpenGuide else null,
                                onRefresh = { scope.launch { TvHomeState.load(selected) } },
                                modifier = Modifier.padding(start = HomeInset, end = 28.dp, top = 20.dp),
                            )
                        }
                    } else {
                        TvHomeTopTabs(
                            tabs = tabs,
                            active = activeTab,
                            onSelect = { TvHomeState.homeTab = it },
                            onGuide = if (hasIptv) onOpenGuide else null,
                            onRefresh = { scope.launch { TvHomeState.load(selected) } },
                            modifier = Modifier.padding(start = HomeInset, end = 28.dp, top = 22.dp, bottom = 14.dp),
                        )
                    }
                }

                // 2. SourceSwitcherBar directly under Hero (configurable in Layout)
                if (TvStore.settings.showSourceSwitcher && providers.size > 1) {
                    item(key = "source-bar") {
                        SourceSwitcherBar(providers, selected, onSelect = switchSource)
                    }
                }

                // 2b. Disney+ Hubs bar & Netflix Moods + Surprenez-moi
                item(key = "hubs") { TvHubsBar(activeHub?.id, onHubSelect) }
                item(key = "moods") {
                    TvMoodPillsBar(
                        selectedId = activeMood,
                        onSelect = { activeMood = it },
                        onSurpriseMe = {
                            val pick = tabOrdered.flatMap { it.second.list }.randomOrNull()
                            if (pick != null) onOpenDetails(pick.apiName, pick.url, pick.name, pick.posterUrl)
                        },
                    )
                }

                if ((activeHub?.keyword != null || activeMood != null) && visible.isEmpty()) {
                    item(key = "empty-filter") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = HomeInset, vertical = 14.dp)
                                .clip(RoundedCornerShape(12.dp)).background(CsColors.Surface).padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("Aucun titre sur cet accueil ne correspond au filtre actif.", color = CsColors.TextMuted, modifier = Modifier.weight(1f))
                            TvButton("Réinitialiser", primary = true, onClick = { activeHub = null; activeMood = null })
                        }
                    }
                }

                // 3. Continuer à regarder (16:9 cards with real backdrops + remaining minutes + progress bar)
                if (activeTab == TvHomeTab.All && continueWatching.isNotEmpty()) {
                    item(key = "continue-watching") {
                        TvContinueWatchingRow(
                            entries = continueWatching,
                            onOpen = { entry ->
                                onOpenDetails(entry.item.apiName, entry.item.url, entry.item.name, entry.item.posterUrl)
                            },
                        )
                    }
                }

                // 3b. Canal+ "En ce moment à la TV"
                if (activeTab == TvHomeTab.All && hasIptv) {
                    item(key = "tonight") {
                        TvTonightRow(
                            onOpenGuide = onOpenGuide,
                            onOpenChannel = onOpenDetails,
                        )
                    }
                }

                // 4. Netflix-style Top 10 row (big numbers behind posters, identical to PC Top10Row)
                if (activeTab != TvHomeTab.Live && top10Items.size >= 5) {
                    item(key = "top10") {
                        Top10Row(
                            title = "Top 10 · ${selected.name}",
                            items = top10Items,
                            onOpen = { item -> onOpenDetails(item.apiName, item.url, item.name, item.posterUrl) },
                        )
                    }
                }

                // 5. All provider mainPage sections with "Tout voir ›" -> paginated CategoryScreen
                items(visible, key = { (idx, sec) -> "$idx/${sec.name}/${sec.list.firstOrNull()?.url}" }) { (idx, section) ->
                    val pageData = selected.mainPage.getOrNull(idx)
                    MediaRow(
                        title = section.name,
                        onSeeAll = pageData?.let { p -> { onOpenCategory(selected.name, p) } },
                    ) {
                        items(section.list, key = { "${section.name}|${it.url}" }) { item ->
                            SearchResponsePosterCard(
                                item = item,
                                horizontal = section.isHorizontalImages,
                            ) {
                                onOpenDetails(item.apiName, item.url, item.name, item.posterUrl)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvHomeTopTabs(
    tabs: List<TvHomeTab>,
    active: TvHomeTab,
    onSelect: (TvHomeTab) -> Unit,
    onGuide: (() -> Unit)?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        tabs.forEach { t ->
            val selected = t == active
            TvFocusBox(
                onClick = { onSelect(t) },
                shape = RoundedCornerShape(8.dp),
                containerColor = Color.Transparent,
                focusedColor = Color.White.copy(alpha = 0.16f),
                unfocusedBorderColor = Color.Transparent,
                focusScale = 1.05f,
            ) { focused ->
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = t.label,
                        fontSize = 15.sp,
                        fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected || focused) Color.White else Color.White.copy(alpha = 0.72f),
                    )
                    if (selected) {
                        Spacer(Modifier.height(3.dp))
                        Box(Modifier.width(26.dp).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(CsColors.Primary))
                    }
                }
            }
        }
        if (onGuide != null) {
            TvFocusBox(
                onClick = onGuide,
                shape = RoundedCornerShape(8.dp),
                containerColor = Color.Black.copy(alpha = 0.45f),
                focusedColor = CsColors.Primary,
                unfocusedBorderColor = Color.White.copy(alpha = 0.20f),
                focusScale = 1.05f,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.LiveTv, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text("Guide TV", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        TvFocusBox(
            onClick = onRefresh,
            shape = CircleShape,
            containerColor = Color.Black.copy(alpha = 0.42f),
            focusedColor = CsColors.Primary,
            unfocusedBorderColor = Color.White.copy(alpha = 0.20f),
            modifier = Modifier.size(38.dp),
        ) {
            Icon(Icons.Default.Refresh, "Actualiser", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

/** Exact PC HeroCarousel adapted for Android TV D-Pad (6 featured titles, gradients, logo/title, metadata, actions, dots). */
@Composable
private fun TvHeroCarousel(
    api: MainAPI,
    items: List<SearchResponse>,
    height: Dp,
    onOpenDetails: (apiName: String, url: String, title: String, poster: String?) -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    // Clé dérivée du CONTENU (pas de l'instance de liste) : l'index n'est réinitialisé que si les items changent vraiment.
    val itemsKey = items.joinToString("|") { it.url }
    var index by remember(itemsKey) { mutableIntStateOf(0) }
    val item = items[index % items.size]
    var details by remember(item.url) { mutableStateOf(TvDetailsCache.cached(api.name, item.url)) }
    var enrichedLogo by remember(item.url) { mutableStateOf<String?>(null) }
    var enrichedBg by remember(item.url) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(item.url) {
        val loaded = TvDetailsCache.load(api, item.url)
        details = loaded
        if (loaded != null) {
            val enr = runCatching { TvEnrichment.of(loaded) }.getOrNull()
            enrichedLogo = enr?.logo
            enrichedBg = enr?.background
        }
    }

    // Gentle auto-rotation every 12 s
    LaunchedEffect(item.url, items.size) {
        if (items.size <= 1) return@LaunchedEffect
        delay(12_000)
        index = (index + 1) % items.size
    }

    val response: LoadResponse? = details
    val background = CsColors.Background
    val heroImage = response?.backgroundPosterUrl ?: enrichedBg ?: response?.posterUrl ?: item.posterUrl

    Box(Modifier.fillMaxWidth().height(height)) {
        Crossfade(heroImage, animationSpec = tween(600), label = "heroBg") { img ->
            AsyncImage(
                model = img,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        }
        TvAmbientGlowBox(item.name, Modifier.fillMaxSize())
        // Exact PC horizontal + vertical vignette gradients
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to background.copy(alpha = 0.94f),
                    0.46f to background.copy(alpha = 0.40f),
                    0.78f to Color.Transparent,
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to background.copy(alpha = 0.55f),
                    0.20f to Color.Transparent,
                    0.62f to Color.Transparent,
                    1f to background,
                ),
            ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = HomeInset, bottom = 36.dp)
                .widthIn(max = 580.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.width(4.dp).height(15.dp).background(CsColors.Primary))
                Text(
                    text = "${tvTypeLabel(response?.type ?: item.type).uppercase()}   ·   ${api.name.uppercase()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFE8E8E8),
                    letterSpacing = 0.20.em,
                )
            }
            Spacer(Modifier.height(10.dp))
            val logo = response?.logoUrl ?: enrichedLogo
            if (!logo.isNullOrBlank()) {
                AsyncImage(
                    model = logo,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier.heightIn(max = 88.dp).widthIn(max = 380.dp),
                )
            } else {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.displayMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                (response?.score ?: item.score)?.let { sc ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Star, null, tint = CsColors.Gold, modifier = Modifier.size(16.dp))
                        Text(" %.1f".format(sc.toDouble(10)), style = MaterialTheme.typography.titleSmall, color = Color.White)
                    }
                }
                (response?.year ?: item.yearOrNull())?.let { Text("$it", style = MaterialTheme.typography.titleSmall, color = Color(0xFFE8E8E8)) }
                response?.duration?.let { d ->
                    Text(if (d >= 60) "${d / 60} h ${"%02d".format(d % 60)}" else "$d min", style = MaterialTheme.typography.titleSmall, color = Color(0xFFE8E8E8))
                }
                response?.contentRating?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFE8E8E8),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                qualityBadge(item.quality)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFE8E8E8),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            response?.tags?.takeIf { it.isNotEmpty() }?.let { tags ->
                Text(
                    text = tags.take(3).joinToString("  •  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = CsColors.TextMuted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            response?.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                Text(
                    text = plot,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFE8E8E8),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                // White primary "Lecture" button — exact PC HeroButton look
                TvButton("Lecture", whiteHero = true, onClick = {
                    scope.launch {
                        onToast("Recherche des sources…")
                        val loaded = response ?: TvDetailsCache.load(api, item.url)
                        if (loaded == null) {
                            onOpenDetails(api.name, item.url, item.name, item.posterUrl)
                        } else {
                            launchBestPlayback(api, loaded, onPlaySession, onToast)
                        }
                    }
                }) { fg ->
                    Icon(Icons.Default.PlayArrow, null, tint = fg, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                }
                TvButton("Plus d'infos", onClick = {
                    onOpenDetails(api.name, item.url, item.name, item.posterUrl)
                }) { fg ->
                    Icon(Icons.Default.Info, null, tint = fg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                val isFav = TvStore.isFavorite(api.name, item.url)
                TvFocusBox(
                    onClick = {
                        val saved = response?.toSavedItem() ?: item.toSavedItem()
                        TvStore.toggleFavorite(saved)
                        onToast(if (isFav) "Retiré de Ma liste" else "Ajouté à Ma liste")
                    },
                    shape = CircleShape,
                    containerColor = Color.Black.copy(alpha = 0.45f),
                    focusedColor = CsColors.Primary,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(if (isFav) Icons.Default.Check else Icons.Default.Add, "Ma liste", tint = Color.White)
                }
            }
        }

        // Bottom-right carousel arrows & dots (exact PC HeroCarousel controls)
        if (items.size > 1) {
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 36.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvFocusBox(
                    onClick = { index = (index - 1 + items.size) % items.size },
                    shape = CircleShape,
                    containerColor = Color.Black.copy(alpha = 0.48f),
                    focusedColor = CsColors.Primary,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Précédent", tint = Color.White)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    items.indices.forEach { i ->
                        Box(
                            Modifier
                                .width(if (i == index) 24.dp else 10.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (i == index) Color.White else Color.White.copy(alpha = 0.35f)),
                        )
                    }
                }
                TvFocusBox(
                    onClick = { index = (index + 1) % items.size },
                    shape = CircleShape,
                    containerColor = Color.Black.copy(alpha = 0.48f),
                    focusedColor = CsColors.Primary,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Suivant", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun TvContinueWatchingRow(
    entries: List<HistoryEntry>,
    onOpen: (HistoryEntry) -> Unit,
) {
    MediaRow("Continuer à regarder", spacing = 14.dp) {
        items(entries, key = { "${it.item.apiName}|${it.item.url}" }) { entry ->
            val prog = entry.episodeData?.let { TvStore.progressOf(entry.item.apiName, it) }
            val remainingMin = prog?.takeIf { it.durationSec > it.positionSec }?.let {
                ((it.durationSec - it.positionSec) / 60.0).toInt().coerceAtLeast(1)
            }
            TvFocusBox(
                onClick = { onOpen(entry) },
                modifier = Modifier.width(276.dp).height(156.dp),
                shape = RoundedCornerShape(10.dp),
                focusScale = 1.05f,
                contentAlignment = Alignment.BottomStart,
            ) {
                AsyncImage(
                    model = entry.item.posterUrl,
                    contentDescription = entry.item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.90f))))
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(entry.item.name, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = entry.episodeLabel ?: remainingMin?.let { "$it min restantes" }
                    if (!sub.isNullOrBlank()) {
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = CsColors.TextMuted, maxLines = 1)
                    }
                    if (prog != null) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { prog.fraction },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = CsColors.Primary,
                            trackColor = Color.White.copy(alpha = 0.25f),
                        )
                    }
                }
            }
        }
    }
}

/** PC-identical paginated CategoryScreen ("Tout voir ›"). */
@Composable
fun TvCategoryScreen(
    route: TvRoute.Category,
    onBack: () -> Unit,
    onOpenDetails: (SearchResponse) -> Unit,
) {
    val api = TvPluginManager.providers.firstOrNull { it.name == route.apiName }
    val items = remember(route) { mutableStateListOf<SearchResponse>() }
    var page by remember(route) { mutableIntStateOf(1) }
    var hasMore by remember(route) { mutableStateOf(true) }
    var loading by remember(route) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun loadPage(p: Int) {
        if (api == null || loading) return
        loading = true
        val res = withContext(Dispatchers.IO) {
            runCatching { api.getMainPage(p, MainPageRequest(route.page.name, route.page.data, route.page.horizontalImages)) }.getOrNull()
        }
        val incoming = res?.items.orEmpty().flatMap { it.list }
        val existingUrls = items.map { it.url }.toHashSet()
        incoming.filter { existingUrls.add(it.url) }.forEach { items += it }
        hasMore = res?.hasNext == true && incoming.isNotEmpty()
        page = p
        loading = false
    }

    LaunchedEffect(route) { loadPage(1) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(route.page.name.ifBlank { route.apiName }, onBack = onBack) {
            if (hasMore && !loading) {
                TvButton("Charger plus", onClick = { scope.launch { loadPage(page + 1) } }, primary = true, padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp))
            }
        }
        if (items.isEmpty() && loading) {
            LoadingBox()
        } else if (items.isEmpty()) {
            MessageBox("Aucun titre dans cette catégorie")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(items, key = { "${it.apiName}|${it.url}" }) { item ->
                    SearchResponsePosterCard(item, horizontal = route.page.horizontalImages) {
                        onOpenDetails(item)
                    }
                }
                if (loading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CsColors.Primary)
                        }
                    }
                }
            }
        }
    }
}
