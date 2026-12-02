package com.moncloudi.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextButton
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
import com.moncloudi.providers.Enrichment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ActorSort(val label: String) { Recent("Plus récents"), Rating("Mieux notés") }
private enum class ActorFilter(val label: String) { All("Tout"), Movies("Films"), Series("Séries") }

/**
 * Actor page (works out of the box without any API key, and uses TMDB automatically when configured):
 * portrait photo, bio, and full filmography sorted newest movies & series first.
 * Clicking any title immediately searches it across all installed addons.
 */
@Composable
fun ActorScreen(route: Route.Actor) {
    val nav = LocalNavigator.current
    var details by remember(route) { mutableStateOf<Enrichment.PersonDetails?>(null) }
    var loading by remember(route) { mutableStateOf(true) }
    var expanded by remember(route) { mutableStateOf(false) }
    var sort by remember(route) { mutableStateOf(ActorSort.Recent) }
    var filter by remember(route) { mutableStateOf(ActorFilter.All) }

    LaunchedEffect(route) {
        loading = true
        details = withContext(Dispatchers.IO) {
            Enrichment.personDetailsFor(
                name = route.name,
                tmdbId = route.tmdbId,
                imdbId = route.imdbId,
                fallbackPhoto = route.photo,
            )
        }
        loading = false
    }

    val person = details
    val filteredCredits = remember(person, sort, filter) {
        val base = person?.credits.orEmpty().filter { item ->
            val kind = item.genres.firstOrNull()?.lowercase().orEmpty()
            when (filter) {
                ActorFilter.All -> true
                ActorFilter.Movies -> kind == "film" || kind == "movie" || kind.isEmpty()
                ActorFilter.Series -> kind == "série" || kind == "tv" || kind == "series"
            }
        }
        when (sort) {
            ActorSort.Recent -> base.sortedWith(compareByDescending<com.moncloudi.providers.SimilarTitle> { it.year ?: 0 }.thenByDescending { it.rating ?: 0.0 })
            ActorSort.Rating -> base.sortedWith(compareByDescending<com.moncloudi.providers.SimilarTitle> { it.rating ?: 0.0 }.thenByDescending { it.year ?: 0 })
        }
    }

    Column(Modifier.fillMaxSize().background(CsColors.Background)) {
        ScreenHeader(route.name, onBack = { nav.back() })

        LazyVerticalGrid(
            columns = GridCells.Adaptive(154.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Box(
                        Modifier
                            .size(width = 136.dp, height = 196.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CsColors.SurfaceHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        RemoteImage(
                            person?.photo ?: route.photo,
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                        ) {
                            Text(
                                route.name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""),
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                                color = CsColors.TextMuted,
                            )
                        }
                    }
                    Spacer(Modifier.width(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            person?.name ?: route.name,
                            fontFamily = AppFonts.Display,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        person?.knownFor?.let {
                            Text(it, color = CsColors.Primary, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 2.dp))
                        }
                        val dates = listOfNotNull(
                            person?.birthday?.let { if (person.deathday != null) "$it – ${person.deathday}" else "Né(e) le $it" },
                            person?.place,
                        ).joinToString(" · ")
                        if (dates.isNotEmpty()) {
                            Text(dates, color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        person?.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                            Text(
                                bio,
                                color = Color(0xFFD2D2DC),
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                modifier = Modifier.padding(top = 10.dp),
                                maxLines = if (expanded) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (bio.length > 220) {
                                TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                                    Text(if (expanded) "Réduire" else "Lire la suite")
                                }
                            }
                        }
                    }
                }
            }

            if (loading) {
                item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Text("  Chargement de la filmographie…", color = CsColors.TextMuted)
                    }
                }
            } else if (person == null || person.credits.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    MessageBox(
                        "Filmographie introuvable",
                        "Aucune fiche détaillée trouvée pour « ${route.name} ». Vous pouvez tout de même rechercher son nom dans vos addons.",
                    ) {
                        TextButton(onClick = {
                            SearchState.query = route.name
                            SearchState.pendingSearch = true
                            nav.select(Tab.Search)
                        }) { Text("Rechercher « ${route.name} »") }
                    }
                }
            } else {
                item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Derniers films et séries (${filteredCredits.size})",
                            fontFamily = AppFonts.Display,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ActorSort.entries.forEach { s ->
                                FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label, fontSize = 12.sp) })
                            }
                            Spacer(Modifier.width(8.dp))
                            ActorFilter.entries.forEach { f ->
                                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label, fontSize = 12.sp) })
                            }
                        }
                    }
                }
                itemsIndexed(filteredCredits, key = { i, item -> "credit:$i:${item.title}" }) { _, title ->
                    PosterCard(
                        title = title.title,
                        posterUrl = title.posterUrl,
                        badge = title.year?.toString(),
                        subtitle = title.genres.take(2).joinToString(" · ").ifBlank { null },
                        score = title.rating?.takeIf { it > 0 }?.let { "%.1f".format(it).removeSuffix(",0").removeSuffix(".0") },
                        showTitle = true,
                    ) {
                        SearchState.query = title.title
                        SearchState.pendingSearch = true
                        nav.select(Tab.Search)
                    }
                }
            }
        }
    }
}
