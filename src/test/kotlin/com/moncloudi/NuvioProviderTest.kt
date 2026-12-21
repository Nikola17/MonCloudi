package com.moncloudi

import com.moncloudi.providers.NuvioPlugin
import com.moncloudi.providers.NuvioProvider
import com.moncloudi.providers.NuvioRepository
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nuvio provider: id extraction, type filtering and end-to-end plugin runs through the real HTTP bridge. */
class NuvioProviderTest {
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @BeforeTest
    fun start() {
        NuvioRepository.clearAll()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    }

    @AfterTest
    fun stop() {
        server.stop(0)
        NuvioRepository.clearAll()
    }

    private fun serve(path: String, body: String, contentType: String = "application/json") {
        server.createContext(path) { exchange ->
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", contentType)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @Test
    fun extractImdbIdFindsTtIdsEverywhere() {
        assertEquals("tt0903747", NuvioProvider.extractImdbId("stremio://movie/tt0903747?addon=x"))
        assertEquals("tt0903747", NuvioProvider.extractImdbId(null, "series|tt0903747:1:2"))
        assertEquals("tt0903747", NuvioProvider.extractImdbId("https://x/tt0903747", "tt1234567"))
        assertNull(NuvioProvider.extractImdbId("https://x/movie/123"))
        assertNull(NuvioProvider.extractImdbId(null, null))
        // Too short to be a real IMDb id.
        assertNull(NuvioProvider.extractImdbId("tt1234"))
    }

    @Test
    fun pluginTypeFiltering() {
        fun plugin(types: List<String>) = NuvioPlugin("repo", "id", "n", "url", types, emptyList(), "script")
        assertTrue(plugin(emptyList()).supports("movie"))
        assertTrue(plugin(emptyList()).supports("series"))
        assertTrue(plugin(listOf("movie")).supports("movie"))
        assertTrue(!plugin(listOf("movie")).supports("series"))
        assertTrue(plugin(listOf("tv")).supports("series"))
        assertTrue(plugin(listOf("film")).supports("movie"))
    }

    @Test
    fun runPluginsEmitsStreamsThroughTheRealBridge() = runBlocking {
        serve("/repo/manifest.json", """{"name": "Test", "providers": [
            {"id": "p1", "name": "PluginTest", "entry": "p1.js", "types": ["movie", "series"]}
        ]}""")
        serve("/repo/p1.js", """
            async function getStreams(tmdbId, mediaType, season, episode) {
                const r = await fetch('$base/data.json', { headers: { 'X-Plugin': 'oui' } });
                const j = await r.json();
                return j.streams.map(s => ({
                    name: s.name + ' · ' + mediaType + ' ' + tmdbId + ' S' + season + 'E' + episode,
                    url: s.url,
                    quality: s.quality,
                    headers: { 'Referer': '$base/' }
                }));
            }
        """.trimIndent(), "application/javascript")
        serve("/data.json", """{"streams": [
            {"name": "Full HD VF", "url": "https://cdn.example/video.m3u8", "quality": 1080},
            {"name": "Sad", "url": "https://cdn.example/video.mpd", "quality": 720}
        ]}""")
        server.start()

        val plugins = NuvioRepository.fetch("$base/repo")
        val links = CopyOnWriteArrayList<ExtractorLink>()
        val emitted = NuvioProvider.runPlugins(
            NuvioProvider.Target("1396", "series", 1, 2),
            plugins,
            { links += it },
        )

        assertTrue(emitted)
        assertEquals(2, links.size)
        val first = links[0]
        assertEquals("Nuvio · PluginTest · Full HD VF · series 1396 S1E2", first.name)
        assertEquals("https://cdn.example/video.m3u8", first.url)
        assertEquals(1080, first.quality)
        assertEquals(ExtractorLinkType.M3U8, first.type)
        assertEquals("$base/", first.headers["Referer"])
        assertEquals(ExtractorLinkType.DASH, links[1].type)
    }

    @Test
    fun runPluginsSkipsPluginsOfTheWrongType() = runBlocking {
        serve("/repo/manifest.json", """{"providers": [
            {"id": "movies", "name": "Films", "entry": "m.js", "types": ["movie"]}
        ]}""")
        serve("/repo/m.js", "function getStreams() { return [{ name: 'x', url: 'https://cdn.example/v.m3u8' }]; }", "application/javascript")
        server.start()

        val plugins = NuvioRepository.fetch("$base/repo")
        val links = CopyOnWriteArrayList<ExtractorLink>()
        val emitted = NuvioProvider.runPlugins(NuvioProvider.Target("1396", "series", 1, 1), plugins) { links += it }
        assertTrue(!emitted)
        assertTrue(links.isEmpty())

        val movieEmitted = NuvioProvider.runPlugins(NuvioProvider.Target("603", "movie", null, null), plugins) { links += it }
        assertTrue(movieEmitted)
        assertEquals(1, links.size)
    }

    @Test
    fun oneFailingPluginDoesNotBlockTheOthers() = runBlocking {
        serve("/repo/manifest.json", """{"providers": [
            {"id": "ko", "name": "Casse", "entry": "ko.js"},
            {"id": "ok", "name": "Marche", "entry": "ok.js"}
        ]}""")
        serve("/repo/ko.js", "async function getStreams() { throw new Error('boom'); }", "application/javascript")
        serve("/repo/ok.js", "function getStreams() { return [{ name: 'OK 1080p', url: 'https://cdn.example/ok.m3u8', quality: 1080 }]; }", "application/javascript")
        server.start()

        val plugins = NuvioRepository.fetch("$base/repo")
        val links = CopyOnWriteArrayList<ExtractorLink>()
        val emitted = NuvioProvider.runPlugins(NuvioProvider.Target("603", "movie", null, null), plugins) { links += it }
        assertTrue(emitted)
        assertEquals(1, links.size)
        assertEquals("Nuvio · Marche · OK 1080p", links[0].name)
    }
}
