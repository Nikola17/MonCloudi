package com.moncloudi.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.moncloudi.core.ProgramReminder
import com.moncloudi.core.Store
import com.moncloudi.player.PlayQueue
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.Programme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MinuteWidth = 4.dp
private val RowHeight = 68.dp
private val ChannelWidth = 220.dp
private const val HALF_HOUR = 30 * 60_000L
private const val WINDOW_HOURS = 14

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private fun hhmm(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(clock)
private fun minutesWidth(ms: Long): Dp = MinuteWidth * (ms / 60_000f)

/** Detects radio channels/categories by name or category keyword. */
internal fun isRadioChannel(channel: IptvProvider.GuideChannel): Boolean {
    val hay = "${channel.name} ${channel.category}".lowercase()
    return "radio" in hay || "fm " in hay || hay.endsWith(" fm")
}

/** Programme grid of the IPTV accounts: channels in rows, time in columns, like a TV box guide. */
@Composable
fun TvGuideScreen() {
    val nav = LocalNavigator.current
    val providers = remember(PluginManager.revision) { PluginManager.providers.filterIsInstance<IptvProvider>() }
    var provider by remember(providers) { mutableStateOf(providers.firstOrNull()) }
    var channels by remember(provider) { mutableStateOf<List<IptvProvider.GuideChannel>?>(null) }
    var programmes by remember(provider) { mutableStateOf<Map<String, List<Programme>>>(emptyMap()) }
    var loadingGuide by remember(provider) { mutableStateOf(true) }
    var category by remember(provider) { mutableStateOf<String?>(null) }
    var onlyFavorites by remember(provider) { mutableStateOf(false) }
    var onlyRecent by remember(provider) { mutableStateOf(false) }
    var onlyRadio by remember(provider) { mutableStateOf(false) }
    var selectedCustomGroup by remember(provider) { mutableStateOf<String?>(null) }
    var searchQuery by remember(provider) { mutableStateOf("") }
    var showManageDialog by remember { mutableStateOf(false) }
    /** Bumped on each pin/unpin so the rows re-read the favorites. */
    var favoritesVersion by remember(provider) { mutableStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var selected by remember { mutableStateOf<Pair<IptvProvider.GuideChannel, Programme>?>(null) }
    /** How far back the guide goes: a day when the provider keeps replays, else half an hour. */
    var pastMs by remember(provider) { mutableLongStateOf(HALF_HOUR) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(provider) {
        val current = provider ?: return@LaunchedEffect
        channels = runCatching { withContext(Dispatchers.IO) { current.channels() } }.getOrDefault(emptyList())
        programmes = runCatching { withContext(Dispatchers.IO) { current.loadGuide() } }.getOrDefault(emptyMap())
        if (runCatching { withContext(Dispatchers.IO) { current.hasReplay() } }.getOrDefault(false)) pastMs = 24 * 3600_000L
        loadingGuide = false
    }

    // The window slides with the current half-hour (now changes every 30 s): keying on the
    // half-hour bucket keeps "now" inside the grid instead of letting the marker drift away.
    val halfHourBucket = now - now % HALF_HOUR
    val windowStart = remember(pastMs, halfHourBucket) { halfHourBucket - pastMs }
    val windowEnd = remember(pastMs, halfHourBucket) { halfHourBucket - HALF_HOUR + WINDOW_HOURS * 3600_000L }
    val timeline = rememberScrollState()
    val density = LocalDensity.current
    fun scrollToNow() = scope.launch {
        timeline.animateScrollTo(with(density) { minutesWidth(System.currentTimeMillis() - windowStart - 15 * 60_000L).toPx() }.toInt().coerceAtLeast(0))
    }
    fun play(channel: IptvProvider.GuideChannel) {
        val api = provider ?: return
        scope.launch {
            val response = runCatching { withContext(Dispatchers.IO) { api.load(channel.url) } }.getOrNull()
            if (response == null || !PlayQueue.play(api, response, autoPlay = true)) nav.toast("Impossible d'ouvrir ${channel.name}")
        }
    }

    fun replay(channel: IptvProvider.GuideChannel, programme: Programme) {
        val api = provider ?: return
        scope.launch {
            val request = runCatching {
                withContext(Dispatchers.IO) {
                    val response = api.load(channel.url) ?: return@withContext null
                    val data = api.replayData(channel.url, programme.start, programme.stop) ?: return@withContext null
                    com.moncloudi.player.PlayRequest(
                        api, response, listOf(com.moncloudi.player.Playable(data, programme.title, channel.name)), 0, autoPlay = true,
                    )
                }
            }.getOrNull()
            if (request == null) nav.toast("Impossible d'ouvrir ${channel.name}") else com.moncloudi.player.PlaybackManager.request(request)
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Guide TV", onBack = { nav.back() }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showManageDialog = true }) { Text("Catégories & Groupes") }
                TextButton(onClick = { nav.push(Route.MultiLive) }) { Text("Multi-Live (2–4)") }
                TextButton(onClick = { scrollToNow() }) { Text("Maintenant") }
            }
        }
        if (provider == null) {
            MessageBox("Aucun compte IPTV", "Ajoutez un compte Xtream, Stalker ou une playlist M3U dans Paramètres > Comptes et Sécurité.")
            return@Column
        }
        val list = channels
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        // EPG Program & Channel Search bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null, tint = CsColors.TextMuted) },
                trailingIcon = if (searchQuery.isNotBlank()) {
                    { IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Default.Close, I18n.tr("Effacer")) } }
                } else null,
                placeholder = { Text("Rechercher une chaîne ou un programme EPG…") },
                modifier = Modifier.weight(1f),
            )
        }
        val settings = Store.settings
        val pinnedCats = settings.pinnedIptvCategories
        val hiddenCats = settings.hiddenIptvCategories
        val customGroups = settings.customChannelGroups
        val reminders = settings.programReminders
        val allCategories = remember(list) { list.map { it.category }.distinct() }
        val visibleCategories = remember(allCategories, pinnedCats, hiddenCats) {
            val filtered = allCategories.filterNot { it in hiddenCats }
            filtered.filter { it in pinnedCats } + filtered.filterNot { it in pinnedCats }
        }
        val hasRadio = remember(list) { list.any(::isRadioChannel) }
        LazyRow(
            Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (providers.size > 1) {
                items(providers, key = { "account:" + it.name }) { p ->
                    FilterChip(p == provider, { provider = p }, { Text(p.account.name) })
                }
                item { Spacer(Modifier.width(12.dp)) }
            }
            item {
                FilterChip(
                    category == null && !onlyFavorites && !onlyRecent && !onlyRadio && selectedCustomGroup == null,
                    { category = null; onlyFavorites = false; onlyRecent = false; onlyRadio = false; selectedCustomGroup = null },
                    { Text("Toutes les chaînes") },
                )
            }
            item {
                FilterChip(
                    onlyFavorites,
                    {
                        onlyFavorites = !onlyFavorites
                        if (onlyFavorites) { category = null; onlyRecent = false; onlyRadio = false; selectedCustomGroup = null }
                    },
                    { Text("Favoris") },
                )
            }
            item {
                FilterChip(
                    onlyRecent,
                    {
                        onlyRecent = !onlyRecent
                        if (onlyRecent) { category = null; onlyFavorites = false; onlyRadio = false; selectedCustomGroup = null }
                    },
                    { Text("Dernières chaînes") },
                )
            }
            if (hasRadio) {
                item {
                    FilterChip(
                        onlyRadio,
                        {
                            onlyRadio = !onlyRadio
                            if (onlyRadio) { category = null; onlyFavorites = false; onlyRecent = false; selectedCustomGroup = null }
                        },
                        { Text("Radio") },
                        leadingIcon = { Icon(AppIcons.Radio, null, modifier = Modifier.size(16.dp)) },
                    )
                }
            }
            items(customGroups.keys.toList(), key = { "grp:$it" }) { groupName ->
                FilterChip(
                    selectedCustomGroup == groupName,
                    {
                        selectedCustomGroup = if (selectedCustomGroup == groupName) null else groupName
                        if (selectedCustomGroup != null) { category = null; onlyFavorites = false; onlyRecent = false; onlyRadio = false }
                    },
                    { Text("★ $groupName") },
                )
            }
            items(visibleCategories, key = { "cat:$it" }) { name ->
                val pinned = name in pinnedCats
                FilterChip(
                    category == name,
                    { category = name; onlyFavorites = false; onlyRecent = false; onlyRadio = false; selectedCustomGroup = null },
                    { Text(if (pinned) "📌 $name" else name) },
                )
            }
        }
        if (loadingGuide) {
            Text("Chargement du guide des programmes…", color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(start = 24.dp, bottom = 6.dp))
        } else if (programmes.isEmpty()) {
            Text(
                "Ce compte ne fournit pas de guide des programmes (XMLTV).",
                color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(start = 24.dp, bottom = 6.dp),
            )
        }

        LaunchedEffect(windowStart) { scrollToNow() }
        TimeHeader(windowStart, windowEnd, now, timeline)
        val api = provider
        val recentUrls = remember(onlyRecent) { Store.recentChannels().map { it.url }.toSet() }
        val shown = remember(list, category, onlyFavorites, onlyRecent, onlyRadio, selectedCustomGroup, searchQuery, programmes, hiddenCats, customGroups, favoritesVersion) {
            val base = when {
                onlyFavorites && api != null -> list.filter { Store.isChannelFavorite(api.name, it.url) }
                onlyRecent -> list.filter { it.url in recentUrls }
                onlyRadio -> list.filter(::isRadioChannel)
                selectedCustomGroup != null -> {
                    val urls = customGroups[selectedCustomGroup].orEmpty().toSet()
                    list.filter { it.url in urls }
                }
                category != null -> list.filter { it.category == category }
                else -> list.filterNot { it.category in hiddenCats }
            }
            val q = searchQuery.trim().lowercase()
            if (q.isBlank()) base else base.filter { ch ->
                ch.name.lowercase().contains(q) ||
                    ch.category.lowercase().contains(q) ||
                    ch.epgId?.lowercase()?.let { programmes[it] }?.any { p ->
                        p.stop > windowStart && p.start < windowEnd &&
                            (p.title.lowercase().contains(q) || (p.description?.lowercase()?.contains(q) == true))
                    } == true
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(shown, key = { i, channel -> "$i/" + channel.url }) { _, channel ->
                val entries = channel.epgId?.lowercase()?.let { programmes[it] }.orEmpty()
                    .filter { it.stop > windowStart && it.start < windowEnd }
                val channelReminders = reminders.filter { it.channelUrl == channel.url }.map { it.startMs }.toSet()
                GuideRow(
                    channel, entries, windowStart, windowEnd, now, timeline,
                    favorite = api?.let { Store.isChannelFavorite(it.name, channel.url) } == true,
                    hasReplay = api?.account?.type == com.moncloudi.core.IptvType.XTREAM && channel.archiveDays > 0,
                    reminderStarts = channelReminders,
                    searchHighlight = searchQuery.trim().lowercase(),
                    onToggleFavorite = {
                        api?.let {
                            Store.toggleChannelFavorite(
                                com.moncloudi.core.SavedItem(channel.name, channel.url, api.name, channel.logo, "Live")
                            )
                        }
                        favoritesVersion++
                    },
                    onChannel = { play(channel) },
                ) { programme ->
                    selected = channel to programme
                }
            }
        }
    }

    if (showManageDialog && channels != null) {
        ManageIptvCategoriesDialog(
            allCategories = channels!!.map { it.category }.distinct(),
            allChannels = channels!!,
            onDismiss = { showManageDialog = false },
        )
    }

    selected?.let { (channel, programme) ->
        val onAir = programme.isOn(now)
        val future = programme.start > now
        val reminderId = "epg:${channel.url}:${programme.start}"
        val hasReminder = Store.settings.programReminders.any { it.id == reminderId }
        var replayable by remember(programme) { mutableStateOf(false) }
        LaunchedEffect(programme) {
            if (programme.stop <= now) replayable = runCatching { provider?.canReplay(channel.url, programme.start) == true }.getOrDefault(false)
        }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = {
                Column {
                    Text(programme.title, fontWeight = FontWeight.Bold)
                    Text("${channel.name} · ${hhmm(programme.start)} – ${hhmm(programme.stop)}", fontSize = 13.sp, color = CsColors.TextMuted)
                }
            },
            text = { Text(programme.description ?: "Pas de résumé.", color = CsColors.TextMuted) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (future && provider != null) {
                        OutlinedButton(onClick = {
                            if (hasReminder) {
                                Store.removeReminder(reminderId)
                                nav.toast("Rappel supprimé")
                            } else {
                                Store.addReminder(
                                    ProgramReminder(
                                        id = reminderId,
                                        channelName = channel.name,
                                        channelUrl = channel.url,
                                        apiName = provider!!.name,
                                        title = programme.title,
                                        startMs = programme.start,
                                    ),
                                )
                                nav.toast("Rappel programmé à ${hhmm(programme.start)}")
                            }
                            selected = null
                        }) {
                            Icon(AppIcons.Notifications, null, modifier = Modifier.size(16.dp))
                            Text(if (hasReminder) " Retirer rappel" else " Rappel")
                        }
                    }
                    if (replayable) {
                        Button(onClick = { selected = null; replay(channel, programme) }) {
                            Icon(Icons.Default.PlayArrow, null)
                            Text("  Revoir (Replay)")
                        }
                    }
                    if (onAir) {
                        Button(onClick = { selected = null; play(channel) }) {
                            Icon(Icons.Default.PlayArrow, null)
                            Text("  Regarder")
                        }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Fermer") } },
        )
    }
}

