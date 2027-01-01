package com.moncloudi.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.player.TvPlayerScreen
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.BuiltinProviders
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.StremioAccountProvider
import com.moncloudi.tv.providers.TvBridgeProvider
import com.moncloudi.tv.providers.TvHomeCache
import com.moncloudi.tv.providers.TvJellyfinProvider
import com.moncloudi.tv.providers.TvPerson
import com.moncloudi.tv.providers.TvPlexProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Collections

/** Scope applicatif survivant aux compositions : porte les callbacks [PlaySession] (épisode suivant, zapping CH+/CH−)
 *  invoqués depuis le lecteur, après que l'écran d'origine a quitté la composition (son scope d'écran est annulé). */
val TvAppScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** Mirrors Desktop's exact 5 sidebar tabs (Live TV Guide lives inside Home top bar, identical to PC!). */
enum class TvTab(val label: String) {
    Home("Accueil"),
    Search("Recherche"),
    Library("Bibliothèque"),
    Addons("Addons"),
    Settings("Paramètres"),
    ;

    fun icon(selected: Boolean): ImageVector = when (this) {
        Home -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
        Search -> if (selected) Icons.Filled.Search else Icons.Outlined.Search
        Library -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
        Addons -> Icons.Default.Extension
        Settings -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
    }
}

enum class TvSettingsPage(val title: String) {
    General("Général"),
    Player("Lecteur"),
    Providers("Fournisseurs"),
    Layout("Disposition"),
    Updates("Mises à jour et Sauvegarde"),
    Accounts("Comptes et Sécurité"),
    Addons("Addons (CloudStream, Stremio, IPTV)"),
}

sealed interface TvRoute {
    data class Details(val apiName: String, val url: String, val fallbackTitle: String = "", val fallbackPoster: String? = null) : TvRoute
    data class Category(val apiName: String, val page: MainPageData) : TvRoute
    data class Actor(val person: TvPerson) : TvRoute
    data object TvGuide : TvRoute
    data object Sports : TvRoute
    data object Calendar : TvRoute
    data object MultiLive : TvRoute
    data object Downloads : TvRoute
    data object Stats : TvRoute
    data class SettingsSub(val page: TvSettingsPage) : TvRoute
}

/** Filters providers exactly like Desktop `visibleProviders()`. */
fun visibleTvProviders(): List<MainAPI> {
    val s = TvStore.settings
    val profile = TvStore.profile
    val allowNsfw = s.nsfw && !profile.kids
    return TvPluginManager.providers.filter { api ->
        val isBuiltin = api is IptvProvider || api is StremioAccountProvider ||
            api is TvPlexProvider || api is TvJellyfinProvider || api is TvBridgeProvider
        (s.providerLanguages.isEmpty() || api.lang in s.providerLanguages || isBuiltin) &&
            (allowNsfw || TvType.NSFW !in api.supportedTypes) &&
            api.name !in profile.hiddenProviders &&
            (s.preferredMedia.isEmpty() || api.supportedTypes.any { it.name in s.preferredMedia })
    }
}

/** Bounded LRU cache of LoadResponses so Hero + Details navigation is instant (mirrors PC `DetailsCache`). */
object TvDetailsCache {
    private val cache = Collections.synchronizedMap(
        object : LinkedHashMap<String, LoadResponse>(120, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LoadResponse>?) = size > 120
        },
    )

    fun cached(apiName: String, url: String): LoadResponse? = cache["$apiName|$url"]
    fun clear() = cache.clear()

    suspend fun load(api: MainAPI, url: String): LoadResponse? {
        cached(api.name, url)?.let { return it }
        return withContext(Dispatchers.IO) { runCatching { api.load(url) }.getOrNull() }
            ?.also { cache["${api.name}|$url"] = it }
    }
}

/** Persistent Home state across tab switches (loads ALL `mainPage` entries in parallel, identical to PC `HomeState`). */
object TvHomeState {
    var loadedFor by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val sections = mutableStateMapOf<Int, List<HomePageList>>()
    var homeTab by mutableStateOf(TvHomeTab.All)

    fun reset() {
        loadedFor = null
        sections.clear()
        error = null
    }

