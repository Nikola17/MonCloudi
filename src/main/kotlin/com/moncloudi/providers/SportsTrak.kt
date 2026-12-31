package com.moncloudi.providers

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.app
import com.moncloudi.core.Logger
import com.moncloudi.core.mapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * « Sports Trak » — Zero-config live sports scoreboard & schedule powered by the public
 * ESPN Scoreboard JSON API, with automatic IPTV channel matching so clicking a game
 * launches the right live channel directly.
 */
object SportsTrak {

    data class SportLeague(
        val id: String,
        val name: String,
        val sport: String,
        val league: String,
        val preferredNetworks: List<String> = emptyList(),
    ) {
        val scoreboardUrl: String
            get() = "https://site.api.espn.com/apis/site/v2/sports/$sport/$league/scoreboard"
    }

    enum class EventState { LIVE, UPCOMING, FINAL }

    data class Competitor(
        val name: String,
        val shortName: String,
        val logoUrl: String? = null,
        val score: String? = null,
        val homeAway: String? = null,
    )

    data class SportEvent(
        val id: String,
        val league: SportLeague,
        val name: String,
        val shortName: String,
        val startMs: Long,
        val state: EventState,
        val statusDetail: String,
        val competitors: List<Competitor>,
        val broadcasts: List<String> = emptyList(),
    ) {
        val home: Competitor? get() = competitors.firstOrNull { it.homeAway == "home" } ?: competitors.getOrNull(0)
        val away: Competitor? get() = competitors.firstOrNull { it.homeAway == "away" } ?: competitors.getOrNull(1)

        /** Score display respecting Anti-Spoiler mode. */
        fun formattedScore(antiSpoiler: Boolean): String {
            if (state == EventState.UPCOMING) return "vs"
            if (antiSpoiler) return "•• - ••"
            val h = home?.score?.takeIf { it.isNotBlank() }
            val a = away?.score?.takeIf { it.isNotBlank() }
            return if (h != null && a != null) "$h - $a" else statusDetail.ifBlank { "En cours" }
        }

        /** True when any competitor or event title matches one of the followed [teams]. */
        fun involvesAnyTeam(teams: Set<String>): Boolean {
            if (teams.isEmpty()) return false
            val hay = buildString {
                append(norm(name)).append(' ')
                competitors.forEach { append(norm(it.name)).append(' ').append(norm(it.shortName)).append(' ') }
            }
            return teams.any { team ->
                val needle = norm(team)
                needle.length >= 2 && needle in hay
            }
        }
    }

    /** Lightweight channel descriptor for IPTV matching (decoupled from provider for easy unit testing). */
    data class ChannelCandidate(
        val apiName: String,
        val name: String,
        val url: String,
        val category: String = "",
        val logo: String? = null,
        val provider: IptvProvider? = null,
    )

    data class ChannelMatch(
        val candidate: ChannelCandidate,
        val score: Int,
        val reason: String,
    )

    val leagues: List<SportLeague> = listOf(
        SportLeague("ligue1", "Ligue 1", "soccer", "fra.1", listOf("dazn", "bein", "ligue 1", "canal+", "canal plus")),
        SportLeague("ucl", "Champions League", "soccer", "uefa.champions", listOf("canal+", "canal plus", "bein", "rmc sport", "tnt sports", "sky sport")),
        SportLeague("epl", "Premier League", "soccer", "eng.1", listOf("canal+", "canal plus", "sky sports", "tnt sports", "peacock", "usa network")),
        SportLeague("laliga", "LaLiga", "soccer", "esp.1", listOf("bein", "dazn", "movistar", "espn")),
        SportLeague("seriea", "Serie A", "soccer", "ita.1", listOf("dazn", "bein", "sky sport", "paramount")),
        SportLeague("bundesliga", "Bundesliga", "soccer", "ger.1", listOf("bein", "sky sport", "dazn", "espn")),
        SportLeague("nba", "NBA", "basketball", "nba", listOf("bein", "nba tv", "espn", "tnt", "abc")),
        SportLeague("nhl", "NHL", "hockey", "nhl", listOf("bein", "nhl", "espn", "tnt", "sportsnet")),
        SportLeague("nfl", "NFL", "football", "nfl", listOf("bein", "nfl", "dazn", "espn", "fox", "cbs", "nbc", "m6")),
        SportLeague("ufc", "UFC", "mma", "ufc", listOf("rmc sport", "ufc", "espn", "tnt sports", "dazn")),
        SportLeague("f1", "Formule 1", "racing", "f1", listOf("canal+", "canal plus", "sky sports f1", "f1", "espn")),
        SportLeague("atp", "ATP Tennis", "tennis", "atp", listOf("eurosport", "bein", "tennis", "sky sports", "espn")),
    )

