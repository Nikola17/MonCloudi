package com.moncloudi.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.UserCollection
import com.moncloudi.tv.core.WatchStatus
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val historyDateFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault())
private enum class TvListSort(val label: String) { Added("Ajout récent"), Title("Titre"), Year("Année") }
private enum class TvTypeFilter(val label: String, val types: Set<TvType>?) {
    All("Tout", null),
    Movies("Films", setOf(TvType.Movie, TvType.AnimeMovie, TvType.Documentary)),
    Series("Séries", setOf(TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon)),
    Anime("Animés", setOf(TvType.Anime, TvType.OVA, TvType.AnimeMovie)),
}

/** Exact PC LibraryScreen mirror: Ma liste, Lire ensuite, WatchStatus tabs, Custom Collections, History, Sort & Filters + Stats button. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvLibraryScreen(
    onOpenDetails: (SavedItem) -> Unit,
    onOpenStats: () -> Unit,
    onOpenCalendar: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onToast: (String) -> Unit,
) {
    val lib = TvStore.library
    var section by rememberSaveable { mutableStateOf("list") }
    if (section.startsWith("c:") && lib.collections.none { "c:${it.id}" == section }) section = "list"
    val statusSection = WatchStatus.entries.firstOrNull { "s:${it.name}" == section }
    if (statusSection != null && lib.statuses.values.none { it.status == statusSection }) section = "list"

    var sort by rememberSaveable { mutableStateOf(TvListSort.Added) }
    var filter by rememberSaveable { mutableStateOf(TvTypeFilter.All) }
    var creatingCol by remember { mutableStateOf(false) }
    var renamingCol by remember { mutableStateOf<UserCollection?>(null) }
    val collection = lib.collections.firstOrNull { "c:${it.id}" == section }

    fun arrange(items: List<SavedItem>): List<SavedItem> = items
        .filter { filter.types == null || it.type in filter.types!! }
        .let { list ->
            when (sort) {
                TvListSort.Added -> list
                TvListSort.Title -> list.sortedBy { Normalizer.normalize(it.name.lowercase(), Normalizer.Form.NFD) }
                TvListSort.Year -> list.sortedByDescending { it.year ?: 0 }
            }
        }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Bibliothèque") {
            TvButton("Calendrier", onClick = onOpenCalendar, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
            TvButton("Téléch. / DVR", onClick = onOpenDownloads, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
            TvButton("Statistiques", onClick = onOpenStats, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
            if (section == "history" && lib.history.isNotEmpty()) {
                TvButton("Effacer l'historique", onClick = {
                    TvStore.clearHistory()
                    onToast("Historique effacé")
                }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
            }
            if (collection != null) {
                TvButton("Renommer", onClick = { renamingCol = collection }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                TvButton("Supprimer", onClick = {
                    TvStore.deleteCollection(collection.id)
                    section = "list"
                    onToast("Collection supprimée")
                }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
            }
        }

        // Section chips (exact PC LibraryScreen order)
        FlowRow(
            modifier = Modifier.padding(horizontal = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvFilterPill("Ma liste (${lib.favorites.size})", selected = section == "list", onClick = { section = "list" })
            if (lib.playQueue.isNotEmpty()) {
                TvFilterPill("Lire ensuite (${lib.playQueue.size})", selected = section == "queue", onClick = { section = "queue" })
            }
            WatchStatus.entries.forEach { st ->
                val count = lib.statuses.values.count { it.status == st }
                if (count > 0) {
                    TvFilterPill("${st.label} ($count)", selected = section == "s:${st.name}", onClick = { section = "s:${st.name}" })
                }
            }
            lib.collections.forEach { c ->
                TvFilterPill("${c.name} (${c.items.size})", selected = section == "c:${c.id}", onClick = { section = "c:${c.id}" })
            }
            TvFilterPill("+ Collection", selected = false, onClick = { creatingCol = true })
            TvFilterPill("Historique (${lib.history.size})", selected = section == "history", onClick = { section = "history" })
        }

        // Sort & Type filter row
        if (section == "list" || collection != null || statusSection != null) {
            Row(
                modifier = Modifier.padding(start = 32.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Trier :", color = CsColors.TextMuted, fontSize = 13.sp)
                TvListSort.entries.forEach { s ->
                    TvFilterPill(s.label, selected = sort == s, onClick = { sort = s })
                }
                Spacer(Modifier.width(12.dp))
                Text("Afficher :", color = CsColors.TextMuted, fontSize = 13.sp)
                TvTypeFilter.entries.forEach { f ->
                    TvFilterPill(f.label, selected = filter == f, onClick = { filter = f })
                }
            }
        }

        when {
            section == "queue" -> {
                if (lib.playQueue.isEmpty()) {
                    MessageBox("File « Lire ensuite » vide")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(152.dp),
                        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        itemsIndexed(lib.playQueue, key = { i, it -> "q:$i:${it.apiName}|${it.url}" }) { _, item ->
                            PosterCard(item.name, item.posterUrl, badge = item.year?.toString(), subtitle = item.apiName) {
                                onOpenDetails(item)
                            }
                        }
                    }
                }
            }
            section == "history" -> {
                if (lib.history.isEmpty()) {
                    MessageBox("Aucun titre regardé dans ce profil")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(152.dp),
                        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        itemsIndexed(lib.history, key = { i, it -> "h:$i:${it.item.apiName}|${it.item.url}" }) { _, entry ->
                            val date = historyDateFmt.format(Instant.ofEpochMilli(entry.watchedAt))
                            val sub = listOfNotNull(entry.episodeLabel, date).joinToString(" · ")
                            PosterCard(entry.item.name, entry.item.posterUrl, badge = entry.item.year?.toString(), subtitle = sub) {
                                onOpenDetails(entry.item)
                            }
                        }
                    }
                }
            }
            else -> {
                val rawItems = when {
                    statusSection != null -> lib.statuses.values.filter { it.status == statusSection }.sortedByDescending { it.updatedAt }.map { it.item }
                    collection != null -> collection.items
                    else -> lib.favorites
                }
                val shown = arrange(rawItems)
                if (shown.isEmpty()) {
                    MessageBox("Aucun titre dans cette liste")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(152.dp),
                        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        itemsIndexed(shown, key = { i, it -> "l:$i:${it.apiName}|${it.url}" }) { _, item ->
                            PosterCard(item.name, item.posterUrl, badge = item.year?.toString(), subtitle = item.apiName) {
                                onOpenDetails(item)
                            }
                        }
                    }
                }
            }
        }
    }

    if (creatingCol) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creatingCol = false },
            title = { Text("Nouvelle collection") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Nom de la collection") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val col = TvStore.createCollection(name)
                    section = "c:${col.id}"
                    creatingCol = false
                }) { Text("Créer") }
            },
            dismissButton = { TextButton(onClick = { creatingCol = false }) { Text("Annuler") } },
        )
    }

    renamingCol?.let { col ->
        var name by remember(col) { mutableStateOf(col.name) }
        AlertDialog(
            onDismissRequest = { renamingCol = null },
            title = { Text("Renommer la collection") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    TvStore.renameCollection(col.id, name)
                    renamingCol = null
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { renamingCol = null }) { Text("Annuler") } },
        )
    }
}
