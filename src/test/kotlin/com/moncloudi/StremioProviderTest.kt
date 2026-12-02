package com.moncloudi

import com.moncloudi.core.StremioAddonEntry
import com.moncloudi.providers.StremioAddon
import com.moncloudi.providers.StremioProvider
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Network test against Cinemeta: `./gradlew test -Dtest.network=true`. */
class StremioProviderTest {
    @Test
    fun cinemetaCatalogsAndMeta() = runBlocking {
        if (System.getProperty("test.network") != "true") return@runBlocking
        val provider = assertNotNull(StremioProvider.create(listOf(StremioAddonEntry(StremioProvider.presets.first().second))))
        println("Catalogues : ${provider.mainPage.map { it.name }}")
        val first = provider.mainPage.first()
        val items = provider.getMainPage(1, MainPageRequest(first.name, first.data, false)).items.first().list
        println("${first.name} : ${items.take(5).map { it.name }}")
        assertTrue(items.isNotEmpty())
        val series = provider.search("breaking bad").first { it.type?.name == "TvSeries" }
        val loaded = provider.load(series.url) as TvSeriesLoadResponse
        println("${loaded.name} : ${loaded.episodes.size} épisodes, ${loaded.plot?.take(60)}")
        assertTrue(loaded.episodes.size > 50)
    }

    @Test
    fun handlesDuplicateAddonIdsTmdbSeriesEpisodesMultipleResourcesAndFilenameQuality() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        val hits = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.rawPath
            hits += path
            val json = when (path) {
                "/cfg1/manifest.json" -> """{"id":"community.fs","name":"French Stream","resources":["catalog","meta"],"types":["movie"],"catalogs":[{"type":"movie","id":"shared","name":"Shared"},{"type":"movie","id":"only1","name":"Only 1"}]}"""
                "/cfg2/manifest.json" -> """{"id":"community.fs","name":"French Stream","resources":["catalog","meta"],"types":["movie"],"catalogs":[{"type":"movie","id":"shared","name":"Shared"},{"type":"movie","id":"only2","name":"Only 2"}]}"""
                "/cfg1/catalog/movie/only1.json" -> """{"metas":[{"id":"tt0000001","type":"movie","name":"From Config 1"}]}"""
                "/cfg2/catalog/movie/only2.json" -> """{"metas":[{"id":"tt0000002","type":"movie","name":"From Config 2"}]}"""
                "/tmdb/manifest.json" -> """{"id":"tmdb-addon","name":"TMDB","resources":["meta"],"types":["series"],"idPrefixes":["tmdb:"]}"""
                "/tmdb/meta/series/tmdb%3A1396.json" -> """{"meta":{"id":"tmdb:1396","imdb_id":"tt0903747","type":"series","name":"Breaking Bad","videos":[{"id":"tmdb:1396:1:1","season":1,"episode":1,"title":"Pilot"}]}}"""
                "/stream/manifest.json" -> """{"id":"multi.stream","name":"MultiStream","resources":[{"name":"stream","types":["movie"],"idPrefixes":["kitsu:"]},{"name":"stream","types":["series"],"idPrefixes":["tt"]}],"types":["movie","series"]}"""
                "/stream/stream/series/tt0903747%3A1%3A1.json" -> """{"streams":[
                    {"name":"Lumio","url":"https://cdn.example/video.mkv","behaviorHints":{"filename":"Breaking.Bad.S01E01.MULTI.4K.UHD.mkv"}},
                    {"name":"MagnetDirect","url":"magnet:?xt=urn:btih:0123456789abcdef"}
                ]}"""
                else -> "{}"
            }
            val bytes = json.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val cfg1 = StremioAddon.fetch("$base/cfg1/manifest.json")
            val cfg2 = StremioAddon.fetch("$base/cfg2/manifest.json")
            val tmdb = StremioAddon.fetch("$base/tmdb/manifest.json")
            val stream = StremioAddon.fetch("$base/stream/manifest.json")

            // Multiple resource entries with the same name must all be evaluated.
            assertTrue(stream.supports("stream", "series", "tt0903747:1:1"))
            assertTrue(stream.supports("stream", "movie", "kitsu:42"))
            assertFalse(stream.supports("stream", "series", "tmdb:1396:1:1"))

            val provider = StremioProvider(listOf(cfg1, cfg2, tmdb, stream))
            // Shared catalog is deduplicated; config 2's unique catalog actually calls /cfg2/, not /cfg1/!
            assertEquals(3, provider.mainPage.size)
            val only2Page = provider.mainPage.first { it.data.endsWith("|only2") }
            val only2Items = provider.getMainPage(1, MainPageRequest(only2Page.name, only2Page.data, false)).items.first().list
            assertEquals(listOf("From Config 2"), only2Items.map { it.name })
            assertTrue("/cfg2/catalog/movie/only2.json" in hits)

            // TMDB series with video.id="tmdb:1396:1:1" and meta.imdb_id="tt0903747" converts to "tt0903747:1:1" for stream addons.
            val loaded = provider.load("stremio://series/tmdb%3A1396?addon=tmdb-addon") as TvSeriesLoadResponse
            assertEquals("series|tt0903747:1:1", loaded.episodes.single().data)

            val links = mutableListOf<ExtractorLink>()
            provider.loadLinks(loaded.episodes.single().data, false, {}) { links += it }
            assertEquals(2, links.size)
            assertEquals(Qualities.P2160.value, links[0].quality)
            assertEquals(ExtractorLinkType.MAGNET, links[1].type)
        } finally {
            server.stop(0)
        }
    }
}