    private val cache = ConcurrentHashMap<String, Pair<Long, List<SportEvent>>>()
    private const val CACHE_TTL_MS = 120_000L

    fun clearCache() = cache.clear()

    /** Fetches scoreboard events for a single [league] (cached 2 min). */
    suspend fun fetchLeague(league: SportLeague, forceRefresh: Boolean = false): List<SportEvent> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cache[league.id]?.takeIf { now - it.first < CACHE_TTL_MS }?.let { return@withContext it.second }
        }
        val events = runCatching {
            val response = app.get(league.scoreboardUrl, timeout = 15, cacheTime = 0)
            if (response.code !in 200..299) {
                runCatching { response.body.close() }
                emptyList()
            } else {
                parseScoreboard(mapper.readTree(response.text), league)
            }
        }.onFailure { Logger.info("SportsTrak ${league.name} : ${it.message}") }.getOrDefault(emptyList())
        if (events.isNotEmpty()) cache[league.id] = now to events
        events
    }

    /** Fetches all configured leagues in parallel and sorts: Live → Followed teams → Upcoming → Final. */
    suspend fun fetchAll(
        selectedLeagues: List<SportLeague> = leagues,
        favoriteTeams: Set<String> = emptySet(),
        forceRefresh: Boolean = false,
    ): List<SportEvent> = coroutineScope {
        val all = selectedLeagues.map { league ->
            async(Dispatchers.IO) { fetchLeague(league, forceRefresh) }
        }.awaitAll().flatten()
        sortEvents(all, favoriteTeams)
    }

    /** Pure sorting helper: Live first, followed teams boosted within each bucket, then chronological. */
    fun sortEvents(events: List<SportEvent>, favoriteTeams: Set<String>): List<SportEvent> =
        events.sortedWith(
            compareBy<SportEvent>(
                {
                    when (it.state) {
                        EventState.LIVE -> 0
                        EventState.UPCOMING -> 1
                        EventState.FINAL -> 2
                    }
                },
                { if (it.involvesAnyTeam(favoriteTeams)) 0 else 1 },
                { it.startMs },
            ),
        )

    /** Parses an ESPN `/scoreboard` JSON root into [SportEvent] entries. Pure (unit tested). */
    fun parseScoreboard(root: JsonNode, league: SportLeague): List<SportEvent> {
        val eventsNode = root.get("events") ?: return emptyList()
        if (!eventsNode.isArray) return emptyList()
        return eventsNode.mapNotNull { ev ->
            val id = ev.str("id") ?: return@mapNotNull null
            val name = ev.str("name") ?: ev.str("shortName") ?: return@mapNotNull null
            val shortName = ev.str("shortName") ?: name
            val startMs = parseIsoTime(ev.str("date") ?: "") ?: 0L
            val comp = ev.get("competitions")?.takeIf { it.isArray && it.size() > 0 }?.get(0)

            val statusNode = comp?.get("status") ?: ev.get("status")
            val typeNode = statusNode?.get("type")
            val rawState = typeNode?.str("state")?.lowercase().orEmpty()
            val state = when (rawState) {
                "in" -> EventState.LIVE
                "post" -> EventState.FINAL
                else -> EventState.UPCOMING
            }
            val detail = typeNode?.str("shortDetail")
                ?: typeNode?.str("detail")
                ?: typeNode?.str("description")
                ?: ""

            val competitors = comp?.get("competitors")?.takeIf { it.isArray }?.mapNotNull { c ->
                val team = c.get("team")
                val athlete = c.get("athlete")
                val cName = team?.str("displayName")
                    ?: athlete?.str("displayName")
                    ?: team?.str("name")
                    ?: return@mapNotNull null
                val cShort = team?.str("shortDisplayName")
                    ?: team?.str("abbreviation")
                    ?: athlete?.str("shortName")
                    ?: cName
                val logo = team?.str("logo")
                    ?: athlete?.get("flag")?.str("href")
                    ?: athlete?.get("headshot")?.str("href")
                val score = c.str("score")
                val homeAway = c.str("homeAway")?.lowercase()
                Competitor(cName, cShort, logo, score, homeAway)
            }.orEmpty()

            val broadcasts = buildList {
                comp?.get("broadcasts")?.takeIf { it.isArray }?.forEach { b ->
                    b.get("names")?.takeIf { it.isArray }?.forEach { n ->
                        n.asText().trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
                comp?.get("geoBroadcasts")?.takeIf { it.isArray }?.forEach { gb ->
                    gb.get("media")?.str("shortName")?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                }
            }.distinct()

            SportEvent(
                id = id,
                league = league,
                name = name,
                shortName = shortName,
                startMs = startMs,
                state = state,
                statusDetail = detail,
                competitors = competitors,
                broadcasts = broadcasts,
            )
        }
    }

    internal fun parseIsoTime(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching {
                // ESPN occasionally omits seconds: "2026-04-20T19:00Z"
                val fixed = if (text.endsWith("Z") && text.count { it == ':' } == 1) {
                    text.removeSuffix("Z") + ":00Z"
                } else text
                Instant.parse(fixed).toEpochMilli()
            }.getOrNull()
    }

    private val knownSportNetworks = listOf(
        "canal+", "canal plus", "canal foot", "canal sport",
        "bein", "dazn", "eurosport", "rmc sport", "espn", "sky sport",
        "tnt sport", "prime video", "lequipe", "l'equipe", "tf1", "m6",
        "nba tv", "nfl", "nhl", "ufc", "f1", "movistar", "eleven", "sport tv",
    )

    /**
     * Automatically matches a [SportEvent] to the best live IPTV channel among [channels].
     * Pure scoring function (unit tested):
     * 1. Direct event/PPV channel containing both team names or full event name (+120)
     * 2. Explicit broadcast network listed by ESPN (+70)
     * 3. Known league-to-network affinity (Canal+, beIN, DAZN, Eurosport, RMC Sport, Sky, ESPN…) (+40)
     * Bonus for FR/HD/FHD/4K and Sport category; slight penalty for SD/low-bitrate duplicates.
     */
    fun matchChannel(event: SportEvent, channels: List<ChannelCandidate>): ChannelMatch? {
        if (channels.isEmpty()) return null
        val teamTokens = event.competitors.flatMap { c ->
            listOf(c.name, c.shortName).map(::norm).filter { it.length >= 3 }
        }.distinct()
        val eventNameNorm = norm(event.shortName)
        val broadcastNorms = event.broadcasts.map(::norm).filter { it.length >= 2 }
        val leagueNets = event.league.preferredNetworks.map(::norm)

        var best: ChannelMatch? = null
        for (ch in channels) {
            val chName = norm(ch.name)
            val chCat = norm(ch.category)
            val combined = "$chName $chCat"
            var score = 0
            var reason = ""

            // 1. Direct match on event/PPV channel (both teams mentioned, or full event name like "UFC 310")
            val matchedTeams = teamTokens.count { token -> containsWordOrPhrase(chName, token) }
            if (event.competitors.size >= 2 && matchedTeams >= 2) {
                score += 200
                reason = "Chaîne événement"
            } else if (eventNameNorm.length >= 5 && eventNameNorm in chName) {
                score += 180
                reason = "Chaîne événement"
            }

            // 2. Direct ESPN broadcast network match
            val matchedBroadcast = broadcastNorms.firstOrNull { net -> matchesNetwork(chName, net) }
            if (matchedBroadcast != null) {
                score += 80
                if (reason.isEmpty()) reason = "Diffuseur ${event.broadcasts.firstOrNull { norm(it) == matchedBroadcast } ?: matchedBroadcast.uppercase()}"
            }

            // 3. Known league broadcaster affinity (French & International)
            val leagueNetIdx = leagueNets.indexOfFirst { net -> matchesNetwork(chName, net) }
            if (leagueNetIdx >= 0) {
                val weight = if (matchedBroadcast != null) 15 else (50 - leagueNetIdx * 4).coerceAtLeast(25)
                score += weight
                if (reason.isEmpty()) reason = "Diffuseur ${event.league.name}"
            }

            if (score <= 0) continue

            // Sport category & quality tie-breakers
            if ("sport" in chCat || "foot" in chCat || "ppv" in chCat) score += 10
            if ("fr" in chName || "france" in chCat || ch.name.startsWith("FR", ignoreCase = true) || "|fr|" in ch.name.lowercase()) score += 12
            if ("uhd" in chName || "4k" in chName) score += 6
            else if ("fhd" in chName || "hd" in chName) score += 4
            if ("sd" in chName && "hd" !in chName) score -= 4
            // Avoid matching generic news/cinema Canal+ when looking for sport if Canal+ Foot/Sport exists
            if ("canal" in chName && ("foot" in chName || "sport" in chName || "live" in chName)) score += 14
            if ("canal" in chName && ("cinema" in chName || "series" in chName || "kids" in chName || "docs" in chName)) score -= 35
            if ("f1" in event.league.id && ("f1" in chName || "formula" in chName)) score += 20
            if ("nba" in event.league.id && "nba" in chName) score += 20
            if ("ufc" in event.league.id && ("ufc" in chName || "rmc sport 1" in chName || "rmc sport 2" in chName)) score += 20

            if (score > (best?.score ?: 0)) {
                best = ChannelMatch(ch, score, reason.ifBlank { "Chaîne Sport" })
            }
        }
        return best?.takeIf { it.score >= 25 }
    }

    /** Returns channels that look like sports channels (for fallback quick-pick). */
    fun sportChannels(channels: List<ChannelCandidate>): List<ChannelCandidate> =
        channels.filter { ch ->
            val hay = norm("${ch.name} ${ch.category}")
            "sport" in hay || "foot" in hay || "ppv" in hay || knownSportNetworks.any { matchesNetwork(hay, norm(it)) }
        }

    private fun matchesNetwork(channelNorm: String, networkNorm: String): Boolean {
        if (networkNorm.isBlank()) return false
        if (networkNorm == "canal+" || networkNorm == "canal plus") {
            return "canal+" in channelNorm || "canal +" in channelNorm || "canal plus" in channelNorm || "c+ " in channelNorm
        }
        if (networkNorm == "bein") return "bein" in channelNorm || "be in" in channelNorm
        return containsWordOrPhrase(channelNorm, networkNorm)
    }

    private fun containsWordOrPhrase(haystack: String, needle: String): Boolean {
        if (needle.isEmpty()) return false
        val idx = haystack.indexOf(needle)
        if (idx < 0) return false
        val beforeOk = idx == 0 || !haystack[idx - 1].isLetterOrDigit()
        val afterIdx = idx + needle.length
        val afterOk = afterIdx >= haystack.length || !haystack[afterIdx].isLetterOrDigit()
        return beforeOk && afterOk
    }

    internal fun norm(raw: String): String =
        Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9+\\s]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    private val dateTimeFmt = DateTimeFormatter.ofPattern("dd/MM · HH:mm")

    fun formatStartTime(startMs: Long): String {
        if (startMs <= 0L) return ""
        val zdt = Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault())
        val today = Instant.now().atZone(ZoneId.systemDefault()).toLocalDate()
        return if (zdt.toLocalDate() == today) zdt.format(timeFmt) else zdt.format(dateTimeFmt)
    }
}
