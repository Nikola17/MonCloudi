package com.moncloudi

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.MediaServerKind
import com.moncloudi.core.SourcePreferences
import com.moncloudi.core.Store
import com.moncloudi.core.mapper
import com.moncloudi.player.ShaderPresets
import com.moncloudi.player.SkipSegment
import com.moncloudi.player.SmartPicker
import com.moncloudi.player.Trickplay
import com.moncloudi.plugins.PluginManager
import com.moncloudi.providers.JellyfinProvider
import com.moncloudi.providers.NuvioEngine
import com.moncloudi.providers.PlexProvider
import com.moncloudi.sync.CompanionServer
import com.moncloudi.ui.HomeCache
import com.moncloudi.ui.Hubs
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Regression tests for all Phase 1–5 fixes (v4.6.0). */
class PhaseFixesTest {

    @Test
    fun homeCachePreservesRealProviderName() {
        val dir = Files.createTempDirectory("homecache-fix").toFile()
        HomeCache.cacheDir = dir
        try {
            val realApi = object : MainAPI() { override var name = "FrenchStream" }
            val movie = realApi.newMovieSearchResponse("Dune", "https://site/dune", TvType.Movie, fix = false)
            HomeCache.write("FrenchStream", mapOf(0 to listOf(HomePageList("Films", listOf(movie), false))))
            val cached = assertNotNull(HomeCache.read("FrenchStream"))
            val restored = HomeCache.toSections(cached)[0]!!.first().list.first()
            assertEquals("FrenchStream", restored.apiName)
            assertNotEquals("cache", restored.apiName)
        } finally {
            HomeCache.cacheDir = null
            dir.deleteRecursively()
        }
    }

    @Test
    fun nuvioEngineSupportsCommonJsUrlAndStringQuality() {
        val bridge = NuvioEngine.FetchBridge { _, _, _, _ -> NuvioEngine.FetchResponse(200, "{}") }
        val script = """
            async function getStreams(tmdbId, mediaType, season, episode) {
                const u = new URL('/stream?id=' + tmdbId, 'https://cdn.example');
                u.searchParams.set('type', mediaType);
                return [{
                    name: 'RealNuvio',
                    title: '4K HDR Atmos VF · 14.2 Go',
                    url: u.href,
                    quality: '4K'
                }];
            }
            module.exports = { getStreams };
        """.trimIndent()
        val streams = NuvioEngine.getStreams(script, bridge, "693134", "tv", 1, 2)
        assertEquals(1, streams.size)
        assertEquals(2160, streams[0].quality)
        assertTrue(streams[0].name.contains("RealNuvio") && streams[0].name.contains("14.2 Go"))
        assertEquals("https://cdn.example/stream?id=693134&type=tv", streams[0].url)
    }

    @Test
    fun smartPickerEnforcesMaxFileSizeGb() = runBlocking {
        val big = newExtractorLink("Stremio", "4K HDR VF · 28.5 Go", "https://cdn/big.mkv", ExtractorLinkType.VIDEO) { quality = 2160 }
        val compact = newExtractorLink("Stremio", "1080p VF · 3.2 Go", "https://cdn/small.mkv", ExtractorLinkType.VIDEO) { quality = 1080 }
        assertEquals(28.5, SmartPicker.fileSizeGb(big))
        val capped = SourcePreferences(maxFileSizeGb = 10.0)
        assertTrue(SmartPicker.score(compact, capped, null) > SmartPicker.score(big, capped, null))
    }

    @Test
    fun hubsMatchStudioAliases() {
        val pixar = Hubs.all.first { it.id == "pixar" }
        val marvel = Hubs.all.first { it.id == "marvel" }
        val hbo = Hubs.all.first { it.id == "hbo" }
        assertTrue(pixar.matchesItem("Toy Story 4"))
        assertTrue(marvel.matchesItem("Spider-Man: Brand New Day"))
        assertTrue(hbo.matchesItem("The Last of Us"))
    }

