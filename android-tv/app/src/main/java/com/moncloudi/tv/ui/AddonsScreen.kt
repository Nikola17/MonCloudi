package com.moncloudi.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.IptvType
import com.moncloudi.tv.core.MediaServerAccount
import com.moncloudi.tv.core.MediaServerKind
import com.moncloudi.tv.core.NuvioRepoEntry
import com.moncloudi.tv.core.RepositoryEntry
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.PluginState
import com.moncloudi.tv.plugins.RepositoryManager
import com.moncloudi.tv.plugins.SitePlugin
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.BuiltinProviders
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.StremioHub
import com.moncloudi.tv.providers.TvCompanionClient
import com.moncloudi.tv.providers.TvJellyfinClient
import com.moncloudi.tv.providers.TvLanSetupServer
import com.moncloudi.tv.providers.TvNuvioRepository
import com.moncloudi.tv.providers.TvPlexClient
import com.moncloudi.tv.providers.TvStremioAccountClient
import io.nayuki.qrcodegen.QrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.UUID

private enum class TvAddonTab(val label: String) {
    All("Tous mes addons"),
    CloudStream("CloudStream"),
    Stremio("Stremio"),
    Nuvio("Nuvio JS"),
    Servers("Plex / Jellyfin / Emby"),
    Iptv("IPTV"),
    Bridge("Pont PC & Sync"),
}

