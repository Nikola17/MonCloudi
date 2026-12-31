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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Taste
import com.moncloudi.providers.ReleaseCalendar
import com.moncloudi.providers.TopRecentRanking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class CalendarViewMode { AGENDA, MONTH }

/**
 * Full Episode Calendar Screen: displays upcoming episodes of followed series (excluding
 * ON_HOLD / DROPPED series) in both **Agenda** and **Mois** (Month grid) views, highlighting
 * season premieres (`episode == 1`). Clicking any episode opens its series Details directly.
 */
@Composable
fun CalendarScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(CalendarViewMode.AGENDA) }
    var currentMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf<LocalDate?>(null) }
    var loading by remember { mutableStateOf(true) }
    var episodes by remember { mutableStateOf<List<ReleaseCalendar.UpcomingEpisode>>(emptyList()) }
    var recentMovies by remember { mutableStateOf<List<TopRecentRanking.Item>>(emptyList()) }

    suspend fun load(clearCache: Boolean = false) {
        loading = true
        if (clearCache) ReleaseCalendar.clearCache()
        episodes = withContext(Dispatchers.IO) {
            runCatching { ReleaseCalendar.upcoming(days = 60, maxSeries = 16) }.getOrDefault(emptyList())
        }
        recentMovies = withContext(Dispatchers.IO) {
            runCatching { TopRecentRanking.candidates("movie") }.getOrDefault(emptyList())
                .filter { it.releasedAt != null }
                .sortedByDescending { it.releasedAt }
                .take(24)
        }
        loading = false
    }

    LaunchedEffect(Unit) { load() }

    fun openSeries(ep: ReleaseCalendar.UpcomingEpisode) {
        nav.push(Route.Details(ep.apiName, ep.url, ep.series, ep.posterUrl))
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Calendrier des sorties", onBack = { nav.back() }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(mode == CalendarViewMode.AGENDA, { mode = CalendarViewMode.AGENDA }, { Text("Agenda") })
                FilterChip(mode == CalendarViewMode.MONTH, { mode = CalendarViewMode.MONTH }, { Text("Mois") })
                if (recentMovies.isNotEmpty()) {
                    Button(
                        onClick = {
                            val pick = Surprise.pick(recentMovies, Surprise.preferredTags(Taste.current().seeds))
                            if (pick != null) {
                                SearchState.query = pick.title
                                SearchState.pendingSearch = true
                                nav.select(Tab.Search)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("Surprenez-moi", fontSize = 12.sp) }
                }
                IconButton(onClick = { scope.launch { load(clearCache = true) } }) {
                    Icon(Icons.Default.Refresh, I18n.tr("Actualiser"))
                }
            }
        }

        when {
            loading && episodes.isEmpty() -> LoadingBox("Chargement du calendrier des épisodes…")
            mode == CalendarViewMode.AGENDA -> AgendaCalendarView(episodes, onOpenSeries = ::openSeries)
            else -> MonthCalendarView(
                month = currentMonth,
                episodes = episodes,
                selectedDate = selectedDate,
                onPrevMonth = { currentMonth = currentMonth.minusMonths(1); selectedDate = null },
                onNextMonth = { currentMonth = currentMonth.plusMonths(1); selectedDate = null },
                onSelectDate = { selectedDate = if (selectedDate == it) null else it },
                onOpenSeries = ::openSeries,
            )
        }
    }
}