    @Test
    fun plexAndJellyfinResumeKeepTvEpisodesAndRealSubtitles() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val body = when {
                path == "/hubs/continueWatching" -> """{"MediaContainer":{"Metadata":[
                    {"type":"episode","ratingKey":"99","grandparentRatingKey":"10","grandparentTitle":"Breaking Bad","title":"Pilot","thumb":"/t.jpg"}
                ]}}"""
                path == "/Users/u1/Items/Resume" -> """{"Items":[
                    {"Type":"Episode","Id":"ep1","Name":"Pilot","SeriesId":"ser1","SeriesName":"Dark","SeriesPrimaryImageTag":"tag1"}
                ]}"""
                path == "/Users/u1/Items/item1" -> """{"Id":"item1","MediaSources":[{"Id":"ms1","Size":5368709120,"MediaStreams":[
                    {"Type":"Video","Height":1080,"VideoRangeType":"HDR10"},
                    {"Type":"Audio","Codec":"eac3","Channels":6,"Language":"fre"},
                    {"Type":"Subtitle","Index":2,"Codec":"subrip","Language":"fre","DisplayTitle":"Français"}
                ]}]}"""
                path == "/MediaSegments/ep1" -> """{"Items":[{"Type":"Intro","StartTicks":100000000,"EndTicks":450000000}]}"""
                else -> "{}"
            }.toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val plex = PlexProvider(MediaServerAccount(id = "p", kind = MediaServerKind.PLEX, name = "Home", serverUrl = base, accessToken = "tok", clientId = "c1"))
            val plexContinue = plex.getMainPage(1, MainPageRequest("Reprise", "continue", true)).items.first().list
            assertEquals(1, plexContinue.size)
            assertEquals("Breaking Bad", plexContinue[0].name)
            assertEquals("plex://p/show/10", plexContinue[0].url)

            val jf = JellyfinProvider(MediaServerAccount(id = "j", kind = MediaServerKind.JELLYFIN, name = "NAS", serverUrl = base, accessToken = "tok", userId = "u1", clientId = "c1"))
            val jfResume = jf.getMainPage(1, MainPageRequest("Reprise", "resume", true)).items.first().list
            assertEquals(1, jfResume.size)
            assertEquals("Dark", jfResume[0].name)
            assertEquals("jellyfin://j/show/ser1", jfResume[0].url)

            val links = mutableListOf<ExtractorLink>()
            val subs = mutableListOf<SubtitleFile>()
            jf.loadLinks("jf|item1", false, { subs += it }) { links += it }
            assertEquals(1080, links.first().quality)
            assertTrue(links.first().name.contains("HDR") && links.first().name.contains("VF"))
            assertEquals(1, subs.size)
            assertTrue(subs[0].url.contains("/Subtitles/2/Stream.srt"))

            val segs = jf.skipSegments("ep1")
            assertEquals(listOf(SkipSegment("op", 10.0, 45.0)), segs)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun companionServerHandlesCorsMovieDataAndAccounts() = runBlocking {
        val savedSettings = Store.settings
        val token = "cors-test-tok"
        Store.updateSettings { it.copy(companionToken = token, companionEnabled = false) }
        val fake = object : MainAPI() {
            override var name = "CorsBridge"
            override suspend fun load(url: String) = newMovieLoadResponse("Inception", url, TvType.Movie, "movie-data-42") {}
        }
        val port = CompanionServer.start(0)!!
        APIHolder.allProviders.add(fake)
        PluginManager.notifyProvidersChanged()
        try {
            val base = "http://127.0.0.1:$port"
            val conn = URL("$base/api/bridge/providers").openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "OPTIONS"
            assertEquals(204, conn.responseCode)
            assertEquals("*", conn.getHeaderField("Access-Control-Allow-Origin"))

            val urlEnc = URLEncoder.encode("https://site/inception", Charsets.UTF_8)
            val det = app.get("$base/api/bridge/details?provider=CorsBridge&url=$urlEnc", headers = mapOf("X-MonCloudi-Token" to token), timeout = 5)
            assertEquals(200, det.code)
            assertEquals("movie-data-42", mapper.readTree(det.text).path("data").asText())

            val acc = app.get("$base/api/sync/accounts", headers = mapOf("X-MonCloudi-Token" to token), timeout = 5)
            assertEquals(200, acc.code)
            assertTrue(mapper.readTree(acc.text).has("profiles"))
        } finally {
            APIHolder.allProviders.remove(fake)
            PluginManager.notifyProvidersChanged()
            CompanionServer.stop()
            Store.updateSettings { savedSettings }
        }
    }

