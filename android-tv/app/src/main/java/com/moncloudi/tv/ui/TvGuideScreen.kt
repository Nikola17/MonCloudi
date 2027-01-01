package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.LiveEpgSlot
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.PlayerChannel
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.TvProgramReminder
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.IptvChannel
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.TvLinkResolver
import com.moncloudi.tv.providers.TvProgramme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MinuteWidth = 4.dp
private val RowHeight = 68.dp
private val ChannelColWidth = 224.dp
private const val HALF_HOUR_MS = 30 * 60_000L
private const val PAST_HOURS = 6
private const val WINDOW_HOURS = 18
private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")

private fun hhmm(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(clockFmt)
private fun durationDp(ms: Long): Dp = MinuteWidth * (ms / 60_000f)

/**
 * IPTV Pro TV Guide (EPG grid):
 * - Catch-up / Replay on Xtream channels with `tv_archive > 0`
 * - Real-time EPG Program & Channel Search
 * - Radio filter tab
 * - Pinned & Hidden Categories + Custom Channel Groups
 * - Program Reminders
 * - Multiview launch button + Live Player with Last Channel & Transparent EPG Overlay!
 */
@Composable
fun TvGuideScreen(
    onBack: () -> Unit,
    onOpenAddons: () -> Unit,
    onOpenMultiLive: () -> Unit = {},
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val iptvProviders = remember(TvPluginManager.revision) { TvPluginManager.providers.filterIsInstance<IptvProvider>() }
    var provider by remember(iptvProviders) { mutableStateOf(iptvProviders.firstOrNull()) }
    var channels by remember(provider) { mutableStateOf<List<IptvChannel>?>(null) }
    var epgMap by remember(provider) { mutableStateOf<Map<String, List<TvProgramme>>>(emptyMap()) }
    var selectedCategory by remember(provider) { mutableStateOf<String?>(null) }
    var selectedCustomGroup by remember(provider) { mutableStateOf<String?>(null) }
    var onlyFavorites by remember(provider) { mutableStateOf(false) }
    var onlyRecents by remember(provider) { mutableStateOf(false) }
    var onlyRadio by remember(provider) { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showManageCategories by remember { mutableStateOf(false) }
    var selectedSlot by remember { mutableStateOf<Pair<IptvChannel, TvProgramme>?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastChannelIdx by remember(provider) { mutableIntStateOf(-1) }
    var currentPlayingIdx by remember(provider) { mutableIntStateOf(-1) }

    val timeline = rememberScrollState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(provider) {
        val current = provider ?: return@LaunchedEffect
        channels = runCatching { current.liveChannels() }.getOrDefault(emptyList())
        epgMap = runCatching { current.loadGuide() }.getOrDefault(emptyMap())
    }

    val windowStart = remember { nowMs - (nowMs % HALF_HOUR_MS) - PAST_HOURS * 3600_000L }
    val windowEnd = remember { windowStart + WINDOW_HOURS * 3600_000L }

    fun scrollToNow() {
        scope.launch {
            val px = with(density) { durationDp(System.currentTimeMillis() - windowStart - 20 * 60_000L).toPx() }.toInt().coerceAtLeast(0)
            timeline.animateScrollTo(px)
        }
    }

    LaunchedEffect(channels) {
        if (!channels.isNullOrEmpty()) scrollToNow()
    }

    fun buildLiveEpgSlots(acc: IptvProvider, list: List<IptvChannel>): List<LiveEpgSlot> {
        val now = System.currentTimeMillis()
        return list.mapIndexed { idx, ch ->
            val progs = acc.programmesFor(ch, epgMap)
            val cur = progs.firstOrNull { it.activeAt(now) }
            val next = progs.firstOrNull { it.startMs >= (cur?.stopMs ?: now) }
            LiveEpgSlot(
                channelIndex = idx,
                channelName = ch.name,
                group = ch.group,
                logo = ch.logo,
                currentTitle = cur?.title,
                currentTime = cur?.let { "${hhmm(it.startMs)}–${hhmm(it.stopMs)}" },
                nextTitle = next?.let { "${hhmm(it.startMs)} ${it.title}" },
                progress = cur?.progressAt(now) ?: 0f,
            )
        }
    }

    fun launchChannel(acc: IptvProvider, list: List<IptvChannel>, idx: Int) {
        val ch = list.getOrNull(idx) ?: return
        val prevPlayed = if (currentPlayingIdx >= 0 && currentPlayingIdx != idx) currentPlayingIdx else lastChannelIdx
        if (currentPlayingIdx >= 0 && currentPlayingIdx != idx) lastChannelIdx = currentPlayingIdx
        currentPlayingIdx = idx

        TvAppScope.launch {
            onToast("Lancement de ${ch.name}…")
            val (links, subs) = TvLinkResolver.resolve(acc, ch.streamUrl, isLive = true)
            if (links.isEmpty()) {
                onToast("Flux indisponible")
                return@launch
            }
            val itemUrl = "iptv://${acc.account.id}/${ch.id}"
            TvStore.recordHistory(SavedItem(acc.name, ch.name, itemUrl, ch.logo, TvType.Live), ch.group, ch.streamUrl)
            val nowProg = acc.programmesFor(ch, epgMap).firstOrNull { it.activeAt(System.currentTimeMillis()) }
            val progLabel = nowProg?.let { "${hhmm(it.startMs)}–${hhmm(it.stopMs)} · ${it.title}" }
            val prevIdx = if (list.size > 1) (idx - 1 + list.size) % list.size else -1
            val nextIdx = if (list.size > 1) (idx + 1) % list.size else -1
            val playerChannels = list.map { PlayerChannel(it.name, it.group) }
            val epgSlots = buildLiveEpgSlots(acc, list)
            onPlaySession(
                PlaySession(
                    title = ch.name,
                    subtitle = ch.group,
                    apiName = acc.name,
                    itemUrl = itemUrl,
                    posterUrl = ch.logo,
                    type = TvType.Live,
                    episodeData = ch.streamUrl,
                    links = links,
                    subtitles = subs,
                    isLive = true,
                    liveProgramLabel = progLabel,
                    channels = playerChannels,
                    currentChannelIndex = idx,
                    onPickChannel = if (list.size > 1) { targetIdx -> launchChannel(acc, list, targetIdx) } else null,
                    onPrevChannel = if (prevIdx >= 0) ({ launchChannel(acc, list, prevIdx) }) else null,
                    onNextChannel = if (nextIdx >= 0) ({ launchChannel(acc, list, nextIdx) }) else null,
                    onLastChannel = if (prevPlayed in list.indices && prevPlayed != idx) ({ launchChannel(acc, list, prevPlayed) }) else null,
                    liveEpgSlots = epgSlots,
                    onRefreshLiveEpg = { buildLiveEpgSlots(acc, list) },
                ),
            )
        }
    }

    fun launchCatchup(acc: IptvProvider, ch: IptvChannel, prog: TvProgramme) {
        val catchupUrl = acc.buildCatchupUrl(ch, prog.startMs, prog.stopMs)
        if (catchupUrl == null) {
            onToast("Replay indisponible sur cette chaîne")
            return
        }
        val hdrs = if (acc.account.userAgent.isNotBlank()) mapOf("User-Agent" to acc.account.userAgent) else emptyMap()
        val link = PlayableLink(
            name = "${acc.name} · Replay (${hhmm(prog.startMs)}–${hhmm(prog.stopMs)})",
            url = catchupUrl,
            quality = 1080,
            headers = hdrs,
            isLive = false,
        )
        onPlaySession(
            PlaySession(
                title = "${ch.name} · Replay",
                subtitle = "${prog.title} (${hhmm(prog.startMs)}–${hhmm(prog.stopMs)})",
                apiName = acc.name,
                itemUrl = "iptv://${acc.account.id}/${ch.id}",
                posterUrl = ch.logo,
                type = TvType.Movie,
                episodeData = catchupUrl,
                links = listOf(link),
                isLive = false,
            ),
        )
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Guide TV", onBack = onBack) {
            if (provider != null) {
                TvFocusBox(
                    onClick = { searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" },
                    shape = CircleShape,
                    containerColor = if (searchOpen) CsColors.Primary else CsColors.SurfaceHigh,
                    focusedColor = CsColors.Primary,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(Icons.Default.Search, "Rechercher EPG", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                TvButton("Multi-Live", onClick = onOpenMultiLive, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { fg ->
                    Icon(Icons.Default.GridView, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                }
                TvButton("Groupes", onClick = { showManageCategories = true }, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { fg ->
                    Icon(Icons.Default.Tune, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                }
                TvButton("Maintenant", onClick = ::scrollToNow, primary = false, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
            }
        }

        if (iptvProviders.isEmpty()) {
            MessageBox(
                "Aucun compte IPTV configuré",
                "Ajoutez votre abonnement Xtream Codes, playlist M3U ou portail Stalker dans l'onglet Addons pour afficher le Guide TV.",
            ) {
                TvButton("Ouvrir Addons", onClick = onOpenAddons, primary = true)
            }
            return
        }

        val currentProvider = provider ?: return
        val allChannels = channels
        if (allChannels == null) {
            LoadingBox("Chargement des chaînes et du guide EPG…")
            return
        }

        val settings = TvStore.settings
        val pinnedCats = settings.pinnedIptvCategories
        val hiddenCats = settings.hiddenIptvCategories
        val customGroups = settings.customChannelGroups

        val allCategories = remember(allChannels) { allChannels.map { it.group }.distinct() }
        val visibleCategories = remember(allCategories, pinnedCats, hiddenCats) {
            allCategories
                .filterNot { it in hiddenCats }
                .sortedWith(compareByDescending<String> { it in pinnedCats }.thenBy { it.lowercase() })
        }

        val recentUrls = remember(TvStore.library.history) {
            TvStore.library.history.filter { it.item.type == TvType.Live }.map { it.item.url }.toSet()
        }
        val queryLower = searchQuery.trim().lowercase()
        val visibleChannels = remember(
            allChannels, selectedCategory, selectedCustomGroup, onlyFavorites, onlyRecents, onlyRadio,
            TvStore.library.channelFavorites, hiddenCats, customGroups, queryLower, epgMap,
        ) {
            allChannels.filter { ch ->
                if (ch.group in hiddenCats && selectedCategory != ch.group) return@filter false
                val url = "iptv://${currentProvider.account.id}/${ch.id}"
                val groupOk = when {
                    onlyFavorites -> TvStore.isChannelFavorite(currentProvider.name, url)
                    onlyRecents -> url in recentUrls
                    onlyRadio -> ch.isRadio
                    selectedCustomGroup != null -> ch.id in customGroups[selectedCustomGroup].orEmpty()
                    selectedCategory != null -> ch.group == selectedCategory
                    else -> !ch.isRadio
                }
                if (!groupOk) return@filter false
                if (queryLower.isEmpty()) return@filter true
                if (ch.name.lowercase().contains(queryLower) || ch.group.lowercase().contains(queryLower)) return@filter true
                currentProvider.programmesFor(ch, epgMap).any { p ->
                    p.title.lowercase().contains(queryLower) || (p.description?.lowercase()?.contains(queryLower) == true)
                }
            }.take(160)
        }

        if (searchOpen) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Rechercher une chaîne ou un programme EPG…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp),
            )
        }

        // Account selector (if 2+ IPTV accounts)
        if (iptvProviders.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(iptvProviders, key = { it.account.id }) { p ->
                    TvFilterPill(p.name, selected = p == currentProvider, onClick = { provider = p })
                }
            }
        }

        // Filter chips bar: All, Favorites, Recents, Radio, Custom Groups, Pinned & Regular Categories
        LazyRow(
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                TvFilterPill("Toutes les chaînes", selected = !onlyFavorites && !onlyRecents && !onlyRadio && selectedCategory == null && selectedCustomGroup == null, onClick = {
                    onlyFavorites = false; onlyRecents = false; onlyRadio = false; selectedCategory = null; selectedCustomGroup = null
                })
            }
            item {
                TvFilterPill("Favoris", selected = onlyFavorites, onClick = {
                    onlyFavorites = true; onlyRecents = false; onlyRadio = false; selectedCategory = null; selectedCustomGroup = null
                })
            }
            item {
                TvFilterPill("Dernières chaînes", selected = onlyRecents, onClick = {
                    onlyRecents = true; onlyFavorites = false; onlyRadio = false; selectedCategory = null; selectedCustomGroup = null
                })
            }
            item {
                TvFilterPill("Radio", selected = onlyRadio, onClick = {
                    onlyRadio = true; onlyFavorites = false; onlyRecents = false; selectedCategory = null; selectedCustomGroup = null
                })
            }
            items(customGroups.keys.toList(), key = { "cg:$it" }) { grp ->
                TvFilterPill("★ $grp", selected = selectedCustomGroup == grp, onClick = {
                    selectedCustomGroup = grp; selectedCategory = null; onlyFavorites = false; onlyRecents = false; onlyRadio = false
                })
            }
            items(visibleCategories, key = { "cat:$it" }) { cat ->
                val prefix = if (cat in pinnedCats) "📌 " else ""
                TvFilterPill("$prefix$cat", selected = selectedCategory == cat, onClick = {
                    selectedCategory = cat; selectedCustomGroup = null; onlyFavorites = false; onlyRecents = false; onlyRadio = false
                })
            }
        }

        // Time ruler header + red "Now" dot
        val totalWidth = durationDp(windowEnd - windowStart)
        val nowOffset = durationDp((nowMs - windowStart).coerceIn(0L, windowEnd - windowStart))

        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(ChannelColWidth + 8.dp))
            Box(Modifier.weight(1f).horizontalScroll(timeline)) {
                Row(Modifier.width(totalWidth)) {
                    var t = windowStart
                    while (t < windowEnd) {
                        Text(
                            hhmm(t),
                            fontSize = 12.sp,
                            color = CsColors.TextMuted,
                            modifier = Modifier.width(durationDp(HALF_HOUR_MS)),
                        )
                        t += HALF_HOUR_MS
                    }
                }
                Box(
                    Modifier
                        .offset(x = nowOffset - 4.dp, y = 10.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(CsColors.Error),
                )
            }
        }

        // Channel rows + scrollable EPG programme grid with vertical red "Now" line
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(visibleChannels, key = { _, ch -> ch.id }) { idx, ch ->
                val chUrl = "iptv://${currentProvider.account.id}/${ch.id}"
                val isFav = TvStore.isChannelFavorite(currentProvider.name, chUrl)
                val progs = remember(ch, epgMap) {
                    currentProvider.programmesFor(ch, epgMap).filter { it.stopMs > windowStart && it.startMs < windowEnd }
                }

                Row(Modifier.fillMaxWidth().height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
                    TvFocusBox(
                        onClick = { launchChannel(currentProvider, visibleChannels, idx) },
                        modifier = Modifier.width(ChannelColWidth).fillMaxHeight(),
                        shape = RoundedCornerShape(8.dp),
                        containerColor = CsColors.Surface,
                        focusScale = 1.02f,
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!ch.logo.isNullOrBlank()) {
                                AsyncImage(
                                    model = ch.logo,
                                    contentDescription = ch.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)),
                                )
                            } else {
                                Icon(if (ch.isRadio) Icons.Default.Radio else Icons.Default.LiveTv, null, tint = CsColors.TextMuted, modifier = Modifier.size(22.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    ch.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (ch.supportsCatchup) {
                                    Text("↺ Replay", color = CsColors.Primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            TvFocusBox(
                                onClick = {
                                    TvStore.toggleChannelFavorite(SavedItem(currentProvider.name, ch.name, chUrl, ch.logo, TvType.Live))
                                },
                                shape = CircleShape,
                                containerColor = Color.Transparent,
                                focusedColor = CsColors.Primary,
                                unfocusedBorderColor = Color.Transparent,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    "Favori",
                                    tint = if (isFav) CsColors.Error else CsColors.TextMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(timeline)) {
                        Box(Modifier.width(totalWidth).fillMaxHeight()) {
                            if (progs.isEmpty()) {
                                TvFocusBox(
                                    onClick = { launchChannel(currentProvider, visibleChannels, idx) },
                                    modifier = Modifier.fillMaxSize(),
                                    shape = RoundedCornerShape(6.dp),
                                    containerColor = CsColors.Surface.copy(alpha = 0.55f),
                                    focusScale = 1.01f,
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        "Programme non disponible — OK pour regarder en direct",
                                        color = CsColors.TextMuted,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                    )
                                }
                            } else {
                                progs.forEach { p ->
                                    val s = p.startMs.coerceAtLeast(windowStart)
                                    val e = p.stopMs.coerceAtMost(windowEnd)
                                    val left = durationDp(s - windowStart)
                                    val width = durationDp(e - s).coerceAtLeast(48.dp)
                                    val live = p.activeAt(nowMs)
                                    val isPastReplay = p.stopMs <= nowMs && currentProvider.account.type == com.moncloudi.tv.core.IptvType.XTREAM && ch.supportsCatchup
                                    val reminded = TvStore.hasProgramReminder(ch.id, p.startMs)
                                    TvFocusBox(
                                        onClick = { selectedSlot = ch to p },
                                        modifier = Modifier
                                            .offset(x = left)
                                            .width(width - 4.dp)
                                            .fillMaxHeight(),
                                        shape = RoundedCornerShape(6.dp),
                                        containerColor = when {
                                            live -> CsColors.SurfaceHigh
                                            isPastReplay -> CsColors.Surface.copy(alpha = 0.85f)
                                            else -> CsColors.Surface
                                        },
                                        unfocusedBorderColor = when {
                                            live -> CsColors.Primary.copy(alpha = 0.65f)
                                            reminded -> CsColors.Gold.copy(alpha = 0.7f)
                                            else -> Color.White.copy(alpha = 0.08f)
                                        },
                                        focusScale = 1.02f,
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Text(
                                                    p.title,
                                                    color = Color.White,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (isPastReplay) {
                                                    androidx.compose.material3.Text(
                                                        "REPLAY",
                                                        color = Color.White,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(CsColors.Primary).padding(horizontal = 4.dp, vertical = 1.dp),
                                                    )
                                                }
                                                if (reminded) {
                                                    Icon(Icons.Default.Notifications, null, tint = CsColors.Gold, modifier = Modifier.size(12.dp))
                                                }
                                            }
                                            Text(
                                                "${hhmm(p.startMs)} – ${hhmm(p.stopMs)}",
                                                color = CsColors.TextMuted,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                            Box(
                                Modifier
                                    .offset(x = nowOffset)
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(CsColors.Error),
                            )
                        }
                    }
                }
            }
        }

        // Category Pin/Hide & Custom Channel Groups management dialog
        if (showManageCategories) {
            var newGroupName by remember { mutableStateOf("") }
            var editingGroup by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { showManageCategories = false },
                title = { Text("Catégories & Groupes personnalisés") },
                text = {
                    LazyColumn(Modifier.width(520.dp).height(380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Text("Créer un groupe de chaînes personnalisé", color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(newGroupName, { newGroupName = it }, placeholder = { Text("Ex : Sport Soirée") }, singleLine = true, modifier = Modifier.weight(1f))
                                TvButton("Créer", primary = true, onClick = {
                                    if (newGroupName.isNotBlank()) {
                                        TvStore.saveCustomChannelGroup(newGroupName.trim(), emptyList())
                                        editingGroup = newGroupName.trim()
                                        newGroupName = ""
                                    }
                                }, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp))
                            }
                        }
                        if (customGroups.isNotEmpty()) {
                            items(customGroups.keys.toList(), key = { "mg:$it" }) { grp ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CsColors.SurfaceHigh).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("★ $grp (${customGroups[grp]?.size ?: 0})", color = Color.White, modifier = Modifier.weight(1f))
                                    TvButton("Chaînes", onClick = { editingGroup = grp }, padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
                                    Spacer(Modifier.width(6.dp))
                                    TvFocusBox(onClick = { TvStore.deleteCustomChannelGroup(grp) }, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                        if (editingGroup != null) {
                            val grp = editingGroup!!
                            item {
                                Text("Sélectionner des chaînes pour « $grp » :", color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            items(allChannels.take(60), key = { "ec:${it.id}" }) { ch ->
                                val member = ch.id in TvStore.settings.customChannelGroups[grp].orEmpty()
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = member, onCheckedChange = { TvStore.toggleChannelInCustomGroup(grp, ch.id) })
                                    Text(ch.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            item {
                                Text("Épingler ou masquer des catégories IPTV", color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                            }
                            items(allCategories.take(60), key = { "mc:$it" }) { cat ->
                                val pinned = cat in TvStore.settings.pinnedIptvCategories
                                val hidden = cat in TvStore.settings.hiddenIptvCategories
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CsColors.SurfaceHigh).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(cat, color = if (hidden) CsColors.TextMuted else Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    TvFocusBox(onClick = { TvStore.togglePinnedIptvCategory(cat) }, containerColor = if (pinned) CsColors.Primary else CsColors.Surface, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.PushPin, "Épingler", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                    TvFocusBox(onClick = { TvStore.toggleHiddenIptvCategory(cat) }, containerColor = if (hidden) CsColors.Error else CsColors.Surface, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.VisibilityOff, "Masquer", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showManageCategories = false }) { Text("Fermer") } },
            )
        }
    }

    // Programme detail dialog -> Watch Live, Catch-up Replay, or Set Reminder!
    selectedSlot?.let { (ch, prog) ->
        val currentProvider = provider ?: return@let
        val allVisible = channels.orEmpty()
        val chIdx = allVisible.indexOfFirst { it.id == ch.id }.coerceAtLeast(0)
        val isPast = prog.stopMs <= System.currentTimeMillis()
        val isFuture = prog.startMs > System.currentTimeMillis()
        val canReplay = isPast && currentProvider.account.type == com.moncloudi.tv.core.IptvType.XTREAM && ch.supportsCatchup
        val hasRem = TvStore.hasProgramReminder(ch.id, prog.startMs)
        AlertDialog(
            onDismissRequest = { selectedSlot = null },
            title = { Text("${ch.name} · ${prog.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${hhmm(prog.startMs)} – ${hhmm(prog.stopMs)}", color = CsColors.Primary, fontWeight = FontWeight.SemiBold)
                    prog.category?.let { Text(it, color = CsColors.TextMuted, fontSize = 12.sp) }
                    prog.description?.let { Text(it, color = Color(0xFFDDDDDD), fontSize = 14.sp) }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canReplay) {
                        TvButton("Regarder en Replay", primary = true, onClick = {
                            selectedSlot = null
                            launchCatchup(currentProvider, ch, prog)
                        }) { fg ->
                            Icon(Icons.Default.History, null, tint = fg, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    if (isFuture) {
                        TvButton(if (hasRem) "Retirer le rappel" else "Me rappeler", onClick = {
                            val added = TvStore.toggleProgramReminder(
                                TvProgramReminder(
                                    apiName = currentProvider.name,
                                    channelId = ch.id,
                                    channelName = ch.name,
                                    channelLogo = ch.logo,
                                    streamUrl = ch.streamUrl,
                                    programTitle = prog.title,
                                    startMs = prog.startMs,
                                    stopMs = prog.stopMs,
                                ),
                            )
                            onToast(if (added) "Rappel programmé : ${prog.title}" else "Rappel retiré")
                            selectedSlot = null
                        }) { fg ->
                            Icon(if (hasRem) Icons.Default.Notifications else Icons.Default.NotificationsNone, null, tint = fg, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    TvButton("Regarder en direct", primary = !canReplay, onClick = {
                        selectedSlot = null
                        launchChannel(currentProvider, allVisible, chIdx)
                    }) { fg ->
                        Icon(Icons.Default.PlayArrow, null, tint = fg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                }
            },
            dismissButton = { TextButton(onClick = { selectedSlot = null }) { Text("Fermer") } },
        )
    }
}
