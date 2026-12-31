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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.moncloudi.tv.providers.TvReleaseCalendar
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class CalendarViewMode(val label: String) { Agenda("Agenda"), Month("Mois") }

private val frDayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
private val frMonthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)
private val weekDayLabels = listOf("Lun", "Mar", "Mer", "Jeu", "Ven", "Sam", "Dim")

/**
 * Full D-Pad + Touch Release Calendar powered by zero-config Cinemeta `videos[].released`:
 * - Agenda & Mois (Month grid) views
 * - Automatically excludes ON_HOLD & DROPPED series
 * - Highlights Season Premieres (`episode == 1`)
 * - Clicking any episode opens the series Details screen directly
 */
@Composable
fun TvCalendarScreen(
    onBack: () -> Unit,
    onOpenDetails: (apiName: String, url: String, title: String, poster: String?) -> Unit,
) {
    var mode by remember { mutableStateOf(CalendarViewMode.Agenda) }
    var episodes by remember { mutableStateOf<List<TvReleaseCalendar.CalendarEpisode>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var currentMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }

    fun refresh(force: Boolean) {
        loading = true
        scope.launch {
            episodes = TvReleaseCalendar.loadCalendar(daysBack = 14, daysAhead = 60, maxSeries = 20, force = force)
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh(force = false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Calendrier des sorties", onBack = onBack) {
            TvFilterPill("Agenda", selected = mode == CalendarViewMode.Agenda, onClick = { mode = CalendarViewMode.Agenda })
            TvFilterPill("Mois", selected = mode == CalendarViewMode.Month, onClick = { mode = CalendarViewMode.Month })
            TvFocusBox(
                onClick = { refresh(force = true) },
                shape = CircleShape,
                containerColor = CsColors.SurfaceHigh,
                focusedColor = CsColors.Primary,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Default.Refresh, "Actualiser", tint = Color.White, modifier = Modifier.size(19.dp))
            }
        }

        val list = episodes
        when {
            loading && list == null -> LoadingBox("Chargement du calendrier de vos séries suivies…")
            list.isNullOrEmpty() -> MessageBox(
                "Aucune sortie prévue",
                "Ajoutez des séries à vos favoris ou regardez un épisode pour suivre automatiquement leurs prochaines dates de diffusion (les séries En pause et Abandonnées sont exclues).",
            )
            mode == CalendarViewMode.Agenda -> {
                val grouped = remember(list) { list.groupBy { it.date }.toSortedMap() }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 32.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    grouped.forEach { (date, dayEps) ->
                        item(key = "hdr:$date") {
                            val header = when (date) {
                                today -> "Aujourd'hui · ${date.format(frDayFmt)}"
                                today.plusDays(1) -> "Demain · ${date.format(frDayFmt)}"
                                today.minusDays(1) -> "Hier · ${date.format(frDayFmt)}"
                                else -> date.format(frDayFmt).replaceFirstChar { it.uppercase() }
                            }
                            Row(
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Default.ViewAgenda, null, tint = if (date == today) CsColors.Primary else CsColors.TextMuted, modifier = Modifier.size(16.dp))
                                Text(
                                    header,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (date == today) CsColors.Primary else Color.White,
                                )
                            }
                        }
                        items(dayEps, key = { "ag:${it.date}|${it.url}|${it.season}|${it.episode}" }) { ep ->
                            CalendarEpisodeCard(ep) {
                                onOpenDetails(ep.apiName, ep.url, ep.series, ep.posterUrl)
                            }
                        }
                    }
                }
            }
            else -> {
                val byDate = remember(list) { list.groupBy { it.date } }
                val firstDay = currentMonth.atDay(1)
                val leadEmpty = (firstDay.dayOfWeek.value - 1).coerceIn(0, 6)
                val daysInMonth = currentMonth.lengthOfMonth()
                val totalCells = ((leadEmpty + daysInMonth + 6) / 7) * 7

                Row(
                    modifier = Modifier.weight(1f).padding(horizontal = 32.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    // Left: Month grid
                    Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TvFocusBox(
                                onClick = { currentMonth = currentMonth.minusMonths(1) },
                                shape = CircleShape,
                                modifier = Modifier.size(38.dp),
                            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Mois précédent", tint = Color.White) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.CalendarMonth, null, tint = CsColors.Primary, modifier = Modifier.size(20.dp))
                                Text(
                                    currentMonth.format(frMonthFmt).replaceFirstChar { it.uppercase() },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White,
                                )
                            }
                            TvFocusBox(
                                onClick = { currentMonth = currentMonth.plusMonths(1) },
                                shape = CircleShape,
                                modifier = Modifier.size(38.dp),
                            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Mois suivant", tint = Color.White) }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            weekDayLabels.forEach { d ->
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    Text(d, color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        val rows = totalCells / 7
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (r in 0 until rows) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (c in 0 until 7) {
                                        val cellIdx = r * 7 + c
                                        val dayNum = cellIdx - leadEmpty + 1
                                        if (dayNum in 1..daysInMonth) {
                                            val cellDate = currentMonth.atDay(dayNum)
                                            val dayEps = byDate[cellDate].orEmpty()
                                            val isSelected = cellDate == selectedDate
                                            val isToday = cellDate == today
                                            val hasPremiere = dayEps.any { it.isSeasonPremiere }
                                            TvFocusBox(
                                                onClick = { selectedDate = cellDate },
                                                modifier = Modifier.weight(1f).height(60.dp),
                                                shape = RoundedCornerShape(8.dp),
                                                containerColor = when {
                                                    isSelected -> CsColors.Primary.copy(alpha = 0.35f)
                                                    dayEps.isNotEmpty() -> CsColors.SurfaceHigh
                                                    else -> CsColors.Surface.copy(alpha = 0.6f)
                                                },
                                                unfocusedBorderColor = when {
                                                    isSelected -> CsColors.Primary
                                                    isToday -> Color.White.copy(alpha = 0.5f)
                                                    else -> Color.White.copy(alpha = 0.08f)
                                                },
                                                focusScale = 1.04f,
                                            ) {
                                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Text(
                                                        "$dayNum",
                                                        fontSize = 14.sp,
                                                        fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Medium,
                                                        color = Color.White,
                                                    )
                                                    if (dayEps.isNotEmpty()) {
                                                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                                            Box(
                                                                Modifier.size(7.dp).clip(CircleShape)
                                                                    .background(if (hasPremiere) CsColors.Gold else CsColors.Primary),
                                                            )
                                                            Text("${dayEps.size}", fontSize = 10.sp, color = if (hasPremiere) CsColors.Gold else Color.White)
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            Spacer(Modifier.weight(1f).height(60.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Right: Selected Day Episodes
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CsColors.Surface)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            selectedDate.format(frDayFmt).replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.titleMedium,
                            color = CsColors.Primary,
                        )
                        val dayEps = byDate[selectedDate].orEmpty()
                        if (dayEps.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text("Aucun épisode ce jour-là", color = CsColors.TextMuted, fontSize = 13.sp)
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(dayEps, key = { "mo:${it.url}|${it.season}|${it.episode}" }) { ep ->
                                    CalendarEpisodeCard(ep) {
                                        onOpenDetails(ep.apiName, ep.url, ep.series, ep.posterUrl)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarEpisodeCard(
    ep: TvReleaseCalendar.CalendarEpisode,
    onClick: () -> Unit,
) {
    TvFocusBox(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        containerColor = CsColors.Surface,
        focusScale = 1.02f,
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AsyncImage(
                model = ep.posterUrl,
                contentDescription = ep.series,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(120.dp).height(68.dp).clip(RoundedCornerShape(8.dp)).background(CsColors.SurfaceHigh),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ep.series, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (ep.isSeasonPremiere) {
                        androidx.compose.material3.Text(
                            "PREMIÈRE SAISON",
                            color = Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(CsColors.Gold)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                val epLine = listOfNotNull(ep.codeLabel.takeIf { it.isNotBlank() }, ep.title).joinToString(" — ")
                if (epLine.isNotBlank()) {
                    Text(epLine, color = Color(0xFFD6D6DE), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(ep.apiName, color = CsColors.TextMuted, fontSize = 11.sp)
            }
        }
    }
}
