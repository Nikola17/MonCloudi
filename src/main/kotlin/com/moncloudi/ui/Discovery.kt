package com.moncloudi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Taste
import com.moncloudi.core.TasteSeed
import com.moncloudi.providers.ReleaseCalendar
import com.moncloudi.providers.TopRecentRanking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

/** The "Univers & Studios" hubs (Disney+ style brand tiles) shown under the home banner. */
object Hubs {
    data class Hub(
        val id: String,
        val label: String,
        val subtitle: String,
        /** Title/section keywords matched when filtering locally (studios, genres, franchises). */
        val keyword: String? = null,
        val aliases: List<String> = emptyList(),
        /** Home tab to switch to. */
        val tab: HomeTab? = null,
        /** "server" = first Plex/Jellyfin provider, "iptv" = first IPTV provider. */
        val providerKind: String? = null,
    ) {
        fun matchesItem(title: String, sectionName: String = ""): Boolean {
            val kw = keyword?.lowercase() ?: return true
            val hay = "${title.lowercase()} ${sectionName.lowercase()}"
            if (kw in hay) return true
            return aliases.any { it in hay }
        }
    }

    val all = listOf(
        Hub("servers", "Mes Serveurs", "Plex · Jellyfin", providerKind = "server"),
        Hub("tv", "Direct TV", "Vos chaînes IPTV", providerKind = "iptv"),
        Hub("cinema", "Cinéma", "Tous les films", tab = HomeTab.Movies),
        Hub("series", "Séries", "Toutes les séries", tab = HomeTab.Series),
        Hub("anime", "Animation", "Animés & cartoons", tab = HomeTab.Anime),
        Hub("documentaires", "Documentaires", "Docs & nature", keyword = "documentaire", aliases = listOf("doc", "nature", "histoire", "planète")),
        Hub("marvel", "Marvel", "L'univers Marvel", keyword = "marvel", aliases = listOf("avengers", "spider-man", "spiderman", "iron man", "thor", "deadpool", "x-men", "gardiens", "captain america", "doctor strange", "black panther", "loki", "daredevil", "venom", "fantastic four", "thunderbolts")),
        Hub("starwars", "Star Wars", "La saga Star Wars", keyword = "star wars", aliases = listOf("mandalorian", "andor", "ahsoka", "obi-wan", "boba fett", "rogue one", "skywalker", "jedi", "clone wars", "acolyte")),
        Hub("pixar", "Pixar", "Les films Pixar", keyword = "pixar", aliases = listOf("toy story", "vice-versa", "inside out", "coco", "ratatouille", "wall-e", "indestructibles", "incredibles", "là-haut", "nemo", "cars", "soul", "luca", "élémentaire", "elio", "monstres")),
        Hub("ghibli", "Ghibli", "Le studio Ghibli", keyword = "ghibli", aliases = listOf("chihiro", "totoro", "mononoké", "mononoke", "château ambulant", "howl", "kiki", "ponyo", "héron", "nausicaä", "laputa", "porco rosso")),
        Hub("a24", "A24", "Le studio A24", keyword = "a24", aliases = listOf("everything everywhere", "midsommar", "hereditary", "civil war", "moonlight", "uncut gems", "past lives", "the whale", "ex machina", "beau is afraid", "talk to me", "zone of interest", "marty supreme")),
        Hub("hbo", "HBO", "Les séries HBO", keyword = "hbo", aliases = listOf("game of thrones", "house of the dragon", "last of us", "succession", "euphoria", "sopranos", "the wire", "white lotus", "true detective", "the penguin", "chernobyl", "westworld", "knight of the seven kingdoms")),
    )
}

/** One-click discovery mood pills (Netflix style). */
@Composable
fun MoodPills(selected: String?, onSelect: (String?) -> Unit) {
    Row(Modifier.padding(horizontal = HomeInset), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Moods.all.forEach { mood ->
            FilterChip(
                selected = selected == mood.id,
                onClick = { onSelect(if (selected == mood.id) null else mood.id) },
                label = { Text(mood.label) },
            )
        }
    }
}

