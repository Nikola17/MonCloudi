package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvPerson
import com.moncloudi.tv.providers.TvPersonDetails

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvActorScreen(
    person: TvPerson,
    onBack: () -> Unit,
    onSearchTitle: (String) -> Unit,
) {
    var details by remember(person) { mutableStateOf<TvPersonDetails?>(null) }
    var filterSeries by remember { mutableStateOf<Boolean?>(null) }
    var sortByRating by remember { mutableStateOf(false) }

    LaunchedEffect(person) {
        details = TvEnrichment.personDetails(person)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(person.name, onBack = onBack)

        val loaded = details
        if (loaded == null) {
            LoadingBox("Chargement de la filmographie…")
            return
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(124.dp).clip(CircleShape).background(CsColors.Surface), contentAlignment = Alignment.Center) {
                    if (!loaded.photo.isNullOrBlank()) {
                        AsyncImage(
                            model = loaded.photo,
                            contentDescription = loaded.name,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(loaded.name.take(2).uppercase(), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(loaded.name, style = MaterialTheme.typography.headlineLarge, color = Color.White)
                    val birth = listOfNotNull(loaded.birthday, loaded.placeOfBirth).joinToString(" · ")
                    if (birth.isNotBlank()) Text(birth, color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    loaded.bio?.let {
                        Text(it, color = CsColors.TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Derniers films et séries", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Spacer(Modifier.weight(1f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFilterPill("Plus récents", selected = !sortByRating, onClick = { sortByRating = false })
                    TvFilterPill("Mieux notés", selected = sortByRating, onClick = { sortByRating = true })
                    TvFilterPill("Tout", selected = filterSeries == null, onClick = { filterSeries = null })
                    TvFilterPill("Films", selected = filterSeries == false, onClick = { filterSeries = false })
                    TvFilterPill("Séries", selected = filterSeries == true, onClick = { filterSeries = true })
                }
            }

            val filtered = loaded.credits
                .filter { filterSeries == null || it.isSeries == filterSeries }
                .let { list ->
                    if (sortByRating) list.sortedByDescending { it.rating ?: 0.0 }
                    else list.sortedByDescending { it.year ?: 0 }
                }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { "${it.imdbId ?: it.title}|${it.year}" }) { credit ->
                    PosterCard(
                        title = credit.title,
                        posterUrl = credit.posterUrl,
                        badge = credit.year?.toString(),
                        score = credit.rating?.let { "%.1f".format(it).removeSuffix(",0").removeSuffix(".0") },
                        subtitle = credit.role?.takeIf { it.isNotBlank() } ?: if (credit.isSeries) "Série" else "Film",
                    ) {
                        onSearchTitle(credit.title)
                    }
                }
            }
        }
    }
}