/**
 * Exact PC ExtensionsScreen unified hub mirror:
 * - Tabs: Tous mes addons (N), CloudStream (N), Stremio (N), IPTV (N)
 * - Quick action buttons + inline CloudStream repo input
 * - UnifiedAddonCard with colored badges (IPTV teal, Stremio purple, CloudStream primary)
 * - IPTV connection tester + account editor (Live / Films / Séries / hiddenKeywords)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvAddonsScreen(onToast: (String) -> Unit) {
    val s = TvStore.settings
    var activeTab by remember { mutableStateOf(TvAddonTab.All) }
    var newRepoInput by remember { mutableStateOf("") }
    var addingRepo by remember { mutableStateOf(false) }
    var browseRepo by remember { mutableStateOf<RepositoryEntry?>(null) }
    var showAddStremio by remember { mutableStateOf(false) }
    var showStremioEmailLogin by remember { mutableStateOf(false) }
    var showStremioQrLogin by remember { mutableStateOf(false) }
    var showStremioLogout by remember { mutableStateOf(false) }
    var syncingStremio by remember { mutableStateOf(false) }
    var editingIptv by remember { mutableStateOf<IptvAccount?>(null) }
    var editingIptvIsNew by remember { mutableStateOf(false) }
    var showPlexDialog by remember { mutableStateOf(false) }
    var showJellyfinDialog by remember { mutableStateOf(false) }
    var nuvioUrlInput by remember { mutableStateOf("") }
    var nuvioBusy by remember { mutableStateOf(false) }
    var pcHostInput by remember(s.companionHostUrl) { mutableStateOf(s.companionHostUrl) }
    var pcTokenInput by remember(s.companionToken) { mutableStateOf(s.companionToken) }
    var pcSyncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val totalCount = s.installedPlugins.size + s.stremioAddons.size + s.iptvAccounts.size + s.mediaServerAccounts.size + s.nuvioRepos.size

    fun addCloudStreamRepo() {
        val typed = newRepoInput.trim()
        if (typed.isEmpty() || addingRepo) return
        addingRepo = true
        scope.launch {
            val url = withContext(Dispatchers.IO) { RepositoryManager.parseRepoUrl(typed) }
            if (url == null) {
                onToast("Code court ou adresse de dépôt invalide")
                addingRepo = false
                return@launch
            }
            val repo = withContext(Dispatchers.IO) { runCatching { RepositoryManager.fetchRepository(url) }.getOrNull() }
            val entry = RepositoryEntry(name = repo?.name?.ifBlank { url } ?: url, url = url)
            TvStore.updateSettings { st -> st.copy(repositories = st.repositories.filterNot { it.url == url } + entry) }
            newRepoInput = ""
            addingRepo = false
            activeTab = TvAddonTab.CloudStream
            browseRepo = entry
            onToast("Dépôt « ${entry.name} » ajouté")
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Addons") {
            TvButton("Tout synchroniser", onClick = {
                scope.launch {
                    val updated = TvPluginManager.updateAll()
                    var stremioCount = 0
                    TvStore.settings.stremioAccount?.takeIf { it.connected }?.let { acc ->
                        runCatching { stremioCount = TvStremioAccountClient.syncAccount(acc).totalRemote }
                    }
                    BuiltinProviders.reload()
                    TvHomeState.reset()
                    val msg = buildString {
                        append(if (updated == 0) "Addons synchronisés et à jour" else "$updated extension(s) mise(s) à jour")
                        if (stremioCount > 0) append(" · $stremioCount addon(s) Stremio")
                    }
                    onToast(msg)
                }
            }, padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp))
        }

        // PC-identical filter chips
        FlowRow(
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvFilterPill("${TvAddonTab.All.label} ($totalCount)", selected = activeTab == TvAddonTab.All, onClick = { activeTab = TvAddonTab.All })
            TvFilterPill("CloudStream (${s.installedPlugins.size})", selected = activeTab == TvAddonTab.CloudStream, onClick = { activeTab = TvAddonTab.CloudStream })
            TvFilterPill("Stremio (${s.stremioAddons.size})", selected = activeTab == TvAddonTab.Stremio, onClick = { activeTab = TvAddonTab.Stremio })
            TvFilterPill("Nuvio JS (${s.nuvioRepos.size})", selected = activeTab == TvAddonTab.Nuvio, onClick = { activeTab = TvAddonTab.Nuvio })
            TvFilterPill("Plex / Jellyfin / Emby (${s.mediaServerAccounts.size})", selected = activeTab == TvAddonTab.Servers, onClick = { activeTab = TvAddonTab.Servers })
            TvFilterPill("IPTV (${s.iptvAccounts.size})", selected = activeTab == TvAddonTab.Iptv, onClick = { activeTab = TvAddonTab.Iptv })
            TvFilterPill("Pont PC & Sync", selected = activeTab == TvAddonTab.Bridge, onClick = { activeTab = TvAddonTab.Bridge })
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (activeTab) {
                TvAddonTab.All -> {
                    item(key = "all-intro") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "Tous vos addons CloudStream, Stremio et IPTV sont synchronisés au même endroit pour l'accueil, la recherche et la lecture.",
                                color = CsColors.TextMuted,
                                fontSize = 13.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvButton("Dépôt CloudStream", onClick = { activeTab = TvAddonTab.CloudStream }) { fg ->
                                    Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                                TvButton(
                                    if (s.stremioAccount?.connected == true) "Compte Stremio ✓" else "Compte Stremio",
                                    primary = s.stremioAccount?.connected != true,
                                    onClick = { activeTab = TvAddonTab.Stremio },
                                ) { fg ->
                                    Icon(Icons.Default.QrCode2, null, tint = fg, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                                TvButton("Addon Stremio", onClick = { showAddStremio = true }) { fg ->
                                    Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                                TvButton("Compte IPTV", onClick = {
                                    editingIptv = IptvAccount(id = UUID.randomUUID().toString().take(8))
                                    editingIptvIsNew = true
                                }) { fg ->
                                    Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                }
                            }
                            AddCloudStreamRepoBar(newRepoInput, { newRepoInput = it }, addingRepo, ::addCloudStreamRepo)
                        }
                    }

                    if (totalCount == 0) {
                        item(key = "all-empty") {
                            MessageBox(
                                "Aucun addon installé",
                                "Ajoutez vos dépôts CloudStream, vos addons Stremio ou vos comptes IPTV à l'aide des boutons ci-dessus.",
                                Modifier.fillMaxWidth().padding(top = 24.dp),
                            )
                        }
                    } else {
                        items(s.iptvAccounts, key = { "all-iptv:${it.id}" }) { acc ->
                            val typeDesc = when (acc.type) {
                                IptvType.XTREAM -> "Xtream Codes · TV, Films & Séries · "
                                IptvType.M3U -> "Playlist M3U · "
                                IptvType.STALKER -> "Portail Stalker (${acc.macAddress}) · "
                            }
                            UnifiedAddonCard(
                                title = acc.name,
                                subtitle = typeDesc + acc.url,
                                badge = "IPTV",
                                badgeColor = Color(0xFF009688),
                                statusText = if (acc.enabled) "Actif et synchronisé" else "Désactivé",
                                statusOk = acc.enabled,
                                icon = { Icon(Icons.Default.LiveTv, null, tint = Color(0xFF009688)) },
                            ) {
                                Switch(acc.enabled, onCheckedChange = { v ->
                                    TvStore.updateSettings { st -> st.copy(iptvAccounts = st.iptvAccounts.map { if (it.id == acc.id) it.copy(enabled = v) else it }) }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                })
                                TvButton("Gérer", onClick = { activeTab = TvAddonTab.Iptv }, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                            }
                        }

                        items(s.stremioAddons, key = { "all-stremio:${it.manifestUrl}" }) { entry ->
                            UnifiedAddonCard(
                                title = entry.name.ifBlank { entry.manifestUrl },
                                subtitle = entry.manifestUrl,
                                badge = "Stremio",
                                badgeColor = Color(0xFF7B61FF),
                                statusText = if (entry.enabled) "Actif et synchronisé" else "Désactivé",
                                statusOk = entry.enabled,
                                icon = { Icon(Icons.Default.Extension, null, tint = Color(0xFF7B61FF)) },
                            ) {
                                Switch(entry.enabled, onCheckedChange = { v ->
                                    TvStore.updateSettings { st ->
                                        st.copy(stremioAddons = st.stremioAddons.map { if (it.manifestUrl == entry.manifestUrl) it.copy(enabled = v) else it })
                                    }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                })
                                TvFocusBox(onClick = {
                                    TvStore.updateSettings { st -> st.copy(stremioAddons = st.stremioAddons.filterNot { it.manifestUrl == entry.manifestUrl }) }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                }, modifier = Modifier.size(38.dp)) {
                                    Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        items(s.installedPlugins, key = { "all-cs:${it.internalName}" }) { pl ->
                            val st = TvPluginManager.states[pl.internalName]
                            UnifiedAddonCard(
                                title = pl.name,
                                subtitle = pl.description?.takeIf { it.isNotBlank() } ?: "Extension CloudStream v${pl.version}",
                                badge = "CloudStream",
                                badgeColor = CsColors.Primary,
                                statusText = when (st) {
                                    is PluginState.Failed -> "Erreur : ${st.reason}"
                                    PluginState.Loaded -> "Actif (v${pl.version})"
                                    null -> "Installé (v${pl.version})"
                                },
                                statusOk = st !is PluginState.Failed,
                                icon = { Icon(Icons.Default.Extension, null, tint = CsColors.Primary) },
                            ) {
                                TvButton("Désinstaller", onClick = {
                                    scope.launch {
                                        TvPluginManager.uninstall(pl.internalName)
                                        TvHomeState.reset()
                                        onToast("${pl.name} désinstallée")
                                    }
                                }, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                            }
                        }
                    }
                }

                TvAddonTab.CloudStream -> {
                    item(key = "cs-add") {
                        AddCloudStreamRepoBar(newRepoInput, { newRepoInput = it }, addingRepo, ::addCloudStreamRepo)
                    }
                    if (s.repositories.isEmpty()) {
                        item(key = "cs-empty") {
                            MessageBox("Aucun dépôt CloudStream", "Ajoutez un dépôt ci-dessus pour parcourir et installer des extensions.", Modifier.fillMaxWidth().padding(top = 20.dp))
                        }
                    } else {
                        item { Text("Dépôts (${s.repositories.size})", style = MaterialTheme.typography.titleMedium, color = CsColors.Primary) }
                        items(s.repositories, key = { it.url }) { repo ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CsColors.Surface).padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(repo.name.ifBlank { repo.url }, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(repo.url, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TvButton("Parcourir", primary = true, onClick = { browseRepo = repo }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                                TvButton("Supprimer", onClick = {
                                    TvStore.updateSettings { st -> st.copy(repositories = st.repositories.filterNot { it.url == repo.url }) }
                                }, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp))
                            }
                        }
                    }
                    if (s.installedPlugins.isNotEmpty()) {
                        item { Text("Extensions installées (${s.installedPlugins.size})", style = MaterialTheme.typography.titleMedium, color = CsColors.Primary) }
                        items(s.installedPlugins, key = { "cs-pl:${it.internalName}" }) { pl ->
                            val st = TvPluginManager.states[pl.internalName]
                            UnifiedAddonCard(
                                title = "${pl.name} v${pl.version}",
                                subtitle = pl.description ?: "DEX natif Android",
                                badge = "CloudStream",
                                badgeColor = CsColors.Primary,
                                statusText = when (st) {
                                    is PluginState.Failed -> "Erreur : ${st.reason}"
                                    PluginState.Loaded -> "Actif (v${pl.version})"
                                    null -> "Chargement…"
                                },
                                statusOk = st !is PluginState.Failed,
                                icon = { Icon(Icons.Default.Extension, null, tint = CsColors.Primary) },
                            ) {
                                TvButton("Désinstaller", onClick = {
                                    scope.launch {
                                        TvPluginManager.uninstall(pl.internalName)
                                        TvHomeState.reset()
                                        onToast("${pl.name} désinstallée")
                                    }
                                }, padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp))
                            }
                        }
                    }
                }

                TvAddonTab.Stremio -> {
                    item(key = "st-account") {
                        val acc = s.stremioAccount
                        val stremioPurple = Color(0xFF7B61FF)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CsColors.Surface)
                                .border(1.dp, stremioPurple.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Compte Stremio", style = MaterialTheme.typography.titleMedium, color = Color.White)
                                if (acc?.connected == true) {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50)).background(CsColors.Good.copy(alpha = 0.2f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text("Connecté", color = CsColors.Good, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            if (acc?.connected == true) {
                                val syncedCount = s.stremioAddons.count { it.fromAccount }
                                val lastSync = if (acc.lastSyncAt > 0) {
                                    " · dernière synchro : ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(acc.lastSyncAt))}"
                                } else ""
                                Text("${acc.email} · $syncedCount addon(s) synchronisé(s)$lastSync", color = CsColors.TextMuted, fontSize = 13.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TvButton(if (syncingStremio) "Synchronisation…" else "Synchroniser maintenant", primary = true, onClick = {
                                        if (syncingStremio) return@TvButton
                                        syncingStremio = true
                                        scope.launch {
                                            runCatching { TvStremioAccountClient.syncAccount(acc) }
                                                .onSuccess {
                                                    TvHomeState.reset()
                                                    onToast("Compte Stremio synchronisé : ${it.totalRemote} addon(s)")
                                                }
                                                .onFailure { onToast("Erreur : ${it.message}") }
                                            syncingStremio = false
                                        }
                                    }) { fg ->
                                        Icon(Icons.Default.Refresh, null, tint = fg, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    TvButton("Déconnecter", onClick = { showStremioLogout = true })
                                }
                            } else {
                                Text(
                                    "Connectez votre compte Stremio pour importer et synchroniser automatiquement tous vos addons (recommandé sur TV : scannez le QR code avec votre téléphone).",
                                    color = CsColors.TextMuted,
                                    fontSize = 13.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TvButton("Connexion rapide (QR / Code)", primary = true, onClick = { showStremioQrLogin = true }) { fg ->
                                        Icon(Icons.Default.QrCode2, null, tint = fg, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    TvButton("Connexion par e-mail", onClick = { showStremioEmailLogin = true })
                                }
                            }
                        }
                    }
                    item {
                        TvButton("Ajouter un addon Stremio manuellement", onClick = { showAddStremio = true }) { fg ->
                            Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    if (s.stremioAddons.isEmpty()) {
                        item { MessageBox("Aucun addon Stremio", "Connectez votre compte Stremio ci-dessus ou collez un lien manifest.json.", Modifier.fillMaxWidth().padding(top = 12.dp)) }
                    } else {
                        items(s.stremioAddons, key = { "st:${it.manifestUrl}" }) { entry ->
                            UnifiedAddonCard(
                                title = entry.name.ifBlank { entry.manifestUrl },
                                subtitle = entry.manifestUrl,
                                badge = if (entry.fromAccount) "Compte Stremio" else "Stremio",
                                badgeColor = Color(0xFF7B61FF),
                                statusText = if (entry.enabled) "Actif et synchronisé" else "Désactivé",
                                statusOk = entry.enabled,
                                icon = { Icon(Icons.Default.Extension, null, tint = Color(0xFF7B61FF)) },
                            ) {
                                Switch(entry.enabled, onCheckedChange = { v ->
                                    TvStore.updateSettings { st ->
                                        st.copy(stremioAddons = st.stremioAddons.map { if (it.manifestUrl == entry.manifestUrl) it.copy(enabled = v) else it })
                                    }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                })
                                TvFocusBox(onClick = {
                                    TvStore.updateSettings { st -> st.copy(stremioAddons = st.stremioAddons.filterNot { it.manifestUrl == entry.manifestUrl }) }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                }, modifier = Modifier.size(38.dp)) {
                                    Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                TvAddonTab.Nuvio -> {
                    item(key = "nuvio-add") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Plugins Nuvio (JavaScript natif V8)", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text("Collez l'adresse d'un dépôt Nuvio (manifest.json) : ses scrapers JS tournent nativement sur votre TV et s'agrègent avec vos autres sources.", color = CsColors.TextMuted, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(nuvioUrlInput, { nuvioUrlInput = it }, placeholder = { Text("https://…/manifest.json") }, singleLine = true, modifier = Modifier.weight(1f))
                                TvButton(if (nuvioBusy) "Ajout…" else "Ajouter", primary = true, onClick = {
                                    if (nuvioBusy || nuvioUrlInput.isBlank()) return@TvButton
                                    nuvioBusy = true
                                    scope.launch {
                                        runCatching {
                                            val normalized = TvNuvioRepository.normalize(nuvioUrlInput)
                                            val plugins = TvNuvioRepository.fetch(normalized)
                                            val name = normalized.substringBefore("/manifest.json").substringAfterLast('/').ifBlank { normalized }
                                            TvStore.updateSettings { st ->
                                                st.copy(nuvioRepos = st.nuvioRepos.filterNot { it.url.equals(normalized, true) } + NuvioRepoEntry(normalized, name, true))
                                            }
                                            nuvioUrlInput = ""
                                            onToast("Dépôt Nuvio ajouté : ${plugins.size} plugin(s)")
                                        }.onFailure { onToast("Dépôt invalide : ${it.message}") }
                                        nuvioBusy = false
                                    }
                                })
                            }
                        }
                    }
                    items(s.nuvioRepos, key = { "nv:${it.url}" }) { repo ->
                        val count = TvNuvioRepository.cached(repo.url).size
                        UnifiedAddonCard(
                            title = repo.name.ifBlank { repo.url },
                            subtitle = "${repo.url} · $count plugin(s)",
                            badge = "Nuvio JS",
                            badgeColor = Color(0xFF3DDC97),
                            statusText = if (repo.enabled) "Actif (V8 natif)" else "Désactivé",
                            statusOk = repo.enabled,
                            icon = { Icon(Icons.Default.Extension, null, tint = Color(0xFF3DDC97)) },
                        ) {
                            Switch(repo.enabled, onCheckedChange = { v ->
                                TvStore.updateSettings { st -> st.copy(nuvioRepos = st.nuvioRepos.map { if (it.url == repo.url) it.copy(enabled = v) else it }) }
                            })
                            TvFocusBox(onClick = {
                                TvStore.updateSettings { st -> st.copy(nuvioRepos = st.nuvioRepos.filterNot { it.url == repo.url }) }
                            }, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                TvAddonTab.Servers -> {
                    item(key = "srv-actions") {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvButton("Connecter Plex (QR / PIN)", primary = true, onClick = { showPlexDialog = true }) { fg ->
                                Icon(Icons.Default.QrCode2, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                            TvButton("Connecter Jellyfin / Emby", onClick = { showJellyfinDialog = true }) { fg ->
                                Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                        }
                    }
                    if (s.mediaServerAccounts.isEmpty()) {
                        item { MessageBox("Aucun serveur personnel connecté", "Connectez votre serveur Plex (code PIN + QR) ou Jellyfin (découverte LAN + Quick Connect) pour lire vos films en Direct Play.", Modifier.fillMaxWidth().padding(top = 14.dp)) }
                    } else {
                        items(s.mediaServerAccounts, key = { "ms:${it.id}" }) { acc ->
                            val accent = when (acc.kind) {
                                MediaServerKind.PLEX -> Color(0xFFE5A00D)
                                MediaServerKind.EMBY -> Color(0xFF52B54B)
                                MediaServerKind.JELLYFIN -> Color(0xFF00A4DC)
                            }
                            UnifiedAddonCard(
                                title = acc.name,
                                subtitle = "${acc.kind.name} · ${acc.userName} · ${acc.serverUrl}",
                                badge = acc.kind.name,
                                badgeColor = accent,
                                statusText = if (acc.enabled) "Actif · Direct Play prioritaire" else "Désactivé",
                                statusOk = acc.enabled,
                                icon = { Icon(Icons.Default.LiveTv, null, tint = accent) },
                            ) {
                                Switch(acc.enabled, onCheckedChange = { v ->
                                    TvStore.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts.map { if (it.id == acc.id) it.copy(enabled = v) else it }) }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                })
                                TvFocusBox(onClick = {
                                    TvStore.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts.filterNot { it.id == acc.id }) }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                }, modifier = Modifier.size(38.dp)) {
                                    Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                TvAddonTab.Bridge -> {
                    item(key = "tv-qr-setup") {
                        var serverUrl by remember { mutableStateOf(TvLanSetupServer.webUrl()) }
                        var syncCode by remember { mutableStateOf(TvLanSetupServer.syncCode) }
                        var peerUrlInput by remember { mutableStateOf("") }
                        var peerCodeInput by remember { mutableStateOf("") }
                        var codeSyncing by remember { mutableStateOf(false) }

                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CsColors.Surface).padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("Configuration Rapide Téléphone (QR Code) & Code Sync 6 chiffres", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Démarrez le serveur LAN directement sur cette TV, puis scannez le QR code avec votre téléphone pour saisir vos comptes IPTV (Xtream / M3U / Stalker), Stremio, Plex/Jellyfin/Emby ou transférer une config chiffrée AES-GCM.",
                                color = CsColors.TextMuted,
                                fontSize = 13.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                TvButton(
                                    label = if (serverUrl != null) "Arrêter le serveur TV" else "Démarrer le serveur QR LAN",
                                    primary = serverUrl == null,
                                    onClick = {
                                        if (serverUrl != null) {
                                            TvLanSetupServer.stop()
                                            serverUrl = null
                                            onToast("Serveur Setup TV arrêté")
                                        } else {
                                            serverUrl = TvLanSetupServer.start()
                                            syncCode = TvLanSetupServer.syncCode
                                            onToast(if (serverUrl != null) "Serveur prêt sur $serverUrl" else "Impossible de démarrer le serveur LAN")
                                        }
                                    },
                                )
                                if (serverUrl != null) {
                                    TvButton("Nouveau code", onClick = {
                                        syncCode = TvLanSetupServer.regenerateCode()
                                        onToast("Nouveau code généré : $syncCode")
                                    })
                                }
                            }
                            if (serverUrl != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TvQrImage(serverUrl!!, Modifier.size(160.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Adresse à ouvrir sur le téléphone :", color = CsColors.TextMuted, fontSize = 12.sp)
                                        Text(serverUrl!!, color = CsColors.Primary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        Text("Code de synchro chiffré AES-GCM :", color = CsColors.TextMuted, fontSize = 12.sp)
                                        Box(
                                            Modifier.clip(RoundedCornerShape(10.dp)).background(CsColors.SurfaceHigh)
                                                .padding(horizontal = 20.dp, vertical = 8.dp),
                                        ) {
                                            Text(syncCode, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 6.sp, color = Color.White)
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(peerUrlInput, { peerUrlInput = it }, label = { Text("URL pair LAN (http://192.168.x.x:8788)") }, singleLine = true, modifier = Modifier.weight(1.4f))
                                OutlinedTextField(peerCodeInput, { peerCodeInput = it.filter(Char::isDigit).take(6) }, label = { Text("Code 6 chiffres") }, singleLine = true, modifier = Modifier.weight(0.7f))
                                TvButton(if (codeSyncing) "Sync…" else "Importer", primary = true, onClick = {
                                    if (codeSyncing) return@TvButton
                                    codeSyncing = true
                                    scope.launch {
                                        runCatching { TvCompanionClient.syncWithSixDigitCode(peerUrlInput, peerCodeInput) }
                                            .onSuccess { msg -> TvHomeState.reset(); onToast(msg) }
                                            .onFailure { onToast("Échec : ${it.message}") }
                                        codeSyncing = false
                                    }
                                })
                            }
                        }
                    }

                    item(key = "pc-bridge") {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CsColors.Surface).padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("MonCloudi Sync LAN & Pont PC", style = MaterialTheme.typography.titleMedium, color = Color.White)
                            Text(
                                "Activez « MonCloudi Sync & Pont PC » sur votre PC (Paramètres → Général), puis saisissez son adresse et son jeton ci-dessous pour synchroniser vos profils, comptes (Stremio, IPTV, Plex, Jellyfin, Nuvio) et bibliothèque, et accéder aux extensions/torrents du PC.",
                                color = CsColors.TextMuted, fontSize = 13.sp,
                            )
                            OutlinedTextField(pcHostInput, { pcHostInput = it }, label = { Text("Adresse du PC (ex : http://192.168.1.10:8787)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(pcTokenInput, { pcTokenInput = it }, label = { Text("Jeton d'appairage") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvButton(if (pcSyncing) "Synchronisation…" else "Synchroniser & connecter le Pont PC", primary = true, onClick = {
                                    if (pcSyncing) return@TvButton
                                    pcSyncing = true
                                    scope.launch {
                                        runCatching { TvCompanionClient.syncFromPc(pcHostInput, pcTokenInput) }
                                            .onSuccess { msg -> TvHomeState.reset(); onToast(msg) }
                                            .onFailure { onToast("Échec : ${it.message}") }
                                        pcSyncing = false
                                    }
                                })
                                if (s.companionHostUrl.isNotBlank()) {
                                    TvButton("Déconnecter", onClick = {
                                        TvStore.updateSettings { it.copy(companionHostUrl = "", companionToken = "") }
                                        pcHostInput = ""; pcTokenInput = ""
                                        scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                        onToast("Pont PC déconnecté")
                                    })
                                }
                            }
                        }
                    }
                }

                TvAddonTab.Iptv -> {
                    item {
                        TvButton("Ajouter un compte IPTV", primary = true, onClick = {
                            editingIptv = IptvAccount(id = UUID.randomUUID().toString().take(8))
                            editingIptvIsNew = true
                        }) { fg ->
                            Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    if (s.iptvAccounts.isEmpty()) {
                        item { MessageBox("Aucun compte IPTV", "Ajoutez un compte Xtream Codes ou une playlist .m3u.", Modifier.fillMaxWidth().padding(top = 20.dp)) }
                    } else {
                        items(s.iptvAccounts, key = { "ip:${it.id}" }) { acc ->
                            UnifiedAddonCard(
                                title = acc.name,
                                subtitle = "${acc.type.name} · ${acc.url}",
                                badge = "IPTV",
                                badgeColor = Color(0xFF009688),
                                statusText = if (acc.enabled) "Actif et synchronisé" else "Désactivé",
                                statusOk = acc.enabled,
                                icon = { Icon(Icons.Default.LiveTv, null, tint = Color(0xFF009688)) },
                            ) {
                                TvButton("Tester", onClick = {
                                    scope.launch {
                                        onToast("Test de ${acc.name}…")
                                        val res = runCatching { IptvProvider.test(acc) }
                                        onToast(res.getOrElse { "Échec : ${it.message}" })
                                    }
                                }, padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp))
                                TvFocusBox(onClick = {
                                    editingIptv = acc
                                    editingIptvIsNew = false
                                }, modifier = Modifier.size(38.dp)) {
                                    Icon(Icons.Default.Edit, "Modifier", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                TvFocusBox(onClick = {
                                    TvStore.updateSettings { st -> st.copy(iptvAccounts = st.iptvAccounts.filterNot { it.id == acc.id }) }
                                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                                }, modifier = Modifier.size(38.dp)) {
                                    Icon(Icons.Default.Delete, "Supprimer", tint = CsColors.Error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Browse plugins inside CloudStream repository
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
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CsColors.SurfaceHigh).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("${pl.name} v${pl.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    pl.language?.let { Text(it.uppercase(), color = CsColors.TextMuted, fontSize = 11.sp) }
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
                                                .onSuccess {
                                                    TvHomeState.reset()
                                                    onToast("${pl.name} installée !")
                                                }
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
                        TvStore.updateSettings { st ->
                            st.copy(
                                stremioAddons = st.stremioAddons.filterNot { it.manifestUrl.equals(normalized, true) } +
                                    StremioAddonEntry(normalized, manifest.name, true),
                            )
                        }
                        BuiltinProviders.reload()
                        TvHomeState.reset()
                        onToast("Addon ${manifest.name} ajouté")
                        showAddStremio = false
                    }
                }) { Text(if (busy) "Vérification…" else "Ajouter") }
            },
            dismissButton = { TextButton(onClick = { showAddStremio = false }) { Text("Annuler") } },
        )
    }

    // Add / Edit IPTV account dialog (full PC fields + Stalker/Ministra MAC support)
    editingIptv?.let { target ->
        var type by remember(target) { mutableStateOf(target.type) }
        var name by remember(target) { mutableStateOf(target.name) }
        var url by remember(target) { mutableStateOf(target.url) }
        var user by remember(target) { mutableStateOf(target.username) }
        var pass by remember(target) { mutableStateOf(target.password) }
        var mac by remember(target) { mutableStateOf(target.macAddress) }
        var showLive by remember(target) { mutableStateOf(target.showLive) }
        var showMovies by remember(target) { mutableStateOf(target.showMovies) }
        var showSeries by remember(target) { mutableStateOf(target.showSeries) }
        var hiddenKw by remember(target) { mutableStateOf(target.hiddenKeywords) }

        AlertDialog(
            onDismissRequest = { editingIptv = null },
            title = { Text(if (editingIptvIsNew) "Ajouter un compte IPTV" else "Modifier ${target.name}") },
            text = {
                Column(Modifier.width(500.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvFilterPill("Xtream Codes", selected = type == IptvType.XTREAM, onClick = { type = IptvType.XTREAM })
                        TvFilterPill("Playlist M3U", selected = type == IptvType.M3U, onClick = { type = IptvType.M3U })
                        TvFilterPill("Stalker / Ministra", selected = type == IptvType.STALKER, onClick = { type = IptvType.STALKER })
                    }
                    OutlinedTextField(name, { name = it }, label = { Text("Nom (ex : Mon IPTV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        url,
                        { url = it },
                        label = {
                            Text(
                                when (type) {
                                    IptvType.XTREAM -> "Serveur (http://serveur:port)"
                                    IptvType.M3U -> "URL de la playlist .m3u"
                                    IptvType.STALKER -> "Portail Stalker (http://portail/c/ ou portal.php)"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (type == IptvType.XTREAM) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(user, { user = it }, label = { Text("Identifiant") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
                        }
                    } else if (type == IptvType.STALKER) {
                        OutlinedTextField(mac, { mac = it }, label = { Text("Adresse MAC (ex : 00:1A:79:XX:XX:XX)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(showLive, { showLive = it }); Text("Direct", fontSize = 13.sp) }
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(showMovies, { showMovies = it }); Text("Films", fontSize = 13.sp) }
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(showSeries, { showSeries = it }); Text("Séries", fontSize = 13.sp) }
                    }
                    OutlinedTextField(hiddenKw, { hiddenKw = it }, label = { Text("Mots-clés masqués (ex : DE, IT, SD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = url.isNotBlank(), onClick = {
                    val savedAcc = target.copy(
                        name = name.trim().ifBlank { "IPTV" },
                        type = type,
                        url = url.trim(),
                        username = user.trim(),
                        password = pass.trim(),
                        macAddress = mac.trim().uppercase(),
                        showLive = showLive,
                        showMovies = showMovies,
                        showSeries = showSeries,
                        hiddenKeywords = hiddenKw.trim(),
                    )
                    TvStore.updateSettings { st ->
                        val next = if (editingIptvIsNew) st.iptvAccounts + savedAcc else st.iptvAccounts.map { if (it.id == savedAcc.id) savedAcc else it }
                        st.copy(iptvAccounts = next)
                    }
                    scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                    onToast("Compte ${savedAcc.name} enregistré")
                    editingIptv = null
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { editingIptv = null }) { Text("Annuler") } },
        )
    }

    if (showPlexDialog) {
        TvPlexLinkDialog(
            onDismiss = { showPlexDialog = false },
            onSaved = { acc ->
                TvStore.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts + acc) }
                showPlexDialog = false
                scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                onToast("Serveur Plex « ${acc.name} » connecté")
            },
        )
    }

    if (showJellyfinDialog) {
        TvJellyfinDialog(
            onDismiss = { showJellyfinDialog = false },
            onSaved = { acc ->
                TvStore.updateSettings { st -> st.copy(mediaServerAccounts = st.mediaServerAccounts + acc) }
                showJellyfinDialog = false
                scope.launch { BuiltinProviders.reload(); TvHomeState.reset() }
                onToast("Serveur Jellyfin « ${acc.name} » connecté")
            },
        )
    }

    if (showStremioQrLogin) {
        TvStremioQrLoginDialog(
            onDismiss = { showStremioQrLogin = false },
            onSynced = { email, count ->
                showStremioQrLogin = false
                TvHomeState.reset()
                onToast("Connecté à $email · $count addon(s) synchronisé(s)")
            },
        )
    }

    if (showStremioEmailLogin) {
        TvStremioEmailLoginDialog(
            onDismiss = { showStremioEmailLogin = false },
            onSynced = { email, count ->
                showStremioEmailLogin = false
                TvHomeState.reset()
                onToast("Connecté à $email · $count addon(s) synchronisé(s)")
            },
        )
    }

    if (showStremioLogout) {
        var removeSynced by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showStremioLogout = false },
            title = { Text("Déconnecter le compte Stremio") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Déconnecter ${s.stremioAccount?.email ?: "ce compte Stremio"} ?", color = CsColors.TextMuted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = removeSynced, onCheckedChange = { removeSynced = it })
                        Text("Supprimer aussi les addons synchronisés de ce compte", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showStremioLogout = false
                    scope.launch {
                        TvStremioAccountClient.logout(removeSyncedAddons = removeSynced)
                        TvHomeState.reset()
                        onToast("Compte Stremio déconnecté")
                    }
                }) { Text("Déconnecter") }
            },
            dismissButton = { TextButton(onClick = { showStremioLogout = false }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun TvStremioQrLoginDialog(
    onDismiss: () -> Unit,
    onSynced: (email: String, count: Int) -> Unit,
) {
    var session by remember { mutableStateOf<TvStremioAccountClient.LinkSession?>(null) }
    var status by remember { mutableStateOf("Génération du code Stremio…") }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        session = null
        error = null
        status = "Génération du code Stremio…"
        try {
            val created = TvStremioAccountClient.createLinkCode()
            session = created
            status = "En attente de validation sur link.stremio.com…"
            repeat(75) {
                delay(4000)
                val key = TvStremioAccountClient.pollLinkCode(created.code)
                if (key != null) {
                    status = "Connexion confirmée ! Synchronisation des addons…"
                    val acc = TvStremioAccountClient.fetchUser(key)
                    val res = TvStremioAccountClient.syncAccount(acc)
                    onSynced(acc.email, res.totalRemote)
                    return@LaunchedEffect
                }
            }
            error = "Le code a expiré. Générez un nouveau code."
        } catch (t: Throwable) {
            error = t.message ?: "Impossible de joindre link.stremio.com"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connexion rapide Stremio") },
        text = {
            Column(
                Modifier.width(460.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val s = session
                if (error != null) {
                    Text(error!!, color = CsColors.Error, fontSize = 14.sp)
                    TvButton("Nouveau code", primary = true, onClick = { attempt++ })
                } else if (s == null) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Text(status, color = CsColors.TextMuted, fontSize = 13.sp)
                } else {
                    Text(
                        "1. Scannez ce QR code avec votre téléphone ou ouvrez ${s.link}\n2. Validez avec votre compte Stremio.",
                        color = CsColors.TextMuted,
                        fontSize = 13.sp,
                    )
                    TvQrImage(s.link, Modifier.size(190.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(CsColors.SurfaceHigh)
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    ) {
                        Text(s.code, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 8.sp, color = Color.White)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF7B61FF)))
                        Text(status, color = CsColors.TextMuted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun TvStremioEmailLoginDialog(
    onDismiss: () -> Unit,
    onSynced: (email: String, count: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text("Connexion au compte Stremio") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Seul le jeton de session Stremio est conservé pour synchroniser vos addons.",
                    color = CsColors.TextMuted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(email, { email = it; error = null }, label = { Text("E-mail Stremio") }, singleLine = true, enabled = !loading, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it; error = null }, label = { Text("Mot de passe") }, singleLine = true, enabled = !loading, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if (error != null) Text(error!!, color = CsColors.Error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = !loading && email.isNotBlank() && password.isNotBlank(), onClick = {
                loading = true
                error = null
                scope.launch {
                    runCatching {
                        val acc = TvStremioAccountClient.login(email, password)
                        val res = TvStremioAccountClient.syncAccount(acc)
                        onSynced(acc.email, res.totalRemote)
                    }.onFailure {
                        error = it.message ?: "Connexion impossible"
                        loading = false
                    }
                }
            }) { Text(if (loading) "Synchronisation…" else "Se connecter") }
        },
        dismissButton = { TextButton(enabled = !loading, onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
private fun TvPlexLinkDialog(onDismiss: () -> Unit, onSaved: (MediaServerAccount) -> Unit) {
    val clientId = remember { UUID.randomUUID().toString() }
    var pin by remember { mutableStateOf<TvPlexClient.Pin?>(null) }
    var token by remember { mutableStateOf("") }
    var userName by remember { mutableStateOf("") }
    var servers by remember { mutableStateOf<List<TvPlexClient.Server>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val created = TvPlexClient.createPin(clientId)
            pin = created
            repeat(80) {
                delay(3_000)
                val tok = TvPlexClient.pollPin(clientId, created.id)
                if (!tok.isNullOrBlank()) {
                    token = tok
                    userName = TvPlexClient.userName(tok, clientId).orEmpty()
                    servers = TvPlexClient.servers(tok, clientId)
                    return@LaunchedEffect
                }
            }
            error = "Code Plex expiré."
        } catch (t: Throwable) {
            error = t.message ?: "Impossible de contacter plex.tv"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connecter Plex") },
        text = {
            Column(Modifier.width(460.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    error != null -> Text(error!!, color = CsColors.Error)
                    servers.isNotEmpty() -> {
                        Text("Choisissez votre serveur Plex :", color = CsColors.TextMuted)
                        servers.forEach { srv ->
                            TvButton("${srv.name} (${if (srv.local) "LAN" else "Distant"})", primary = true, modifier = Modifier.fillMaxWidth(), onClick = {
                                onSaved(
                                    MediaServerAccount(
                                        id = UUID.randomUUID().toString().take(8),
                                        kind = MediaServerKind.PLEX,
                                        name = srv.name,
                                        serverUrl = srv.url,
                                        alternateUrls = srv.alternateUrls,
                                        accessToken = token,
                                        userName = userName,
                                        clientId = clientId,
                                    ),
                                )
                            })
                        }
                    }
                    pin != null -> {
                        Text("Scannez ce QR ou entrez le code sur plex.tv/link :", color = CsColors.TextMuted, fontSize = 13.sp)
                        TvQrImage("https://plex.tv/link/?pin=${pin!!.code}", Modifier.size(180.dp))
                        Text(pin!!.code, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 8.sp, color = Color.White)
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    else -> CircularProgressIndicator(Modifier.size(28.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun TvJellyfinDialog(onDismiss: () -> Unit, onSaved: (MediaServerAccount) -> Unit) {
    val scope = rememberCoroutineScope()
    val clientId = remember { UUID.randomUUID().toString() }
    var serverKind by remember { mutableStateOf(MediaServerKind.JELLYFIN) }
    var url by remember { mutableStateOf("http://") }
    var mode by remember { mutableStateOf("quickconnect") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var discovered by remember { mutableStateOf<List<TvJellyfinClient.DiscoveredServer>>(emptyList()) }
    var qc by remember { mutableStateOf<TvJellyfinClient.QuickConnectSession?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun done(auth: TvJellyfinClient.Auth) {
        onSaved(
            MediaServerAccount(
                id = UUID.randomUUID().toString().take(8),
                kind = serverKind,
                name = listOf(auth.serverName, auth.userName).filter { it.isNotBlank() }.joinToString(" · "),
                serverUrl = url.trim().trimEnd('/'),
                accessToken = auth.token,
                userId = auth.userId,
                userName = auth.userName,
                clientId = clientId,
            ),
        )
    }

    LaunchedEffect(Unit) {
        discovered = TvJellyfinClient.discoverLanServers()
        if (url == "http://" && discovered.isNotEmpty()) url = discovered.first().address
    }

    LaunchedEffect(qc) {
        val sess = qc ?: return@LaunchedEffect
        repeat(80) {
            delay(3_000)
            val auth = runCatching { TvJellyfinClient.pollQuickConnect(url, clientId, sess.secret) }.getOrNull()
            if (auth != null) {
                done(auth)
                return@LaunchedEffect
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connecter Jellyfin / Emby") },
        text = {
            Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFilterPill("Jellyfin", selected = serverKind == MediaServerKind.JELLYFIN, onClick = { serverKind = MediaServerKind.JELLYFIN })
                    TvFilterPill("Emby Server", selected = serverKind == MediaServerKind.EMBY, onClick = {
                        serverKind = MediaServerKind.EMBY
                        mode = "password"
                        qc = null
                    })
                }
                OutlinedTextField(url, { url = it; qc = null }, label = { Text("Adresse (http://192.168.x.x:8096)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (discovered.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        discovered.forEach { d -> TvFilterPill(d.name, selected = url.trimEnd('/') == d.address, onClick = { url = d.address; qc = null }) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvFilterPill("Quick Connect (code)", selected = mode == "quickconnect", onClick = { mode = "quickconnect"; error = null })
                    TvFilterPill("Identifiant / Mot de passe", selected = mode == "password", onClick = { mode = "password"; qc = null; error = null })
                }
                if (mode == "quickconnect") {
                    if (qc == null) {
                        Text("Générez un code à 6 chiffres et validez-le dans Jellyfin (Connexion rapide).", color = CsColors.TextMuted, fontSize = 13.sp)
                    } else {
                        Text(qc!!.code, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 6.sp, color = Color.White)
                        Text("En attente de validation dans Jellyfin…", color = CsColors.TextMuted, fontSize = 12.sp)
                    }
                } else {
                    OutlinedTextField(user, { user = it }, label = { Text("Identifiant") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
                if (error != null) Text(error!!, color = CsColors.Error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            if (mode == "quickconnect") {
                if (qc == null) {
                    TextButton(enabled = !busy && url.length > 7, onClick = {
                        busy = true; error = null
                        scope.launch {
                            runCatching { TvJellyfinClient.quickConnectInitiate(url, clientId) }
                                .onSuccess { qc = it }
                                .onFailure { error = it.message }
                            busy = false
                        }
                    }) { Text(if (busy) "Demande…" else "Générer le code") }
                }
            } else {
                TextButton(enabled = !busy && url.length > 7 && user.isNotBlank(), onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching { TvJellyfinClient.authenticate(url, clientId, user, pass) }
                            .onSuccess { done(it) }
                            .onFailure { error = it.message }
                        busy = false
                    }
                }) { Text(if (busy) "Connexion…" else "Connecter") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
internal fun TvQrImage(text: String, modifier: Modifier = Modifier) {
    val qr = remember(text) { QrCode.encodeText(text, QrCode.Ecc.MEDIUM) }
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).background(Color.White).padding(10.dp)) {
        val cell = size.minDimension / qr.size
        for (y in 0 until qr.size) for (x in 0 until qr.size) {
            if (qr.getModule(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
private fun AddCloudStreamRepoBar(
    value: String,
    onChange: (String) -> Unit,
    adding: Boolean,
    onAdd: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Ajouter un dépôt CloudStream", style = MaterialTheme.typography.titleMedium, color = Color.White)
        Text(
            "Collez l'adresse d'un dépôt (repo.json ou lien cloudstreamrepo://) ou tapez son code court.",
            color = CsColors.TextMuted,
            fontSize = 12.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                placeholder = { Text("Code court, https://…/repo.json ou cloudstreamrepo://…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TvButton(if (adding) "Ajout…" else "Ajouter", primary = value.isNotBlank() && !adding, onClick = onAdd)
        }
    }
}
