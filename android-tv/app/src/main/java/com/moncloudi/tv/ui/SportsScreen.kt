package com.moncloudi.tv.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.TvProgramReminder
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.IptvChannel
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.MatchedLiveChannel
import com.moncloudi.tv.providers.SportsEvent
import com.moncloudi.tv.providers.TvLinkResolver
import com.moncloudi.tv.providers.TvSportsTrak
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val sportsTimeFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault())

/**
 * Sports Mode (« Sports Trak »):
 * - Zero-config ESPN Scoreboard across 12 major leagues
 * - Smart IPTV channel matcher (pressing OK launches the matched live channel straight in ExoPlayer!)
 * - Anti-Spoiler toggle, Mes Équipes star/follow toggle, league filter pills & match reminders
 */
@Composable
fun TvSportsScreen(
    onBack: () -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    var selectedFilter by remember { mutableStateOf("all") } // "all" | "live" | "teams" | league.id
    var events by remember { mutableStateOf<List<SportsEvent>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var iptvChannels by remember { mutableStateOf<List<Pair<String, IptvChannel>>>(emptyList()) }
    var pickerEvent by remember { mutableStateOf<Pair<SportsEvent, List<MatchedLiveChannel>>?>(null) }
    val scope = rememberCoroutineScope()
    val s = TvStore.settings
    val antiSpoiler = s.sportsAntiSpoiler
    val favTeams = s.favoriteTeams

    fun loadAll() {
        loading = true
        scope.launch {
            val loadedEvents = TvSportsTrak.fetchAllLeagues()
            val liveChs = withContext(Dispatchers.IO) {
                TvPluginManager.providers.filterIsInstance<IptvProvider>().flatMap { prov ->
                    runCatching { prov.liveChannels() }.getOrDefault(emptyList()).map { prov.name to it }
                }
            }
            events = loadedEvents
            iptvChannels = liveChs
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadAll() }

    fun launchMatchedChannel(match: MatchedLiveChannel, event: SportsEvent) {
        val prov = TvPluginManager.providers.filterIsInstance<IptvProvider>().firstOrNull { it.name == match.providerName }
        if (prov == null) {
            onToast("Compte IPTV introuvable")
            return
        }
        TvAppScope.launch {
            onToast("Lancement de ${match.channel.name}…")
            val (links, subs) = TvLinkResolver.resolve(prov, match.channel.streamUrl, isLive = true)
            if (links.isEmpty()) {
                onToast("Flux indisponible sur ${match.channel.name}")
                return@launch
            }
            val itemUrl = "iptv://${prov.account.id}/${match.channel.id}"
            TvStore.recordHistory(SavedItem(prov.name, match.channel.name, itemUrl, match.channel.logo, TvType.Live), event.leagueName, match.channel.streamUrl)
            onPlaySession(
                PlaySession(
                    title = match.channel.name,
                    subtitle = event.leagueName,
                    apiName = prov.name,
                    itemUrl = itemUrl,
                    posterUrl = match.channel.logo,
                    type = TvType.Live,
                    episodeData = match.channel.streamUrl,
                    links = links,
                    subtitles = subs,
                    isLive = true,
                    liveProgramLabel = "${event.shortName} · ${event.statusDetail}",
                ),
            )
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Sports Trak", onBack = onBack) {
            TvButton(
                label = if (antiSpoiler) "Anti-Spoiler ON" else "Anti-Spoiler",
                primary = antiSpoiler,
                onClick = { TvStore.updateSettings { it.copy(sportsAntiSpoiler = !it.sportsAntiSpoiler) } },
                padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) { fg ->
                Icon(if (antiSpoiler) Icons.Default.VisibilityOff else Icons.Default.Visibility, null, tint = fg, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
            }
            TvFocusBox(
                onClick = { loadAll() },
                shape = CircleShape,
                containerColor = CsColors.SurfaceHigh,
                focusedColor = CsColors.Primary,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Default.Refresh, "Actualiser", tint = Color.White, modifier = Modifier.size(19.dp))
            }
        }

        // League filter pills
        LazyRow(
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { TvFilterPill("Tous", selected = selectedFilter == "all", onClick = { selectedFilter = "all" }) }
            item { TvFilterPill("● En direct", selected = selectedFilter == "live", onClick = { selectedFilter = "live" }) }
            item { TvFilterPill("★ Mes Équipes (${favTeams.size})", selected = selectedFilter == "teams", onClick = { selectedFilter = "teams" }) }
            items(TvSportsTrak.leagues, key = { it.id }) { league ->
                TvFilterPill(league.name, selected = selectedFilter == league.id, onClick = { selectedFilter = league.id })
            }
        }

        val allEvents = events
        when {
            loading && allEvents == null -> LoadingBox("Chargement des scores et rencontres sportives…")
            allEvents.isNullOrEmpty() -> MessageBox("Aucune rencontre trouvée", "Vérifiez votre connexion Internet puis réessayez.")
            else -> {
                val filtered = remember(allEvents, selectedFilter, favTeams) {
                    val base = when (selectedFilter) {
                        "live" -> allEvents.filter { it.isLive }
                        "teams" -> allEvents.filter { TvSportsTrak.isFavoriteTeamEvent(it, favTeams) }
                        "all" -> allEvents
                        else -> allEvents.filter { it.leagueId == selectedFilter }
                    }
                    // Float favorite team matches to top within each state
                    base.sortedWith(
                        compareByDescending<SportsEvent> { TvSportsTrak.isFavoriteTeamEvent(it, favTeams) }
                            .thenBy { when (it.statusState) { "in" -> 0; "pre" -> 1; else -> 2 } }
                            .thenBy { it.startTimeMs },
                    )
                }

                if (filtered.isEmpty()) {
                    MessageBox(
                        if (selectedFilter == "teams") "Aucun match pour vos équipes suivies" else "Aucun match dans cette catégorie",
                        if (selectedFilter == "teams") "Appuyez sur l'étoile ★ d'une rencontre pour suivre vos équipes favorites." else null,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(filtered, key = { it.id }) { ev ->
                            val matches = remember(ev.id, iptvChannels) { TvSportsTrak.matchChannels(ev, iptvChannels) }
                            val bestMatch = matches.firstOrNull()
                            val isFavMatch = TvSportsTrak.isFavoriteTeamEvent(ev, favTeams)
                            val hasReminder = TvStore.hasProgramReminder("sport:${ev.id}", ev.startTimeMs)

                            SportsEventCard(
                                event = ev,
                                scoreText = TvSportsTrak.formatScore(ev, antiSpoiler),
                                bestMatch = bestMatch,
                                matchCount = matches.size,
                                isFavoriteTeam = isFavMatch,
                                hasReminder = hasReminder,
                                onOpenStream = {
                                    when {
                                        matches.isEmpty() -> onToast("Aucune chaîne IPTV correspondante trouvée (configurez votre IPTV dans Addons)")
                                        matches.size == 1 -> launchMatchedChannel(matches.first(), ev)
                                        else -> pickerEvent = ev to matches
                                    }
                                },
                                onToggleFavTeam = {
                                    val target = ev.homeTeam.ifBlank { ev.shortName }
                                    TvStore.toggleFavoriteTeam(target)
                                    onToast(
                                        if (TvStore.settings.favoriteTeams.any { it.equals(target, true) }) "Équipe suivie : $target"
                                        else "Retiré de Mes Équipes : $target",
                                    )
                                },
                                onToggleReminder = {
                                    val added = TvStore.toggleProgramReminder(
                                        TvProgramReminder(
                                            apiName = bestMatch?.providerName ?: "Sports Trak",
                                            channelId = "sport:${ev.id}",
                                            channelName = bestMatch?.channel?.name ?: ev.leagueName,
                                            channelLogo = bestMatch?.channel?.logo ?: ev.homeLogo,
                                            streamUrl = bestMatch?.channel?.streamUrl.orEmpty(),
                                            programTitle = ev.shortName,
                                            startMs = ev.startTimeMs,
                                            stopMs = ev.startTimeMs + 2 * 3_600_000L,
                                        ),
                                    )
                                    onToast(if (added) "Rappel activé pour ${ev.shortName}" else "Rappel supprimé")
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    pickerEvent?.let { (ev, matches) ->
        AlertDialog(
            onDismissRequest = { pickerEvent = null },
            title = { Text("Chaînes IPTV · ${ev.shortName}") },
            text = {
                Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    matches.take(6).forEach { m ->
                        TvFocusBox(
                            onClick = {
                                pickerEvent = null
                                launchMatchedChannel(m, ev)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Default.PlayArrow, null, tint = CsColors.Primary, modifier = Modifier.size(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(m.channel.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${m.channel.group} · ${m.reason}", color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                    if (ev.awayTeam.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvFilterPill("★ ${ev.homeTeam}", selected = favTeams.any { it.equals(ev.homeTeam, true) }, onClick = {
                                TvStore.toggleFavoriteTeam(ev.homeTeam)
                            })
                            TvFilterPill("★ ${ev.awayTeam}", selected = favTeams.any { it.equals(ev.awayTeam, true) }, onClick = {
                                TvStore.toggleFavoriteTeam(ev.awayTeam)
                            })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickerEvent = null }) { Text("Fermer") } },
        )
    }
}

@Composable
private fun SportsEventCard(
    event: SportsEvent,
    scoreText: String,
    bestMatch: MatchedLiveChannel?,
    matchCount: Int,
    isFavoriteTeam: Boolean,
    hasReminder: Boolean,
    onOpenStream: () -> Unit,
    onToggleFavTeam: () -> Unit,
    onToggleReminder: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TvFocusBox(
            onClick = onOpenStream,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            containerColor = CsColors.Surface,
            unfocusedBorderColor = if (event.isLive) CsColors.Error.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.08f),
            focusScale = 1.015f,
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // League & status badge column
                Column(Modifier.width(126.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(event.leagueName, color = CsColors.Primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (event.isLive) {
                        androidx.compose.material3.Text(
                            "● EN DIRECT",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(CsColors.Error).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    } else if (event.startTimeMs > 0L) {
                        Text(sportsTimeFmt.format(Instant.ofEpochMilli(event.startTimeMs)), color = CsColors.TextMuted, fontSize = 11.sp)
                    }
                    Text(event.statusDetail, color = Color(0xFFD0D0DA), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                // Matchup + score
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!event.homeLogo.isNullOrBlank()) {
                        AsyncImage(event.homeLogo, null, Modifier.size(30.dp), contentScale = ContentScale.Fit)
                    }
                    Text(
                        event.homeTeam,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (event.isLive) CsColors.Primary.copy(alpha = 0.25f) else CsColors.SurfaceHigh)
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(scoreText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    if (event.awayTeam.isNotBlank()) {
                        Text(
                            event.awayTeam,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!event.awayLogo.isNullOrBlank()) {
                            AsyncImage(event.awayLogo, null, Modifier.size(30.dp), contentScale = ContentScale.Fit)
                        }
                    }
                }

                // Matched IPTV channel pill
                if (bestMatch != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF009688).copy(alpha = 0.22f))
                            .border(1.dp, Color(0xFF009688).copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Default.LiveTv, null, tint = Color(0xFF4DB6AC), modifier = Modifier.size(15.dp))
                        Text(
                            bestMatch.channel.name + if (matchCount > 1) " (+${matchCount - 1})" else "",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (event.broadcasters.isNotEmpty()) {
                    Text(event.broadcasters.take(2).joinToString(" · "), color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1)
                }
            }
        }

        // Follow team button
        TvFocusBox(
            onClick = onToggleFavTeam,
            shape = CircleShape,
            containerColor = CsColors.Surface,
            focusedColor = CsColors.Primary,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                if (isFavoriteTeam) Icons.Default.Star else Icons.Default.StarBorder,
                "Suivre l'équipe",
                tint = if (isFavoriteTeam) CsColors.Gold else CsColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
        }

        // Reminder button
        if (event.isUpcoming) {
            TvFocusBox(
                onClick = onToggleReminder,
                shape = CircleShape,
                containerColor = CsColors.Surface,
                focusedColor = CsColors.Primary,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    if (hasReminder) Icons.Default.Notifications else Icons.Default.NotificationsNone,
                    "Rappel",
                    tint = if (hasReminder) CsColors.Primary else CsColors.TextMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
