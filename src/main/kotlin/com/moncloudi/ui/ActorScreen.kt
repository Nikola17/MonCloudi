package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Store
import com.moncloudi.providers.Enrichment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * An actor's page (from a cast photo, TMDB key required): who they are and what they played in.
 * A title opens the search in the installed providers.
 */
@Composable
fun ActorScreen(route: Route.Actor) {
    val nav = LocalNavigator.current
    val key = Store.settings.tmdbApiKey.trim()
    var details by remember(route) { mutableStateOf<Enrichment.PersonDetails?>(null) }
    var failed by remember(route) { mutableStateOf(false) }
    var expanded by remember(route) { mutableStateOf(false) }

    LaunchedEffect(route) {
        if (key.isEmpty()) return@LaunchedEffect
        details = withContext(Dispatchers.IO) { Enrichment.personDetails(route.tmdbId, key) }
        if (details == null) failed = true
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(route.name, onBack = { nav.back() })
        when {
            key.isEmpty() -> MessageBox(
                "Clé TMDB nécessaire",
                "La fiche d'un acteur (photo, biographie, filmographie) vient de TMDB. Ajoutez une clé gratuite dans Paramètres → Fournisseurs → Clé TMDB.",
            )
            details == null && !failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            failed -> MessageBox("Acteur introuvable", "TMDB n'a pas donné la fiche de cet acteur.")
            else -> details?.let { person ->
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "header") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                            Box(Modifier.size(width = 120.dp, height = 176.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(CsColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                                RemoteImage(person.photo, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) {}
                            }
                            Spacer(Modifier.width(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(person.name, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                person.knownFor?.let { Text(it, color = CsColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp)) }
                                val dates = listOfNotNull(
                                    person.birthday?.let { if (person.deathday != null) "$it – ${person.deathday}" else "Né(e) le $it" },
                                    person.place,
                                ).joinToString(" · ")
                                if (dates.isNotEmpty()) Text(dates, color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                                person.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                                    Text(
                                        bio,
                                        color = CsColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp),
                                        maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                                    )
                                    TextButton(onClick = { expanded = !expanded }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                        Text(if (expanded) "Réduire" else "Lire la suite")
                                    }
                                }
                            }
                        }
                    }
                    item(key = "credits") {
                        Spacer(Modifier.height(8.dp))
                        val credits = person.credits
                        if (credits.isEmpty()) {
                            Text("Aucune filmographie connue.", color = CsColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 24.dp))
                        } else {
                            MediaRow("Filmographie (${credits.size})") {
                                itemsIndexed(credits, key = { i, it -> "$i/" + it.title }) { _, title ->
                                    PosterCard(
                                        title = title.title,
                                        posterUrl = title.posterUrl,
                                        subtitle = listOfNotNull(title.year?.toString(), title.genres.firstOrNull()).joinToString(" · ").ifBlank { null },
                                        score = title.rating?.takeIf { it > 0 }?.let { "%.1f".format(it).removeSuffix(",0").removeSuffix(".0") },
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
            }
        }
    }
}
