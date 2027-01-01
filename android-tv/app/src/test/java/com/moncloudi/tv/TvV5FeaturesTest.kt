package com.moncloudi.tv

import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.IptvType
import com.moncloudi.tv.core.LibraryData
import com.moncloudi.tv.core.MediaServerAccount
import com.moncloudi.tv.core.MediaServerKind
import com.moncloudi.tv.core.OfflineDownloadEntry
import com.moncloudi.tv.core.PlayableLink
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.StatusEntry
import com.moncloudi.tv.core.TvProgramReminder
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.TvUpdates
import com.moncloudi.tv.core.WatchStatus
import com.moncloudi.tv.core.tvMapper
import com.moncloudi.tv.player.bufferPresetConfig
import com.moncloudi.tv.player.formatAudioDelayMs
import com.moncloudi.tv.providers.IptvChannel
import com.moncloudi.tv.providers.IptvProvider
import com.moncloudi.tv.providers.TvBingeMatcher
import com.moncloudi.tv.providers.TvDownloadManager
import com.moncloudi.tv.providers.TvJellyfinProvider
import com.moncloudi.tv.providers.TvLanSetupServer
import com.moncloudi.tv.providers.TvLanSyncCrypto
import com.moncloudi.tv.providers.TvReleaseCalendar
import com.moncloudi.tv.providers.TvSmartPicker
import com.moncloudi.tv.providers.TvSportsTrak
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class TvV5FeaturesTest {

    @Test
    fun parsesEspnScoreboardMatchesIptvChannelsAndAppliesAntiSpoiler() {
        val ucl = TvSportsTrak.leagues.first { it.id == "ucl" }
        val json = """
            {
              "events": [
                {
                  "id": "9001",
                  "name": "Paris Saint-Germain vs Real Madrid",
                  "shortName": "PSG vs RMA",
                  "date": "2026-04-15T19:00Z",
                  "competitions": [
                    {
                      "date": "2026-04-15T19:00Z",
                      "venue": { "fullName": "Parc des Princes" },
                      "status": {
                        "type": { "state": "in", "shortDetail": "64'" }
                      },
                      "broadcasts": [
                        { "names": ["Canal+", "beIN Sports"] }
                      ],
                      "competitors": [
                        {
                          "homeAway": "home",
                          "score": "2",
                          "team": { "displayName": "Paris Saint-Germain", "logo": "https://img/psg.png" }
                        },
                        {
                          "homeAway": "away",
                          "score": "1",
                          "team": { "displayName": "Real Madrid", "logo": "https://img/rma.png" }
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val events = TvSportsTrak.parseEspnScoreboard(ucl, json)
        assertEquals(1, events.size)
        val ev = events.first()
        assertEquals("Paris Saint-Germain", ev.homeTeam)
        assertEquals("Real Madrid", ev.awayTeam)
        assertTrue(ev.isLive)
        assertEquals("2 – 1", TvSportsTrak.formatScore(ev, antiSpoiler = false))
        assertEquals("Score masqué", TvSportsTrak.formatScore(ev, antiSpoiler = true))
        assertTrue(TvSportsTrak.isFavoriteTeamEvent(ev, setOf("Paris Saint-Germain")))
        assertFalse(TvSportsTrak.isFavoriteTeamEvent(ev, setOf("Arsenal")))

        val channels = listOf(
            "IPTV · Demo" to IptvChannel("1", "FR | Canal+ Foot 4K", "FR Sport", null, "http://ex/1.m3u8", TvType.Live),
            "IPTV · Demo" to IptvChannel("2", "FR | Arte HD", "FR Généraliste", null, "http://ex/2.m3u8", TvType.Live),
            "IPTV · Demo" to IptvChannel("3", "PPV | Paris Saint-Germain vs Real Madrid FHD", "Sport Events", null, "http://ex/3.m3u8", TvType.Live),
        )
        val matches = TvSportsTrak.matchChannels(ev, channels)
        assertEquals(2, matches.size)
        // Direct match PPV channel scores highest, followed by Canal+ Foot 4K; Arte does not match
        assertEquals("3", matches[0].channel.id)
        assertEquals("1", matches[1].channel.id)
    }

    @Test
    fun parsesStalkerMinistraPortalResponsesCleanly() {
        assertEquals("http://portal.example.com/portal.php", IptvProvider.normalizeStalkerPortalUrl("http://portal.example.com/c/"))
        assertEquals("http://portal.example.com/stalker_portal/server/load.php", IptvProvider.normalizeStalkerPortalUrl("http://portal.example.com/stalker_portal"))
        assertEquals("http://portal.example.com/portal.php", IptvProvider.normalizeStalkerPortalUrl("http://portal.example.com/portal.php"))

        val hs = """{"js":{"token":"ABC123TOKEN"}}"""
        assertEquals("ABC123TOKEN", IptvProvider.parseStalkerHandshake(hs))

        val genresJson = """{"js":[{"id":"10","title":"Sport FR"},{"id":"20","title":"Cinéma"}]}"""
        val genres = IptvProvider.parseStalkerGenres(genresJson)
        assertEquals("Sport FR", genres["10"])

        val channelsJson = """
            {
              "js": {
                "data": [
                  {
                    "id": "55",
                    "name": "beIN Sports 1 HD",
                    "cmd": "ffmpeg http://localhost/ch/55",
                    "logo": "bein1.png",
                    "tv_genre_id": "10",
                    "xmltv_id": "bein1.fr",
                    "tv_archive": 1,
                    "tv_archive_duration": 72
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = IptvProvider.parseStalkerChannels(channelsJson, genres, "http://portal.example.com")
        assertEquals(1, parsed.size)
        assertEquals("stalker:55", parsed[0].id)
        assertEquals("Sport FR", parsed[0].group)
        assertEquals("http://portal.example.com/misc/logos/320/bein1.png", parsed[0].logo)
        assertTrue(parsed[0].supportsCatchup)

        val linkJson = """{"js":{"cmd":"ffmpeg http://edge.example.com/live/token/55.ts"}}"""
        assertEquals("http://edge.example.com/live/token/55.ts", IptvProvider.parseStalkerCreateLink(linkJson))
    }

    @Test
    fun buildsXtreamCatchupTimeshiftUrlsAccurately() {
        val startMs = Instant.parse("2026-04-12T20:15:00Z").toEpochMilli()
        val url = IptvProvider.buildXtreamCatchupUrl(
            baseUrl = "http://iptv.example.com:8080/",
            username = "alice",
            password = "secret",
            streamId = "4201",
            startMs = startMs,
            durationMinutes = 90,
            ext = "ts",
            zoneId = ZoneOffset.UTC,
        )
        assertEquals("http://iptv.example.com:8080/timeshift/alice/secret/90/2026-04-12:20-15/4201.ts", url)
    }

    @Test
    fun filtersReleaseCalendarExcludingOnHoldAndDroppedAndFlagsPremieres() {
        val activeShow = SavedItem("Stremio", "Severance", "stremio://series/tt11280740", null, TvType.TvSeries)
        val pausedShow = SavedItem("Stremio", "Paused Series", "stremio://series/tt0000001", null, TvType.TvSeries)
        val droppedShow = SavedItem("Stremio", "Dropped Series", "stremio://series/tt0000002", null, TvType.TvSeries)
        val movie = SavedItem("Stremio", "Dune", "stremio://movie/tt1160419", null, TvType.Movie)

        val lib = LibraryData(
            favorites = listOf(activeShow, pausedShow, droppedShow, movie),
            statuses = mapOf(
                "Stremio|stremio://series/tt0000001" to StatusEntry(pausedShow, WatchStatus.ON_HOLD),
                "Stremio|stremio://series/tt0000002" to StatusEntry(droppedShow, WatchStatus.DROPPED),
            ),
        )
        val followed = TvReleaseCalendar.followedSeries(lib)
        assertEquals(1, followed.size)
        assertEquals("Severance", followed.first().name)

        val videosJson = """
            [
              { "season": 2, "episode": 1, "title": "Hello, Ms. Cobel", "released": "2026-05-02T00:00:00.000Z" },
              { "season": 2, "episode": 2, "title": "Goodbye, Mrs. Selvig", "released": "2026-05-09T00:00:00.000Z" },
              { "season": 1, "episode": 1, "title": "Old Episode", "released": "2022-02-18T00:00:00.000Z" }
            ]
        """.trimIndent()
        val parsed = TvReleaseCalendar.parseEpisodes(
            series = "Severance",
            posterUrl = "https://img/sev.jpg",
            apiName = "Stremio",
            url = activeShow.url,
            videos = tvMapper.readTree(videosJson),
            fromDate = LocalDate.of(2026, 5, 1),
            toDate = LocalDate.of(2026, 5, 31),
        )
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].isSeasonPremiere)
        assertFalse(parsed[1].isSeasonPremiere)
        assertEquals("S2·E1", parsed[0].codeLabel)
    }

    @Test
    fun encryptsAndDecryptsSixDigitLanSyncCodeWithAesGcm() {
        val code = TvLanSyncCrypto.generateSixDigitCode()
        assertEquals(6, code.length)
        assertTrue(code.all(Char::isDigit))

        val secretJson = """{"iptvAccounts":[{"id":"1","name":"Salon","type":"STALKER","macAddress":"00:1A:79:AA:BB:CC"}]}"""
        val encrypted = TvLanSyncCrypto.encrypt(secretJson, code)
        assertFalse(encrypted.contains("STALKER"))
        assertEquals(secretJson, TvLanSyncCrypto.decrypt(encrypted, code))

        val wrongCode = if (code == "123456") "654321" else "123456"
        val failed = runCatching { TvLanSyncCrypto.decrypt(encrypted, wrongCode) }.isFailure
        assertTrue(failed)

        // Desktop CompanionServer wire-compatible {salt, iv, ciphertext} envelope round-trip
        val env = TvLanSyncCrypto.encryptEnvelope(secretJson, code)
        assertTrue(env.salt.isNotBlank() && env.iv.isNotBlank() && env.ciphertext.isNotBlank())
        assertEquals(secretJson, TvLanSyncCrypto.decryptEnvelope(env, code))
        assertTrue(runCatching { TvLanSyncCrypto.decryptEnvelope(env, wrongCode) }.isFailure)
    }

    @Test
    fun matchesBingeGroupPreferredSourceAcrossEpisodes() {
        val ep1Chosen = PlayableLink("Torrentio · 1080p · MULTI · HEVC · S01E01-SPARKS · 2.1 Go", "https://ex/ep1.mkv", 1080)
        val sig = TvBingeMatcher.signatureOf(ep1Chosen)
        assertTrue(sig.contains("torrentio"))
        assertTrue(sig.contains("1080p"))
        assertTrue(sig.contains("sparks"))

        val ep2Candidates = listOf(
            PlayableLink("MediaFusion · 2160p · VOSTFR · S01E02-OTHER · 8.0 Go", "https://ex/ep2_a.mkv", 2160),
            PlayableLink("Torrentio · 1080p · MULTI · HEVC · S01E02-SPARKS · 2.3 Go", "https://ex/ep2_b.mkv", 1080),
            PlayableLink("Torrentio · 720p · VF · S01E02-XYZ · 1.0 Go", "https://ex/ep2_c.mkv", 720),
        )
        assertEquals(1, TvBingeMatcher.findBestMatchIndex(ep2Candidates, sig, preferBingeGroup = true))
        assertEquals(0, TvBingeMatcher.findBestMatchIndex(ep2Candidates, sig, preferBingeGroup = false))
    }

    @Test
    fun selectsBetaOrStableReleaseAccordingToUpdateChannel() {
        val releasesJson = """
            [
              {
                "tag_name": "v5.1.0-beta.2",
                "prerelease": true,
                "draft": false,
                "html_url": "https://github.com/Nikola17/MonCloudi/releases/tag/v5.1.0-beta.2",
                "body": "Beta 2 notes",
                "assets": [
                  { "name": "MonCloudi-5.1.0-beta.2-android-tv.apk", "browser_download_url": "https://cdn/beta2-android-tv.apk" }
                ]
              },
              {
                "tag_name": "v5.0.2",
                "prerelease": false,
                "draft": false,
                "html_url": "https://github.com/Nikola17/MonCloudi/releases/tag/v5.0.2",
                "body": "Stable notes",
                "assets": [
                  { "name": "MonCloudi-5.0.2-android-tv.apk", "browser_download_url": "https://cdn/stable-android-tv.apk" }
                ]
              }
            ]
        """.trimIndent()

        val stablePick = TvUpdates.selectRelease(releasesJson, currentVersion = "5.0.0", channel = "stable")
        assertNotNull(stablePick)
        assertEquals("5.0.2", stablePick!!.first.version)
        assertFalse(stablePick.first.isPrerelease)

        val betaPick = TvUpdates.selectRelease(releasesJson, currentVersion = "5.0.0", channel = "beta")
        assertNotNull(betaPick)
        assertEquals("5.1.0-beta.2", betaPick!!.first.version)
        assertTrue(betaPick.first.isPrerelease)

        // Stable release is strictly newer than a beta of the same version
        assertTrue(TvUpdates.isNewer("5.1.0", "5.1.0-beta.2"))
        assertTrue(TvUpdates.isNewer("5.1.0-beta.2", "5.1.0-beta.1"))
        assertNull(TvUpdates.selectRelease(releasesJson, currentVersion = "5.1.0", channel = "beta"))
    }

    @Test
    fun supportsEmbyBufferPresetsAudioDelayHlsAndV5StoreHelpers() {
        // Emby branding & local server priority
        val embyAcc = MediaServerAccount(id = "e1", kind = MediaServerKind.EMBY, name = "NAS", serverUrl = "http://192.168.1.5:8096", accessToken = "tok", userId = "u1")
        val embyProv = TvJellyfinProvider(embyAcc)
        assertEquals("Emby · NAS", embyProv.name)
        assertTrue(TvSmartPicker.isLocalServer(PlayableLink("Emby · Direct Play · 1080p", "http://192.168.1.5/v", 1080)))

        // Buffer presets & audio lip-sync formatting
        assertEquals(3_000, bufferPresetConfig("low").minBufferMs)
        assertEquals(15_000, bufferPresetConfig("balanced").minBufferMs)
        assertEquals(120_000, bufferPresetConfig("large").maxBufferMs)
        assertEquals("+50 ms", formatAudioDelayMs(50L))
        assertEquals("−100 ms", formatAudioDelayMs(-100L))
        assertEquals("0 ms", formatAudioDelayMs(0L))

        // HLS playlist parsing
        val m3u8 = """
            #EXTM3U
            #EXTINF:6.0,
            seg_001.ts
            #EXTINF:6.0,
            seg_002.ts
        """.trimIndent()
        val (segs, variant) = TvDownloadManager.parseHlsSegments(m3u8, "https://cdn.example.com/stream/index.m3u8")
        assertNull(variant)
        assertEquals(listOf("https://cdn.example.com/stream/seg_001.ts", "https://cdn.example.com/stream/seg_002.ts"), segs)

        // Store v5 helpers
        val tmpRoot = Files.createTempDirectory("moncloudi-v5-root").toFile()
        val tmpCache = Files.createTempDirectory("moncloudi-v5-cache").toFile()
        try {
            TvStore.initWithDirs(tmpRoot, tmpCache)
            TvStore.toggleFavoriteTeam("PSG")
            assertTrue("PSG" in TvStore.settings.favoriteTeams)
            TvStore.togglePinnedIptvCategory("Sport")
            assertTrue("Sport" in TvStore.settings.pinnedIptvCategories)
            TvStore.toggleHiddenIptvCategory("Sport")
            assertFalse("Sport" in TvStore.settings.pinnedIptvCategories)
            assertTrue("Sport" in TvStore.settings.hiddenIptvCategories)
            TvStore.saveCustomChannelGroup("Mes Sport", listOf("live:1", "live:2"))
            assertEquals(listOf("live:1", "live:2"), TvStore.settings.customChannelGroups["Mes Sport"])

            val rem = TvProgramReminder(channelId = "live:1", channelName = "Canal+", programTitle = "Match", startMs = System.currentTimeMillis() + 600_000L, stopMs = System.currentTimeMillis() + 7_200_000L)
            assertTrue(TvStore.toggleProgramReminder(rem))
            assertTrue(TvStore.hasProgramReminder("live:1", rem.startMs))

            val dl = OfflineDownloadEntry(id = "dl1", title = "Film Test", filePath = "/tmp/film.mp4", isRecording = false)
            TvStore.upsertOfflineDownload(dl)
            assertEquals(1, TvStore.settings.offlineDownloads.size)
            TvStore.removeOfflineDownload("dl1")
            assertTrue(TvStore.settings.offlineDownloads.isEmpty())
        } finally {
            tmpRoot.deleteRecursively()
            tmpCache.deleteRecursively()
        }
    }

    @Test
    fun lanSetupServerRejectsUnauthenticatedConfigInjectionAndWrongSyncCodes() {
        val tmpRoot = Files.createTempDirectory("moncloudi-lansec-root").toFile()
        val tmpCache = Files.createTempDirectory("moncloudi-lansec-cache").toFile()
        val client = okhttp3.OkHttpClient()
        val jsonType = "application/json; charset=utf-8".toMediaType()
        try {
            TvStore.initWithDirs(tmpRoot, tmpCache)
            TvLanSetupServer.stop()
            TvLanSetupServer.resetRateLimitForTest()
            TvLanSetupServer.start(0)
            val base = "http://127.0.0.1:${TvLanSetupServer.port}"

            // 1. Unauthenticated /api/setup/iptv MUST be rejected with 401
            val unauthReq = okhttp3.Request.Builder()
                .url("$base/api/setup/iptv")
                .post("""{"name":"Attacker","url":"http://evil.example/a.m3u","type":"M3U"}""".toRequestBody(jsonType))
                .build()
            client.newCall(unauthReq).execute().use { r ->
                assertEquals(401, r.code)
            }
            assertTrue(TvStore.settings.iptvAccounts.isEmpty())

            // 2. /api/sync/import with a forged code (000000 != real syncCode) MUST be rejected with 401
            val forgedCode = if (TvLanSetupServer.syncCode == "000000") "999999" else "000000"
            val forgedPayload = TvLanSyncCrypto.encrypt("""{"iptvAccounts":[{"id":"x","name":"Evil","url":"http://evil"}]}""", forgedCode)
            val forgedReq = okhttp3.Request.Builder()
                .url("$base/api/sync/import")
                .post(tvMapper.writeValueAsString(mapOf("code" to forgedCode, "payload" to forgedPayload)).toRequestBody(jsonType))
                .build()
            client.newCall(forgedReq).execute().use { r ->
                assertEquals(401, r.code)
            }
            assertTrue(TvStore.settings.iptvAccounts.isEmpty())

            // 3. Authenticated /api/setup/iptv WITH valid sessionToken succeeds
            val authReq = okhttp3.Request.Builder()
                .url("$base/api/setup/iptv")
                .header("X-MonCloudi-Token", TvLanSetupServer.sessionToken)
                .post("""{"name":"Salon","url":"http://192.168.1.5/tv.m3u","type":"M3U"}""".toRequestBody(jsonType))
                .build()
            client.newCall(authReq).execute().use { r ->
                assertEquals(200, r.code)
            }
            assertEquals(1, TvStore.settings.iptvAccounts.size)
        } finally {
            TvLanSetupServer.stop()
            tmpRoot.deleteRecursively()
            tmpCache.deleteRecursively()
        }
    }

    @Test
    fun cancellingDirectAndHlsDownloadsAbortsCleanlyAndNeverMarksCompleted() {
        val tmpRoot = Files.createTempDirectory("moncloudi-dlcancel-root").toFile()
        val tmpCache = Files.createTempDirectory("moncloudi-dlcancel-cache").toFile()
        val srv = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val exec = java.util.concurrent.Executors.newCachedThreadPool()
        val chunk = ByteArray(64 * 1024) { 0x42 }
        val m3u8Bytes = (1..12)
            .joinToString("\n", prefix = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n") { "#EXTINF:4.0,\nseg$it.ts" }
            .toByteArray()
        exec.submit {
            while (!srv.isClosed) {
                val sock = runCatching { srv.accept() }.getOrNull() ?: break
                exec.submit {
                    runCatching {
                        sock.use { s ->
                            val reader = s.getInputStream().bufferedReader()
                            val reqLine = reader.readLine() ?: return@use
                            while (true) {
                                val line = reader.readLine()
                                if (line.isNullOrEmpty()) break
                            }
                            val path = reqLine.split(" ").getOrNull(1) ?: "/"
                            val out = s.getOutputStream()
                            when {
                                path.startsWith("/big.mp4") -> {
                                    val total = chunk.size * 40
                                    out.write("HTTP/1.1 200 OK\r\nContent-Length: $total\r\nConnection: close\r\n\r\n".toByteArray())
                                    repeat(40) {
                                        out.write(chunk)
                                        out.flush()
                                        Thread.sleep(60)
                                    }
                                }
                                path.startsWith("/list.m3u8") -> {
                                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${m3u8Bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                    out.write(m3u8Bytes)
                                    out.flush()
                                }
                                path.startsWith("/seg") -> {
                                    Thread.sleep(100)
                                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${chunk.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                    out.write(chunk)
                                    out.flush()
                                }
                                else -> {
                                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                    out.flush()
                                }
                            }
                        }
                    }
                }
            }
        }
        try {
            TvStore.initWithDirs(tmpRoot, tmpCache)
            val port = srv.localPort

            // 1. Direct download cancel
            val directId = TvDownloadManager.startVodDownload(
                context = null,
                title = "BigMovie",
                subtitle = null,
                posterUrl = null,
                url = "http://127.0.0.1:$port/big.mp4",
            )
            Thread.sleep(180)
            TvDownloadManager.cancel(directId)
            Thread.sleep(400)
            assertTrue(TvStore.settings.offlineDownloads.none { it.id == directId })

            // 2. HLS download cancel
            val hlsId = TvDownloadManager.startVodDownload(
                context = null,
                title = "HlsShow",
                subtitle = "S1E1",
                posterUrl = null,
                url = "http://127.0.0.1:$port/list.m3u8",
            )
            Thread.sleep(220)
            TvDownloadManager.cancel(hlsId)
            Thread.sleep(600)
            assertTrue(TvStore.settings.offlineDownloads.none { it.id == hlsId })
        } finally {
            runCatching { srv.close() }
            exec.shutdownNow()
            tmpRoot.deleteRecursively()
            tmpCache.deleteRecursively()
        }
    }
}
