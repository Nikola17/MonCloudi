package com.moncloudi.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import coil.compose.AsyncImage
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.IptvProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Year
import java.util.Date
import java.util.Locale

/** HBO Max style subtle Ambient Glow behind Hero & Details backdrops (disabled when OLED / setting off). */
@Composable
fun TvAmbientGlowBox(seedKey: String?, modifier: Modifier = Modifier) {
    if (!TvStore.settings.ambientGlow || seedKey.isNullOrBlank()) return
    val accent = remember(seedKey) {
        val h = (seedKey.hashCode() and 0x7FFFFFFF) % 360
        Color.hsv(h.toFloat(), 0.55f, 0.72f)
    }
    Box(
        modifier.background(
            Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.28f), CsColors.Primary.copy(alpha = 0.14f), Color.Transparent),
            ),
        ),
    )
}

/** High-fidelity technical badges (4K, DOLBY VISION, HDR, ATMOS, VF, VOSTFR, DIRECT PLAY). */
object TvTechBadges {
    private val patterns = listOf(
        Regex("(?i)\\b(2160p?|4k|uhd)\\b") to "4K UHD",
        Regex("(?i)\\b(dolby[ ._-]?vision|dovi|dv)\\b") to "DOLBY VISION",
        Regex("(?i)\\b(hdr10\\+|hdr10|hdr)\\b") to "HDR",
        Regex("(?i)\\b(atmos)\\b") to "ATMOS",
        Regex("(?i)\\b(5\\.1|dd\\+|eac3|truehd|dts)\\b") to "5.1",
        Regex("(?i)\\b(direct[ ._-]?play)\\b") to "DIRECT PLAY",
        Regex("(?i)\\b(multi)\\b") to "MULTI",
        Regex("(?i)\\b(vff|vfq|vf|truefrench)\\b") to "VF",
        Regex("(?i)\\b(vostfr|vost)\\b") to "VOSTFR",
    )

    fun extract(text: String): List<String> =
        patterns.mapNotNull { (rx, label) -> if (rx.containsMatchIn(text)) label else null }.distinct().take(5)
}

