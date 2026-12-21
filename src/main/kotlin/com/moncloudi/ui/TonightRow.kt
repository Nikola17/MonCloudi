package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.player.PlayQueue
import com.moncloudi.player.Playable
import com.moncloudi.player.PlayRequest
import com.moncloudi.player.PlaybackManager
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.Programme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A channel and what is on it right now, for the « Ce soir à la TV » home row. */
data class TonightEntry(
    val channelName: String,
    val logo: String?,
    val channelUrl: String,
    val current: Programme,
    val next: Programme?,
    val replay: Boolean,
)

/** A [TonightEntry] together with the account that serves the channel. */
data class TonightChannel(val provider: IptvProvider, val entry: TonightEntry)

/**
 * Pure selection for « Ce soir à la TV »: the channels that have a programme on right now,
 * in the order the account gives them, at most [max]. Channels without guide data, or with
 * nothing on at [now], are left out. [replay] says whether the current programme can be
 * restarted (catch-up) on this account.
 */
fun pickTonight(
    channels: List<IptvProvider.GuideChannel>,
    programmes: Map<String, List<Programme>>,
    now: Long,
    max: Int = 12,
    replay: (IptvProvider.GuideChannel, Programme) -> Boolean = { _, _ -> false },
): List<TonightEntry> {
    val result = mutableListOf<TonightEntry>()
    for (channel in channels) {
        if (result.size >= max) break
        val list = channel.epgId?.lowercase()?.let { programmes[it] }.orEmpty()
        val current = list.firstOrNull { it.isOn(now) } ?: continue
        val next = list.firstOrNull { it.start >= now }
        result += TonightEntry(channel.name, channel.logo, channel.url, current, next, replay(channel, current))
    }
    return result
}

/**
 * Loads « Ce soir à la TV » from every IPTV account, on IO. The XMLTV guide is downloaded on
 * first use then cached for 12 hours (same store as the TV guide screen); a failing account
 * is simply skipped.
 */
suspend fun loadTonight(providers: List<IptvProvider>, max: Int = 12): List<TonightChannel> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val result = mutableListOf<TonightChannel>()
    for (provider in providers) {
        if (result.size >= max) break
        val channels = runCatching { provider.channels() }.getOrDefault(emptyList())
        if (channels.isEmpty()) continue
        val programmes = runCatching { provider.loadGuide() }.getOrDefault(emptyMap())
        if (programmes.isEmpty()) continue
        // canReplay is suspend: it is evaluated here, not inside the pure pickTonight lambda.
        for (entry in pickTonight(channels, programmes, now, max - result.size)) {
            val replay = runCatching { provider.canReplay(entry.channelUrl, entry.current.start) }.getOrDefault(false)
            result += TonightChannel(provider, if (replay) entry.copy(replay = true) else entry)
        }
    }
    result
}

private val tonightClock = DateTimeFormatter.ofPattern("HH:mm")
private fun tonightHHMM(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(tonightClock)

/**
 * « Ce soir à la TV »: what is on right now on the IPTV channels, with the next programme,
 * a progress bar and a replay pill that restarts the current programme. Hidden when no IPTV
 * account is configured or when the guides know nothing for the moment.
 */
@Composable
fun TonightRow(onOpenGuide: (() -> Unit)? = null) {
    val providers = remember(PluginManager.revision) { PluginManager.providers.filterIsInstance<IptvProvider>() }
    if (providers.isEmpty()) return
    var entries by remember(providers) { mutableStateOf<List<TonightChannel>>(emptyList()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(providers) {
        entries = runCatching { loadTonight(providers) }.getOrDefault(emptyList())
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    if (entries.isEmpty()) return
    MediaRow("Ce soir à la TV", onSeeAll = onOpenGuide) {
        items(entries, key = { it.entry.channelUrl }) { tonight ->
            TonightCard(tonight, now)
        }
    }
}

@Composable
private fun TonightCard(tonight: TonightChannel, now: Long) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val provider = tonight.provider
    val entry = tonight.entry
    val current = entry.current
    val shape = RoundedCornerShape(10.dp)

    fun playLive() {
        scope.launch {
            val response = runCatching { withContext(Dispatchers.IO) { provider.load(entry.channelUrl) } }.getOrNull()
            if (response == null || !PlayQueue.play(provider, response, autoPlay = true)) {
                nav.toast("Impossible d'ouvrir ${entry.channelName}")
            }
        }
    }

    fun restartProgramme() {
        scope.launch {
            val request = runCatching {
                withContext(Dispatchers.IO) {
                    val response = provider.load(entry.channelUrl) ?: return@withContext null
                    val data = provider.replayData(entry.channelUrl, current.start, current.stop) ?: return@withContext null
                    PlayRequest(provider, response, listOf(Playable(data, current.title, entry.channelName)), 0, autoPlay = true)
                }
            }.getOrNull()
            if (request == null) nav.toast("Replay indisponible sur ${entry.channelName}") else PlaybackManager.request(request)
        }
    }

    Column(Modifier.width(300.dp).clip(shape).clickable(onClick = ::playLive)) {
        Box(
            Modifier.fillMaxWidth().height(150.dp).clip(shape)
                .background(Brush.verticalGradient(listOf(CsColors.SurfaceHigh, CsColors.Surface))),
        ) {
            // Channel logo, centered like a TV box channel banner.
            RemoteImage(
                entry.logo,
                Modifier.align(Alignment.TopCenter).padding(top = 14.dp).width(96.dp).height(44.dp),
                contentScale = ContentScale.Fit,
            )
            if (entry.replay) {
                Row(
                    Modifier.align(Alignment.TopEnd).padding(8.dp)
                        .clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
                        .clickable(onClick = ::restartProgramme)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.Refresh, "Recommencer", tint = Color.White, modifier = Modifier.size(14.dp))
                    Text("Replay", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    entry.channelName, color = CsColors.TextMuted, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    current.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${tonightHHMM(current.start)} – ${tonightHHMM(current.stop)}" +
                        (entry.next?.let { "   ·   Ensuite : ${it.title}" } ?: ""),
                    color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            LinearProgressIndicator(
                progress = { current.progress(now) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                color = CsColors.Primary,
                trackColor = Color.White.copy(alpha = 0.2f),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
    }
}