@Composable
private fun TimeHeader(windowStart: Long, windowEnd: Long, now: Long, timeline: ScrollState) {
    Row(Modifier.fillMaxWidth().height(32.dp)) {
        Spacer(Modifier.width(ChannelWidth))
        Box(Modifier.weight(1f).horizontalScroll(timeline)) {
            Box(Modifier.width(minutesWidth(windowEnd - windowStart)).fillMaxHeight()) {
                var slot = windowStart
                while (slot < windowEnd) {
                    Text(
                        hhmm(slot), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = CsColors.TextMuted,
                        modifier = Modifier.offset(x = minutesWidth(slot - windowStart) + 8.dp, y = 6.dp),
                    )
                    slot += HALF_HOUR
                }
                NowMarker(now - windowStart, label = true)
            }
        }
    }
}

@Composable
private fun NowMarker(offsetMs: Long, label: Boolean = false) {
    if (offsetMs < 0) return
    Box(Modifier.offset(x = minutesWidth(offsetMs) - 1.dp).width(2.dp).fillMaxHeight().background(CsColors.Error))
    if (label) {
        Box(Modifier.offset(x = minutesWidth(offsetMs) - 5.dp, y = 22.dp).size(10.dp).clip(RoundedCornerShape(5.dp)).background(CsColors.Error))
    }
}

