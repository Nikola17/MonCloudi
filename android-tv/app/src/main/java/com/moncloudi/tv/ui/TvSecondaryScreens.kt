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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.BuildConfig
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.IptvType
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.RepositoryEntry
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.PluginState
import com.moncloudi.tv.plugins.RepositoryManager
import com.moncloudi.tv.plugins.SitePlugin
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.BuiltinProviders
import com.moncloudi.tv.providers.EpgProgram
import com.moncloudi.tv.providers.IptvChannel
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.StremioHub
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvLinkResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun TvSearchScreen(
    initialQuery: String?,
    onConsumedInitial: () -> Unit,
    onOpenDetails: (SearchResponse) -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<SearchResponse>>(emptyList()) }
    val scope = rememberCoroutineScope()

    fun runSearch(q: String) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        scope.launch {
            searching = true
            val providers = TvPluginManager.providers
            results = withContext(Dispatchers.IO) {
                coroutineScope {
                    providers.map { api ->
                        async { runCatching { api.search(clean).orEmpty() }.getOrDefault(emptyList()) }
                    }.awaitAll().flatten()
                }
            }
            searching = false
        }
    }

    LaunchedEffect(initialQuery) {
        if (!initialQuery.isNullOrBlank()) {
            query = initialQuery
            onConsumedInitial()
            runSearch(initialQuery)
        }
    }

    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Recherche", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Film, série, animé, chaîne…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TvButton("Rechercher", onClick = { runSearch(query) }, primary = true) {
                Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
        }

        if (searching) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TvColors.Primary)
            }
        } else if (results.isEmpty() && query.isNotBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Aucun résultat sur vos sources actives.", color = TvColors.TextMuted, fontSize = 16.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(results, key = { "${it.apiName}|${it.url}" }) { item ->
                    TvPosterCard(
                        title = item.name,
                        posterUrl = item.posterUrl,
                        subtitle = item.apiName,
                        onClick = { onOpenDetails(item) },
                    )
                }
            }
        }
    }
}

