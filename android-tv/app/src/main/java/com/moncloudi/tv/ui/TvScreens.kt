package com.moncloudi.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.toSavedItem
import com.moncloudi.tv.player.TvPlayerScreen
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.BuiltinProviders
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvLinkResolver
import com.moncloudi.tv.providers.TvPerson
import com.moncloudi.tv.providers.TvPersonDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TvTab(val label: String, val icon: ImageVector) {
    Home("Accueil", Icons.Default.Home),
    Search("Recherche", Icons.Default.Search),
    Live("TV en direct", Icons.Default.LiveTv),
    Library("Ma liste", Icons.Default.Bookmark),
    Addons("Addons", Icons.Default.Extension),
    Settings("Paramètres", Icons.Default.Settings),
}

sealed interface TvRoute {
    data class Details(val apiName: String, val url: String, val fallbackTitle: String = "", val fallbackPoster: String? = null) : TvRoute
    data class Actor(val person: TvPerson) : TvRoute
}

@Composable
fun MonCloudiTvRoot(isTvDevice: Boolean = false) {
    MonCloudiTvTheme {
        var profileChosen by remember {
            mutableStateOf(!TvStore.settings.askProfileAtStartup || TvStore.settings.profiles.size < 2)
        }
        var activePlayer by remember { mutableStateOf<PlaySession?>(null) }
        var tab by remember { mutableStateOf(TvTab.Home) }
        val backStack = remember { mutableStateListOf<TvRoute>() }
        var pendingSearchQuery by remember { mutableStateOf<String?>(null) }
        var toastMsg by remember { mutableStateOf<String?>(null) }
        val isCompact = !isTvDevice && LocalConfiguration.current.screenWidthDp < 700

        fun showToast(msg: String) {
            toastMsg = msg
        }

        LaunchedEffect(toastMsg) {
            if (toastMsg != null) {
                delay(3_200)
                toastMsg = null
            }
        }

        // Load CloudStream plugins + Stremio addons + IPTV accounts at app startup.
        LaunchedEffect(Unit) {
            runCatching { TvPluginManager.loadInstalled() }.onFailure { TvLogger.error("Load plugins", it) }
            runCatching { BuiltinProviders.reload() }.onFailure { TvLogger.error("Load builtins", it) }
        }

        BackHandler(enabled = activePlayer == null && (backStack.isNotEmpty() || tab != TvTab.Home)) {
            if (backStack.isNotEmpty()) {
                backStack.removeAt(backStack.lastIndex)
            } else if (tab != TvTab.Home) {
                tab = TvTab.Home
            }
        }

        if (!profileChosen) {
            TvWhoIsWatchingScreen { selected ->
                TvStore.switchProfile(selected.id)
                profileChosen = true
            }
            return@MonCloudiTvTheme
        }

        @Composable
        fun MainPane(modifier: Modifier = Modifier) {
            Box(modifier) {
                val currentRoute = backStack.lastOrNull()
                when (currentRoute) {
                    is TvRoute.Details -> TvDetailsScreen(
                        route = currentRoute,
                        onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                        onOpenActor = { backStack += TvRoute.Actor(it) },
                        onPlaySession = { activePlayer = it },
                        onToast = ::showToast,
                    )
                    is TvRoute.Actor -> TvActorScreen(
                        person = currentRoute.person,
                        onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                        onSearchTitle = { title ->
                            backStack.clear()
                            pendingSearchQuery = title
                            tab = TvTab.Search
                        },
                    )
                    null -> when (tab) {
                        TvTab.Home -> TvHomeScreen(
                            onOpenDetails = { apiName, url, title, poster ->
                                backStack += TvRoute.Details(apiName, url, title, poster)
                            },
                            onOpenAddons = { tab = TvTab.Addons },
                            onPlaySession = { activePlayer = it },
                            onToast = ::showToast,
                        )
                        TvTab.Search -> TvSearchScreen(
                            initialQuery = pendingSearchQuery,
                            onConsumedInitial = { pendingSearchQuery = null },
                            onOpenDetails = { item ->
                                backStack += TvRoute.Details(item.apiName, item.url, item.name, item.posterUrl)
                            },
                        )
                        TvTab.Live -> TvLiveTvScreen(
                            onPlaySession = { activePlayer = it },
                            onOpenAddons = { tab = TvTab.Addons },
                            onToast = ::showToast,
                        )
                        TvTab.Library -> TvLibraryScreen(
                            onOpenDetails = { item ->
                                backStack += TvRoute.Details(item.apiName, item.url, item.name, item.posterUrl)
                            },
                        )
                        TvTab.Addons -> TvAddonsScreen(onToast = ::showToast)
                        TvTab.Settings -> TvSettingsScreen(
                            onSwitchProfiles = { profileChosen = false },
                            onToast = ::showToast,
                        )
                    }
                }
            }
        }

        Box(Modifier.fillMaxSize().background(TvColors.Background)) {
            if (activePlayer != null) {
                TvPlayerScreen(
                    session = activePlayer!!,
                    onClose = { activePlayer = null },
                )
            } else if (isCompact) {
                // Smartphone / compact portrait layout with bottom NavigationBar + top profile switcher
                Scaffold(
                    containerColor = TvColors.Background,
                    topBar = {
                        if (backStack.isEmpty()) {
                            val profile = TvStore.profile
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF0E1018))
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("MonCloudi", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                TvFocusBox(
                                    onClick = { profileChosen = false },
                                    shape = RoundedCornerShape(10.dp),
                                    containerColor = Color.Transparent,
                                    focusScale = 1.03f,
                                ) {
                                    ProfileAvatarTile(profile.avatar, profile.color, profile.name, 34, cornerPercent = 22)
                                }
                            }
                        }
                    },
                    bottomBar = {
                        NavigationBar(containerColor = Color(0xFF0E1018)) {
                            TvTab.entries.forEach { t ->
                                val selected = backStack.isEmpty() && tab == t
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        backStack.clear()
                                        tab = t
                                    },
                                    icon = { Icon(t.icon, t.label, modifier = Modifier.size(21.dp)) },
                                    label = { Text(t.label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.White,
                                        selectedTextColor = Color.White,
                                        unselectedIconColor = TvColors.TextMuted,
                                        unselectedTextColor = TvColors.TextMuted,
                                        indicatorColor = TvColors.Primary.copy(alpha = 0.35f),
                                    ),
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    MainPane(Modifier.fillMaxSize().padding(innerPadding))
                }
            } else {
                // Android TV / Tablet landscape layout with D-Pad left navigation rail
                Row(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .width(196.dp)
                            .fillMaxHeight()
                            .background(Color(0xFF0E1018))
                            .padding(vertical = 22.dp, horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val profile = TvStore.profile
                        TvFocusBox(
                            onClick = { profileChosen = false },
                            shape = RoundedCornerShape(12.dp),
                            containerColor = TvColors.Surface,
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ProfileAvatarTile(profile.avatar, profile.color, profile.name, 36, cornerPercent = 22)
                                Column {
                                    Text(profile.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("Changer profil", fontSize = 11.sp, color = TvColors.TextMuted)
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        TvTab.entries.forEach { t ->
                            val selected = backStack.isEmpty() && tab == t
                            TvFocusBox(
                                onClick = {
                                    backStack.clear()
                                    tab = t
                                },
                                shape = RoundedCornerShape(10.dp),
                                containerColor = if (selected) TvColors.Primary.copy(alpha = 0.28f) else Color.Transparent,
                                focusedColor = TvColors.Primary,
                                focusScale = 1.03f,
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) { focused ->
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        t.icon,
                                        t.label,
                                        tint = if (focused || selected) Color.White else TvColors.TextMuted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        t.label,
                                        fontSize = 15.sp,
                                        fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (focused || selected) Color.White else TvColors.TextMuted,
                                    )
                                }
                            }
                        }
                    }

                    MainPane(Modifier.weight(1f).fillMaxHeight())
                }
            }

            // Floating toast
            toastMsg?.let { msg ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (isCompact) 88.dp else 32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(TvColors.SurfaceHigh.copy(alpha = 0.96f))
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    Text(msg, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun TvHomeScreen(
    onOpenDetails: (apiName: String, url: String, title: String, poster: String?) -> Unit,
    onOpenAddons: () -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val providers = TvPluginManager.providers.filter { it.hasMainPage }
    var selectedName by remember(providers) {
        mutableStateOf(
            TvStore.settings.homeProvider?.takeIf { n -> providers.any { it.name == n } }
                ?: providers.firstOrNull()?.name,
        )
    }
    val selected = providers.firstOrNull { it.name == selectedName } ?: providers.firstOrNull()
    var rows by remember(selected?.name) { mutableStateOf<List<HomePageList>>(emptyList()) }
    var loading by remember(selected?.name) { mutableStateOf(selected != null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(selected?.name) {
        if (selected == null) {
            rows = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        rows = withContext(Dispatchers.IO) {
            runCatching {
                val req = selected.mainPage.firstOrNull()?.let { MainPageRequest(it.name, it.data, false) }
                    ?: MainPageRequest("Accueil", selected.mainUrl, false)
                selected.getMainPage(1, req)?.items.orEmpty()
            }.getOrDefault(emptyList())
        }
        loading = false
    }

    if (providers.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Bienvenue dans MonCloudi TV", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "Ajoutez vos dépôts CloudStream (.cs3), addons Stremio ou comptes IPTV pour commencer.",
                    color = TvColors.TextMuted,
                    fontSize = 16.sp,
                )
                TvButton("Configurer mes addons", onClick = onOpenAddons, primary = true)
            }
        }
        return
    }

    val hero = rows.firstOrNull()?.list?.firstOrNull()
    val history = TvStore.library.history.take(15)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // Provider selector chips
        if (providers.size > 1) {
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(providers, key = { it.name }) { api ->
                        val active = api.name == selected?.name
                        TvButton(
                            label = api.name,
                            onClick = {
                                selectedName = api.name
                                TvStore.updateSettings { it.copy(homeProvider = api.name) }
                            },
                            primary = active,
                            padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        // Cinematic Hero banner
        if (hero != null && selected != null) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .padding(horizontal = 32.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(TvColors.Surface),
                ) {
                    AsyncImage(
                        model = hero.posterUrl,
                        contentDescription = hero.name,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.horizontalGradient(
                                0f to TvColors.Background.copy(alpha = 0.94f),
                                0.55f to TvColors.Background.copy(alpha = 0.45f),
                                1f to Color.Transparent,
                            ),
                        ),
                    )
                    Column(
                        modifier = Modifier.align(Alignment.BottomStart).padding(32.dp).width(520.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(selected.name.uppercase(), color = TvColors.PrimarySoft, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(hero.name, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton("Lecture", primary = true, onClick = {
                                scope.launch {
                                    onToast("Recherche des sources…")
                                    val loaded = withContext(Dispatchers.IO) { runCatching { selected.load(hero.url) }.getOrNull() }
                                    if (loaded == null) {
                                        onOpenDetails(selected.name, hero.url, hero.name, hero.posterUrl)
                                        return@launch
                                    }
                                    launchBestFromResponse(selected, loaded, onPlaySession, onToast)
                                }
                            }) {
                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            TvButton("Plus d'infos", onClick = {
                                onOpenDetails(selected.name, hero.url, hero.name, hero.posterUrl)
                            }) {
                                Icon(Icons.Default.Info, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    }
                }
            }
        }

        // Continue Watching row
        if (history.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Continuer à regarder",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(history, key = { "${it.item.apiName}|${it.item.url}" }) { entry ->
                            val prog = entry.episodeData?.let { TvStore.progressOf(entry.item.apiName, it) }
                            TvFocusBox(
                                onClick = { onOpenDetails(entry.item.apiName, entry.item.url, entry.item.name, entry.item.posterUrl) },
                                modifier = Modifier.width(240.dp).height(145.dp),
                                contentAlignment = Alignment.BottomStart,
                            ) {
                                AsyncImage(
                                    model = entry.item.posterUrl,
                                    contentDescription = entry.item.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f))))
                                Column(Modifier.padding(12.dp)) {
                                    Text(entry.item.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    entry.episodeLabel?.let { Text(it, color = TvColors.TextMuted, fontSize = 12.sp, maxLines = 1) }
                                    if (prog != null) {
                                        Spacer(Modifier.height(6.dp))
                                        LinearProgressIndicator(
                                            progress = { prog.fraction },
                                            modifier = Modifier.fillMaxWidth().height(3.dp),
                                            color = TvColors.Primary,
                                            trackColor = Color.White.copy(alpha = 0.25f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (loading) {
            item {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = TvColors.Primary)
                }
            }
        } else {
            items(rows, key = { it.name }) { row ->
                if (row.list.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            row.name,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 32.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 32.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(row.list, key = { "${row.name}|${it.url}" }) { item ->
                                TvPosterCard(
                                    title = item.name,
                                    posterUrl = item.posterUrl,
                                    onClick = { onOpenDetails(item.apiName, item.url, item.name, item.posterUrl) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TvPosterCard(
    title: String,
    posterUrl: String?,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Column(Modifier.width(148.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvFocusBox(
            onClick = onClick,
            modifier = Modifier.width(148.dp).aspectRatio(2f / 3f),
            shape = RoundedCornerShape(10.dp),
        ) {
            AsyncImage(
                model = posterUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, color = TvColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private suspend fun launchBestFromResponse(
    api: MainAPI,
    response: LoadResponse,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val (data, epLabel, isLive) = when (response) {
        is LiveStreamLoadResponse -> Triple(response.dataUrl, "En direct", true)
        is MovieLoadResponse -> Triple(response.dataUrl, null, false)
        is TvSeriesLoadResponse -> {
            val ep = response.episodes.firstOrNull()
            if (ep == null) {
                onToast("Aucun épisode disponible")
                return
            }
            Triple(ep.data, "S${ep.season ?: 1}·E${ep.episode ?: 1}", false)
        }
        else -> {
            onToast("Format non pris en charge")
            return
        }
    }
    val (links, subs) = TvLinkResolver.resolve(api, data, isLive)
    if (links.isEmpty()) {
        onToast("Aucune source trouvée")
        return
    }
    TvStore.recordHistory(response.toSavedItem(), epLabel, data)
    val resumeSec = if (!isLive && TvStore.settings.resumePlayback) {
        TvStore.progressOf(api.name, data)?.takeIf { !it.finished }?.positionSec ?: 0.0
    } else 0.0
    onPlaySession(
        PlaySession(
            title = response.name,
            subtitle = epLabel,
            apiName = api.name,
            itemUrl = response.url,
            posterUrl = response.posterUrl,
            type = response.type,
            episodeData = data,
            links = links,
            subtitles = subs,
            isLive = isLive,
            resumeFromSec = resumeSec,
        ),
    )
}

@Composable
fun TvDetailsScreen(
    route: TvRoute.Details,
    onBack: () -> Unit,
    onOpenActor: (TvPerson) -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val api = TvPluginManager.providers.firstOrNull { it.name == route.apiName }
    var details by remember(route) { mutableStateOf<LoadResponse?>(null) }
    var cast by remember(route) { mutableStateOf<List<TvPerson>>(emptyList()) }
    var loading by remember(route) { mutableStateOf(true) }
    var resolving by remember { mutableStateOf(false) }
    var selectedSeason by remember(route) { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(route) {
        loading = true
        val loaded = if (api != null) withContext(Dispatchers.IO) { runCatching { api.load(route.url) }.getOrNull() } else null
        details = loaded
        loading = false
        if (loaded is TvSeriesLoadResponse) {
            selectedSeason = loaded.episodes.mapNotNull { it.season }.minOrNull() ?: 1
        }
        if (loaded != null && loaded.type != TvType.Live) {
            cast = runCatching { TvEnrichment.castFor(loaded) }.getOrDefault(emptyList())
        }
    }

    fun playEpisode(response: LoadResponse, ep: Episode, allEpisodes: List<Episode>) {
        if (api == null || resolving) return
        scope.launch {
            resolving = true
            onToast("Chargement des sources…")
            val (links, subs) = TvLinkResolver.resolve(api, ep.data, false)
            resolving = false
            if (links.isEmpty()) {
                onToast("Aucune source trouvée pour cet épisode")
                return@launch
            }
            val epLabel = "S${ep.season ?: 1}·E${ep.episode ?: 1}" + (ep.name?.let { " — $it" } ?: "")
            TvStore.recordHistory(response.toSavedItem(), epLabel, ep.data)
            val resumeSec = if (TvStore.settings.resumePlayback) {
                TvStore.progressOf(api.name, ep.data)?.takeIf { !it.finished }?.positionSec ?: 0.0
            } else 0.0
            val idx = allEpisodes.indexOf(ep)
            val nextEp = allEpisodes.getOrNull(idx + 1)
            onPlaySession(
                PlaySession(
                    title = response.name,
                    subtitle = epLabel,
                    apiName = api.name,
                    itemUrl = response.url,
                    posterUrl = response.posterUrl,
                    type = response.type,
                    episodeData = ep.data,
                    links = links,
                    subtitles = subs,
                    isLive = false,
                    resumeFromSec = resumeSec,
                    nextEpisode = nextEp?.let { n -> { playEpisode(response, n, allEpisodes) } },
                ),
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        val loaded = details
        AsyncImage(
            model = loaded?.backgroundPosterUrl ?: loaded?.posterUrl ?: route.fallbackPoster,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            modifier = Modifier.fillMaxWidth().height(380.dp),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to TvColors.Background.copy(alpha = 0.35f), 0.45f to TvColors.Background.copy(alpha = 0.94f), 1f to TvColors.Background),
            ),
        )

        if (loading) {
            CircularProgressIndicator(color = TvColors.Primary, modifier = Modifier.align(Alignment.Center))
            return
        }

        if (loaded == null || api == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Impossible de charger la fiche", color = Color.White, fontSize = 20.sp)
                TvButton("Retour", onClick = onBack, primary = true)
            }
            return
        }

        val isFav = TvStore.isFavorite(loaded.apiName, loaded.url)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 36.dp, vertical = 26.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item {
                TvButton("Retour", onClick = onBack, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
            }

            item {
                val compact = LocalConfiguration.current.screenWidthDp < 700
                @Composable
                fun MetaBlock(modifier: Modifier = Modifier) {
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(loaded.name, fontSize = if (compact) 24.sp else 34.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            loaded.score?.let { s ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Star, null, tint = TvColors.Gold, modifier = Modifier.size(18.dp))
                                    Text(" %.1f".format(s.toDouble(10)), color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            loaded.year?.let { Text("$it", color = TvColors.TextMuted) }
                            loaded.duration?.let { Text("${it} min", color = TvColors.TextMuted) }
                            Text(loaded.apiName, color = TvColors.PrimarySoft, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        loaded.tags?.takeIf { it.isNotEmpty() }?.let { tags ->
                            Text(tags.take(4).joinToString("  •  "), color = TvColors.TextMuted, fontSize = 14.sp)
                        }
                        loaded.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                            Text(plot, color = TvColors.Text, fontSize = 15.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton(
                                label = if (resolving) "Chargement…" else "Lecture",
                                primary = true,
                                onClick = {
                                    if (resolving) return@TvButton
                                    if (loaded is TvSeriesLoadResponse) {
                                        val firstEp = loaded.episodes.firstOrNull()
                                        if (firstEp != null) playEpisode(loaded, firstEp, loaded.episodes) else onToast("Aucun épisode")
                                    } else {
                                        scope.launch {
                                            resolving = true
                                            launchBestFromResponse(api, loaded, onPlaySession, onToast)
                                            resolving = false
                                        }
                                    }
                                },
                            ) {
                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            TvButton(
                                label = if (isFav) "Dans Ma liste" else "Ma liste",
                                onClick = {
                                    TvStore.toggleFavorite(loaded.toSavedItem())
                                    onToast(if (isFav) "Retiré de Ma liste" else "Ajouté à Ma liste")
                                },
                            ) {
                                Icon(if (isFav) Icons.Default.Check else Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    }
                }
                if (compact) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        AsyncImage(
                            model = loaded.posterUrl,
                            contentDescription = loaded.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(140.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(TvColors.Surface),
                        )
                        MetaBlock(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Bottom) {
                        AsyncImage(
                            model = loaded.posterUrl,
                            contentDescription = loaded.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(165.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(TvColors.Surface),
                        )
                        MetaBlock(Modifier.weight(1f))
                    }
                }
            }

            // Series Seasons & Episodes
            if (loaded is TvSeriesLoadResponse && loaded.episodes.isNotEmpty()) {
                val seasons = loaded.episodes.map { it.season ?: 1 }.distinct().sorted()
                if (seasons.size > 1) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(seasons) { s ->
                                TvButton(
                                    label = "Saison $s",
                                    onClick = { selectedSeason = s },
                                    primary = selectedSeason == s,
                                    padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
                val eps = loaded.episodes.filter { (it.season ?: 1) == selectedSeason }
                item {
                    Text("Épisodes (${eps.size})", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(eps, key = { it.data }) { ep ->
                            val prog = TvStore.progressOf(loaded.apiName, ep.data)
                            TvFocusBox(
                                onClick = { playEpisode(loaded, ep, loaded.episodes) },
                                modifier = Modifier.width(260.dp).height(155.dp),
                                contentAlignment = Alignment.BottomStart,
                            ) {
                                AsyncImage(
                                    model = ep.posterUrl ?: loaded.backgroundPosterUrl ?: loaded.posterUrl,
                                    contentDescription = ep.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.9f))))
                                Column(Modifier.padding(12.dp)) {
                                    Text(
                                        "E${ep.episode ?: "?"}" + (ep.name?.let { " · $it" } ?: ""),
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (prog != null) {
                                        Spacer(Modifier.height(6.dp))
                                        LinearProgressIndicator(
                                            progress = { prog.fraction },
                                            modifier = Modifier.fillMaxWidth().height(3.dp),
                                            color = TvColors.Primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Cast with crisp top-cropped face photos -> clickable actor filmography
            if (cast.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Acteurs et distribution", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(cast, key = { "${it.name}|${it.imdbId ?: it.tmdbId}" }) { person ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(116.dp)) {
                                    TvFocusBox(
                                        onClick = { onOpenActor(person) },
                                        shape = CircleShape,
                                        modifier = Modifier.size(94.dp),
                                    ) {
                                        if (person.photo != null) {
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
                                    person.role?.let { Text(it, color = TvColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvActorScreen(
    person: TvPerson,
    onBack: () -> Unit,
    onSearchTitle: (String) -> Unit,
) {
    var details by remember(person) { mutableStateOf<TvPersonDetails?>(null) }
    var filterSeries by remember { mutableStateOf<Boolean?>(null) } // null = all
    var sortByRating by remember { mutableStateOf(false) }

    LaunchedEffect(person) {
        details = TvEnrichment.personDetails(person)
    }

    val loaded = details
    Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        TvButton("Retour", onClick = onBack, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }

        if (loaded == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TvColors.Primary)
            }
            return
        }

        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(124.dp).clip(CircleShape).background(TvColors.Surface), contentAlignment = Alignment.Center) {
                if (loaded.photo != null) {
                    AsyncImage(loaded.photo, loaded.name, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                } else {
                    Text(loaded.name.take(2).uppercase(), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(loaded.name, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
                loaded.bio?.let { Text(it, color = TvColors.TextMuted, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
        }

        Text("Derniers films et séries", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("Plus récents", onClick = { sortByRating = false }, primary = !sortByRating, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            TvButton("Mieux notés", onClick = { sortByRating = true }, primary = sortByRating, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            TvButton("Tout", onClick = { filterSeries = null }, primary = filterSeries == null, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            TvButton("Films", onClick = { filterSeries = false }, primary = filterSeries == false, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            TvButton("Séries", onClick = { filterSeries = true }, primary = filterSeries == true, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
        }

        val filtered = loaded.credits
            .filter { filterSeries == null || it.isSeries == filterSeries }
            .let { list ->
                if (sortByRating) list.sortedByDescending { it.rating ?: 0.0 }
                else list.sortedByDescending { it.year ?: 0 }
            }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 152.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(filtered, key = { "${it.imdbId ?: it.title}|${it.year}" }) { credit ->
                TvPosterCard(
                    title = credit.title,
                    posterUrl = credit.posterUrl,
                    subtitle = listOfNotNull(credit.year?.toString(), if (credit.isSeries) "Série" else "Film").joinToString(" · "),
                    onClick = { onSearchTitle(credit.title) },
                )
            }
        }
    }
}
