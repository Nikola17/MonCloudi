package com.moncloudi.tv.providers

import com.lagradost.cloudstream3.app
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.time.Instant

data class SportsLeague(
    val id: String,
    val name: String,
    val sportPath: String,
    val shortBadge: String,
    val broadcasterHints: List<String> = emptyList(),
    val channelKeywords: List<String> = emptyList(),
)

data class SportsEvent(
    val id: String,
    val leagueId: String,
    val leagueName: String,
    val name: String,
    val shortName: String,
    val homeTeam: String,
    val awayTeam: String,
    val homeLogo: String? = null,
    val awayLogo: String? = null,
    val homeScore: String? = null,
    val awayScore: String? = null,
    val statusState: String, // "pre" | "in" | "post"
    val statusDetail: String,
    val startTimeMs: Long,
    val broadcasters: List<String> = emptyList(),
    val venue: String? = null,
) {
    val isLive: Boolean get() = statusState == "in"
    val isFinished: Boolean get() = statusState == "post"
    val isUpcoming: Boolean get() = statusState == "pre"
}

data class MatchedLiveChannel(
    val providerName: String,
    val channel: IptvChannel,
    val score: Int,
    val reason: String,
)

/**
 * Zero-config Sports Mode (« Sports Trak »):
 * - Fetches live & upcoming fixtures from ESPN's public Scoreboard JSON API across 12 major leagues
 * - Matches teams, leagues and broadcasters directly to the user's IPTV live channels
 * - Supports Anti-Spoiler score masking & Favorite Teams filtering
 */
object TvSportsTrak {
    val leagues: List<SportsLeague> = listOf(
        SportsLeague("fra.1", "Ligue 1", "soccer/fra.1", "L1", listOf("dazn", "bein", "ligue 1", "canal"), listOf("ligue 1", "dazn", "bein sports")),
        SportsLeague("ucl", "Ligue des Champions", "soccer/uefa.champions", "LDC", listOf("canal+", "canal plus", "canal sport", "rmc sport", "tnt sports"), listOf("canal+", "canal+ foot", "canal+ sport", "champions")),
        SportsLeague("eng.1", "Premier League", "soccer/eng.1", "PL", listOf("canal+", "canal+ foot", "sky sports", "tnt sports", "nbc", "peacock"), listOf("canal+ foot", "canal+ sport", "premier league", "sky sports")),
        SportsLeague("esp.1", "LaLiga", "soccer/esp.1", "LIGA", listOf("bein", "movistar", "dazn", "espn"), listOf("bein sports", "laliga", "movistar")),
        SportsLeague("ita.1", "Serie A", "soccer/ita.1", "SERIE A", listOf("dazn", "bein", "sky sport"), listOf("dazn", "serie a", "bein")),
        SportsLeague("ger.1", "Bundesliga", "soccer/ger.1", "BUND", listOf("bein", "sky sport", "dazn"), listOf("bein sports", "bundesliga", "sky sport")),
        SportsLeague("nba", "NBA", "basketball/nba", "NBA", listOf("bein", "nba tv", "espn", "tnt", "abc"), listOf("bein sports", "nba", "espn")),
        SportsLeague("nhl", "NHL", "hockey/nhl", "NHL", listOf("bein", "nhl", "espn", "tnt", "sportsnet"), listOf("nhl", "bein", "espn")),
        SportsLeague("nfl", "NFL", "football/nfl", "NFL", listOf("bein", "nfl", "dazn", "espn", "cbs", "fox", "nbc"), listOf("nfl", "bein", "dazn", "espn")),
        SportsLeague("ufc", "UFC / MMA", "mma/ufc", "UFC", listOf("rmc sport", "espn", "tnt sports", "ufc", "dazn"), listOf("rmc sport", "ufc", "espn", "fight")),
        SportsLeague("f1", "Formule 1", "racing/f1", "F1", listOf("canal+", "canal+ sport", "sky sports f1", "espn", "f1"), listOf("canal+", "canal+ sport", "f1", "formula 1")),
        SportsLeague("atp", "Tennis ATP", "tennis/atp", "ATP", listOf("eurosport", "bein", "tennis channel", "sky sports"), listOf("eurosport", "tennis", "bein")),
    )

