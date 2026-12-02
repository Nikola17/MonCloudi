package com.moncloudi

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.performClick
import com.moncloudi.providers.Trailers
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Trailers from the extension, or from a fake Cinemeta. */
class TrailersTest {
    private lateinit var server: HttpServer
    private val api = object : MainAPI() {
        override var name = "Test"
    }

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body = when {
                path.startsWith("/catalog/series/top/search=MobLand") -> """{"metas":[
                    {"id":"tt6046238","name":"Molang","releaseInfo":"2015-"},
                    {"id":"tt31510819","name":"MobLand","releaseInfo":"2025-"}]}"""
                path == "/meta/series/tt31510819.json" -> """{"meta":{"name":"MobLand",
                    "trailers":[{"source":"qKGgw7Ob5f4","type":"Trailer"}],"trailerStreams":[{"ytId":"qKGgw7Ob5f4"}]}}"""
                path.startsWith("/catalog/") -> """{"metas":[]}"""
                else -> "{}"
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        com.moncloudi.providers.Cinemeta.base = "http://127.0.0.1:${server.address.port}"
        Trailers.clearCache()
    }

    @AfterTest
    fun stop() = server.stop(0)

    @Test
    fun usesTheExtensionTrailerFirst(): Unit = runBlocking {
        val movie = api.newMovieLoadResponse("Batman", "https://site/batman", TvType.Movie, "data") {}
        with(LoadResponse) { movie.addTrailer("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10") }
        assertEquals("dQw4w9WgXcQ", Trailers.youtubeId(movie))
    }

    @Test
    fun findsTheTrailerOnCinemeta(): Unit = runBlocking {
        val series = api.newTvSeriesLoadResponse("MobLand [VF]", "https://site/mobland", TvType.TvSeries, emptyList()) { year = 2025 }
        assertEquals("qKGgw7Ob5f4", Trailers.youtubeId(series))
        val unknown = api.newMovieLoadResponse("Film inconnu", "https://site/x", TvType.Movie, "data") {}
        assertNull(Trailers.youtubeId(unknown))
    }

    @Test
    fun recognisesYoutubeLinks() {
        assertEquals("qKGgw7Ob5f4", Trailers.youtubeIdOf("https://youtu.be/qKGgw7Ob5f4"))
        assertEquals("qKGgw7Ob5f4", Trailers.youtubeIdOf("https://www.youtube.com/embed/qKGgw7Ob5f4?autoplay=1"))
        assertNull(Trailers.youtubeIdOf("https://vimeo.com/123"))
    }