@Composable
private fun GuideRow(
    channel: IptvProvider.GuideChannel,
    entries: List<Programme>,
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    timeline: ScrollState,
    favorite: Boolean,
    hasReplay: Boolean = false,
    reminderStarts: Set<Long> = emptySet(),
    searchHighlight: String = "",
    onToggleFavorite: () -> Unit,
    onChannel: () -> Unit,
    onProgramme: (Programme) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(RowHeight).padding(vertical = 2.dp)) {
        Row(
            Modifier.width(ChannelWidth).fillMaxHeight().padding(start = 16.dp, end = 8.dp)
                .clip(RoundedCornerShape(8.dp)).background(CsColors.Surface).clickable(onClick = onChannel)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 52.dp, height = 40.dp), contentAlignment = Alignment.Center) {
                RemoteImage(channel.logo, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, placeholder = {})
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    channel.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (hasReplay) {
                    Text("↺ Replay", fontSize = 10.sp, color = CsColors.Primary, fontWeight = FontWeight.Medium)
                }
            }
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    if (favorite) "Retirer des favoris" else "Ajouter aux favoris",
                    tint = if (favorite) CsColors.Primary else CsColors.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(timeline)) {
            Box(Modifier.width(minutesWidth(windowEnd - windowStart)).fillMaxHeight()) {
                if (entries.isEmpty()) {
                    Box(
                        Modifier.fillMaxSize().padding(2.dp).clip(RoundedCornerShape(6.dp)).background(CsColors.Surface.copy(alpha = 0.5f))
                            .clickable(onClick = onChannel).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text("Programme non disponible", fontSize = 12.sp, color = CsColors.TextMuted) }
                }
                entries.forEach { programme ->
                    val highlighted = searchHighlight.isNotBlank() &&
                        (programme.title.lowercase().contains(searchHighlight) || programme.description?.lowercase()?.contains(searchHighlight) == true)
                    ProgrammeCell(
                        programme = programme,
                        windowStart = windowStart,
                        now = now,
                        timeline = timeline,
                        replayable = hasReplay && programme.stop <= now,
                        hasReminder = programme.start in reminderStarts,
                        highlighted = highlighted,
                    ) { onProgramme(programme) }
                }
                NowMarker(now - windowStart)
            }
        }
    }
}