    suspend fun load(api: MainAPI) = coroutineScope {
        loadedFor = api.name
        loading = true
        error = null
        sections.clear()
        // Stale-while-revalidate: instant home display from disk cache while refreshing from network.
        val cached = withContext(Dispatchers.IO) { TvHomeCache.read(api.name) }
        if (!cached.isNullOrEmpty()) {
            withContext(Dispatchers.Main) { cached.forEach { (idx, rows) -> sections[idx] = rows } }
        }
        val pages = api.mainPage.ifEmpty { listOf(MainPageData("Accueil", api.mainUrl, false)) }
        val permits = Semaphore(4)
        pages.mapIndexed { index, page ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    runCatching {
                        val res = api.getMainPage(1, MainPageRequest(page.name, page.data, page.horizontalImages))
                        val lists = res?.items.orEmpty().filter { it.list.isNotEmpty() }
                        withContext(Dispatchers.Main) { sections[index] = lists }
                    }.onFailure { TvLogger.error("MainPage ${api.name}/${page.name}", it) }
                }
            }
        }.awaitAll()
        loading = false
        if (sections.values.all { it.isEmpty() }) {
            error = "Aucun contenu renvoyé par ${api.name}."
        } else {
            val snap = sections.toMap()
            withContext(Dispatchers.IO) { TvHomeCache.write(api.name, snap) }
        }
    }
}

enum class TvHomeTab(val label: String, val types: Set<TvType>?) {
    All("Accueil", null),
    Movies("Films", setOf(TvType.Movie, TvType.AnimeMovie, TvType.Documentary)),
    Series("Séries", setOf(TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon)),
    Anime("Animés", setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)),
    Live("Direct", setOf(TvType.Live)),
}

