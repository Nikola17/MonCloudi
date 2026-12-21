package com.moncloudi

import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.MediaServerKind
import com.moncloudi.player.Playable
import com.moncloudi.player.PlayRequest
import com.moncloudi.player.SkipSegment
import com.moncloudi.player.SkipSegments
import com.moncloudi.providers.JellyfinProvider
import com.moncloudi.providers.PlexProvider
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Plex markers and Jellyfin intro timestamps answered by a local fake server. */
class MediaServerSkipTest {
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            if (path == "/Episode/none/IntroTimestamps") {
                // No Intro Skipper plugin on this fake server.
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
                return@createContext
            }
            val body = when (path) {
                "/library/metadata/123" -> """{"MediaContainer":{"Metadata":[{"ratingKey":"123","Markers":{"Marker":[
                    {"type":"intro","startTimeOffset":90000,"endTimeOffset":153000},
                    {"type":"credits","startTimeOffset":1290000,"endTimeOffset":1380000},
                    {"type":"commercial","startTimeOffset":500000,"endTimeOffset":520000}]}}]}}"""
                "/library/metadata/456" -> """{"MediaContainer":{"Metadata":[{"ratingKey":"456"}]}}"""
                "/Episode/abc/IntroTimestamps" -> """{"IntroStart":64.2,"IntroEnd":153.7,"OutroStart":1290.5,"OutroEnd":1380.0}"""
                else -> "{}"
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        com.moncloudi.plugins.PluginManager.configureLibrary()
    }

    @AfterTest
    fun stop() = server.stop(0)

    private fun plex() = PlexProvider(
        MediaServerAccount(id = "p", kind = MediaServerKind.PLEX, name = "Plex Test", serverUrl = base, accessToken = "tok", clientId = "c1"),
    )

    private fun jellyfin() = JellyfinProvider(
        MediaServerAccount(id = "j", kind = MediaServerKind.JELLYFIN, name = "JF Test", serverUrl = base, accessToken = "tok", userId = "u1", clientId = "c1"),
    )

    @Test
    fun plexMarkersBecomeSkipSegments() = runBlocking {
        // Milliseconds converted to seconds, « commercial » markers ignored, sorted by start.
        assertEquals(
            listOf(SkipSegment("op", 90.0, 153.0), SkipSegment("ed", 1290.0, 1380.0)),
            plex().skipSegments("123"),
        )
    }

    @Test
    fun plexItemWithoutMarkersGivesNothing() = runBlocking {
        assertEquals(emptyList(), plex().skipSegments("456"))
    }

    @Test
    fun jellyfinTimestampsBecomeSkipSegments() = runBlocking {
        assertEquals(
            listOf(SkipSegment("op", 64.2, 153.7), SkipSegment("ed", 1290.5, 1380.0)),
            jellyfin().skipSegments("abc"),
        )
    }

    @Test
    fun jellyfinWithoutPluginGivesNothing() = runBlocking {
        assertEquals(emptyList(), jellyfin().skipSegments("none"))
    }

    @Test
    fun findForDispatchesOnTheServerApi() = runBlocking {
        val provider = plex()
        val response = provider.newMovieLoadResponse("Film", "plex://p/movie/123", TvType.Movie, "plex|123") {}
        val request = PlayRequest(provider, response, listOf(Playable("plex|123", null, "Film")), 0)
        assertEquals(
            listOf(SkipSegment("op", 90.0, 153.0), SkipSegment("ed", 1290.0, 1380.0)),
            SkipSegments.findFor(request),
        )
    }

    @Test
    fun findForIgnoresOtherApis() = runBlocking {
        val api = object : MainAPI() { override var name = "Test" }
        val response = api.newMovieLoadResponse("Film", "https://site/film", TvType.Movie, "data") {}
        val request = PlayRequest(api, response, listOf(Playable("data", null, "Film")), 0)
        assertEquals(emptyList(), SkipSegments.findFor(request))
    }
}
