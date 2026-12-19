package com.moncloudi.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.TvStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

sealed interface TvProviderResult {
    data object Loading : TvProviderResult
    data class Done(val items: List<SearchResponse>) : TvProviderResult
    data class Failed(val message: String) : TvProviderResult
}

object TvSearchState {
    var query by mutableStateOf("")
    var lastQuery by mutableStateOf("")
    var typeFilter by mutableStateOf<String?>(null)
    var minYear by mutableStateOf<Int?>(null)
    var minScore by mutableStateOf<Int?>(null)
    var merged by mutableStateOf(true)
    val results = mutableStateMapOf<String, TvProviderResult>()
    var job: Job? = null
}

private val tvTypeFilters = listOf(
    "Films" to setOf(TvType.Movie, TvType.AnimeMovie, TvType.Documentary),
    "Séries" to setOf(TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon),
    "Animés" to setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA),
    "Direct" to setOf(TvType.Live),
)

/** Exact mirror of Desktop `mergeResults`: deduplicates identical titles across addons, most-available first. */
internal fun mergeSearchResults(results: List<SearchResponse>): List<List<SearchResponse>> {
    val groups = linkedMapOf<String, MutableList<MutableList<SearchResponse>>>()
    for (item in results) {
        val buckets = groups.getOrPut(normalizeTitle(item.name)) { mutableListOf() }
        val year = item.yearOrNull()
        val bucket = buckets.firstOrNull { b ->
            val other = b.firstNotNullOfOrNull { it.yearOrNull() }
            year == null || other == null || abs(other - year) <= 1
        }
        if (bucket != null) {
            if (bucket.none { it.apiName == item.apiName }) bucket += item
        } else {
            buckets += mutableListOf(item)
        }
    }
    return groups.values.flatten().withIndex()
        .sortedWith(compareByDescending<IndexedValue<MutableList<SearchResponse>>> { it.value.size }.thenBy { it.index })
        .map { it.value }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvSearchScreen(
    initialQuery: String?,
    onConsumedInitial: () -> Unit,
    onOpenDetails: (SearchResponse) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val providers = visibleTvProviders()
    var pickMultiSource by remember { mutableStateOf<List<SearchResponse>?>(null) }

    // À la disposal de l'écran (changement d'onglet, ouverture d'une fiche…) : annule la recherche en cours
    // et débloque les entrées restées "Loading" dans le singleton, sinon le spinner tournerait indéfiniment.
    DisposableEffect(Unit) {
        onDispose {
            TvSearchState.job?.cancel()
            TvSearchState.job = null
            val stuck = TvSearchState.results.entries.filter { it.value is TvProviderResult.Loading }.map { it.key }
            stuck.forEach { TvSearchState.results[it] = TvProviderResult.Failed("Recherche interrompue") }
        }
    }

    fun runSearch(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        TvSearchState.job?.cancel()
        TvSearchState.query = q
        TvSearchState.lastQuery = q
        TvStore.addSearchQuery(q)
        TvSearchState.results.clear()
        providers.forEach { TvSearchState.results[it.name] = TvProviderResult.Loading }
        TvSearchState.job = scope.launch {
            coroutineScope {
                providers.map { api ->
                    async {
                        val res = try {
                            val list = withContext(Dispatchers.IO) { api.search(q).orEmpty() }
                            TvProviderResult.Done(list)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            TvProviderResult.Failed(t.message ?: "Erreur")
                        }
                        TvSearchState.results[api.name] = res
                    }
                }.awaitAll()
            }
        }
    }

    LaunchedEffect(initialQuery) {
        if (!initialQuery.isNullOrBlank()) {
            onConsumedInitial()
            runSearch(initialQuery)
        }
    }

    fun passesFilters(item: SearchResponse): Boolean {
        val allowed = tvTypeFilters.firstOrNull { it.first == TvSearchState.typeFilter }?.second
        if (allowed != null && item.type != null && item.type !in allowed) return false
        val minY = TvSearchState.minYear
        if (minY != null && item.yearOrNull()?.let { it < minY } == true) return false
        val minS = TvSearchState.minScore
        val sc = item.score?.toDouble(10)?.takeIf { it > 0 }
        if (minS != null && sc != null && sc < minS) return false
        return true
    }

    val isSearching = TvSearchState.results.values.any { it is TvProviderResult.Loading }
    val allItems = TvSearchState.results.values.filterIsInstance<TvProviderResult.Done>().flatMap { it.items }.filter(::passesFilters)

    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = TvSearchState.query,
                onValueChange = { TvSearchState.query = it },
                placeholder = { Text("Film, série, animé, chaîne…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TvButton("Rechercher", onClick = { runSearch(TvSearchState.query) }, primary = true) { fg ->
                Icon(Icons.Default.Search, null, tint = fg, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            if (TvSearchState.query.isNotEmpty()) {
                TvButton("Effacer", onClick = {
                    TvSearchState.job?.cancel()
                    TvSearchState.query = ""
                    TvSearchState.lastQuery = ""
                    TvSearchState.results.clear()
                }) { fg ->
                    Icon(Icons.Default.Close, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
            }
        }

        // PC-identical filter chips: Type + Min Year + Min Score + Merged/By-Source toggle
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvFilterPill("Tout", selected = TvSearchState.typeFilter == null, onClick = { TvSearchState.typeFilter = null })
            tvTypeFilters.forEach { (label, _) ->
                TvFilterPill(label, selected = TvSearchState.typeFilter == label, onClick = { TvSearchState.typeFilter = label })
            }
            Spacer(Modifier.width(8.dp))
            listOf(null to "Toutes années", 2024 to "2024+", 2020 to "2020+", 2010 to "2010+").forEach { (y, lbl) ->
                TvFilterPill(lbl, selected = TvSearchState.minYear == y, onClick = { TvSearchState.minYear = y })
            }
            Spacer(Modifier.width(8.dp))
            listOf(null to "Toutes notes", 7 to "★ 7+", 8 to "★ 8+").forEach { (s, lbl) ->
                TvFilterPill(lbl, selected = TvSearchState.minScore == s, onClick = { TvSearchState.minScore = s })
            }
            Spacer(Modifier.width(8.dp))
            TvFilterPill(
                label = if (TvSearchState.merged) "Vue : Fusionnée" else "Vue : Par source",
                selected = TvSearchState.merged,
                onClick = { TvSearchState.merged = !TvSearchState.merged },
            )
        }

        // Recent search history when idle
        if (TvSearchState.lastQuery.isBlank() && TvStore.library.searchHistory.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recherches récentes", style = MaterialTheme.typography.titleMedium, color = CsColors.TextMuted, modifier = Modifier.weight(1f))
                    TvFilterPill("Effacer", selected = false, onClick = { TvStore.clearSearchHistory() })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvStore.library.searchHistory.forEach { past ->
                        TvFilterPill(past, selected = false, onClick = { runSearch(past) })
                    }
                }
            }
        } else if (isSearching && allItems.isEmpty()) {
            LoadingBox("Recherche dans ${providers.size} source(s)…")
        } else if (TvSearchState.lastQuery.isNotBlank() && allItems.isEmpty()) {
            MessageBox("Aucun résultat pour « ${TvSearchState.lastQuery} »", "Essayez un autre titre ou vérifiez vos filtres.")
        } else if (TvSearchState.merged) {
            val grouped = remember(allItems) { mergeSearchResults(allItems) }
            if (isSearching) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = CsColors.Primary)
                    Text("${grouped.size} titre(s) trouvé(s)…", color = CsColors.TextMuted, fontSize = 13.sp)
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(grouped, key = { g -> g.first().let { "${it.apiName}|${it.url}" } }) { group ->
                    val best = group.first()
                    val sub = if (group.size > 1) "${group.size} sources · ${best.apiName}" else best.apiName
                    SearchResponsePosterCard(best, subtitle = sub) {
                        if (group.size > 1) pickMultiSource = group else onOpenDetails(best)
                    }
                }
            }
        } else {
            // By-source rows (exact PC SearchScreen style)
            val bySource = TvSearchState.results.entries.mapNotNull { (name, res) ->
                val list = (res as? TvProviderResult.Done)?.items?.filter(::passesFilters).orEmpty()
                if (list.isEmpty()) null else name to list
            }
            LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 32.dp)) {
                items(bySource, key = { it.first }) { (providerName, list) ->
                    MediaRow("$providerName (${list.size})") {
                        items(list, key = { "${it.apiName}|${it.url}" }) { item ->
                            SearchResponsePosterCard(item) { onOpenDetails(item) }
                        }
                    }
                }
            }
        }
    }

    pickMultiSource?.let { group ->
        AlertDialog(
            onDismissRequest = { pickMultiSource = null },
            title = { Text("${group.first().name} — Choisir la source") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { cand ->
                        TvButton(
                            label = cand.apiName + (cand.yearOrNull()?.let { " ($it)" } ?: ""),
                            primary = cand == group.first(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                pickMultiSource = null
                                onOpenDetails(cand)
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickMultiSource = null }) { Text("Fermer") } },
        )
    }
}