@Composable
fun TvTechBadgeRow(text: String, modifier: Modifier = Modifier) {
    val badges = remember(text) { TvTechBadges.extract(text) }
    if (badges.isEmpty()) return
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        badges.forEach { b ->
            val tint = when (b) {
                "4K UHD", "DOLBY VISION" -> Color(0xFFF5C518)
                "DIRECT PLAY" -> Color(0xFF4CAF50)
                "VF", "MULTI" -> CsColors.Primary
                else -> Color.White.copy(alpha = 0.85f)
            }
            androidx.compose.material3.Text(
                text = b,
                color = tint,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(tint.copy(alpha = 0.14f))
                    .border(1.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
    }
}

/** Disney+ style "Univers & Studios" Hubs bar — 1:1 parity with Desktop Discovery.kt. */
object TvHubs {
    data class Hub(
        val id: String,
        val label: String,
        val subtitle: String,
        val keyword: String? = null,
        val aliases: List<String> = emptyList(),
        val tab: TvHomeTab? = null,
        val providerKind: String? = null,
    ) {
        fun matchesItem(title: String, sectionName: String = ""): Boolean {
            val kw = keyword?.lowercase() ?: return true
            val hay = "${title.lowercase()} ${sectionName.lowercase()}"
            return kw in hay || aliases.any { it in hay }
        }
    }

    val all = listOf(
        Hub("servers", "Mes Serveurs", "Plex · Jellyfin", providerKind = "server"),
        Hub("tv", "Direct TV", "Chaînes IPTV", providerKind = "iptv"),
        Hub("cinema", "Cinéma", "Tous les films", tab = TvHomeTab.Movies),
        Hub("series", "Séries", "Toutes les séries", tab = TvHomeTab.Series),
        Hub("anime", "Animation", "Animés & cartoons", tab = TvHomeTab.Anime),
        Hub("documentaires", "Documentaires", "Docs & nature", keyword = "documentaire", aliases = listOf("doc", "nature", "histoire")),
        Hub("marvel", "Marvel", "Univers Marvel", keyword = "marvel", aliases = listOf("avengers", "spider-man", "spiderman", "iron man", "thor", "deadpool", "x-men", "gardiens", "loki", "daredevil")),
        Hub("starwars", "Star Wars", "Saga Star Wars", keyword = "star wars", aliases = listOf("mandalorian", "andor", "ahsoka", "obi-wan", "rogue one", "jedi")),
        Hub("pixar", "Pixar", "Films Pixar", keyword = "pixar", aliases = listOf("toy story", "vice-versa", "inside out", "coco", "ratatouille", "wall-e", "indestructibles", "nemo", "cars", "soul", "luca")),
        Hub("ghibli", "Ghibli", "Studio Ghibli", keyword = "ghibli", aliases = listOf("chihiro", "totoro", "mononoké", "mononoke", "château", "kiki", "ponyo", "héron")),
        Hub("a24", "A24", "Studio A24", keyword = "a24", aliases = listOf("everything everywhere", "midsommar", "hereditary", "civil war", "moonlight", "past lives", "the whale")),
        Hub("hbo", "HBO", "Séries HBO", keyword = "hbo", aliases = listOf("game of thrones", "house of the dragon", "last of us", "succession", "euphoria", "sopranos", "white lotus", "true detective", "penguin")),
    )
}

@Composable
fun TvHubsBar(selectedId: String?, onSelect: (TvHubs.Hub?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = HomeInset, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(TvHubs.all, key = { it.id }) { hub ->
            val active = selectedId == hub.id
            TvFocusBox(
                onClick = { onSelect(if (active) null else hub) },
                modifier = Modifier.width(172.dp).aspectRatio(16f / 9f),
                shape = RoundedCornerShape(12.dp),
                containerColor = if (active) CsColors.Primary.copy(alpha = 0.25f) else CsColors.SurfaceHigh,
                focusedColor = CsColors.Primary.copy(alpha = 0.35f),
                unfocusedBorderColor = if (active) CsColors.Primary else Color.White.copy(alpha = 0.10f),
                focusScale = 1.06f,
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(hub.label, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.White, maxLines = 1)
                    Text(hub.subtitle, color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Netflix-style quick Mood pills — 1:1 parity with Desktop Moods.kt. */
object TvMoods {
    data class Mood(val id: String, val label: String)
    val all = listOf(
        Mood("recent", "Sorties ${Year.now().value - 1}–${Year.now().value}"),
        Mood("masterpiece", "Chefs-d'œuvre > 8.0"),
        Mood("vf", "En VF"),
        Mood("vostfr", "En VOSTFR"),
    )

    private val vfPat = Regex("\\b(vf|vff|french|true[ .]?french|multi|dl)\\b", RegexOption.IGNORE_CASE)
    private val vostfrPat = Regex("\\b(vostfr|vost|sub[ .]?fr)\\b", RegexOption.IGNORE_CASE)

    fun matches(moodId: String?, name: String, year: Int?, score10: Double?): Boolean = when (moodId) {
        null -> true
        "recent" -> year != null && year >= Year.now().value - 1
        "masterpiece" -> score10 != null && score10 >= 8.0
        "vf" -> !vostfrPat.containsMatchIn(name) && vfPat.containsMatchIn(name)
        "vostfr" -> vostfrPat.containsMatchIn(name)
        else -> true
    }
}

@Composable
fun TvMoodPillsBar(selectedId: String?, onSelect: (String?) -> Unit, onSurpriseMe: (() -> Unit)? = null) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = HomeInset, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(TvMoods.all, key = { it.id }) { m ->
            TvFilterPill(m.label, selected = selectedId == m.id, onClick = { onSelect(if (selectedId == m.id) null else m.id) })
        }
        if (onSurpriseMe != null) {
            item(key = "surprise") {
                TvFilterPill("🎲 Surprenez-moi", selected = false, onClick = onSurpriseMe)
            }
        }
    }
}

/** Canal+ style "Ce soir / En ce moment à la TV" rich 16:9 EPG row on Android TV Home. */
@Composable
fun TvTonightRow(onOpenGuide: () -> Unit, onOpenChannel: (apiName: String, url: String, name: String, logo: String?) -> Unit) {
    data class LiveCard(val apiName: String, val channelName: String, val channelUrl: String, val logo: String?, val program: String, val timeLabel: String, val progress: Float)
    var cards by remember { mutableStateOf<List<LiveCard>>(emptyList()) }
    val revision = TvPluginManager.revision

    LaunchedEffect(revision) {
        val iptvs = TvPluginManager.providers.filterIsInstance<IptvProvider>()
        if (iptvs.isEmpty()) {
            cards = emptyList()
            return@LaunchedEffect
        }
        cards = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val fmt = SimpleDateFormat("HH:mm", Locale.FRENCH)
            val out = mutableListOf<LiveCard>()
            for (p in iptvs.take(2)) {
                val channels = runCatching { p.liveChannels() }.getOrDefault(emptyList())
                val guide = runCatching { p.loadGuide() }.getOrDefault(emptyMap())
                for (ch in channels) {
                    val progs = p.programmesFor(ch, guide)
                    val cur = progs.firstOrNull { it.activeAt(now) } ?: continue
                    val frac = cur.progressAt(now)
                    out += LiveCard(p.name, ch.name, ch.streamUrl, ch.logo, cur.title, "${fmt.format(Date(cur.startMs))} – ${fmt.format(Date(cur.stopMs))}", frac)
                    if (out.size >= 14) break
                }
                if (out.size >= 14) break
            }
            out
        }
    }

    if (cards.isEmpty()) return
    MediaRow("En ce moment à la TV", onSeeAll = onOpenGuide, spacing = 14.dp) {
        items(cards, key = { "${it.apiName}|${it.channelUrl}" }) { card ->
            TvFocusBox(
                onClick = { onOpenChannel(card.apiName, card.channelUrl, card.channelName, card.logo) },
                modifier = Modifier.width(264.dp).height(142.dp),
                shape = RoundedCornerShape(10.dp),
                containerColor = CsColors.Surface,
                focusScale = 1.05f,
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!card.logo.isNullOrBlank()) {
                            AsyncImage(card.logo, null, Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Fit)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(card.channelName, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(card.timeLabel, color = CsColors.Primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        androidx.compose.material3.Text(
                            "LIVE",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(CsColors.Error).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(card.program, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(
                            progress = { card.progress },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = CsColors.Primary,
                            trackColor = Color.White.copy(alpha = 0.20f),
                        )
                    }
                }
            }
        }
    }
}
