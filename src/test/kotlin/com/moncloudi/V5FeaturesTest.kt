package com.moncloudi

import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.moncloudi.core.IptvAccount
import com.moncloudi.core.IptvType
import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.MediaServerKind
import com.moncloudi.core.SavedItem
import com.moncloudi.core.Settings
import com.moncloudi.core.StatusEntry
import com.moncloudi.core.Store
import com.moncloudi.core.Updates
import com.moncloudi.core.UserLibrary
import com.moncloudi.core.WatchStatus
import com.moncloudi.core.mapper
import com.moncloudi.player.ExternalPlayer
import com.moncloudi.player.PlayQueue
import com.moncloudi.player.PlaybackManager
import com.moncloudi.player.SmartPicker
import com.moncloudi.player.formatFinishTime
import com.moncloudi.providers.IptvProvider
import com.moncloudi.providers.JellyfinProvider
import com.moncloudi.providers.ReleaseCalendar
import com.moncloudi.providers.SportsTrak
import com.moncloudi.sync.CompanionServer
import com.moncloudi.ui.PaletteEntry
import com.moncloudi.ui.filterPaletteEntries
import com.moncloudi.ui.isRadioChannel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Comprehensive unit & integration tests for MonCloudi Desktop v5.0.0 features. */
class V5FeaturesTest {

    // ----- 1. SportsTrak: ESPN parsing, IPTV matching, Anti-Spoiler & Favorite Teams -----

    @Test
    fun sportsTrakParsesEspnScoreboardAndAntiSpoiler() {
        val ligue1 = SportsTrak.leagues.first { it.id == "ligue1" }
        val json = mapper.readTree(
            """
            {
              "events": [
                {
                  "id": "evt-live",
                  "date": "2026-04-20T19:00Z",
                  "name": "Paris Saint-Germain vs Olympique de Marseille",
                  "shortName": "PSG vs OM",
                  "competitions": [{
                    "status": {"type": {"state": "in", "shortDetail": "64'"}},
                    "competitors": [
                      {"homeAway": "home", "score": "2", "team": {"displayName": "Paris Saint-Germain", "shortDisplayName": "PSG", "logo": "https://img/psg.png"}},
                      {"homeAway": "away", "score": "1", "team": {"displayName": "Olympique de Marseille", "shortDisplayName": "OM", "logo": "https://img/om.png"}}
                    ],
                    "broadcasts": [{"names": ["DAZN", "beIN SPORTS 1"]}]
                  }]
                },
                {
                  "id": "evt-up",
                  "date": "2026-04-21T19:00:00Z",
                  "name": "Lyon vs Monaco",
                  "shortName": "OL vs ASM",
                  "competitions": [{
                    "status": {"type": {"state": "pre", "shortDetail": "21:00"}},
                    "competitors": [
                      {"homeAway": "home", "score": "0", "team": {"displayName": "Olympique Lyonnais", "shortDisplayName": "Lyon"}},
                      {"homeAway": "away", "score": "0", "team": {"displayName": "AS Monaco", "shortDisplayName": "Monaco"}}
                    ]
                  }]
                }
              ]
            }
            """.trimIndent(),
        )
        val events = SportsTrak.parseScoreboard(json, ligue1)
        assertEquals(2, events.size)

        val live = events[0]
        assertEquals(SportsTrak.EventState.LIVE, live.state)
        assertEquals("64'", live.statusDetail)
        assertEquals("2 - 1", live.formattedScore(antiSpoiler = false))
        assertEquals("•• - ••", live.formattedScore(antiSpoiler = true))
        assertTrue("DAZN" in live.broadcasts)
        assertTrue(live.involvesAnyTeam(setOf("PSG")))
        assertFalse(live.involvesAnyTeam(setOf("Lille")))

        val upcoming = events[1]
        assertEquals(SportsTrak.EventState.UPCOMING, upcoming.state)
        assertEquals("vs", upcoming.formattedScore(antiSpoiler = true))

        // Sorting puts LIVE first, and within UPCOMING boosts followed teams to top.
        val up2 = upcoming.copy(id = "evt-up2", name = "Lille vs Nice", competitors = listOf(
            SportsTrak.Competitor("LOSC Lille", "Lille", homeAway = "home"),
            SportsTrak.Competitor("OGC Nice", "Nice", homeAway = "away"),
        ), startMs = upcoming.startMs - 10_000)
        val sorted = SportsTrak.sortEvents(listOf(up2, upcoming, live), favoriteTeams = setOf("Lyon"))
        assertEquals(listOf("evt-live", "evt-up", "evt-up2"), sorted.map { it.id })
    }