@Composable
private fun ProgrammeCell(
    programme: Programme,
    windowStart: Long,
    now: Long,
    timeline: ScrollState,
    replayable: Boolean = false,
    hasReminder: Boolean = false,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val start = maxOf(programme.start, windowStart)
    val onAir = programme.isOn(now)
    val past = programme.stop <= now
    val density = LocalDensity.current
    val cellStart = with(density) { minutesWidth(start - windowStart).toPx() }
    val cellWidth = with(density) { minutesWidth(programme.stop - start).toPx() }
    val minText = with(density) { 90.dp.toPx() }
    Box(
        Modifier.offset(x = minutesWidth(start - windowStart)).width(minutesWidth(programme.stop - start)).fillMaxHeight()
            .padding(2.dp).clip(RoundedCornerShape(6.dp))
            .background(
                when {
                    highlighted -> CsColors.Primary.copy(alpha = 0.35f)
                    onAir -> CsColors.SurfaceHigh
                    else -> CsColors.Surface
                },
            )
            .clickable(onClick = onClick),
    ) {
        // A programme that began before the visible part keeps its title at the left edge.
        Column(
            Modifier
                .offset {
                    val shift = (timeline.value - cellStart).coerceIn(0f, (cellWidth - minText).coerceAtLeast(0f))
                    androidx.compose.ui.unit.IntOffset(shift.toInt(), 0)
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                (if (hasReminder) "🔔 " else if (replayable) "↺ " else "") + programme.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (past && !replayable) CsColors.TextMuted else Color.White,
            )
            Text("${hhmm(programme.start)} – ${hhmm(programme.stop)}", fontSize = 11.sp, color = CsColors.TextMuted, maxLines = 1)
        }
        if (onAir) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.12f))) {
                Box(Modifier.fillMaxWidth(programme.progress(now)).fillMaxHeight().background(CsColors.Primary))
            }
        }
    }
}

