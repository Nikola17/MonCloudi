package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Store
import com.moncloudi.player.PlayQueue
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Global toggle state for the `Ctrl+K` Command Palette modal. */
object CommandPaletteState {
    var open by mutableStateOf(false)

    fun toggle() {
        open = !open
    }
}

internal data class PaletteEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val icon: ImageVector,
    val keywords: String = "",
    val action: () -> Unit,
)

internal fun filterPaletteEntries(entries: List<PaletteEntry>, query: String): List<PaletteEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return entries.take(18)
    val terms = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
    return entries.mapNotNull { entry ->
        val hay = "${entry.title} ${entry.subtitle} ${entry.category} ${entry.keywords}".lowercase()
        if (!terms.all { it in hay }) return@mapNotNull null
        val score = when {
            entry.title.lowercase() == q -> 100
            entry.title.lowercase().startsWith(q) -> 80
            q in entry.title.lowercase() -> 60
            else -> 30
        }
        entry to score
    }.sortedByDescending { it.second }.map { it.first }.take(25)
}

/**
 * `Ctrl+K` Command Palette: instant fuzzy launcher across app screens, individual Settings pages,
 * favorite/recent titles, live IPTV channels, and instant global search.
 */
@Composable
fun CommandPaletteOverlay(nav: Navigator) {
    if (!CommandPaletteState.open) return
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selectedIdx by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }
    var iptvChannels by remember { mutableStateOf<List<Pair<IptvProvider, IptvProvider.GuideChannel>>>(emptyList()) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        iptvChannels = withContext(Dispatchers.IO) {
            PluginManager.providers.filterIsInstance<IptvProvider>().flatMap { prov ->
                runCatching { prov.channels() }.getOrDefault(emptyList()).map { ch -> prov to ch }
            }
        }
    }

    fun close() {
        CommandPaletteState.open = false
    }

    val allEntries = remember(Store.library, iptvChannels.size, query) {
        buildList {
            if (query.trim().isNotEmpty()) {
                val trimmed = query.trim()
                add(
                    PaletteEntry(
                        id = "global-search",
                        title = "Rechercher « $trimmed » dans tous les addons",
                        subtitle = "Ouvre la recherche globale instantanée",
                        category = "Recherche",
                        icon = Icons.Default.Search,
                        keywords = trimmed,
                    ) {
                        SearchState.query = trimmed
                        SearchState.pendingSearch = true
                        nav.select(Tab.Search)
                        close()
                    },
                )
            }
            // App screens
            add(PaletteEntry("nav-home", "Accueil", "Page principale", "Écrans", Icons.Default.Home, "home accueil") { nav.select(Tab.Home); close() })
            add(PaletteEntry("nav-sports", "Sports Trak", "Scores en direct & matchs IPTV", "Écrans", AppIcons.Sports, "sport foot nba f1 ufc") { nav.push(Route.Sports); close() })
            add(PaletteEntry("nav-calendar", "Calendrier", "Prochains épisodes (Agenda & Mois)", "Écrans", AppIcons.CalendarMonth, "calendar calendrier sorties") { nav.push(Route.Calendar); close() })
            add(PaletteEntry("nav-guide", "Guide TV", "Grille EPG, replay & rappels", "Écrans", AppIcons.Tv, "tv guide epg iptv direct") { nav.push(Route.TvGuide); close() })
            add(PaletteEntry("nav-multilive", "Multi-Live", "Mosaïque 2 / 4 / 1+3 chaînes", "Écrans", AppIcons.Tv, "multilive mosaique") { nav.push(Route.MultiLive); close() })
            add(PaletteEntry("nav-library", "Bibliothèque", "Favoris, historique & collections", "Écrans", AppIcons.Folder, "library bibliotheque favoris") { nav.select(Tab.Library); close() })
            add(PaletteEntry("nav-downloads", "Téléchargements", "Films et épisodes hors-ligne", "Écrans", AppIcons.Download, "downloads telechargements") { nav.select(Tab.Downloads); close() })
            add(PaletteEntry("nav-addons", "Addons", "CloudStream, Stremio, IPTV & Nuvio", "Écrans", AppIcons.Extension, "addons extensions plugins") { nav.select(Tab.Addons); close() })
            add(PaletteEntry("nav-stats", "Statistiques", "Temps regardé & genres favoris", "Écrans", Icons.Default.Star, "stats statistiques") { nav.push(Route.Stats); close() })
            add(PaletteEntry("nav-settings", "Paramètres", "Configuration de MonCloudi", "Écrans", Icons.Default.Settings, "settings parametres") { nav.select(Tab.Settings); close() })

            // Individual Settings pages
            SettingsPage.entries.forEach { page ->
                add(
                    PaletteEntry(
                        id = "settings-${page.name}",
                        title = page.title,
                        subtitle = "Paramètres → ${page.title}",
                        category = "Paramètres",
                        icon = Icons.Default.Settings,
                        keywords = "parametres settings ${page.name}",
                    ) {
                        nav.push(Route.Settings(page))
                        close()
                    },
                )
            }

            // Favorites & Recents
            val lib = Store.library
            val titles = (lib.favorites + lib.history.map { it.item }).distinctBy { "${it.apiName}|${it.url}" }
            titles.forEach { saved ->
                val isFav = lib.favorites.any { it.apiName == saved.apiName && it.url == saved.url }
                add(
                    PaletteEntry(
                        id = "title-${saved.apiName}|${saved.url}",
                        title = saved.name,
                        subtitle = (if (isFav) "Favori · " else "Récent · ") + saved.apiName,
                        category = if (isFav) "Favoris" else "Récents",
                        icon = if (isFav) Icons.Default.Star else Icons.Default.PlayArrow,
                    ) {
                        nav.open(saved)
                        close()
                    },
                )
            }

            // IPTV live channels
            iptvChannels.forEach { (prov, ch) ->
                add(
                    PaletteEntry(
                        id = "iptv-${prov.name}|${ch.url}",
                        title = ch.name,
                        subtitle = "${ch.category} · ${prov.account.name}",
                        category = "Chaînes IPTV",
                        icon = AppIcons.Tv,
                        keywords = "live direct tv ${ch.category}",
                    ) {
                        close()
                        scope.launch {
                            val resp = runCatching { withContext(Dispatchers.IO) { prov.load(ch.url) } }.getOrNull()
                            if (resp == null || !PlayQueue.play(prov, resp, autoPlay = true)) {
                                nav.toast("Impossible de lancer ${ch.name}")
                            }
                        }
                    },
                )
            }
        }
    }

    val visible = remember(allEntries, query) { filterPaletteEntries(allEntries, query) }
    LaunchedEffect(visible.size, query) { selectedIdx = 0 }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable { close() },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .padding(top = 72.dp)
                .width(640.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF14141C))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                .clickable(enabled = false) {}
                .padding(14.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null, tint = CsColors.Primary) },
                placeholder = { Text("Aller à un écran, paramètre, titre, chaîne IPTV ou rechercher…") },
                trailingIcon = {
                    Text(
                        "Échap",
                        fontSize = 11.sp,
                        color = CsColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Escape -> { close(); true }
                            Key.DirectionDown -> {
                                if (visible.isNotEmpty()) selectedIdx = (selectedIdx + 1) % visible.size
                                true
                            }
                            Key.DirectionUp -> {
                                if (visible.isNotEmpty()) selectedIdx = (selectedIdx - 1 + visible.size) % visible.size
                                true
                            }
                            Key.Enter, Key.NumPadEnter -> {
                                visible.getOrNull(selectedIdx)?.action?.invoke()
                                true
                            }
                            else -> false
                        }
                    },
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Spacer(Modifier.height(6.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                itemsIndexed(visible, key = { i, item -> "$i-${item.id}" }) { idx, entry ->
                    val selected = idx == selectedIdx
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) CsColors.Primary.copy(alpha = 0.24f) else Color.Transparent)
                            .clickable { entry.action() }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(entry.icon, null, tint = if (selected) CsColors.Primary else CsColors.TextMuted, modifier = Modifier.size(20.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(entry.subtitle, fontSize = 12.sp, color = CsColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            entry.category,
                            fontSize = 11.sp,
                            color = CsColors.TextMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