    @Test
    fun sportsTrakMatchesIptvChannelsSmartly() {
        val ucl = SportsTrak.leagues.first { it.id == "ucl" }
        val f1 = SportsTrak.leagues.first { it.id == "f1" }
        val game = SportsTrak.SportEvent(
            id = "ucl1",
            league = ucl,
            name = "Real Madrid vs Arsenal",
            shortName = "RMA vs ARS",
            startMs = 0L,
            state = SportsTrak.EventState.LIVE,
            statusDetail = "HT",
            competitors = listOf(
                SportsTrak.Competitor("Real Madrid", "Real Madrid", homeAway = "home"),
                SportsTrak.Competitor("Arsenal", "Arsenal", homeAway = "away"),
            ),
            broadcasts = listOf("Canal+ Foot"),
        )
        val channels = listOf(
            SportsTrak.ChannelCandidate("IPTV", "FR| Canal+ Cinéma HD", "iptv://1/live/1", "Cinéma"),
            SportsTrak.ChannelCandidate("IPTV", "FR| Canal+ Foot FHD", "iptv://1/live/2", "FR Sport"),
            SportsTrak.ChannelCandidate("IPTV", "FR| Canal+ Sport F1 UHD", "iptv://1/live/3", "FR Sport"),
            SportsTrak.ChannelCandidate("IPTV", "PPV | Real Madrid - Arsenal LIVE", "iptv://1/live/4", "Sport PPV"),
        )
        // Direct event PPV channel containing both teams wins first!
        val directMatch = assertNotNull(SportsTrak.matchChannel(game, channels))
        assertEquals("iptv://1/live/4", directMatch.candidate.url)

        // Without PPV channel, Canal+ Foot wins over Canal+ Cinéma!
        val netMatch = assertNotNull(SportsTrak.matchChannel(game, channels.dropLast(1)))
        assertEquals("iptv://1/live/2", netMatch.candidate.url)

        // F1 matches Canal+ Sport F1 UHD
        val gp = SportsTrak.SportEvent(
            id = "f1-monaco",
            league = f1,
            name = "Monaco Grand Prix",
            shortName = "Monaco GP",
            startMs = 0L,
            state = SportsTrak.EventState.LIVE,
            statusDetail = "Lap 40",
            competitors = emptyList(),
            broadcasts = emptyList(),
        )
        val f1Match = assertNotNull(SportsTrak.matchChannel(gp, channels))
        assertEquals("iptv://1/live/3", f1Match.candidate.url)
    }

    // ----- 2. Stalker / Ministra Portal Support -----