/** The brand tiles row under the home banner (Disney+ style). */
@Composable
fun HubsBar(selected: String?, onSelect: (Hubs.Hub?) -> Unit) {
    LazyRow(
        Modifier.padding(horizontal = HomeInset),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(Hubs.all.size, key = { Hubs.all[it].id }) { i ->
            val hub = Hubs.all[i]
            val active = selected == hub.id
            Box(
                Modifier
                    .width(190.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(CsColors.SurfaceHigh, CsColors.Surface)))
                    .border(1.5.dp, if (active) CsColors.Primary else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { onSelect(if (active) null else hub) }
                    .padding(14.dp),
            ) {
                Column(Modifier.align(Alignment.BottomStart)) {
                    Text(hub.label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White)
                    Text(hub.subtitle, color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** "Surprenez-moi": a random recent title, preferring the user's favorite genres and good ratings. */
object Surprise {
    /** The user's favorite genre tags, most weighted first (from the local taste seeds). */
    fun preferredTags(seeds: List<TasteSeed>, max: Int = 6): Set<String> =
        seeds.flatMap { seed -> seed.tags.map { it to seed.weight } }
            .groupBy({ it.first.lowercase() }, { it.second })
            .mapValues { (_, weights) -> weights.sum() }
            .entries.sortedByDescending { it.value }
            .take(max)
            .map { it.key }
            .toSet()

    /**
     * Picks a title among [candidates]: first those matching [preferredTags], then the best rated
     * half, then random. Pure apart from the [random] source (unit tested with a seeded Random).
     */
    fun pick(
        candidates: List<TopRecentRanking.Item>,
        preferredTags: Set<String>,
        random: Random = Random.Default,
    ): TopRecentRanking.Item? {
        if (candidates.isEmpty()) return null
        val rated = candidates.filter { (it.rating ?: 0.0) > 0.0 }.ifEmpty { candidates }
        val matching = rated.filter { item -> item.genres.any { it.lowercase() in preferredTags } }
        val pool = matching.ifEmpty { rated }
        val bestHalf = pool.sortedByDescending { it.rating ?: 0.0 }.take((pool.size / 2).coerceAtLeast(1))
        return bestHalf.randomOrNull(random)
    }
}

/**
 * The "Nouveautés & Calendrier" tab: upcoming episodes of the followed series (Cinemeta release
 * dates, zero-config), recent releases, and the "Surprenez-moi" button.
 */
@Composable
fun CalendarContent(
    onOpenSeries: (ReleaseCalendar.UpcomingEpisode) -> Unit,
    onOpenTitle: (String) -> Unit,
) {
    var upcoming by remember { mutableStateOf<List<ReleaseCalendar.UpcomingEpisode>?>(null) }
    var recent by remember { mutableStateOf<List<TopRecentRanking.Item>>(emptyList()) }
    LaunchedEffect(Unit) {
        upcoming = withContext(Dispatchers.IO) { runCatching { ReleaseCalendar.upcoming() }.getOrDefault(emptyList()) }
        recent = withContext(Dispatchers.IO) {
            runCatching { TopRecentRanking.candidates("movie") }.getOrDefault(emptyList())
                .filter { it.releasedAt != null }
                .sortedByDescending { it.releasedAt }
                .take(24)
        }
    }

    Column(Modifier.padding(horizontal = HomeInset, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Nouveautés & Calendrier", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = {
                val pick = Surprise.pick(recent, Surprise.preferredTags(Taste.current().seeds))
                if (pick != null) onOpenTitle(pick.title)
            }) {
                Text("Surprenez-moi")
            }
        }

        Text("Prochains épisodes de vos séries", style = MaterialTheme.typography.titleMedium)
        val episodes = upcoming
        when {
            episodes == null -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Chargement du calendrier…", color = CsColors.TextMuted, fontSize = 13.sp)
            }
            episodes.isEmpty() -> Text(
                "Aucun épisode prévu dans les 14 prochains jours pour vos séries suivies. " +
                    "Mettez des séries en favoris ou regardez-les pour remplir le calendrier.",
                color = CsColors.TextMuted, fontSize = 13.sp,
            )
            else -> {
                val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
                episodes.groupBy { it.date }.forEach { (date, dayEpisodes) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            date.format(dayFormat).replaceFirstChar { it.uppercase() },
                            fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = CsColors.Primary,
                        )
                        dayEpisodes.forEach { episode ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onOpenSeries(episode) }
                                    .background(CsColors.Surface)
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RemoteImage(
                                    episode.posterUrl,
                                    Modifier.width(46.dp).height(69.dp).clip(RoundedCornerShape(6.dp)),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(episode.series, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(episode.label, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(episode.apiName, color = CsColors.TextMuted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("Sorties récentes", style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(recent.size, key = { recent[it].id }) { i ->
                    val item = recent[i]
                    PosterCard(
                        title = item.title,
                        posterUrl = item.posterUrl,
                        score = item.rating?.takeIf { it > 0 }?.let { "%.1f".format(it) },
                        subtitle = item.releasedAt?.toString(),
                    ) { onOpenTitle(item.title) }
                }
            }
        }
    }
}