@Composable
private fun AgendaCalendarView(
    episodes: List<ReleaseCalendar.UpcomingEpisode>,
    onOpenSeries: (ReleaseCalendar.UpcomingEpisode) -> Unit,
) {
    if (episodes.isEmpty()) {
        MessageBox(
            "Aucun épisode à venir",
            "Ajoutez des séries à vos favoris ou regardez-les pour remplir automatiquement votre calendrier " +
                "(les séries en pause ou abandonnées sont automatiquement masquées).",
        )
        return
    }
    val today = LocalDate.now()
    val tomorrow = today.plusDays(1)
    val dayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
    val grouped = remember(episodes) { episodes.groupBy { it.date }.toSortedMap() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        grouped.forEach { (date, dayEpisodes) ->
            item(key = "day-$date") {
                val heading = when (date) {
                    today -> "Aujourd'hui · ${date.format(dayFmt)}"
                    tomorrow -> "Demain · ${date.format(dayFmt)}"
                    else -> date.format(dayFmt).replaceFirstChar { it.uppercase() }
                }
                Text(
                    heading,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = CsColors.Primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
            }
            items(dayEpisodes, key = { "${it.date}|${it.apiName}|${it.url}|${it.season}|${it.episode}" }) { ep ->
                CalendarEpisodeRow(ep, onClick = { onOpenSeries(ep) })
            }
        }
    }
}

@Composable
private fun CalendarEpisodeRow(
    ep: ReleaseCalendar.UpcomingEpisode,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CsColors.Surface)
            .border(
                1.dp,
                if (ep.isPremiere) Color(0x88F5C518) else Color.White.copy(alpha = 0.06f),
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RemoteImage(ep.posterUrl, Modifier.width(50.dp).height(74.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ep.series, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (ep.isPremiere) {
                    Text(
                        "PREMIÈRE SAISON",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFF5C518))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(ep.label, fontSize = 13.sp, color = CsColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(ep.apiName, fontSize = 11.sp, color = CsColors.TextMuted)
    }
}

@Composable
private fun MonthCalendarView(
    month: YearMonth,
    episodes: List<ReleaseCalendar.UpcomingEpisode>,
    selectedDate: LocalDate?,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onOpenSeries: (ReleaseCalendar.UpcomingEpisode) -> Unit,
) {
    val today = LocalDate.now()
    val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)
    val byDate = remember(episodes) { episodes.groupBy { it.date } }
    val firstDay = month.atDay(1)
    val leadingBlanks = (firstDay.dayOfWeek.value - DayOfWeek.MONDAY.value).coerceAtLeast(0)
    val daysInMonth = month.lengthOfMonth()
    val totalCells = ((leadingBlanks + daysInMonth + 6) / 7) * 7
    val weeks = (0 until totalCells).chunked(7)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "month-nav") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = onPrevMonth) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, I18n.tr("Mois précédent")) }
                Text(
                    month.format(monthFmt).replaceFirstChar { it.uppercase() },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                IconButton(onClick = onNextMonth) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, I18n.tr("Mois suivant")) }
            }
        }
        item(key = "weekdays") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Lun", "Mar", "Mer", "Jeu", "Ven", "Sam", "Dim").forEach { d ->
                    Text(
                        d,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CsColors.TextMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        items(weeks.size, key = { "w-$it" }) { wIdx ->
            val week = weeks[wIdx]
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                week.forEach { cellIndex ->
                    val dayNum = cellIndex - leadingBlanks + 1
                    if (dayNum !in 1..daysInMonth) {
                        Box(Modifier.weight(1f).height(102.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.02f)))
                    } else {
                        val date = month.atDay(dayNum)
                        val dayEps = byDate[date].orEmpty()
                        val isToday = date == today
                        val isSelected = date == selectedDate
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 102.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    when {
                                        isSelected -> CsColors.Primary.copy(alpha = 0.22f)
                                        isToday -> CsColors.SurfaceHigh
                                        else -> CsColors.Surface
                                    },
                                )
                                .border(
                                    if (isToday || isSelected) 1.5.dp else 1.dp,
                                    when {
                                        isSelected -> CsColors.Primary
                                        isToday -> Color.White.copy(alpha = 0.4f)
                                        else -> Color.White.copy(alpha = 0.05f)
                                    },
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectDate(date) }
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                "$dayNum",
                                fontSize = 12.sp,
                                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                                color = if (isToday) CsColors.Primary else Color.White,
                            )
                            dayEps.take(3).forEach { ep ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (ep.isPremiere) Color(0x33F5C518) else CsColors.Primary.copy(alpha = 0.22f))
                                        .clickable { onOpenSeries(ep) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        (if (ep.isPremiere) "★ " else "") + ep.series,
                                        fontSize = 10.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (dayEps.size > 3) {
                                Text("+${dayEps.size - 3} autres", fontSize = 9.sp, color = CsColors.TextMuted)
                            }
                        }
                    }
                }
            }
        }
        selectedDate?.let { chosen ->
            val dayEps = byDate[chosen].orEmpty()
            if (dayEps.isNotEmpty()) {
                item(key = "sel-hdr") {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Épisodes du ${chosen.format(DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH))}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
                items(dayEps, key = { "sel-${it.apiName}|${it.url}|${it.season}|${it.episode}" }) { ep ->
                    CalendarEpisodeRow(ep, onClick = { onOpenSeries(ep) })
                }
            }
        }
    }
}