    @Test
    fun stalkerParsersAndEndToEndPortalHandshake() = runBlocking {
        assertEquals(
            listOf("http://portal.test/portal.php", "http://portal.test/server/load.php", "http://portal.test/c/portal.php"),
            IptvProvider.stalkerCandidateEndpoints("http://portal.test/c/"),
        )
        assertEquals("http://stream.test/live/1.ts", IptvProvider.cleanStalkerCmd("ffmpeg http://stream.test/live/1.ts"))
        assertEquals("https://stream.test/ch.m3u8", IptvProvider.cleanStalkerCmd("ffrt https://stream.test/ch.m3u8"))

        var sawMacCookie = false
        var sawBearerToken = false
        var sawProfileCall = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/portal.php") { ex ->
            val q = ex.requestURI.rawQuery.orEmpty()
            val cookie = ex.requestHeaders.getFirst("Cookie").orEmpty()
            val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            if ("00%3A1A%3A79%3A11%3A22%3A33" in cookie || "00:1A:79:11:22:33" in cookie) sawMacCookie = true
            if (auth == "Bearer STALKER_TOK_99") sawBearerToken = true
            val body = when {
                "action=handshake" in q -> """{"js":{"token":"STALKER_TOK_99"}}"""
                "action=get_profile" in q -> { sawProfileCall = true; """{"js":{"id":1}}""" }
                "action=get_genres" in q -> """{"js":[{"id":"10","title":"FR Sport"}]}"""
                "action=get_all_channels" in q -> """{"js":{"data":[{"id":"42","name":"beIN Sports 1 FHD","tv_genre_id":"10","cmd":"ffrt http://localhost/ch/42","logo":"http://img/bein.png","xmltv_id":"bein1.fr"}]}}"""
                "action=create_link" in q -> """{"js":{"cmd":"ffmpeg http://cdn.example.test/live/42.ts?tok=abc"}}"""
                else -> """{"js":{}}"""
            }.toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/c/"
            val acc = IptvAccount(
                id = "stk1",
                name = "MagBox",
                type = IptvType.STALKER,
                url = base,
                macAddress = "00:1A:79:11:22:33",
            )
            val provider = IptvProvider(acc)
            provider.prepare()
            assertTrue(sawMacCookie, "Stalker requests must send MAC cookie")
            assertTrue(sawBearerToken, "Authenticated Stalker requests must send Bearer token")
            assertTrue(sawProfileCall, "Stalker handshake must call get_profile")

            val channels = provider.channels()
            assertEquals(1, channels.size)
            assertEquals("beIN Sports 1 FHD", channels[0].name)
            assertEquals("FR Sport", channels[0].category)

            val loaded = assertIs<LiveStreamLoadResponse>(provider.load(channels[0].url))
            val links = mutableListOf<ExtractorLink>()
            provider.loadLinks(loaded.dataUrl, false, {}) { links += it }
            assertEquals(1, links.size)
            assertEquals("http://cdn.example.test/live/42.ts?tok=abc", links[0].url)
        } finally {
            server.stop(0)
        }
    }

    // ----- 3. Emby Media Server Support -----

    @Test
    fun embyServerReusesJellyfinProviderWithEmbyHeadersAndBranding() = runBlocking {
        var sawEmbyHeader = false
        var sawEmbyToken = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            if (ex.requestHeaders.getFirst("X-Emby-Authorization")?.contains("Token=\"emby_secret\"") == true) sawEmbyHeader = true
            if (ex.requestHeaders.getFirst("X-Emby-Token") == "emby_secret") sawEmbyToken = true
            val body = """{"MediaSources":[]}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val provider = JellyfinProvider(
                MediaServerAccount(
                    id = "emby1",
                    kind = MediaServerKind.EMBY,
                    name = "NAS Salon",
                    serverUrl = base,
                    accessToken = "emby_secret",
                    userId = "u42",
                    clientId = "cid1",
                ),
            )
            assertEquals("Emby · NAS Salon", provider.name)
            val links = mutableListOf<ExtractorLink>()
            provider.loadLinks("jf|item99", false, {}) { links += it }
            assertTrue(sawEmbyHeader, "Emby requests must send X-Emby-Authorization")
            assertTrue(sawEmbyToken, "Emby requests must send X-Emby-Token")
            assertTrue(links.any { it.name.startsWith("Emby · Direct Play") })
            assertTrue(SmartPicker.isLocalServer(links.first()), "SmartPicker must recognize Emby as local server")
        } finally {
            server.stop(0)
        }
    }

    // ----- 4. Xtream Catch-Up / Replay URL Formatting -----

    @Test
    fun xtreamCatchupUrlFormatsTimeshiftCorrectly() {
        val provider = IptvProvider(IptvAccount("x", "Test", IptvType.XTREAM, "http://iptv.example:8080", "alice", "s3cret"))
        val startMs = ZonedDateTime.of(2026, 4, 20, 20, 30, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val url = provider.catchupUrl(streamId = "1234", startMs = startMs, minutes = 90)
        assertEquals("http://iptv.example:8080/timeshift/alice/s3cret/90/2026-04-20:20-30/1234.ts", url)
    }

    // ----- 5. ReleaseCalendar Filtering (ON_HOLD / DROPPED) + Season Premiere Flag -----

    @Test
    fun releaseCalendarFiltersOnHoldDroppedAndFlagsSeasonPremieres() {
        val s1 = SavedItem("Active Show", "u1", "A")
        val s2 = SavedItem("Paused Show", "u2", "A")
        val s3 = SavedItem("Dropped Show", "u3", "A")
        val s4 = SavedItem("Unmarked Show", "u4", "A")
        val statuses = mapOf(
            "A|u1" to StatusEntry(s1, WatchStatus.WATCHING, 1L),
            "A|u2" to StatusEntry(s2, WatchStatus.ON_HOLD, 1L),
            "A|u3" to StatusEntry(s3, WatchStatus.DROPPED, 1L),
        )
        val kept = ReleaseCalendar.filterFollowed(listOf(s1, s2, s3, s4), statuses)
        assertEquals(listOf("Active Show", "Unmarked Show"), kept.map { it.name })

        val today = LocalDate.of(2026, 4, 10)
        val videos = mapper.readTree(
            """
            [
              {"season": 3, "episode": 1, "title": "Season Opener", "released": "2026-04-12T20:00:00Z"},
              {"season": 3, "episode": 2, "title": "Episode Two", "released": "2026-04-19T20:00:00Z"}
            ]
            """.trimIndent(),
        )
        val parsed = ReleaseCalendar.parseUpcoming("Show", null, "A", "u1", videos, today, today.plusDays(14))
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].isPremiere, "episode == 1 must be flagged as season premiere")
        assertFalse(parsed[1].isPremiere, "episode > 1 must not be flagged as premiere")
    }

    // ----- 6. 6-Digit AES-256-GCM LAN Sync Code + Web Config Routes -----

    @Test
    fun sixDigitAesGcmSyncCodeRoundTripAndServerEndpoints() = runBlocking {
        val secretPayload = """{"accounts":{"iptvAccounts":[{"name":"Box"}]},"hello":"moncloudi-v5"}"""
        val env1 = CompanionServer.encryptWithCode(secretPayload, "482910")
        val env2 = CompanionServer.encryptWithCode(secretPayload, "482910")
        assertNotEquals(env1.ciphertext, env2.ciphertext, "Random salt & IV must prevent deterministic ciphertext")
        assertEquals(secretPayload, CompanionServer.decryptWithCode(env1, "482910"))
        assertFailsWith<Exception>("Wrong 6-digit code must fail AES-GCM tag verification") {
            CompanionServer.decryptWithCode(env1, "000000")
        }

        val prevSettings = Store.settings
        val prevLib = Store.library
        try {
            Store.updateSettings { it.copy(companionToken = "tok-v5-test", companionEnabled = false) }
            val port = CompanionServer.start(0)!!
            val base = "http://127.0.0.1:$port"
            val auth = mapOf("X-MonCloudi-Token" to "tok-v5-test")

            // Create one-time 6-digit code via authenticated POST
            val created = app.post(
                "$base/api/sync/code/create",
                headers = auth,
                requestBody = "{}".toRequestBody("application/json".toMediaType()),
                timeout = 5,
            )
            assertEquals(200, created.code)
            val code = mapper.readTree(created.text).path("code").asText()
            assertEquals(6, code.length)
            assertTrue(code.all(Char::isDigit))

            // Redeem code without X-MonCloudi-Token (one-time code IS the secret)
            val redeemed = app.get("$base/api/sync/code/$code", timeout = 5)
            assertEquals(200, redeemed.code)
            val envelope = mapper.readValue(redeemed.text, CompanionServer.EncryptedSyncEnvelope::class.java)
            val decrypted = mapper.readTree(CompanionServer.decryptWithCode(envelope, code))
            assertTrue(decrypted.has("accounts"))
            assertTrue(decrypted.has("snapshot"))

            // Second redemption must fail (one-time use!)
            assertEquals(404, app.get("$base/api/sync/code/$code", timeout = 5).code)

            // Web Config Editor HTML + state API
            val setupHtml = app.get("$base/setup", timeout = 5)
            assertEquals(200, setupHtml.code)
            assertTrue("MonCloudi" in setupHtml.text && "/api/setup/state" in setupHtml.text)

            val setupState = app.get("$base/api/setup/state", headers = auth, timeout = 5)
            assertEquals(200, setupState.code)
            assertTrue(mapper.readTree(setupState.text).has("iptvAccounts"))
        } finally {
            CompanionServer.stop()
            Store.updateSettings { prevSettings }
            if (Store.library != prevLib) Store.replaceLibrary(prevLib)
        }
    }

    // ----- 7. Binge Group Scoring, Network Buffer Preset, & Anti-Dropout Safe Progress -----

    @Test
    fun bingeGroupScoringPrioritizesMatchingReleaseAndAddon() = runBlocking {
        val activeSig = PlayQueue.extractBingeSignature("Torrentio · 1080p · MULTI · S01E01-FLUX", "Stremio")
        assertEquals("torrentio", activeSig.addonPrefix)
        assertEquals("flux", activeSig.releaseGroup)
        assertEquals("1080p", activeSig.qualityTag)
        assertTrue("multi" in activeSig.langTags)

        val linkOther = newExtractorLink("Stremio", "MediaFusion · 1080p · VO · S01E02-NTb", "http://a/1.mkv", ExtractorLinkType.VIDEO) { quality = 1080 }
        val linkBinge = newExtractorLink("Stremio", "Torrentio · 1080p · MULTI · S01E02-FLUX", "http://a/2.mkv", ExtractorLinkType.VIDEO) { quality = 1080 }

        assertTrue(PlayQueue.bingeMatchScore(linkBinge, activeSig) > PlayQueue.bingeMatchScore(linkOther, activeSig))
        val prev = Store.settings
        try {
            Store.updateSettings { it.copy(preferBingeGroup = true) }
            val picked = PlaybackManager.bestLink(listOf(linkOther, linkBinge), bingeSignature = activeSig)
            assertEquals(linkBinge.url, picked?.url)
        } finally {
            Store.updateSettings { prev }
        }
    }

    @Test
    fun networkBufferPresetsProduceExpectedMpvArgs() {
        val low = ExternalPlayer.networkBufferArgs("low")
        assertTrue("--cache=no" in low)
        assertTrue("--demuxer-readahead-secs=2" in low)

        val large = ExternalPlayer.networkBufferArgs("large")
        assertTrue("--cache=yes" in large)
        assertTrue("--demuxer-max-bytes=150MiB" in large)
        assertTrue("--demuxer-readahead-secs=30" in large)

        val balanced = ExternalPlayer.networkBufferArgs("balanced")
        assertTrue("--cache=yes" in balanced)
        assertTrue("--demuxer-max-bytes=128MiB" in balanced)
    }

    @Test
    fun antiDropoutNeverMarksShortErrorClipAsWatched() {
        val prevLib = Store.library
        try {
            Store.saveProgress("TestApi", "short-error-clip", position = 8.0, duration = 8.5)
            assertFalse(Store.isWatched("TestApi", "short-error-clip"), "An 8 s error clip must never be marked watched")
            assertNull(Store.progressOf("TestApi", "short-error-clip"))
        } finally {
            Store.replaceLibrary(prevLib)
        }
    }

    // ----- 8. Cinema Finish Time (« Fini à HHhMM ») -----

    @Test
    fun cinemaFinishTimeSubtractsCreditsAndRespectsSpeed() {
        val now = ZonedDateTime.of(2026, 4, 20, 21, 0, 0, 0, ZoneId.of("Europe/Paris"))
        // Movie: 2h00 remaining -> -5 min credits = 1h55 -> Fini à 22h55
        assertEquals("Fini à 22h55", formatFinishTime(positionSec = 0.0, durationSec = 7200.0, isSeries = false, speed = 1.0, now = now))
        // Series: 45 min remaining -> -2 min credits = 43 min -> Fini à 21h43
        assertEquals("Fini à 21h43", formatFinishTime(positionSec = 0.0, durationSec = 2700.0, isSeries = true, speed = 1.0, now = now))
        // Speed 2.0x on 60 min series -> 30 min real - 2 min credits = 28 min -> Fini à 21h28
        assertEquals("Fini à 21h28", formatFinishTime(positionSec = 0.0, durationSec = 3600.0, isSeries = true, speed = 2.0, now = now))
        // Very near end (< credit offset): never goes into the past (raw remaining = 60 s -> 21h01)
        assertEquals("Fini à 21h01", formatFinishTime(positionSec = 3540.0, durationSec = 3600.0, isSeries = false, speed = 1.0, now = now))
        assertNull(formatFinishTime(0.0, 0.0, false, 1.0, now))
    }

    // ----- 9. Update Channel (Stable vs Beta) & Semver Prereleases -----

    @Test
    fun updatesSupportBetaPrereleaseChannelAndSemverComparison() {
        assertTrue(Updates.isNewer("5.0.0-beta.1", "4.6.7"))
        assertTrue(Updates.isNewer("5.0.0-beta.2", "5.0.0-beta.1"))
        assertTrue(Updates.isNewer("5.0.0", "5.0.0-beta.2"))
        assertFalse(Updates.isNewer("5.0.0-beta.2", "5.0.0"))

        val releasesJson = """
            [
              {"tag_name": "v5.0.0-beta.3", "draft": true, "prerelease": true, "html_url": "https://gh/draft", "body": "Draft", "assets": []},
              {"tag_name": "v5.0.0-beta.2", "draft": false, "prerelease": true, "html_url": "https://gh/b2", "body": "Beta 2", "assets": []},
              {"tag_name": "v4.7.0", "draft": false, "prerelease": false, "html_url": "https://gh/470", "body": "Stable", "assets": []}
            ]
        """.trimIndent()

        val betaRes = Updates.parseReleaseFromJson(releasesJson, current = "4.6.7", beta = true)
        assertEquals("5.0.0-beta.2", betaRes.latestVersion)
        val betaUpdate = assertNotNull(betaRes.update)
        assertTrue(betaUpdate.isPrerelease)

        val stableRes = Updates.parseReleaseFromJson(releasesJson, current = "4.6.7", beta = false)
        assertEquals("4.7.0", stableRes.latestVersion)
        val stableUpdate = assertNotNull(stableRes.update)
        assertFalse(stableUpdate.isPrerelease)
    }

    // ----- 10. Command Palette & Radio Detection Helpers -----

    @Test
    fun commandPaletteFilteringAndRadioDetection() {
        val entries = listOf(
            PaletteEntry("1", "Sports Trak", "Scores en direct", "Écrans", Icons.Default.Home, "foot nba") {},
            PaletteEntry("2", "Guide TV", "Grille EPG", "Écrans", Icons.Default.Home, "iptv") {},
            PaletteEntry("3", "Paramètres Lecteur", "Tampon & Lip-Sync", "Paramètres", Icons.Default.Home, "mpv") {},
        )
        assertEquals(listOf("1"), filterPaletteEntries(entries, "nba").map { it.id })
        assertEquals(listOf("2"), filterPaletteEntries(entries, "guide epg").map { it.id })

        val radioCh = IptvProvider.GuideChannel("NRJ Radio Hits", null, "FR Radios", null, "iptv://1/live/r1")
        val tvCh = IptvProvider.GuideChannel("TF1 HD", null, "FR Généraliste", null, "iptv://1/live/t1")
        assertTrue(isRadioChannel(radioCh))
        assertFalse(isRadioChannel(tvCh))
    }
}