    @Test
    fun shaderPresetsAndBifParserWork() {
        val files = ShaderPresets.shaderFiles("anime4k-hq")
        assertEquals(2, files.size)
        assertTrue(files.all { it.isFile && it.length() > 100 })

        // Minimal synthetic valid BIF header with 1 frame (10 bytes payload at offset 80..90).
        val buf = ByteBuffer.allocate(96).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 0x89.toByte())
        buf.put(1, 'B'.code.toByte())
        buf.put(2, 'I'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.putInt(12, 1) // 1 frame
        buf.putInt(16, 1000) // 1s multiplier
        buf.putInt(64, 5) // ts = 5s
        buf.putInt(68, 80) // offset = 80
        buf.putInt(72, -1) // sentinel
        buf.putInt(76, 90) // end = 90
        val frames = Trickplay.BifSource.parseBif(buf.array())
        assertEquals(1, frames.size)
    }

    @Test
    fun mpvDisablesScriptAutoloadAndFiltersStremioErrorPlaceholders() = runBlocking {
        // 1. Prevent Windows mpv from auto-loading app/resources/mpv/scripts twice ([moncloudi] + [moncloudi2]).
        val savedSettings = Store.settings
        val iface = try {
            Store.updateSettings { it.copy(player = com.moncloudi.core.PlayerKind.MPV, playerInterface = true) }
            com.moncloudi.player.ExternalPlayer.interfaceArgs(hasNext = true, live = false, embedded = true)
        } finally {
            Store.updateSettings { savedSettings }
        }
        assertTrue("--load-scripts=no" in iface, "Expected --load-scripts=no in interfaceArgs, got $iface")

        // 2. Reject Stremio placeholder error videos (Stream-Fusion error.mp4) in SmartPicker & bestLink.
        val errVideo = newExtractorLink(
            "Stream-Fusion",
            "🚩 Stream-Fusion · Aucun résultat trouvé pour ce titre.",
            "https://streamfusion.stremio-epsilon.ca/static/videos/error.mp4",
            ExtractorLinkType.VIDEO,
        ) { quality = 1080 }
        val realVideo = newExtractorLink(
            "Movix",
            "Movix · 1080p VF",
            "https://cdn.example.com/movie.m3u8",
            ExtractorLinkType.M3U8,
        ) { quality = 1080 }
        assertTrue(SmartPicker.isErrorPlaceholder(errVideo))
        assertTrue(!SmartPicker.isErrorPlaceholder(realVideo))
        assertEquals(-500, SmartPicker.score(errVideo, SourcePreferences(), null))
        assertEquals(null, com.moncloudi.player.PlaybackManager.bestLink(listOf(errVideo)))
        assertEquals(realVideo.url, com.moncloudi.player.PlaybackManager.bestLink(listOf(errVideo, realVideo))?.url)

        // 3. LinkResolver deduplicates concurrent resolve calls and caches clean links while excluding placeholders.
        var loadCalls = 0
        val fakeApi = object : MainAPI() {
            override var name = "DedupApi"
            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean {
                loadCalls++
                delay(80)
                callback(errVideo)
                callback(realVideo)
                return true
            }
        }
        val resp = fakeApi.newMovieLoadResponse("Test", "https://site/test", TvType.Movie, "dedup-item-1") {}
        val req = com.moncloudi.player.PlayRequest(fakeApi, resp, listOf(com.moncloudi.player.Playable("dedup-item-1", null, "Test")), 0)
        val (r1, r2) = coroutineScope {
            val a = async { com.moncloudi.player.LinkResolver.resolve(req) }
            val b = async { com.moncloudi.player.LinkResolver.resolve(req) }
            a.await() to b.await()
        }
        assertEquals(1, loadCalls, "Concurrent LinkResolver.resolve calls should share one network fan-out")
        assertEquals(listOf(realVideo.url), r1.links.map { it.url })
        assertEquals(listOf(realVideo.url), r2.links.map { it.url })
        assertEquals(listOf(realVideo.url), com.moncloudi.player.LinkResolver.cached(req)?.links?.map { it.url })
    }
}
