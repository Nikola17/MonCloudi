package com.moncloudi.tv.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.IptvChannel
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.TvLinkResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private enum class MultiLiveLayout(val label: String, val slotCount: Int) {
    Split2("2 écrans", 2),
    Grid4("Grille 2×2", 4),
    MainPlus3("1 + 3", 4),
}

private data class MultiSlot(
    val provider: IptvProvider,
    val channel: IptvChannel,
)

/**
 * Multiview Live TV Screen:
 * Watch 2 or 4 live IPTV channels simultaneously (2-split, 2×2 grid, or 1+3 layout)
 * using lightweight low-buffer ExoPlayer instances.
 * - Click / OK on any tile switches active audio to that tile
 * - Swap button changes the channel in any tile
 * - Fullscreen button opens that channel directly in the Cinema Player!
 */
@OptIn(UnstableApi::class)
@Composable
fun TvMultiLiveScreen(
    onBack: () -> Unit,
    onPlaySession: (PlaySession) -> Unit,
    onToast: (String) -> Unit,
) {
    val iptvProviders = remember(TvPluginManager.revision) { TvPluginManager.providers.filterIsInstance<IptvProvider>() }
    var allChannels by remember { mutableStateOf<List<MultiSlot>?>(null) }
    var layout by remember { mutableStateOf(MultiLiveLayout.Split2) }
    var activeAudioIndex by remember { mutableIntStateOf(0) }
    val slots = remember { mutableStateListOf<MultiSlot?>(null, null, null, null) }
    var pickingSlot by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(iptvProviders) {
        val loaded = withContext(Dispatchers.IO) {
            iptvProviders.flatMap { p ->
                runCatching { p.liveChannels() }.getOrDefault(emptyList())
                    .filterNot { it.isRadio }
                    .map { MultiSlot(p, it) }
            }
        }
        allChannels = loaded
        for (i in 0 until 4) {
            if (slots[i] == null && i < loaded.size) slots[i] = loaded[i]
        }
    }

    fun expandFullscreen(slot: MultiSlot) {
        TvAppScope.launch {
            onToast("Ouverture plein écran : ${slot.channel.name}…")
            val (links, subs) = TvLinkResolver.resolve(slot.provider, slot.channel.streamUrl, isLive = true)
            if (links.isEmpty()) {
                onToast("Flux indisponible")
                return@launch
            }
            onPlaySession(
                PlaySession(
                    title = slot.channel.name,
                    subtitle = slot.channel.group,
                    apiName = slot.provider.name,
                    itemUrl = "iptv://${slot.provider.account.id}/${slot.channel.id}",
                    posterUrl = slot.channel.logo,
                    type = TvType.Live,
                    episodeData = slot.channel.streamUrl,
                    links = links,
                    subtitles = subs,
                    isLive = true,
                ),
            )
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        ScreenHeader("Multi-Live (Multivue)", onBack = onBack) {
            MultiLiveLayout.entries.forEach { mode ->
                TvFilterPill(mode.label, selected = layout == mode, onClick = {
                    layout = mode
                    if (activeAudioIndex >= mode.slotCount) activeAudioIndex = 0
                })
            }
        }

        val list = allChannels
        when {
            iptvProviders.isEmpty() -> MessageBox("Aucun compte IPTV configuré", "Ajoutez un compte IPTV dans Addons pour utiliser le mode Multi-Live.")
            list == null -> LoadingBox("Chargement des chaînes en direct…")
            list.isEmpty() -> MessageBox("Aucune chaîne en direct disponible")
            else -> {
                val activeCount = layout.slotCount
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    when (layout) {
                        MultiLiveLayout.Split2 -> {
                            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (i in 0 until 2) {
                                    MultiLiveTile(
                                        slot = slots[i],
                                        isAudioActive = activeAudioIndex == i,
                                        onSelectAudio = { activeAudioIndex = i },
                                        onChangeChannel = { pickingSlot = i },
                                        onExpand = { slots[i]?.let(::expandFullscreen) },
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                }
                            }
                        }
                        MultiLiveLayout.Grid4 -> {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (i in 0 until 2) {
                                        MultiLiveTile(
                                            slot = slots[i],
                                            isAudioActive = activeAudioIndex == i,
                                            onSelectAudio = { activeAudioIndex = i },
                                            onChangeChannel = { pickingSlot = i },
                                            onExpand = { slots[i]?.let(::expandFullscreen) },
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        )
                                    }
                                }
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (i in 2 until 4) {
                                        MultiLiveTile(
                                            slot = slots[i],
                                            isAudioActive = activeAudioIndex == i,
                                            onSelectAudio = { activeAudioIndex = i },
                                            onChangeChannel = { pickingSlot = i },
                                            onExpand = { slots[i]?.let(::expandFullscreen) },
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        )
                                    }
                                }
                            }
                        }
                        MultiLiveLayout.MainPlus3 -> {
                            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MultiLiveTile(
                                    slot = slots[0],
                                    isAudioActive = activeAudioIndex == 0,
                                    onSelectAudio = { activeAudioIndex = 0 },
                                    onChangeChannel = { pickingSlot = 0 },
                                    onExpand = { slots[0]?.let(::expandFullscreen) },
                                    modifier = Modifier.weight(2.2f).fillMaxHeight(),
                                )
                                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (i in 1 until activeCount) {
                                        MultiLiveTile(
                                            slot = slots[i],
                                            isAudioActive = activeAudioIndex == i,
                                            onSelectAudio = { activeAudioIndex = i },
                                            onChangeChannel = { pickingSlot = i },
                                            onExpand = { slots[i]?.let(::expandFullscreen) },
                                            modifier = Modifier.weight(1f).fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Channel picker modal for a slot
    pickingSlot?.let { slotIdx ->
        var query by remember { mutableStateOf("") }
        val pool = remember(allChannels, query) {
            val q = query.trim().lowercase()
            allChannels.orEmpty().filter {
                q.isEmpty() || it.channel.name.lowercase().contains(q) || it.channel.group.lowercase().contains(q)
            }.take(80)
        }
        AlertDialog(
            onDismissRequest = { pickingSlot = null },
            title = { Text("Choisir une chaîne (écran ${slotIdx + 1})") },
            text = {
                Column(Modifier.width(480.dp).height(380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, placeholder = { Text("Rechercher une chaîne…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(pool, key = { "${it.provider.name}|${it.channel.id}" }) { cand ->
                            TvFocusBox(
                                onClick = {
                                    slots[slotIdx] = cand
                                    pickingSlot = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Default.LiveTv, null, tint = CsColors.Primary, modifier = Modifier.size(18.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(cand.channel.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(cand.channel.group, color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingSlot = null }) { Text("Fermer") } },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MultiLiveTile(
    slot: MultiSlot?,
    isAudioActive: Boolean,
    onSelectAudio: () -> Unit,
    onChangeChannel: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val okHttp = remember {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    val player = remember {
        val lc = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2_500, 8_000, 1_000, 2_000)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(lc)
            .build().apply {
                playWhenReady = true
                volume = 0f
            }
    }

    LaunchedEffect(isAudioActive) {
        player.volume = if (isAudioActive) 1f else 0f
    }

    LaunchedEffect(slot?.channel?.id, slot?.provider?.name) {
        val current = slot ?: return@LaunchedEffect
        val (links, _) = TvLinkResolver.resolve(current.provider, current.channel.streamUrl, isLive = true)
        val first = links.firstOrNull() ?: return@LaunchedEffect
        val hdrs = buildMap {
            put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) MonCloudiTV/5.0")
            putAll(first.headers)
        }
        val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(okHttp).setDefaultRequestProperties(hdrs))
        val item = MediaItem.Builder().setUri(Uri.parse(first.url)).apply { first.mimeType?.let(::setMimeType) }.build()
        player.setMediaSource(factory.createMediaSource(item))
        player.prepare()
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0A0A10))
            .border(
                if (isAudioActive) 2.5.dp else 1.dp,
                if (isAudioActive) CsColors.Primary else Color.White.copy(alpha = 0.16f),
                RoundedCornerShape(10.dp),
            ),
    ) {
        if (slot != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        this.player = player
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Bottom control bar inside tile
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.68f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TvFocusBox(
                onClick = onSelectAudio,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(6.dp),
                containerColor = if (isAudioActive) CsColors.Primary.copy(alpha = 0.35f) else Color.Transparent,
                focusedColor = CsColors.Primary,
                unfocusedBorderColor = Color.Transparent,
                focusScale = 1.02f,
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        if (isAudioActive) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                        null,
                        tint = if (isAudioActive) Color.White else CsColors.TextMuted,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        slot?.channel?.name ?: "Aucune chaîne",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TvFocusBox(
                onClick = onChangeChannel,
                shape = CircleShape,
                containerColor = CsColors.SurfaceHigh.copy(alpha = 0.85f),
                focusedColor = CsColors.Primary,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Default.SwapHoriz, "Changer de chaîne", tint = Color.White, modifier = Modifier.size(16.dp))
            }
            if (slot != null) {
                TvFocusBox(
                    onClick = onExpand,
                    shape = CircleShape,
                    containerColor = CsColors.SurfaceHigh.copy(alpha = 0.85f),
                    focusedColor = CsColors.Primary,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.Fullscreen, "Plein écran", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
