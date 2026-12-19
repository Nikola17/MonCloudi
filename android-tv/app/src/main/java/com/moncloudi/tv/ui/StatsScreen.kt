package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.tv.core.TvStore

/** Exact PC StatsScreen mirror for the active user profile. */
@Composable
fun TvStatsScreen(onBack: () -> Unit) {
    val profile = TvStore.profile
    val stats = remember(TvStore.library) { TvStore.computeStats(TvStore.library) }
    val hours = stats.totalWatchMinutes / 60
    val mins = stats.totalWatchMinutes % 60
    val timeText = if (hours > 0) "${hours} h ${mins} min" else "$mins min"

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Statistiques — ${profile.name}", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatCard("Position cumulée", timeText, Modifier.weight(1f))
                StatCard("Titres terminés", "${stats.watchedCount}", Modifier.weight(1f))
                StatCard("Favoris", "${stats.favoritesCount}", Modifier.weight(1f))
                StatCard("Collections", "${stats.collectionsCount}", Modifier.weight(1f))
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatCard("Films", "${stats.moviesCount}", Modifier.weight(1f))
                StatCard("Séries", "${stats.seriesCount}", Modifier.weight(1f))
                StatCard("Animés", "${stats.animeCount}", Modifier.weight(1f))
                StatCard("Historique", "${stats.historyCount}", Modifier.weight(1f))
            }

            if (stats.topProviders.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CsColors.Surface)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Sources les plus utilisées", style = MaterialTheme.typography.titleLarge, color = Color.White)
                    val maxCount = stats.topProviders.first().second.coerceAtLeast(1)
                    stats.topProviders.forEach { (name, count) ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                Text("$count titre(s)", color = CsColors.TextMuted, fontSize = 13.sp)
                            }
                            LinearProgressIndicator(
                                progress = { count.toFloat() / maxCount },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = CsColors.Primary,
                                trackColor = CsColors.SurfaceHigh,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CsColors.Surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = CsColors.TextMuted, fontSize = 13.sp)
        Text(value, style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold)
    }
}