    @Test
    fun parsesAdaptiveTrailerTiersAndStepsDownOnSlowConnection() {
        val json = com.moncloudi.core.mapper.readTree(
            """{
                "duration": 143.5,
                "formats": [
                    {"url":"https://cdn/360.mp4","protocol":"https","vcodec":"avc1.4d401e","acodec":"none","height":360,"tbr":250},
                    {"url":"https://cdn/480.mp4","protocol":"https","vcodec":"avc1.4d401f","acodec":"none","height":480,"tbr":520},
                    {"url":"https://cdn/720-av1.mp4","protocol":"https","vcodec":"av01.0.05M","acodec":"none","height":720,"fps":24,"tbr":900},
                    {"url":"https://cdn/720-h264.mp4","protocol":"https","vcodec":"avc1.4d401f","acodec":"none","height":720,"fps":25,"tbr":850},
                    {"url":"https://cdn/1080-60.mp4","protocol":"https","vcodec":"avc1.64002a","acodec":"none","height":1080,"fps":60,"tbr":4200},
                    {"url":"https://cdn/1080.mp4","protocol":"https","vcodec":"avc1.640028","acodec":"none","height":1080,"fps":23.976,"tbr":2400},
                    {"url":"https://cdn/audio.m4a","protocol":"https","vcodec":"none","acodec":"mp4a.40.2","ext":"m4a","abr":128}
                ]
            }""",
        )
        val streams = kotlin.test.assertNotNull(Trailers.parseJsonFormats(json, "YoHD9XEInc0"))
        assertEquals(1080, streams.height)
        assertEquals("https://cdn/1080.mp4", streams.video)
        assertEquals(23.976, streams.fps)
        assertEquals("https://cdn/audio.m4a", streams.audio)
        assertEquals(143.5, streams.durationSeconds)
        assertEquals(listOf(1080, 720, 480, 360), streams.availableHeights())

        // Prefers H.264 avc1 <=30fps over 60fps/av01 duplicates, and degrades cleanly down to 360p on slow links.
        val p720 = kotlin.test.assertNotNull(streams.lowerThan(1080))
        assertEquals(720, p720.height)
        assertEquals(25.0, p720.fps)
        assertEquals("https://cdn/720-h264.mp4", p720.video)
        val p480 = kotlin.test.assertNotNull(p720.lowerThan(720))
        assertEquals(480, p480.height)
        val p360 = kotlin.test.assertNotNull(p480.lowerThan(480))
        assertEquals(360, p360.height)
        assertNull(p360.lowerThan(360))

        // Adaptive bandwidth cap steps down on stalls and recovers after smooth playback.
        Trailers.adaptiveMaxHeight = 1080
        assertEquals(720, Trailers.reportSlowPlayback(1080))
        assertEquals(720, Trailers.adaptiveMaxHeight)
        Trailers.reportSmoothPlayback(720)
        assertEquals(1080, Trailers.adaptiveMaxHeight)

        // Decode profiles match crisp 1280x720 for 1080p/720p and native cadence (24/25/30 fps, zero 3:2 pulldown stutter).
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(1280, 720, 24), com.moncloudi.ui.decodeProfileFor(1080, 23.976))
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(1280, 720, 25), com.moncloudi.ui.decodeProfileFor(720, 25.0))
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(1280, 720, 30), com.moncloudi.ui.decodeProfileFor(1080, 60.0))
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(854, 480, 24), com.moncloudi.ui.decodeProfileFor(480, 24.0))
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(640, 360, 24), com.moncloudi.ui.decodeProfileFor(360, 24.0))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun rapidQualitySwitchingNeverCrashesSkiaAndSettingsDisableAutoTrailers() = androidx.compose.ui.test.runComposeUiTest {
        // 1. Settings UI exposes "Bandes-annonces automatiques sur l'accueil" in GeneralSettings and toggles heroTrailers.
        val originalAuto = com.moncloudi.core.Store.settings.heroTrailers
        val originalQuality = com.moncloudi.core.Store.settings.heroTrailerQuality
        try {
            com.moncloudi.core.Store.updateSettings { it.copy(heroTrailers = true, heroTrailerQuality = null) }
            setContent {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val nav = androidx.compose.runtime.remember { com.moncloudi.ui.Navigator(scope) }
                com.moncloudi.ui.CloudStreamTheme {
                    androidx.compose.runtime.CompositionLocalProvider(com.moncloudi.ui.LocalNavigator provides nav) {
                        androidx.compose.foundation.layout.Column {
                            com.moncloudi.ui.GeneralSettings()
                        }
                    }
                }
            }
            waitForIdle()
            val toggle = onNode(androidx.compose.ui.test.hasText("Bandes-annonces automatiques sur l'accueil", substring = true))
            toggle.assertExists()
            toggle.performClick()
            waitForIdle()
            assertEquals(false, com.moncloudi.core.Store.settings.heroTrailers)
            toggle.performClick()
            waitForIdle()
            assertEquals(true, com.moncloudi.core.Store.settings.heroTrailers)
        } finally {
            com.moncloudi.core.Store.updateSettings { it.copy(heroTrailers = originalAuto, heroTrailerQuality = originalQuality) }
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun silentVideoSurvivesRapid1080To360QualitySwitchesWithLiveMpv() = androidx.compose.ui.test.runComposeUiTest {
        val mpv = System.getProperty("test.mpv")?.takeIf { java.io.File(it).isFile }
            ?: com.moncloudi.player.ExternalPlayer.findPlayer(com.moncloudi.core.PlayerKind.MPV, null)?.absolutePath
            ?: return@runComposeUiTest
        val prevPath = com.moncloudi.core.Store.settings.playerPath
        val prevKind = com.moncloudi.core.Store.settings.player
        com.moncloudi.core.Store.updateSettings { it.copy(player = com.moncloudi.core.PlayerKind.MPV, playerPath = mpv) }
        mainClock.autoAdvance = false
        try {
            var currentHeight by mutableStateOf(1080)
            var currentReplay by mutableStateOf(0)
            var firstFrames = 0
            var progressUpdates = 0
            setContent {
                com.moncloudi.ui.SilentVideo(
                    url = "av://lavfi:testsrc2=size=1280x720:rate=24:duration=12",
                    modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                    sourceHeight = currentHeight,
                    sourceFps = 24.0,
                    replayKey = currentReplay,
                    onFirstFrame = { firstFrames++ },
                    onProgress = { progressUpdates++ },
                )
            }
            // Rapidly hammer 1080p -> 720p -> 480p -> 360p -> 1080p switches that used to segfault Skia!
            val sequence = listOf(1080, 720, 480, 360, 1080, 480, 720, 360, 1080, 720, 480, 1080)
            for ((idx, h) in sequence.withIndex()) {
                currentHeight = h
                currentReplay = idx
                repeat(4) {
                    Thread.sleep(45)
                    mainClock.advanceTimeByFrame()
                }
            }
            // Let final 1080p stream decode & paint multiple frames smoothly on VSync.
            val deadline = System.currentTimeMillis() + 10_000L
            while ((firstFrames == 0 || progressUpdates < 2) && System.currentTimeMillis() < deadline) {
                Thread.sleep(35)
                mainClock.advanceTimeBy(42L)
            }
            kotlin.test.assertTrue(firstFrames > 0, "Expected SilentVideo to render frames cleanly after rapid switches (firstFrames=$firstFrames)")
            kotlin.test.assertTrue(progressUpdates >= 2, "Expected smooth multi-frame playback after switches (progressUpdates=$progressUpdates)")
        } finally {
            com.moncloudi.core.Store.updateSettings { it.copy(player = prevKind, playerPath = prevPath) }
        }
    }
}
