package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.ProgramReminder
import com.moncloudi.core.Store
import com.moncloudi.player.PlayQueue
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.SportsTrak
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * « Sports Trak » — Live sports scoreboard & schedule (ESPN public API, zero-config)
 * paired with automatic IPTV channel matching, Anti-Spoiler mode, followed teams, and reminders.
 */
@Composable
fun SportsScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings = Store.settings
    val antiSpoiler = settings.sportsAntiSpoiler
    val favoriteTeams = settings.favoriteTeams
    val reminders = settings.programReminders

    var selectedLeagueId by remember { mutableStateOf<String?>(null) }
    var onlyLive by remember { mutableStateOf(false) }
    var onlyMyTeams by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var events by remember { mutableStateOf<List<SportsTrak.SportEvent>>(emptyList()) }
    var channels by remember { mutableStateOf<List<SportsTrak.ChannelCandidate>>(emptyList()) }
    var pickingChannelFor by remember { mutableStateOf<SportsTrak.SportEvent?>(null) }
    val revealedScores = remember { mutableStateMapOf<String, Boolean>() }

    suspend fun loadData(force: Boolean = false) {
        loading = true
        val iptvProviders = PluginManager.providers.filterIsInstance<IptvProvider>()
        val loadedChannels = withContext(Dispatchers.IO) {
            iptvProviders.flatMap { p ->
                runCatching { p.channels() }.getOrDefault(emptyList()).map { ch ->
                    SportsTrak.ChannelCandidate(
                        apiName = p.name,
                        name = ch.name,
                        url = ch.url,
                        category = ch.category,
                        logo = ch.logo,
                        provider = p,
                    )
                }
            }
        }
        channels = loadedChannels
        events = SportsTrak.fetchAll(
            selectedLeagues = SportsTrak.leagues,
            favoriteTeams = Store.settings.favoriteTeams,
            forceRefresh = force,
        )
        loading = false
    }

    LaunchedEffect(Unit) { loadData() }

    fun launchChannel(candidate: SportsTrak.ChannelCandidate) {
        val prov = candidate.provider ?: PluginManager.providers.filterIsInstance<IptvProvider>().firstOrNull { it.name == candidate.apiName }
        if (prov == null) {
            nav.toast("Fournisseur IPTV introuvable")
            return
        }
        scope.launch {
            val response = runCatching { withContext(Dispatchers.IO) { prov.load(candidate.url) } }.getOrNull()
            if (response == null || !PlayQueue.play(prov, response, autoPlay = true)) {
                nav.toast("Impossible de lancer ${candidate.name}")
            }
        }
    }

    val filtered = remember(events, selectedLeagueId, onlyLive, onlyMyTeams, favoriteTeams) {
        val base = events.filter { ev ->
            (selectedLeagueId == null || ev.league.id == selectedLeagueId) &&
                (!onlyLive || ev.state == SportsTrak.EventState.LIVE) &&
                (!onlyMyTeams || ev.involvesAnyTeam(favoriteTeams))
        }
        SportsTrak.sortEvents(base, favoriteTeams)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Sports Trak", onBack = { nav.back() }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = antiSpoiler,
                    onClick = { Store.updateSettings { it.copy(sportsAntiSpoiler = !it.sportsAntiSpoiler) } },
                    label = { Text("Anti-Spoiler") },
                    leadingIcon = { Icon(AppIcons.VisibilityOff, null, modifier = Modifier.size(16.dp)) },
                )
                FilterChip(
                    selected = onlyMyTeams,
                    onClick = { onlyMyTeams = !onlyMyTeams },
                    label = { Text(if (favoriteTeams.isEmpty()) "Mes Équipes" else "Mes Équipes (${favoriteTeams.size})") },
                    leadingIcon = { Icon(Icons.Default.Star, null, modifier = Modifier.size(16.dp)) },
                )
                IconButton(onClick = { scope.launch { loadData(force = true) } }) {
                    Icon(Icons.Default.Refresh, I18n.tr("Actualiser"))
                }
            }
        }

        // League filter pills
        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                FilterChip(
                    selected = selectedLeagueId == null && !onlyLive,
                    onClick = { selectedLeagueId = null; onlyLive = false },
                    label = { Text("Tous (${events.size})") },
                )
            }
            item {
                val liveCount = events.count { it.state == SportsTrak.EventState.LIVE }
                FilterChip(
                    selected = onlyLive,
                    onClick = { onlyLive = !onlyLive },
                    label = { Text("En direct ($liveCount)") },
                )
            }
            items(SportsTrak.leagues, key = { it.id }) { league ->
                val count = events.count { it.league.id == league.id }
                FilterChip(
                    selected = selectedLeagueId == league.id,
                    onClick = { selectedLeagueId = if (selectedLeagueId == league.id) null else league.id },
                    label = { Text(if (count > 0) "${league.name} ($count)" else league.name) },
                )
            }
        }

        if (loading && events.isEmpty()) {
            LoadingBox("Chargement des scores et rencontres sportives…")
        } else if (filtered.isEmpty()) {
            MessageBox(
                if (onlyMyTeams && favoriteTeams.isEmpty()) "Aucune équipe suivie" else "Aucune rencontre trouvée",
                if (onlyMyTeams && favoriteTeams.isEmpty()) {
                    "Cliquez sur l'étoile à côté d'une équipe pour la suivre et la retrouver en tête de liste."
                } else {
                    "Aucun match disponible pour ce filtre aujourd'hui. Essayez « Tous » ou actualisez."
                },
            ) {
                OutlinedButton(onClick = {
                    selectedLeagueId = null
                    onlyLive = false
                    onlyMyTeams = false
                    scope.launch { loadData(force = true) }
                }) { Text("Tout afficher") }
            }
        } else {
            val liveList = filtered.filter { it.state == SportsTrak.EventState.LIVE }
            val upcomingList = filtered.filter { it.state == SportsTrak.EventState.UPCOMING }
            val finalList = filtered.filter { it.state == SportsTrak.EventState.FINAL }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (liveList.isNotEmpty()) {
                    item(key = "hdr-live") { SportsSectionTitle("En direct", liveList.size, Color(0xFFE53935)) }
                    items(liveList, key = { "live-${it.league.id}-${it.id}" }) { ev ->
                        val matched = remember(ev.id, channels.size) { SportsTrak.matchChannel(ev, channels) }
                        SportEventCard(
                            event = ev,
                            match = matched,
                            antiSpoiler = antiSpoiler && revealedScores[ev.id] != true,
                            favoriteTeams = favoriteTeams,
                            hasReminder = reminders.any { it.id == "sport:${ev.id}" },
                            onRevealScore = { revealedScores[ev.id] = !(revealedScores[ev.id] ?: false) },
                            onToggleTeam = Store::toggleFavoriteTeam,
                            onPlay = {
                                if (matched != null) launchChannel(matched.candidate)
                                else if (channels.isNotEmpty()) pickingChannelFor = ev
                                else nav.toast("Ajoutez un compte IPTV pour regarder en direct")
                            },
                            onToggleReminder = {},
                        )
                    }
                }
                if (upcomingList.isNotEmpty()) {
                    item(key = "hdr-up") { SportsSectionTitle("À venir", upcomingList.size, CsColors.Primary) }
                    items(upcomingList, key = { "up-${it.league.id}-${it.id}" }) { ev ->
                        val matched = remember(ev.id, channels.size) { SportsTrak.matchChannel(ev, channels) }
                        val remId = "sport:${ev.id}"
                        val hasRem = reminders.any { it.id == remId }
                        SportEventCard(
                            event = ev,
                            match = matched,
                            antiSpoiler = false,
                            favoriteTeams = favoriteTeams,
                            hasReminder = hasRem,
                            onRevealScore = {},
                            onToggleTeam = Store::toggleFavoriteTeam,
                            onPlay = {
                                if (matched != null) launchChannel(matched.candidate)
                                else if (channels.isNotEmpty()) pickingChannelFor = ev
                                else nav.toast("Ajoutez un compte IPTV pour lancer une chaîne")
                            },
                            onToggleReminder = {
                                if (hasRem) {
                                    Store.removeReminder(remId)
                                    nav.toast("Rappel supprimé")
                                } else {
                                    Store.addReminder(
                                        ProgramReminder(
                                            id = remId,
                                            channelName = matched?.candidate?.name ?: ev.league.name,
                                            channelUrl = matched?.candidate?.url.orEmpty(),
                                            apiName = matched?.candidate?.apiName.orEmpty(),
                                            title = ev.name,
                                            startMs = ev.startMs,
                                        ),
                                    )
                                    nav.toast("Rappel programmé pour ${ev.shortName}")
                                }
                            },
                        )
                    }
                }
                if (finalList.isNotEmpty()) {
                    item(key = "hdr-fin") { SportsSectionTitle("Terminés", finalList.size, CsColors.TextMuted) }
                    items(finalList, key = { "fin-${it.league.id}-${it.id}" }) { ev ->
                        val matched = remember(ev.id, channels.size) { SportsTrak.matchChannel(ev, channels) }
                        SportEventCard(
                            event = ev,
                            match = matched,
                            antiSpoiler = antiSpoiler && revealedScores[ev.id] != true,
                            favoriteTeams = favoriteTeams,
                            hasReminder = false,
                            onRevealScore = { revealedScores[ev.id] = !(revealedScores[ev.id] ?: false) },
                            onToggleTeam = Store::toggleFavoriteTeam,
                            onPlay = {
                                if (matched != null) launchChannel(matched.candidate)
                                else if (channels.isNotEmpty()) pickingChannelFor = ev
                            },
                            onToggleReminder = {},
                        )
                    }
                }
            }
        }
    }

    pickingChannelFor?.let { ev ->
        val sportList = remember(channels) { SportsTrak.sportChannels(channels).ifEmpty { channels }.take(80) }
        AlertDialog(
            onDismissRequest = { pickingChannelFor = null },
            title = { Text("Choisir une chaîne pour ${ev.shortName}") },
            text = {
                LazyColumn(Modifier.width(460.dp).heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(sportList, key = { "${it.apiName}|${it.url}" }) { ch ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    pickingChannelFor = null
                                    launchChannel(ch)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(ch.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ch.category, color = CsColors.TextMuted, fontSize = 12.sp)
                            }
                            Icon(Icons.Default.PlayArrow, null, tint = CsColors.Primary)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingChannelFor = null }) { Text("Fermer") } },
        )
    }
}

