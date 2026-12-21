package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.NuvioRepoEntry
import com.moncloudi.core.Store
import com.moncloudi.providers.NuvioPlugin
import com.moncloudi.providers.NuvioRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val NuvioGreen = Color(0xFF3DDC97)

/**
 * Nuvio repositories management: add a manifest URL, enable/disable repos and single plugins,
 * refresh in one click. Plugins run sandboxed when a title is played (see NuvioProvider).
 */
@Composable
fun NuvioSection() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings = Store.settings
    val repos = settings.nuvioRepos
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    /** Bumped after every fetch so the plugin lists recompose from the repository cache. */
    var refreshKey by remember { mutableIntStateOf(0) }
    val pluginsOf = remember { mutableStateOf<Map<String, List<NuvioPlugin>>>(emptyMap()) }
    val errors = remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun reloadCache() {
        pluginsOf.value = repos.associate { it.url to NuvioRepository.cached(it.url).orEmpty() }
        errors.value = repos.mapNotNull { repo -> NuvioRepository.errorOf(repo.url)?.let { repo.url to it } }.toMap()
        refreshKey++
    }

    LaunchedEffect(repos, refreshKey) { reloadCache() }

    fun save(list: List<NuvioRepoEntry>) {
        Store.updateSettings { it.copy(nuvioRepos = list) }
    }

    fun add(repoUrl: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val plugins = withContext(Dispatchers.IO) { NuvioRepository.fetch(repoUrl) }
                val normalized = NuvioRepository.normalize(repoUrl)
                val latest = Store.settings.nuvioRepos
                if (latest.none { NuvioRepository.normalize(it.url) == normalized }) {
                    val name = plugins.firstOrNull()?.repoUrl?.let { normalized.substringBefore("/manifest.json").substringAfterLast('/') }
                        ?: normalized
                    save(latest + NuvioRepoEntry(normalized, name.ifBlank { normalized }))
                    nav.toast("Dépôt Nuvio ajouté : ${plugins.size} plugin(s)")
                } else {
                    nav.toast("Dépôt Nuvio déjà installé")
                }
                url = ""
                reloadCache()
            } catch (t: Throwable) {
                nav.toast("Dépôt invalide : ${t.message}")
            } finally {
                busy = false
            }
        }
    }

    fun refresh(repo: NuvioRepoEntry) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val plugins = withContext(Dispatchers.IO) { NuvioRepository.fetch(repo.url) }
                nav.toast("Dépôt « ${repo.name} » à jour : ${plugins.size} plugin(s)")
            } catch (t: Throwable) {
                nav.toast("Échec de la mise à jour : ${t.message}")
            } finally {
                busy = false
                reloadCache()
            }
        }
    }

    fun togglePlugin(plugin: NuvioPlugin, enabled: Boolean) {
        val disabled = Store.settings.disabledNuvioPlugins.toMutableSet()
        if (enabled) disabled.remove(plugin.key) else disabled.add(plugin.key)
        Store.updateSettings { it.copy(disabledNuvioPlugins = disabled.toList()) }
    }

    Column(Modifier.padding(horizontal = 24.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CsColors.Surface)
                .border(1.dp, NuvioGreen.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(NuvioGreen.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Extension, null, tint = NuvioGreen, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Plugins Nuvio (JavaScript)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        "Ajoutez un dépôt Nuvio (manifest.json) : ses scrapers JS s'exécutent dans un bac à sable " +
                            "quand vous lisez un film ou un épisode, et leurs flux rejoignent toutes vos autres sources.",
                        color = CsColors.TextMuted,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            "Ajouter un dépôt Nuvio (adresse du manifest.json ou du dossier qui le contient).",
            color = CsColors.TextMuted, fontSize = 13.sp,
        )
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                url,
                { url = it },
                singleLine = true,
                placeholder = { Text("https://…/manifest.json") },
                modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter) && url.isNotBlank() && !busy) {
                        add(url)
                        true
                    } else false
                },
            )
            Spacer(Modifier.width(12.dp))
            Button(enabled = url.isNotBlank() && !busy, onClick = { add(url) }) { Text("Ajouter") }
            if (busy) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        Spacer(Modifier.height(14.dp))

        repos.forEach { repo ->
            val plugins = pluginsOf.value[repo.url].orEmpty()
            val error = errors.value[repo.url]
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CsColors.Surface)
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Extension, null, tint = NuvioGreen)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(repo.name.ifBlank { repo.url }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            buildString {
                                append(repo.url)
                                if (plugins.isNotEmpty()) append(" · ${plugins.size} plugin(s)")
                            },
                            color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (error != null) {
                            Text(error, color = CsColors.Error, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Switch(repo.enabled, { v -> save(repos.map { if (it == repo) it.copy(enabled = v) else it }) })
                    IconButton(onClick = { refresh(repo) }) { Icon(Icons.Default.Refresh, "Mettre à jour") }
                    IconButton(onClick = { save(repos - repo) }) { Icon(Icons.Default.Delete, "Supprimer") }
                }
                if (repo.enabled && plugins.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    plugins.forEach { plugin ->
                        val enabled = plugin.key !in settings.disabledNuvioPlugins
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 28.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(plugin.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val info = buildList<String> {
                                    if (plugin.types.isNotEmpty()) add(plugin.types.joinToString("/"))
                                    if (plugin.languages.isNotEmpty()) add(plugin.languages.joinToString("/"))
                                }.joinToString(" · ")
                                if (info.isNotBlank()) {
                                    Text(info, color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Switch(enabled, { v -> togglePlugin(plugin, v) })
                        }
                    }
                }
            }
        }
    }
}