/** Dialog to pin/hide IPTV categories and create/edit custom channel groups. */
@Composable
private fun ManageIptvCategoriesDialog(
    allCategories: List<String>,
    allChannels: List<IptvProvider.GuideChannel>,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf("categories") } // categories | groups
    var newGroupName by remember { mutableStateOf("") }
    var editingGroup by remember { mutableStateOf<String?>(null) }
    var channelFilter by remember { mutableStateOf("") }
    val settings = Store.settings

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Catégories IPTV & Groupes personnalisés") },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(tab == "categories", { tab = "categories"; editingGroup = null }, { Text("Catégories (${allCategories.size})") })
                    FilterChip(tab == "groups", { tab = "groups" }, { Text("Groupes (${settings.customChannelGroups.size})") })
                }
                if (tab == "categories") {
                    Text("Épinglez vos catégories préférées en tête ou masquez celles dont vous n'avez pas besoin.", fontSize = 12.sp, color = CsColors.TextMuted)
                    LazyColumn(Modifier.height(340.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(allCategories, key = { it }) { cat ->
                            val pinned = cat in settings.pinnedIptvCategories
                            val hidden = cat in settings.hiddenIptvCategories
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CsColors.Surface).padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(cat, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (hidden) CsColors.TextMuted else Color.White)
                                FilterChip(pinned, { Store.togglePinnedIptvCategory(cat) }, { Text(if (pinned) "Épinglée" else "Épingler", fontSize = 11.sp) })
                                FilterChip(hidden, { Store.toggleHiddenIptvCategory(cat) }, { Text(if (hidden) "Masquée" else "Masquer", fontSize = 11.sp) })
                            }
                        }
                    }
                } else if (editingGroup == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            newGroupName, { newGroupName = it }, singleLine = true,
                            label = { Text("Nom du groupe (ex: Mes Sports)") },
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = newGroupName.isNotBlank(),
                            onClick = {
                                val g = newGroupName.trim()
                                Store.updateSettings { st ->
                                    if (g in st.customChannelGroups) st
                                    else st.copy(customChannelGroups = st.customChannelGroups + (g to emptyList()))
                                }
                                newGroupName = ""
                                editingGroup = g
                            },
                        ) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                            Text(" Créer")
                        }
                    }
                    LazyColumn(Modifier.height(290.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(settings.customChannelGroups.entries.toList(), key = { it.key }) { (name, urls) ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CsColors.Surface)
                                    .clickable { editingGroup = name }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontWeight = FontWeight.SemiBold)
                                    Text("${urls.size} chaîne(s)", fontSize = 12.sp, color = CsColors.TextMuted)
                                }
                                TextButton(onClick = { editingGroup = name }) { Text("Chaînes") }
                                IconButton(onClick = {
                                    Store.updateSettings { st -> st.copy(customChannelGroups = st.customChannelGroups - name) }
                                }) { Icon(Icons.Default.Delete, I18n.tr("Supprimer")) }
                            }
                        }
                    }
                } else {
                    val grp = editingGroup!!
                    val selectedUrls = settings.customChannelGroups[grp].orEmpty().toSet()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Chaînes de « $grp » (${selectedUrls.size})", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { editingGroup = null; channelFilter = "" }) { Text("Retour") }
                    }
                    OutlinedTextField(
                        channelFilter, { channelFilter = it }, singleLine = true,
                        placeholder = { Text("Filtrer les chaînes…") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val matching = remember(allChannels, channelFilter) {
                        val q = channelFilter.trim().lowercase()
                        if (q.isBlank()) allChannels.take(120)
                        else allChannels.filter { it.name.lowercase().contains(q) || it.category.lowercase().contains(q) }.take(120)
                    }
                    LazyColumn(Modifier.height(260.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(matching, key = { it.url }) { ch ->
                            val checked = ch.url in selectedUrls
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable {
                                    Store.updateSettings { st ->
                                        val cur = st.customChannelGroups[grp].orEmpty()
                                        val updated = if (checked) cur - ch.url else cur + ch.url
                                        st.copy(customChannelGroups = st.customChannelGroups + (grp to updated))
                                    }
                                }.padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked, onCheckedChange = null)
                                Column(Modifier.padding(start = 6.dp)) {
                                    Text(ch.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(ch.category, fontSize = 11.sp, color = CsColors.TextMuted)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}
