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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.LiveTv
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.IptvType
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class TvAddonTab(val label: String) {
    All("Tous mes addons"),
    CloudStream("CloudStream"),
    Stremio("Stremio"),
    Iptv("IPTV"),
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
    var editingIptv by remember { mutableStateOf<IptvAccount?>(null) }
    var editingIptvIsNew by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val totalCount = s.installedPlugins.size + s.stremioAddons.size + s.iptvAccounts.size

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
                    BuiltinProviders.reload()
                    TvHomeState.reset()
                    onToast(if (updated == 0) "Addons synchronisés et à jour" else "$updated extension(s) mise(s) à jour")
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
            TvFilterPill("IPTV (${s.iptvAccounts.size})", selected = activeTab == TvAddonTab.Iptv, onClick = { activeTab = TvAddonTab.Iptv })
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
                            UnifiedAddonCard(
                                title = acc.name,
                                subtitle = (if (acc.type == IptvType.XTREAM) "Xtream Codes · TV, Films & Séries · " else "Playlist M3U · ") + acc.url,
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
                    item {
                        TvButton("Ajouter un addon Stremio", primary = true, onClick = { showAddStremio = true }) { fg ->
                            Icon(Icons.Default.Add, null, tint = fg, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    if (s.stremioAddons.isEmpty()) {
                        item { MessageBox("Aucun addon Stremio", "Collez un lien manifest.json (https:// ou stremio://).", Modifier.fillMaxWidth().padding(top = 20.dp)) }
                    } else {
                        items(s.stremioAddons, key = { "st:${it.manifestUrl}" }) { entry ->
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

    // Add / Edit IPTV account dialog (full PC fields: type, URL, creds, Live/Films/Séries, hiddenKeywords)
    editingIptv?.let { target ->
        var type by remember(target) { mutableStateOf(target.type) }
        var name by remember(target) { mutableStateOf(target.name) }
        var url by remember(target) { mutableStateOf(target.url) }
        var user by remember(target) { mutableStateOf(target.username) }
        var pass by remember(target) { mutableStateOf(target.password) }
        var showLive by remember(target) { mutableStateOf(target.showLive) }
        var showMovies by remember(target) { mutableStateOf(target.showMovies) }
        var showSeries by remember(target) { mutableStateOf(target.showSeries) }
        var hiddenKw by remember(target) { mutableStateOf(target.hiddenKeywords) }

        AlertDialog(
            onDismissRequest = { editingIptv = null },
            title = { Text(if (editingIptvIsNew) "Ajouter un compte IPTV" else "Modifier ${target.name}") },
            text = {
                Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvFilterPill("Xtream Codes", selected = type == IptvType.XTREAM, onClick = { type = IptvType.XTREAM })
                        TvFilterPill("Playlist M3U", selected = type == IptvType.M3U, onClick = { type = IptvType.M3U })
                    }
                    OutlinedTextField(name, { name = it }, label = { Text("Nom (ex : Mon IPTV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        url,
                        { url = it },
                        label = { Text(if (type == IptvType.XTREAM) "Serveur (http://serveur:port)" else "URL de la playlist .m3u") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (type == IptvType.XTREAM) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(user, { user = it }, label = { Text("Identifiant") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
                        }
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
