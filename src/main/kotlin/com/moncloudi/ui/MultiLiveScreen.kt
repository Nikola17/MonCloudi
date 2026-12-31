package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.PlayerKind
import com.moncloudi.core.Store
import com.moncloudi.player.ExternalPlayer
import com.moncloudi.player.LinkResolver
import com.moncloudi.player.MpvIpc
import com.moncloudi.player.PlayQueue
import com.moncloudi.player.PlayRequest
import com.moncloudi.player.PlaybackManager
import com.moncloudi.player.PlayerSurface
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.SwingUtilities

private enum class MosaicLayout { TWO, FOUR, ONE_PLUS_THREE }

/**
 * Canal+ style Multi-Live mosaic: plays 2, 4, or 1+3 (asymmetric primary + 3 side channels)
 * IPTV live channels simultaneously in lightweight embedded mpv tiles (`--hwdec=auto-safe`).
 * Only the active tile plays audio; clicking any tile switches sound instantly, and the expand
 * button opens that channel in the main fullscreen player.
 */
@Composable
fun MultiLiveScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val providers = remember(PluginManager.revision) { PluginManager.providers.filterIsInstance<IptvProvider>() }
    var layout by remember { mutableStateOf(MosaicLayout.FOUR) }
    var activeAudioTile by remember { mutableIntStateOf(0) }
    var pickingTile by remember { mutableStateOf<Int?>(null) }

    data class TileChannel(val provider: IptvProvider, val channel: IptvProvider.GuideChannel)
    val slots = remember { mutableStateListOf<TileChannel?>(null, null, null, null) }
    val allChannels = remember { mutableStateListOf<TileChannel>() }

    LaunchedEffect(providers) {
        val loaded = withContext(Dispatchers.IO) {
            providers.flatMap { p ->
                runCatching { p.channels() }.getOrDefault(emptyList()).map { ch -> TileChannel(p, ch) }
            }
        }
        allChannels.clear()
        allChannels.addAll(loaded)
        // Pre-fill empty slots with the user's pinned favorite channels (or first channels).
        val favUrls = Store.library.channelFavorites.map { it.url }.toSet()
        val preferred = loaded.filter { it.channel.url in favUrls } + loaded.filter { it.channel.url !in favUrls }
        for (i in 0 until 4) {
            if (slots[i] == null && i < preferred.size) slots[i] = preferred[i]
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        ScreenHeader("Multi-Live (Mosaïque TV)", onBack = { nav.back() }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    layout == MosaicLayout.TWO,
                    { layout = MosaicLayout.TWO; if (activeAudioTile >= 2) activeAudioTile = 0 },
                    { Text("2 chaînes") },
                )
                FilterChip(
                    layout == MosaicLayout.ONE_PLUS_THREE,
                    { layout = MosaicLayout.ONE_PLUS_THREE; activeAudioTile = 0 },
                    { Text("1 + 3") },
                )
                FilterChip(
                    layout == MosaicLayout.FOUR,
                    { layout = MosaicLayout.FOUR },
                    { Text("4 chaînes") },
                )
            }
        }

        if (!PlayerSurface.supported || ExternalPlayer.findPlayer(PlayerKind.MPV, Store.settings.playerPath) == null) {
            MessageBox("Multi-Live indisponible", "Le mode Multi-Live nécessite le lecteur mpv intégré (Windows ou Linux).")
            return@Column
        }
        if (providers.isEmpty()) {
            MessageBox("Aucun compte IPTV", "Ajoutez un compte IPTV (Xtream ou M3U) pour regarder plusieurs chaînes en simultané.")
            return@Column
        }

        @Composable
        fun tileAt(idx: Int, mod: Modifier, canPromoteToMain: Boolean = false) {
            val item = slots[idx]
            val audioOn = idx == activeAudioTile
            MultiLiveTile(
                slotIndex = idx,
                modifier = mod,
                provider = item?.provider,
                channel = item?.channel,
                audioActive = audioOn,
                onActivateAudio = { activeAudioTile = idx },
                onPromoteMain = if (canPromoteToMain && item != null) {
                    {
                        val oldMain = slots[0]
                        slots[0] = item
                        slots[idx] = oldMain
                        activeAudioTile = 0
                    }
                } else null,
                onChangeChannel = { pickingTile = idx },
                onClear = { slots[idx] = null },
                onExpandFullscreen = {
                    val chosen = item ?: return@MultiLiveTile
                    scope.launch {
                        val resp = runCatching { withContext(Dispatchers.IO) { chosen.provider.load(chosen.channel.url) } }.getOrNull()
                        if (resp != null) {
                            nav.back()
                            PlayQueue.play(chosen.provider, resp, autoPlay = true)
                        }
                    }
                },
            )
        }

        when (layout) {
            MosaicLayout.ONE_PLUS_THREE -> {
                Row(
                    Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    tileAt(0, Modifier.weight(2.2f).fillMaxHeight())
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        tileAt(1, Modifier.weight(1f).fillMaxWidth(), canPromoteToMain = true)
                        tileAt(2, Modifier.weight(1f).fillMaxWidth(), canPromoteToMain = true)
                        tileAt(3, Modifier.weight(1f).fillMaxWidth(), canPromoteToMain = true)
                    }
                }
            }
            MosaicLayout.TWO, MosaicLayout.FOUR -> {
                val rows = if (layout == MosaicLayout.TWO) listOf(listOf(0, 1)) else listOf(listOf(0, 1), listOf(2, 3))
                Column(Modifier.weight(1f).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    rows.forEach { rowIndices ->
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowIndices.forEach { idx ->
                                tileAt(idx, Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                }
            }
        }
    }

    pickingTile?.let { slotIdx ->
        var filter by remember { mutableStateOf("") }
        val filtered = remember(filter, allChannels.size) {
            val q = filter.trim().lowercase()
            if (q.isBlank()) allChannels.take(80)
            else allChannels.filter { it.channel.name.lowercase().contains(q) || it.channel.category.lowercase().contains(q) }.take(80)
        }
        AlertDialog(
            onDismissRequest = { pickingTile = null },
            title = { Text("Choisir une chaîne (case ${slotIdx + 1})") },
            text = {
                Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        filter, { filter = it }, singleLine = true,
                        label = { Text("Rechercher une chaîne ou catégorie…") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(filtered, key = { "${it.provider.name}|${it.channel.url}" }) { entry ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        slots[slotIdx] = entry
                                        pickingTile = null
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.channel.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${entry.channel.category} · ${entry.provider.account.name}", color = CsColors.TextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingTile = null }) { Text("Fermer") } },
        )
    }
}

@Composable
private fun MultiLiveTile(
    slotIndex: Int,
    modifier: Modifier,
    provider: IptvProvider?,
    channel: IptvProvider.GuideChannel?,
    audioActive: Boolean,
    onActivateAudio: () -> Unit,
    onPromoteMain: (() -> Unit)? = null,
    onChangeChannel: () -> Unit,
    onClear: () -> Unit,
    onExpandFullscreen: () -> Unit,
) {
    var wid by remember { mutableStateOf<Long?>(null) }
    var ipcPath by remember { mutableStateOf<String?>(null) }
    var process by remember { mutableStateOf<Process?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    // Keep mpv mute state synced whenever active tile switches.
    LaunchedEffect(audioActive, ipcPath) {
        val path = ipcPath ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            MpvIpc.send(path, listOf("set_property", "mute", !audioActive))
        }
    }

    // Launch/relaunch lightweight mpv instance whenever channel or canvas handle changes.
    LaunchedEffect(provider, channel?.url, wid) {
        val handle = wid
        val prov = provider
        val ch = channel
        // Stop previous tile process cleanly.
        val prev = process
        val prevIpc = ipcPath
        process = null
        ipcPath = null
        if (prev != null) {
            withContext(Dispatchers.IO) {
                if (prevIpc != null && prev.isAlive) runCatching { MpvIpc.send(prevIpc, listOf("quit", 0)) }
                if (!runCatching { prev.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)) {
                    runCatching { prev.destroyForcibly() }
                }
            }
        }
        if (handle == null || prov == null || ch == null) {
            status = null
            return@LaunchedEffect
        }
        status = "Connexion…"
        val started = withContext(Dispatchers.IO) {
            runCatching {
                val resp = prov.load(ch.url) ?: return@runCatching null
                val queue = PlayQueue.build(resp, emptyList())
                if (queue.isEmpty()) return@runCatching null
                val resolved = LinkResolver.resolve(PlayRequest(prov, resp, queue, 0, autoPlay = true))
                val link = PlaybackManager.bestLink(resolved.links) ?: return@runCatching null
                val mpv = ExternalPlayer.findPlayer(PlayerKind.MPV, Store.settings.playerPath) ?: return@runCatching null
                val ipc = MpvIpc.newServerPath()
                val headers = link.getAllHeaders()
                val ua = headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value ?: com.lagradost.cloudstream3.USER_AGENT
                val referer = headers.entries.firstOrNull { it.key.equals("referer", true) }?.value
                val cmd = mutableListOf(
                    mpv.absolutePath,
                    "--load-scripts=no",
                    "--wid=$handle",
                    "--no-osc",
                    "--osd-level=0",
                    "--input-ipc-server=$ipc",
                    "--mute=${if (audioActive) "no" else "yes"}",
                    "--user-agent=$ua",
                    "--cache=yes",
                    "--demuxer-max-bytes=48MiB",
                    "--network-timeout=15",
                )
                if (referer != null) cmd += "--referrer=$referer"
                headers.filterKeys { !it.equals("user-agent", true) && !it.equals("referer", true) }
                    .forEach { (k, v) -> cmd += "--http-header-fields-append=$k: $v" }
                cmd += ExternalPlayer.performanceArgs(embedded = true)
                cmd += listOf("--", link.url)
                val proc = ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .redirectOutput(File(com.moncloudi.core.AppDirs.logs, "multilive-$slotIndex.log"))
                    .start()
                proc to ipc
            }.getOrNull()
        }
        if (started == null) {
            status = "Flux indisponible"
        } else {
            process = started.first
            ipcPath = started.second
            status = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val p = process
            val ipc = ipcPath
            if (p != null) {
                // Close mpv off the Compose/Swing EDT so socket timeout never stalls the UI.
                Thread({
                    runCatching { if (ipc != null && p.isAlive) MpvIpc.send(ipc, listOf("quit", 0)) }
                    if (!runCatching { p.waitFor(800, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                        runCatching { p.destroyForcibly() }
                    }
                }, "multilive-close-$slotIndex").apply { isDaemon = true }.start()
            }
        }
    }

    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0E0E14))
            .border(
                if (audioActive) 2.5.dp else 1.dp,
                if (audioActive) CsColors.Primary else Color.White.copy(alpha = 0.14f),
                RoundedCornerShape(10.dp),
            ),
    ) {
        // Tile header bar (always clickable above the native video surface).
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF14141E)).clickable { onActivateAudio() }.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                if (audioActive) AppIcons.VolumeUp else AppIcons.VolumeOff,
                "Son",
                tint = if (audioActive) CsColors.Primary else CsColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
            Text(
                channel?.name ?: "Aucune chaîne",
                color = Color.White,
                fontWeight = if (audioActive) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (status != null) Text(status!!, color = CsColors.TextMuted, fontSize = 11.sp)
            if (onPromoteMain != null) {
                TextButton(onClick = onPromoteMain) { Text("Principal", fontSize = 11.sp) }
            }
            TextButton(onClick = onChangeChannel) { Text(if (channel == null) "Choisir" else "Changer", fontSize = 11.sp) }
            if (channel != null) {
                IconButton(onClick = onExpandFullscreen, modifier = Modifier.size(28.dp)) {
                    Icon(AppIcons.Fullscreen, "Plein écran", tint = Color.White, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onClear, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, "Retirer", tint = CsColors.TextMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            if (channel == null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onChangeChannel() }.padding(20.dp)) {
                    Icon(Icons.Default.Add, null, tint = CsColors.TextMuted, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(6.dp))
                    Text("Ajouter une chaîne", color = CsColors.TextMuted, fontSize = 13.sp)
                }
            } else {
                SwingPanel(
                    factory = {
                        object : NativeCanvas() {
                            init { background = java.awt.Color.BLACK }
                            override fun addNotify() {
                                super.addNotify()
                                SwingUtilities.invokeLater {
                                    val id = nativeId().takeIf { it != 0L }
                                    if (id != null) wid = id
                                }
                            }
                            override fun removeNotify() {
                                wid = null
                                super.removeNotify()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
