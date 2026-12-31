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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.PlayerChannel
import com.moncloudi.tv.core.SavedItem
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
private val ChannelColWidth = 220.dp
private const val HALF_HOUR_MS = 30 * 60_000L
private const val WINDOW_HOURS = 12
private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")

private fun hhmm(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(clockFmt)
private fun durationDp(ms: Long): Dp = MinuteWidth * (ms / 60_000f)

/**
 * Exact PC TvGuideScreen mirror:
 * Real set-top-box horizontal EPG programme grid with:
 * - Left channel column (logo + name + Favorite ♡ toggle)
 * - Horizontal 30-min timeline slots across 12 hours + vertical red "Maintenant" line
 * - Category / Favorites / Recents filter chips + "Maintenant" jump button
 * - Live playback with CH- / CH+ zapping right inside ExoPlayer!
 */
@Composable
fun TvGuideScreen(
    onBack: () -> Unit,
    onOpenAddons: () -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val iptvProviders = remember(TvPluginManager.revision) { TvPluginManager.providers.filterIsInstance<IptvProvider>() }
    var provider by remember(iptvProviders) { mutableStateOf(iptvProviders.firstOrNull()) }
    var channels by remember(provider) { mutableStateOf<List<IptvChannel>?>(null) }
    var epgMap by remember(provider) { mutableStateOf<Map<String, List<TvProgramme>>>(emptyMap()) }
    var selectedCategory by remember(provider) { mutableStateOf<String?>(null) }
    var onlyFavorites by remember(provider) { mutableStateOf(false) }
    var onlyRecents by remember(provider) { mutableStateOf(false) }
    var selectedSlot by remember { mutableStateOf<Pair<IptvChannel, TvProgramme>?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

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

    val windowStart = remember { nowMs - (nowMs % HALF_HOUR_MS) - HALF_HOUR_MS }
    val windowEnd = remember { windowStart + WINDOW_HOURS * 3600_000L }

    fun scrollToNow() {
        scope.launch {
            val px = with(density) { durationDp(System.currentTimeMillis() - windowStart - 15 * 60_000L).toPx() }.toInt().coerceAtLeast(0)
            timeline.animateScrollTo(px)
        }
    }

    fun launchChannel(acc: IptvProvider, list: List<IptvChannel>, idx: Int) {
        val ch = list.getOrNull(idx) ?: return
        // TvAppScope (pas le scope d'écran, annulé dès que le lecteur ouvre) : ce callback est invoqué
        // depuis le lecteur pour le zapping CH+/CH−, après la disposal de TvGuideScreen.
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
                ),
            )
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Guide TV", onBack = onBack) {
            if (provider != null) {
                TvButton("Maintenant", onClick = ::scrollToNow, primary = false, padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp))
            }
        }

        if (iptvProviders.isEmpty()) {
            MessageBox(
                "Aucun compte IPTV configuré",
                "Ajoutez votre abonnement Xtream Codes ou playlist M3U dans l'onglet Addons pour afficher le Guide TV.",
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

        val categories = remember(allChannels) { allChannels.map { it.group }.distinct() }
        val recentUrls = remember(TvStore.library.history) {
            TvStore.library.history.filter { it.item.type == TvType.Live }.map { it.item.url }.toSet()
        }
        val visibleChannels = remember(allChannels, selectedCategory, onlyFavorites, onlyRecents, TvStore.library.channelFavorites) {
            allChannels.filter { ch ->
                val url = "iptv://${currentProvider.account.id}/${ch.id}"
                when {
                    onlyFavorites -> TvStore.isChannelFavorite(currentProvider.name, url)
                    onlyRecents -> url in recentUrls
                    selectedCategory != null -> ch.group == selectedCategory
                    else -> true
                }
            }.take(160)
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

        // Filter chips bar (exact PC TvGuideScreen chips: Toutes les chaînes, Favoris, Dernières chaînes, Categories)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                TvFilterPill("Toutes les chaînes", selected = !onlyFavorites && !onlyRecents && selectedCategory == null, onClick = {
                    onlyFavorites = false; onlyRecents = false; selectedCategory = null
                })
            }
            item {
                TvFilterPill("Favoris", selected = onlyFavorites, onClick = {
                    onlyFavorites = true; onlyRecents = false; selectedCategory = null
                })
            }
            item {
                TvFilterPill("Dernières chaînes", selected = onlyRecents, onClick = {
                    onlyRecents = true; onlyFavorites = false; selectedCategory = null
                })
            }
            items(categories, key = { it }) { cat ->
                TvFilterPill(cat, selected = !onlyFavorites && !onlyRecents && selectedCategory == cat, onClick = {
                    selectedCategory = cat; onlyFavorites = false; onlyRecents = false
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
                // Red dot on the "Now" marker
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
                    // Left channel tile (click plays live immediately!)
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
                                Icon(Icons.Default.LiveTv, null, tint = CsColors.TextMuted, modifier = Modifier.size(22.dp))
                            }
                            Text(
                                ch.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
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

                    // Programme timeline row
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
                                    TvFocusBox(
                                        onClick = { selectedSlot = ch to p },
                                        modifier = Modifier
                                            .offset(x = left)
                                            .width(width - 4.dp)
                                            .fillMaxHeight(),
                                        shape = RoundedCornerShape(6.dp),
                                        containerColor = if (live) CsColors.SurfaceHigh else CsColors.Surface,
                                        unfocusedBorderColor = if (live) CsColors.Primary.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.08f),
                                        focusScale = 1.02f,
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                            Text(
                                                p.title,
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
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
                            // Vertical red "Now" indicator line across every row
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
    }

    // Programme detail dialog -> Watch Live
    selectedSlot?.let { (ch, prog) ->
        val currentProvider = provider ?: return@let
        val allVisible = channels.orEmpty()
        val chIdx = allVisible.indexOfFirst { it.id == ch.id }.coerceAtLeast(0)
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
                TvButton("Regarder en direct", primary = true, onClick = {
                    selectedSlot = null
                    launchChannel(currentProvider, allVisible, chIdx)
                }) { fg ->
                    Icon(Icons.Default.PlayArrow, null, tint = fg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                }
            },
            dismissButton = { TextButton(onClick = { selectedSlot = null }) { Text("Fermer") } },
        )
    }
}
