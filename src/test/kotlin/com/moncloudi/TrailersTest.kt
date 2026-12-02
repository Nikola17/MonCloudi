package com.moncloudi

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
                    {"url":"https://cdn/720-av1.mp4","protocol":"https","vcodec":"av01.0.05M","acodec":"none","height":720,"tbr":900},
                    {"url":"https://cdn/720-h264.mp4","protocol":"https","vcodec":"avc1.4d401f","acodec":"none","height":720,"tbr":850},
                    {"url":"https://cdn/1080.mp4","protocol":"https","vcodec":"avc1.640028","acodec":"none","height":1080,"tbr":2400},
                    {"url":"https://cdn/audio.m4a","protocol":"https","vcodec":"none","acodec":"mp4a.40.2","ext":"m4a","abr":128}
                ]
            }""",
        )
        val streams = kotlin.test.assertNotNull(Trailers.parseJsonFormats(json, "YoHD9XEInc0"))
        assertEquals(1080, streams.height)
        assertEquals("https://cdn/1080.mp4", streams.video)
        assertEquals("https://cdn/audio.m4a", streams.audio)
        assertEquals(143.5, streams.durationSeconds)
        assertEquals(listOf(1080, 720, 480, 360), streams.availableHeights())

        // Prefers H.264 avc1 over av01 for 720p tier, and degrades cleanly down to 360p on slow links.
        val p720 = kotlin.test.assertNotNull(streams.lowerThan(1080))
        assertEquals(720, p720.height)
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

        // Decode profiles match adaptive resolution (HD 1440x810@30 on 1080p, light 854x480@25 on 480p).
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(1440, 810, 30), com.moncloudi.ui.decodeProfileFor(1080))
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(1280, 720, 30), com.moncloudi.ui.decodeProfileFor(720))
        assertEquals(com.moncloudi.ui.TrailerDecodeProfile(854, 480, 25), com.moncloudi.ui.decodeProfileFor(480))
    }
}