    internal fun normalize(raw: String): String =
        Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9+]+"), " ")
            .trim()

    private fun parseIsoTimeMs(raw: String?): Long {
        val s = raw?.trim().orEmpty()
        if (s.isBlank()) return 0L
        return runCatching { Instant.parse(s).toEpochMilli() }.getOrElse {
            runCatching {
                // Handle "YYYY-MM-DDTHH:MMZ" (no seconds) returned by some ESPN feeds
                val patched = if (s.endsWith("Z") && s.count { it == ':' } == 1) s.replace("Z", ":00Z") else s
                Instant.parse(patched).toEpochMilli()
            }.getOrDefault(0L)
        }
    }

    /** Pure ESPN Scoreboard JSON parser (unit tested). */
    internal fun parseEspnScoreboard(league: SportsLeague, json: String): List<SportsEvent> {
        val root = runCatching { tvMapper.readTree(json) }.getOrNull() ?: return emptyList()
        val eventsNode = root.path("events")
        if (!eventsNode.isArray) return emptyList()
        val out = mutableListOf<SportsEvent>()

        for (ev in eventsNode) {
            val evId = ev.path("id").asText().ifBlank { continue }
            val evName = ev.path("name").asText().ifBlank { ev.path("shortName").asText() }
            val shortName = ev.path("shortName").asText(evName)
            val comp = ev.path("competitions").firstOrNull()
            val statusType = (comp?.path("status") ?: ev.path("status")).path("type")
            val state = statusType.path("state").asText("pre").lowercase()
            val detail = statusType.path("shortDetail").asText()
                .ifBlank { statusType.path("detail").asText() }
                .ifBlank { statusType.path("description").asText("À venir") }
            val startMs = parseIsoTimeMs(comp?.path("date")?.asText().takeIf { !it.isNullOrBlank() } ?: ev.path("date").asText())

            val competitors = comp?.path("competitors")?.takeIf { it.isArray }?.toList().orEmpty()
            val homeNode = competitors.firstOrNull { it.path("homeAway").asText().equals("home", true) }
                ?: competitors.getOrNull(0)
            val awayNode = competitors.firstOrNull { it.path("homeAway").asText().equals("away", true) }
                ?: competitors.getOrNull(1)

            fun teamNameOf(n: com.fasterxml.jackson.databind.JsonNode?): String {
                if (n == null) return ""
                val team = n.path("team")
                val athlete = n.path("athlete")
                return team.path("displayName").asText()
                    .ifBlank { team.path("shortDisplayName").asText() }
                    .ifBlank { athlete.path("displayName").asText() }
                    .ifBlank { athlete.path("fullName").asText() }
                    .ifBlank { n.path("displayName").asText() }
            }

            fun teamLogoOf(n: com.fasterxml.jackson.databind.JsonNode?): String? {
                if (n == null) return null
                return n.path("team").path("logo").asText().takeIf { it.startsWith("http") }
                    ?: n.path("athlete").path("flag").path("href").asText().takeIf { it.startsWith("http") }
            }

            val homeTeam = teamNameOf(homeNode).ifBlank { evName }
            val awayTeam = teamNameOf(awayNode)
            val homeScore = homeNode?.path("score")?.asText()?.takeIf { it.isNotBlank() && state != "pre" }
            val awayScore = awayNode?.path("score")?.asText()?.takeIf { it.isNotBlank() && state != "pre" }

            val broadcasts = buildList {
                comp?.path("broadcasts")?.forEach { b ->
                    b.path("names").forEach { n -> n.asText().trim().takeIf { it.isNotEmpty() }?.let(::add) }
                }
                comp?.path("geoBroadcasts")?.forEach { b ->
                    b.path("media").path("shortName").asText().trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }.distinct()

            val venue = comp?.path("venue")?.path("fullName")?.asText()?.takeIf { it.isNotBlank() }

            out += SportsEvent(
                id = "${league.id}:$evId",
                leagueId = league.id,
                leagueName = league.name,
                name = evName,
                shortName = shortName,
                homeTeam = homeTeam,
                awayTeam = awayTeam,
                homeLogo = teamLogoOf(homeNode),
                awayLogo = teamLogoOf(awayNode),
                homeScore = homeScore,
                awayScore = awayScore,
                statusState = state,
                statusDetail = detail,
                startTimeMs = startMs,
                broadcasters = broadcasts,
                venue = venue,
            )
        }
        return out
    }

    /** Formats match score respecting the Anti-Spoiler toggle. */
    fun formatScore(event: SportsEvent, antiSpoiler: Boolean): String = when {
        event.isUpcoming -> "vs"
        antiSpoiler -> "Score masqué"
        event.homeScore != null && event.awayScore != null -> "${event.homeScore} – ${event.awayScore}"
        event.homeScore != null -> event.homeScore
        else -> event.statusDetail
    }

    /** Returns true when either team matches any team in [favoriteTeams]. */
    fun isFavoriteTeamEvent(event: SportsEvent, favoriteTeams: Set<String>): Boolean {
        if (favoriteTeams.isEmpty()) return false
        val hay = normalize("${event.homeTeam} ${event.awayTeam} ${event.name}")
        return favoriteTeams.any { fav ->
            val nf = normalize(fav)
            nf.length >= 2 && nf in hay
        }
    }

    /**
     * Smart IPTV channel matcher: ranks live IPTV channels by matching:
     * 1) Explicit ESPN broadcast networks (e.g. Canal+, beIN Sports, DAZN, ESPN, RMC Sport, Eurosport)
     * 2) Team names appearing directly on PPV/Event/Club channels (e.g. "PSG", "Real Madrid", "Lakers")
     * 3) League broadcaster hints & sports category boost
     */
    fun matchChannels(
        event: SportsEvent,
        candidates: List<Pair<String, IptvChannel>>,
    ): List<MatchedLiveChannel> {
        if (candidates.isEmpty()) return emptyList()
        val league = leagues.firstOrNull { it.id == event.leagueId }
        val homeNorm = normalize(event.homeTeam)
        val awayNorm = normalize(event.awayTeam)
        val homeTokens = homeNorm.split(' ').filter { it.length >= 4 }
        val awayTokens = awayNorm.split(' ').filter { it.length >= 4 }
        val broadcasterNorms = event.broadcasters.map(::normalize).filter { it.length >= 2 }
        val leagueHints = league?.broadcasterHints.orEmpty().map(::normalize)
        val leagueKeywords = league?.channelKeywords.orEmpty().map(::normalize)
        val leagueNameNorm = normalize(event.leagueName)

        val scored = mutableListOf<MatchedLiveChannel>()
        for ((provName, ch) in candidates) {
            val chName = normalize(ch.name)
            val chGroup = normalize(ch.group)
            val hay = "$chName $chGroup"
            var score = 0
            val reasons = mutableListOf<String>()

            // Direct match on both teams (PPV / dedicated match feed)
            val homeHit = homeNorm.length >= 3 && (homeNorm in chName || homeTokens.any { it in chName })
            val awayHit = awayNorm.length >= 3 && (awayNorm in chName || awayTokens.any { it in chName })
            if (homeHit && awayHit) {
                score += 120
                reasons += "Flux direct du match"
            } else if (homeHit || awayHit) {
                score += 55
                reasons += if (homeHit) event.homeTeam else event.awayTeam
            }

            // Explicit ESPN broadcaster match
            val matchedBroadcaster = broadcasterNorms.firstOrNull { b -> b in chName }
            if (matchedBroadcaster != null) {
                score += 80
                reasons += "Diffuseur (${matchedBroadcaster.uppercase()})"
            }

            // League keyword match in channel name or group
            if (leagueNameNorm.length >= 3 && leagueNameNorm in hay) {
                score += 45
                reasons += event.leagueName
            }
            val matchedHint = leagueHints.firstOrNull { h -> h in chName }
            if (matchedHint != null && matchedBroadcaster == null) {
                score += 50
                reasons += matchedHint.uppercase()
            }
            if (leagueKeywords.any { k -> k in hay }) {
                score += 20
            }

            // Sports group bonus + HD/FHD/4K quality preference
            if ("sport" in chGroup || "foot" in chGroup || "ppv" in chGroup || "event" in chGroup) {
                score += 15
            }
            if (score > 0) {
                if ("4k" in chName || "uhd" in chName) score += 8
                else if ("fhd" in chName || "1080" in chName || "hd" in chName) score += 4
                scored += MatchedLiveChannel(
                    providerName = provName,
                    channel = ch,
                    score = score,
                    reason = reasons.distinct().take(2).joinToString(" · ").ifBlank { "Chaîne Sport" },
                )
            }
        }
        return scored.sortedByDescending { it.score }.take(10)
    }

    suspend fun fetchLeague(league: SportsLeague): List<SportsEvent> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://site.api.espn.com/apis/site/v2/sports/${league.sportPath}/scoreboard"
            val text = app.get(url, headers = mapOf("Accept" to "application/json"), timeout = 12).text
            parseEspnScoreboard(league, text)
        }.getOrDefault(emptyList())
    }

    suspend fun fetchAllLeagues(selectedLeagues: List<SportsLeague> = leagues): List<SportsEvent> = coroutineScope {
        selectedLeagues.map { l -> async(Dispatchers.IO) { fetchLeague(l) } }
            .awaitAll()
            .flatten()
            .sortedWith(
                compareBy<SportsEvent> {
                    when (it.statusState) {
                        "in" -> 0
                        "pre" -> 1
                        else -> 2
                    }
                }.thenBy { it.startTimeMs },
            )
    }
}