@Composable
fun MonCloudiTvRoot(
    deepLink: Pair<String, String>? = null,
    onDeepLinkConsumed: () -> Unit = {},
) {
    MonCloudiTvTheme {
        // Démarrage : le profil courant est « à valider » s'il est protégé par un PIN — dans ce cas le
        // sélecteur s'affiche même avec un seul profil et ne pourra pas être fermé sans validation.
        var profileValidated by remember { mutableStateOf(TvStore.profile.pin.isNullOrBlank()) }
        var showProfiles by remember {
            mutableStateOf(
                (TvStore.settings.askProfileAtStartup && TvStore.settings.profiles.size >= 2) ||
                    !TvStore.profile.pin.isNullOrBlank(),
            )
        }
        var activePlayer by remember { mutableStateOf<PlaySession?>(null) }
        var tab by remember {
            mutableStateOf(
                when (TvStore.settings.startupScreen) {
                    "search" -> TvTab.Search
                    "library" -> TvTab.Library
                    else -> TvTab.Home
                },
            )
        }
        val backStack = remember {
            mutableStateListOf<TvRoute>().apply {
                if (deepLink != null) {
                    add(TvRoute.Details(deepLink.first, deepLink.second))
                } else {
                    when (TvStore.settings.startupScreen) {
                        "guide" -> add(TvRoute.TvGuide)
                        "sports" -> add(TvRoute.Sports)
                        "calendar" -> add(TvRoute.Calendar)
                        "downloads" -> add(TvRoute.Downloads)
                    }
                }
            }
        }
        LaunchedEffect(deepLink) {
            if (deepLink != null) {
                activePlayer = null
                tab = TvTab.Home
                val target = TvRoute.Details(deepLink.first, deepLink.second)
                if (backStack.lastOrNull() != target) {
                    backStack.add(target)
                }
                onDeepLinkConsumed()
            }
        }
        var pendingSearchQuery by remember { mutableStateOf<String?>(null) }
        var toastMsg by remember { mutableStateOf<String?>(null) }

        fun showToast(msg: String) {
            toastMsg = msg
        }

        fun openSearchFor(title: String) {
            backStack.clear()
            pendingSearchQuery = title
            tab = TvTab.Search
        }

        LaunchedEffect(toastMsg) {
            if (toastMsg != null) {
                delay(3_200)
                toastMsg = null
            }
        }

        // Program & match reminder watcher (checks every 30 s and alerts user when a reminded show starts)
        val firedReminders = remember { mutableSetOf<String>() }
        LaunchedEffect(Unit) {
            while (true) {
                delay(30_000)
                val now = System.currentTimeMillis()
                TvStore.settings.programReminders.forEach { rem ->
                    if (rem.id !in firedReminders && now in (rem.startMs - 60_000L)..(rem.startMs + 5 * 60_000L)) {
                        firedReminders += rem.id
                        showToast("🔔 Rappel : ${rem.programTitle} commence sur ${rem.channelName}")
                    }
                }
            }
        }

        // Load CloudStream plugins + Stremio account sync + Stremio addons + IPTV accounts at startup.
        LaunchedEffect(Unit) {
            runCatching { TvPluginManager.loadInstalled() }.onFailure { TvLogger.error("Load plugins", it) }
            TvStore.settings.stremioAccount?.takeIf { it.connected }?.let { acc ->
                runCatching { com.moncloudi.tv.providers.TvStremioAccountClient.syncAccount(acc) }
                    .onFailure { TvLogger.error("Stremio account sync", it) }
            }
            runCatching { BuiltinProviders.reload() }.onFailure { TvLogger.error("Load builtins", it) }
            if (TvStore.settings.autoUpdatePlugins) {
                runCatching { TvPluginManager.updateAll() }.onFailure { TvLogger.error("Auto-update plugins", it) }
            }
        }

        BackHandler(enabled = activePlayer == null && (showProfiles || backStack.isNotEmpty() || tab != TvTab.Home)) {
            when {
                // Tant qu'aucun profil n'a été validé (profil courant verrouillé par PIN), Retour ne ferme pas le sélecteur.
                showProfiles -> if (profileValidated) showProfiles = false
                backStack.isNotEmpty() -> backStack.removeAt(backStack.lastIndex)
                tab != TvTab.Home -> tab = TvTab.Home
            }
        }

        Box(Modifier.fillMaxSize().background(CsColors.Background)) {
            if (activePlayer != null) {
                TvPlayerScreen(
                    session = activePlayer!!,
                    onClose = { activePlayer = null },
                )
            } else {
                Row(Modifier.fillMaxSize()) {
                    // Exact PC 88 dp Sidebar rail with profile avatar at top + 5 centered circular tabs!
                    TvPcSidebar(
                        currentTab = tab,
                        hasBackStack = backStack.isNotEmpty(),
                        onSelectTab = { chosen ->
                            backStack.clear()
                            tab = chosen
                        },
                        onSwitchProfile = { showProfiles = true },
                    )

                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        val route = backStack.lastOrNull()
                        when (route) {
                            is TvRoute.Details -> TvDetailsScreen(
                                route = route,
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onOpenDetails = { apiName, url, title, poster ->
                                    backStack += TvRoute.Details(apiName, url, title, poster)
                                },
                                onOpenActor = { backStack += TvRoute.Actor(it) },
                                onSearchTitle = ::openSearchFor,
                                onPlaySession = { activePlayer = it },
                                onToast = ::showToast,
                            )
                            is TvRoute.Category -> TvCategoryScreen(
                                route = route,
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onOpenDetails = { item ->
                                    backStack += TvRoute.Details(item.apiName, item.url, item.name, item.posterUrl)
                                },
                            )
                            is TvRoute.Actor -> TvActorScreen(
                                person = route.person,
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onSearchTitle = ::openSearchFor,
                            )
                            TvRoute.TvGuide -> TvGuideScreen(
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onOpenAddons = {
                                    backStack.clear()
                                    tab = TvTab.Addons
                                },
                                onOpenMultiLive = { backStack += TvRoute.MultiLive },
                                onPlaySession = { activePlayer = it },
                                onToast = ::showToast,
                            )
                            TvRoute.Sports -> TvSportsScreen(
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onPlaySession = { activePlayer = it },
                                onToast = ::showToast,
                            )
                            TvRoute.Calendar -> TvCalendarScreen(
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onOpenDetails = { apiName, url, title, poster ->
                                    backStack += TvRoute.Details(apiName, url, title, poster)
                                },
                            )
                            TvRoute.MultiLive -> TvMultiLiveScreen(
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onPlaySession = { activePlayer = it },
                                onToast = ::showToast,
                            )
                            TvRoute.Downloads -> TvDownloadsScreen(
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onPlaySession = { activePlayer = it },
                                onToast = ::showToast,
                            )
                            TvRoute.Stats -> TvStatsScreen(
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                            )
                            is TvRoute.SettingsSub -> TvSettingsSubScreen(
                                page = route.page,
                                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                                onOpenProfiles = { showProfiles = true },
                                onToast = ::showToast,
                            )
                            null -> when (tab) {
                                TvTab.Home -> TvHomeScreen(
                                    onOpenDetails = { apiName, url, title, poster ->
                                        backStack += TvRoute.Details(apiName, url, title, poster)
                                    },
                                    onOpenCategory = { apiName, page ->
                                        backStack += TvRoute.Category(apiName, page)
                                    },
                                    onOpenGuide = { backStack += TvRoute.TvGuide },
                                    onOpenSports = { backStack += TvRoute.Sports },
                                    onOpenCalendar = { backStack += TvRoute.Calendar },
                                    onOpenMultiLive = { backStack += TvRoute.MultiLive },
                                    onOpenDownloads = { backStack += TvRoute.Downloads },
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
                                TvTab.Library -> TvLibraryScreen(
                                    onOpenDetails = { item ->
                                        backStack += TvRoute.Details(item.apiName, item.url, item.name, item.posterUrl)
                                    },
                                    onOpenStats = { backStack += TvRoute.Stats },
                                    onOpenCalendar = { backStack += TvRoute.Calendar },
                                    onOpenDownloads = { backStack += TvRoute.Downloads },
                                    onToast = ::showToast,
                                )
                                TvTab.Addons -> TvAddonsScreen(onToast = ::showToast)
                                TvTab.Settings -> TvSettingsScreen(
                                    onOpenSub = { page ->
                                        if (page == TvSettingsPage.Addons) {
                                            backStack.clear()
                                            tab = TvTab.Addons
                                        } else {
                                            backStack += TvRoute.SettingsSub(page)
                                        }
                                    },
                                    onSwitchProfiles = { showProfiles = true },
                                    onToast = ::showToast,
                                )
                            }
                        }
                    }
                }

                if (showProfiles) {
                    TvWhoIsWatchingScreen(
                        onSelected = { selected ->
                            val changed = TvStore.settings.currentProfile != selected.id
                            TvStore.switchProfile(selected.id)
                            if (changed) {
                                TvDetailsCache.clear()
                                TvHomeState.reset()
                                backStack.clear()
                                tab = TvTab.Home
                                showToast("Profil : ${selected.name}")
                            }
                            profileValidated = true
                            showProfiles = false
                        },
                        onClose = if (profileValidated) ({ showProfiles = false }) else null,
                    )
                }
            }

            // Floating PC-style Snackbar toast
            toastMsg?.let { msg ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CsColors.SurfaceHigh.copy(alpha = 0.96f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    Text(msg, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * Exact 88 dp PC Sidebar rail (`App.kt`) adapted for Android TV D-Pad:
 * - Top: 46 dp profile avatar tile + profile name
 * - Center: 5 circular 64 dp icon buttons with subtle Primary tint when active & crisp white ring + label on D-Pad focus.
 */
@Composable
private fun TvPcSidebar(
    currentTab: TvTab,
    hasBackStack: Boolean,
    onSelectTab: (TvTab) -> Unit,
    onSwitchProfile: () -> Unit,
) {
    val profile = TvStore.profile
    Column(
        modifier = Modifier
            .width(88.dp)
            .fillMaxHeight()
            .background(CsColors.Sidebar)
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TvFocusBox(
            onClick = onSwitchProfile,
            shape = RoundedCornerShape(12.dp),
            containerColor = Color.Transparent,
            focusedColor = Color.White.copy(alpha = 0.10f),
            unfocusedBorderColor = Color.Transparent,
            focusScale = 1.06f,
        ) { focused ->
            Column(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 20))
                        .border(
                            if (focused) 2.5.dp else 1.5.dp,
                            if (focused) Color.White else Color.White.copy(alpha = 0.22f),
                            RoundedCornerShape(percent = 20),
                        ),
                ) {
                    ProfileAvatarTile(
                        avatarId = profile.avatar,
                        fallbackColor = profile.color,
                        fallbackName = profile.name,
                        sizeDp = 46,
                        cornerPercent = 20,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    profile.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (focused) Color.White else CsColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TvTab.entries.forEach { t ->
                val selected = !hasBackStack && currentTab == t
                TvFocusBox(
                    onClick = { onSelectTab(t) },
                    shape = CircleShape,
                    containerColor = if (selected) CsColors.Primary.copy(alpha = 0.20f) else Color.Transparent,
                    focusedColor = CsColors.Primary.copy(alpha = 0.35f),
                    unfocusedBorderColor = Color.Transparent,
                    borderWidth = 2.dp,
                    focusScale = 1.08f,
                    modifier = Modifier.size(62.dp),
                ) { focused ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(
                            imageVector = t.icon(selected),
                            contentDescription = t.label,
                            tint = when {
                                focused -> Color.White
                                selected -> CsColors.Primary
                                else -> Color.White.copy(alpha = 0.88f)
                            },
                            modifier = Modifier.size(28.dp),
                        )
                        if (focused) {
                            Text(
                                text = t.label,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