@Composable
private fun SportsSectionTitle(title: String, count: Int, accent: Color) {
    Row(
        Modifier.padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
        Text("$title ($count)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

@Composable
private fun SportEventCard(
    event: SportsTrak.SportEvent,
    match: SportsTrak.ChannelMatch?,
    antiSpoiler: Boolean,
    favoriteTeams: Set<String>,
    hasReminder: Boolean,
    onRevealScore: () -> Unit,
    onToggleTeam: (String) -> Unit,
    onPlay: () -> Unit,
    onToggleReminder: () -> Unit,
) {
    val followed = event.involvesAnyTeam(favoriteTeams)
    val isLive = event.state == SportsTrak.EventState.LIVE
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CsColors.Surface)
            .border(
                1.dp,
                when {
                    isLive -> Color(0x66E53935)
                    followed -> CsColors.Primary.copy(alpha = 0.55f)
                    else -> Color.White.copy(alpha = 0.06f)
                },
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // League & Status column
        Column(Modifier.width(135.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(event.league.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CsColors.Primary, maxLines = 1)
            when (event.state) {
                SportsTrak.EventState.LIVE -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFE53935)))
                    Text(
                        event.statusDetail.ifBlank { "EN DIRECT" },
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF6E6E), maxLines = 1,
                    )
                }
                SportsTrak.EventState.UPCOMING -> Text(
                    SportsTrak.formatStartTime(event.startMs).ifBlank { event.statusDetail },
                    fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium,
                )
                SportsTrak.EventState.FINAL -> Text(
                    event.statusDetail.ifBlank { "Terminé" },
                    fontSize = 12.sp, color = CsColors.TextMuted,
                )
            }
            if (event.broadcasts.isNotEmpty()) {
                Text(
                    event.broadcasts.take(2).joinToString(" · "),
                    fontSize = 11.sp, color = CsColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Competitors & Score
        if (event.home != null && event.away != null) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TeamSlot(event.home!!, favoriteTeams, onToggleTeam, Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isLive) Color(0x33E53935) else CsColors.SurfaceHigh)
                        .let { if (antiSpoiler) it.clickable(onClick = onRevealScore) else it }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        event.formattedScore(antiSpoiler),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (antiSpoiler) CsColors.TextMuted else Color.White,
                    )
                    if (antiSpoiler) {
                        Text("Masqué", fontSize = 9.sp, color = CsColors.TextMuted)
                    }
                }
                TeamSlot(event.away!!, favoriteTeams, onToggleTeam, Modifier.weight(1f))
            }
        } else {
            Column(Modifier.weight(1f)) {
                Text(event.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2)
                if (event.statusDetail.isNotBlank()) {
                    Text(event.statusDetail, fontSize = 12.sp, color = CsColors.TextMuted)
                }
            }
        }

        // Matched IPTV channel & Actions
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (match != null) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        match.candidate.name,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF9EE6A8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(150.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                    Text(match.reason, fontSize = 10.sp, color = CsColors.TextMuted, maxLines = 1)
                }
                Button(onClick = onPlay, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                    Text(" Direct", fontSize = 12.sp)
                }
            } else {
                OutlinedButton(onClick = onPlay, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                    Icon(AppIcons.Tv, null, modifier = Modifier.size(15.dp))
                    Text(" Chaîne", fontSize = 12.sp)
                }
            }
            if (event.state == SportsTrak.EventState.UPCOMING) {
                OutlinedButton(
                    onClick = onToggleReminder,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        AppIcons.Notifications,
                        null,
                        tint = if (hasReminder) CsColors.Primary else CsColors.TextMuted,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(if (hasReminder) " Rappel ✓" else " Rappel", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun TeamSlot(
    competitor: SportsTrak.Competitor,
    favoriteTeams: Set<String>,
    onToggleTeam: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val starred = favoriteTeams.any { it.equals(competitor.name, ignoreCase = true) || it.equals(competitor.shortName, ignoreCase = true) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!competitor.logoUrl.isNullOrBlank()) {
            RemoteImage(competitor.logoUrl, Modifier.size(28.dp), contentScale = ContentScale.Fit, placeholder = {})
        }
        Text(
            competitor.shortName,
            fontSize = 14.sp,
            fontWeight = if (starred) FontWeight.Bold else FontWeight.Medium,
            color = if (starred) Color.White else Color(0xFFE0E0E8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { onToggleTeam(competitor.shortName) }, modifier = Modifier.size(26.dp)) {
            Icon(
                Icons.Default.Star,
                I18n.tr("Suivre cette équipe"),
                tint = if (starred) Color(0xFFF5C518) else Color.White.copy(alpha = 0.22f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