@Composable
fun TvLiveTvScreen(
    onPlaySession: (PlaySession) -> Unit,
    onOpenAddons: () -> Unit,
    onToast: (String) -> Unit,
) {
    val iptvProviders = TvPluginManager.providers.filterIsInstance<IptvProvider>()
    var selectedAcc by remember(iptvProviders) { mutableStateOf(iptvProviders.firstOrNull()) }
    var channels by remember(selectedAcc) { mutableStateOf<List<IptvChannel>>(emptyList()) }
    var selectedGroup by remember(selectedAcc) { mutableStateOf<String?>(null) }
    var filterText by remember { mutableStateOf("") }
    var loading by remember(selectedAcc) { mutableStateOf(selectedAcc != null) }
    var epgPreview by remember { mutableStateOf<Pair<String, List<EpgProgram>>?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(selectedAcc) {
        val acc = selectedAcc ?: return@LaunchedEffect
        loading = true
        channels = runCatching { acc.liveChannels() }.getOrDefault(emptyList())
        selectedGroup = channels.firstOrNull()?.group
        loading = false
    }

    if (iptvProviders.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Default.LiveTv, null, tint = TvColors.PrimarySoft, modifier = Modifier.size(56.dp))
                Text("Aucun compte IPTV configuré", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("Ajoutez votre abonnement Xtream Codes ou playlist M3U dans Addons.", color = TvColors.TextMuted)
                TvButton("Ajouter un compte IPTV", onClick = onOpenAddons, primary = true)
            }
        }
        return
    }

    val groups = remember(channels) { channels.map { it.group }.distinct() }
    val visible = remember(channels, selectedGroup, filterText) {
        val q = filterText.trim().lowercase()
        channels.filter { ch ->
            (selectedGroup == null || ch.group == selectedGroup) &&
                (q.isEmpty() || ch.name.lowercase().contains(q))
        }.take(200)
    }

    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("TV en direct", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.weight(1f))
            OutlinedTextField(
                value = filterText,
                onValueChange = { filterText = it },
                placeholder = { Text("Filtrer une chaîne…") },
                singleLine = true,
                modifier = Modifier.width(260.dp),
            )
        }

        if (iptvProviders.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(iptvProviders, key = { it.account.id }) { p ->
                    TvButton(p.name, onClick = { selectedAcc = p }, primary = selectedAcc == p, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                }
            }
        }

        if (groups.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    TvButton("Toutes", onClick = { selectedGroup = null }, primary = selectedGroup == null, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                }
                items(groups, key = { it }) { g ->
                    TvButton(g, onClick = { selectedGroup = g }, primary = selectedGroup == g, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                }
            }
        }

        epgPreview?.let { (chName, list) ->
            if (list.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(TvColors.SurfaceHigh).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("$chName :", color = TvColors.PrimarySoft, fontWeight = FontWeight.Bold)
                    Text(list.joinToString("  →  ") { it.title }, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = TvColors.Primary) }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 210.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(visible, key = { it.id }) { ch ->
                    TvFocusBox(
                        onClick = {
                            val acc = selectedAcc ?: return@TvFocusBox
                            scope.launch {
                                onToast("Lancement de ${ch.name}…")
                                ch.streamId?.let { sid ->
                                    val epg = acc.shortEpg(sid)
                                    if (epg.isNotEmpty()) epgPreview = ch.name to epg
                                }
                                val (links, subs) = TvLinkResolver.resolve(acc, ch.streamUrl, isLive = true)
                                if (links.isEmpty()) {
                                    onToast("Flux indisponible")
                                } else {
                                    onPlaySession(
                                        PlaySession(
                                            title = ch.name,
                                            subtitle = ch.group,
                                            apiName = acc.name,
                                            itemUrl = "iptv://${acc.account.id}/${ch.id}",
                                            posterUrl = ch.logo,
                                            type = TvType.Live,
                                            episodeData = ch.streamUrl,
                                            links = links,
                                            subtitles = subs,
                                            isLive = true,
                                        ),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(84.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.35f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (ch.logo != null) {
                                    AsyncImage(ch.logo, ch.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
                                } else {
                                    Icon(Icons.Default.LiveTv, null, tint = TvColors.TextMuted)
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(ch.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ch.group, color = TvColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TvLibraryScreen(onOpenDetails: (SavedItem) -> Unit) {
    var showHistory by remember { mutableStateOf(false) }
    val favorites = TvStore.library.favorites
    val history = TvStore.library.history

    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ma liste — ${TvStore.profile.name}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.weight(1f))
            TvButton("Favoris (${favorites.size})", onClick = { showHistory = false }, primary = !showHistory)
            TvButton("Historique (${history.size})", onClick = { showHistory = true }, primary = showHistory)
        }
        val itemsList = if (showHistory) history.map { it.item } else favorites
        if (itemsList.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (showHistory) "Aucun titre regardé dans ce profil." else "Aucun favori dans ce profil.", color = TvColors.TextMuted)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(itemsList, key = { "${it.apiName}|${it.url}" }) { item ->
                    TvPosterCard(item.name, item.posterUrl, item.apiName) { onOpenDetails(item) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvAddonsScreen(onToast: (String) -> Unit) {
    var section by remember { mutableIntStateOf(0) } // 0 = CloudStream, 1 = Stremio, 2 = IPTV
    val scope = rememberCoroutineScope()

    var showAddRepo by remember { mutableStateOf(false) }
    var browseRepo by remember { mutableStateOf<RepositoryEntry?>(null) }
    var showAddStremio by remember { mutableStateOf(false) }
    var showAddIptv by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Centre Addons", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("CloudStream (.cs3)", onClick = { section = 0 }, primary = section == 0, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
            TvButton("Stremio", onClick = { section = 1 }, primary = section == 1, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
            TvButton("IPTV (Xtream/M3U)", onClick = { section = 2 }, primary = section == 2, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
        }

        when (section) {
            0 -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("Ajouter un dépôt", onClick = { showAddRepo = true }, primary = true) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    TvButton("Mettre à jour les extensions", onClick = {
                        scope.launch {
                            val n = TvPluginManager.updateAll()
                            onToast(if (n > 0) "$n extension(s) mise(s) à jour" else "Toutes les extensions sont à jour")
                        }
                    }) {
                        Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    item { Text("Dépôts (${TvStore.settings.repositories.size})", color = TvColors.PrimarySoft, fontWeight = FontWeight.Bold) }
                    items(TvStore.settings.repositories, key = { it.url }) { repo ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(repo.name.ifBlank { repo.url }, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(repo.url, color = TvColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TvButton("Parcourir", onClick = { browseRepo = repo }, primary = true, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                            TvButton("Supprimer", onClick = {
                                TvStore.updateSettings { s -> s.copy(repositories = s.repositories.filterNot { it.url == repo.url }) }
                            }, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
                        }
                    }

                    item {
                        Spacer(Modifier.height(8.dp))
                        Text("Extensions installées (${TvStore.settings.installedPlugins.size})", color = TvColors.PrimarySoft, fontWeight = FontWeight.Bold)
                    }
                    items(TvStore.settings.installedPlugins, key = { it.internalName }) { pl ->
                        val st = TvPluginManager.states[pl.internalName]
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("${pl.name} v${pl.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                val statusText = when (st) {
                                    is PluginState.Loaded -> "✓ Active (DEX natif Android)"
                                    is PluginState.Failed -> "✗ ${st.reason}"
                                    null -> "Chargement…"
                                }
                                Text(statusText, color = if (st is PluginState.Failed) TvColors.Error else TvColors.Good, fontSize = 12.sp)
                            }
                            TvButton("Désinstaller", onClick = {
                                scope.launch {
                                    TvPluginManager.uninstall(pl.internalName)
                                    onToast("${pl.name} désinstallée")
                                }
                            }, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
                        }
                    }
                }
            }

            1 -> {
                TvButton("Ajouter un addon Stremio", onClick = { showAddStremio = true }, primary = true) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    items(TvStore.settings.stremioAddons, key = { it.manifestUrl }) { entry ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.name.ifBlank { entry.manifestUrl }, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(entry.manifestUrl, color = TvColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(checked = entry.enabled, onCheckedChange = { enabled ->
                                TvStore.updateSettings { s ->
                                    s.copy(stremioAddons = s.stremioAddons.map { if (it.manifestUrl == entry.manifestUrl) it.copy(enabled = enabled) else it })
                                }
                                scope.launch { BuiltinProviders.reload() }
                            })
                            TvFocusBox(onClick = {
                                TvStore.updateSettings { s -> s.copy(stremioAddons = s.stremioAddons.filterNot { it.manifestUrl == entry.manifestUrl }) }
                                scope.launch { BuiltinProviders.reload() }
                            }) {
                                Icon(Icons.Default.Delete, "Supprimer", tint = TvColors.Error, modifier = Modifier.padding(10.dp))
                            }
                        }
                    }
                }
            }

            2 -> {
                TvButton("Ajouter un compte IPTV", onClick = { showAddIptv = true }, primary = true) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    items(TvStore.settings.iptvAccounts, key = { it.id }) { acc ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("${acc.name} (${acc.type.name})", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(acc.url, color = TvColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(checked = acc.enabled, onCheckedChange = { enabled ->
                                TvStore.updateSettings { s ->
                                    s.copy(iptvAccounts = s.iptvAccounts.map { if (it.id == acc.id) it.copy(enabled = enabled) else it })
                                }
                                scope.launch { BuiltinProviders.reload() }
                            })
                            TvFocusBox(onClick = {
                                TvStore.updateSettings { s -> s.copy(iptvAccounts = s.iptvAccounts.filterNot { it.id == acc.id }) }
                                scope.launch { BuiltinProviders.reload() }
                            }) {
                                Icon(Icons.Default.Delete, "Supprimer", tint = TvColors.Error, modifier = Modifier.padding(10.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // Add CloudStream repo dialog
    if (showAddRepo) {
        var input by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddRepo = false },
            title = { Text("Ajouter un dépôt CloudStream") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("URL repo.json, cloudstreamrepo:// ou code court") },
                    singleLine = true,
                    modifier = Modifier.width(460.dp),
                )
            },
            confirmButton = {
                TextButton(enabled = !busy && input.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        val url = withContext(Dispatchers.IO) { RepositoryManager.parseRepoUrl(input) }
                        if (url == null) {
                            onToast("Code court ou URL invalide")
                            busy = false
                            return@launch
                        }
                        val repo = withContext(Dispatchers.IO) { runCatching { RepositoryManager.fetchRepository(url) }.getOrNull() }
                        val entry = RepositoryEntry(name = repo?.name?.ifBlank { url } ?: url, url = url)
                        TvStore.updateSettings { s -> s.copy(repositories = s.repositories.filterNot { it.url == url } + entry) }
                        showAddRepo = false
                        browseRepo = entry
                    }
                }) { Text(if (busy) "Chargement…" else "Ajouter") }
            },
            dismissButton = { TextButton(onClick = { showAddRepo = false }) { Text("Annuler") } },
        )
    }

    // Browse plugins inside a CloudStream repo
    browseRepo?.let { repo ->
        var plugins by remember(repo) { mutableStateOf<List<SitePlugin>?>(null) }
        var busyName by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(repo) {
            plugins = withContext(Dispatchers.IO) { runCatching { RepositoryManager.fetchPlugins(repo.url) }.getOrDefault(emptyList()) }
        }
        AlertDialog(
            onDismissRequest = { browseRepo = null },
            title = { Text(repo.name) },
            text = {
                val list = plugins
                if (list == null) {
                    Box(Modifier.width(500.dp).height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    LazyColumn(Modifier.width(520.dp).height(340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(list, key = { it.internalName + it.url }) { pl ->
                            val installed = TvStore.settings.installedPlugins.any { it.internalName == pl.internalName }
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(TvColors.SurfaceHigh).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("${pl.name} v${pl.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    pl.language?.let { Text(it.uppercase(), color = TvColors.TextMuted, fontSize = 11.sp) }
                                }
                                TvButton(
                                    label = when {
                                        busyName == pl.internalName -> "Installation…"
                                        installed -> "Réinstaller"
                                        else -> "Installer"
                                    },
                                    primary = !installed,
                                    padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    onClick = {
                                        busyName = pl.internalName
                                        scope.launch {
                                            runCatching { TvPluginManager.install(pl, repo.url) }
                                                .onSuccess { onToast("${pl.name} installée !") }
                                                .onFailure { onToast("Erreur : ${it.message}") }
                                            busyName = null
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { browseRepo = null }) { Text("Fermer") } },
        )
    }

    // Add Stremio addon dialog
    if (showAddStremio) {
        var url by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddStremio = false },
            title = { Text("Ajouter un addon Stremio") },
            text = {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Lien manifest.json (https:// ou stremio://)") },
                    singleLine = true,
                    modifier = Modifier.width(460.dp),
                )
            },
            confirmButton = {
                TextButton(enabled = !busy && url.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        val normalized = StremioHub.normalizeManifestUrl(url)
                        val manifest = runCatching { StremioHub.fetchManifest(normalized) }.getOrNull()
                        if (manifest == null) {
                            onToast("Impossible de lire manifest.json")
                            busy = false
                            return@launch
                        }
                        TvStore.updateSettings { s ->
                            s.copy(
                                stremioAddons = s.stremioAddons.filterNot { it.manifestUrl.equals(normalized, true) } +
                                    StremioAddonEntry(normalized, manifest.name, true),
                            )
                        }
                        BuiltinProviders.reload()
                        onToast("Addon ${manifest.name} ajouté")
                        showAddStremio = false
                    }
                }) { Text(if (busy) "Vérification…" else "Ajouter") }
            },
            dismissButton = { TextButton(onClick = { showAddStremio = false }) { Text("Annuler") } },
        )
    }

    // Add IPTV account dialog
    if (showAddIptv) {
        var type by remember { mutableStateOf(IptvType.XTREAM) }
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddIptv = false },
            title = { Text("Ajouter un compte IPTV") },
            text = {
                Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton("Xtream Codes", onClick = { type = IptvType.XTREAM }, primary = type == IptvType.XTREAM, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                        TvButton("Playlist M3U", onClick = { type = IptvType.M3U }, primary = type == IptvType.M3U, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                    }
                    OutlinedTextField(name, { name = it }, label = { Text("Nom (ex: Mon IPTV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        url,
                        { url = it },
                        label = { Text(if (type == IptvType.XTREAM) "Serveur (http://serveur:port)" else "URL de la playlist .m3u") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (type == IptvType.XTREAM) {
                        OutlinedTextField(user, { user = it }, label = { Text("Identifiant") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = url.isNotBlank(), onClick = {
                    val acc = IptvAccount(
                        id = UUID.randomUUID().toString().take(8),
                        name = name.trim().ifBlank { "IPTV" },
                        type = type,
                        url = url.trim(),
                        username = user.trim(),
                        password = pass.trim(),
                        enabled = true,
                    )
                    TvStore.updateSettings { s -> s.copy(iptvAccounts = s.iptvAccounts + acc) }
                    scope.launch { BuiltinProviders.reload() }
                    onToast("Compte ${acc.name} ajouté")
                    showAddIptv = false
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { showAddIptv = false }) { Text("Annuler") } },
        )
    }
}

@Composable
fun TvSettingsScreen(
    onSwitchProfiles: () -> Unit,
    onToast: (String) -> Unit,
) {
    val s = TvStore.settings
    var tmdbInput by remember(s.tmdbApiKey) { mutableStateOf(s.tmdbApiKey) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Paramètres", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White) }

        item {
            TvButton("Changer ou gérer les profils (${s.profiles.size})", onClick = onSwitchProfiles, primary = true)
        }

        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Demander le profil au démarrage", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Affiche l'écran « Qui regarde ? » quand plusieurs profils existent", color = TvColors.TextMuted, fontSize = 13.sp)
                }
                Switch(s.askProfileAtStartup, onCheckedChange = { v -> TvStore.updateSettings { it.copy(askProfileAtStartup = v) } })
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Qualité vidéo préférée", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "Meilleure", 2160 to "4K", 1080 to "1080p", 720 to "720p").forEach { (q, lbl) ->
                        TvButton(lbl, onClick = { TvStore.updateSettings { it.copy(preferredQuality = q) } }, primary = s.preferredQuality == q, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                    }
                }
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Lecture automatique de l'épisode suivant", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Enchaîne automatiquement à la fin d'un épisode", color = TvColors.TextMuted, fontSize = 13.sp)
                }
                Switch(s.autoPlayNextEpisode, onCheckedChange = { v -> TvStore.updateSettings { it.copy(autoPlayNextEpisode = v) } })
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Contenu NSFW (adulte)", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Toujours masqué dans les profils enfants", color = TvColors.TextMuted, fontSize = 13.sp)
                }
                Switch(s.nsfw, onCheckedChange = { v -> TvStore.updateSettings { it.copy(nsfw = v) } })
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TvColors.Surface).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Clé API TMDB (facultative)", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("Les photos d'acteurs et filmographies fonctionnent déjà sans clé TMDB.", color = TvColors.TextMuted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(tmdbInput, { tmdbInput = it }, singleLine = true, placeholder = { Text("Optionnel") }, modifier = Modifier.weight(1f))
                    TvButton("Enregistrer", onClick = {
                        TvStore.updateSettings { it.copy(tmdbApiKey = tmdbInput.trim()) }
                        TvEnrichment.clear()
                        onToast("Clé TMDB enregistrée")
                    }, primary = true)
                }
            }
        }

        item {
            Text(
                "MonCloudi Android TV ${BuildConfig.APP_VERSION}  •  CloudStream natif (.cs3) + Stremio + IPTV",
                color = TvColors.TextMuted,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
