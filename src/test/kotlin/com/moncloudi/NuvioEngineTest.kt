package com.moncloudi

import com.moncloudi.providers.NuvioEngine
import com.sun.net.httpserver.HttpServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import java.net.InetSocketAddress

/**
 * Nuvio engine: runs real async scrapers (await fetch / json) in the GraalJS sandbox against a
 * local HTTP server, and verifies the sandbox blocks what it must block.
 */
class NuvioEngineTest {
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/data.json") { exchange ->
            val body = """{"streams":[{"name":"Nuvio · 1080p","url":"https://cdn.example/video.m3u8","quality":1080}]}"""
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/echo") { exchange ->
            val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val bytes = "{\"echo\":\"$body\"}".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        server.stop(0)
    }

    private fun bridge(): NuvioEngine.FetchBridge = NuvioEngine.FetchBridge { url, method, headersJson, body ->
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        headersJson.takeIf { it.isNotBlank() && it != "{}" }?.let { json ->
            com.moncloudi.core.mapper.readTree(json).fields().forEach { (k, v) -> connection.setRequestProperty(k, v.asText()) }
        }
        if (!body.isNullOrBlank() && method != "GET") {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        NuvioEngine.FetchResponse(status, text)
    }

    @Test
    fun asyncScraperWithAwaitFetchRuns() {
        val script = """
            async function getStreams(tmdbId, mediaType, season, episode) {
                const r = await fetch('$base/data.json');
                const j = await r.json();
                return j.streams;
            }
        """.trimIndent()
        val streams = NuvioEngine.getStreams(script, bridge(), "tt123", "movie")
        assertEquals(1, streams.size)
        assertEquals("Nuvio · 1080p", streams[0].name)
        assertEquals("https://cdn.example/video.m3u8", streams[0].url)
        assertEquals(1080, streams[0].quality)
    }

    @Test
    fun syncReturnAndAtobWork() {
        val script = """
            function getStreams(tmdbId, mediaType, season, episode) {
                const decoded = atob('aHR0cHM6Ly9jZG4uZXhhbXBsZS92aWRlby5tM3U4');
                return [{ name: 'Sync · ' + mediaType + ' ' + tmdbId, url: decoded, quality: 720 }];
            }
        """.trimIndent()
        val streams = NuvioEngine.getStreams(script, bridge(), "tt999", "series", 1, 2)
        assertEquals(1, streams.size)
        assertEquals("Sync · series tt999", streams[0].name)
        assertEquals("https://cdn.example/video.m3u8", streams[0].url)
    }

    @Test
    fun postWithBodyAndHeadersReachTheServer() {
        val script = """
            async function getStreams(tmdbId, mediaType, season, episode) {
                const r = await fetch('$base/echo', { method: 'POST', headers: { 'X-Test': 'oui' }, body: 'salut' });
                const j = await r.json();
                return [{ name: j.echo, url: 'https://cdn.example/x.m3u8' }];
            }
        """.trimIndent()
        val streams = NuvioEngine.getStreams(script, bridge(), "tt1", "movie")
        assertEquals("salut", streams[0].name)
    }

    @Test
    fun missingGetStreamsFailsClearly() {
        val error = assertFailsWith<IllegalStateException> {
            NuvioEngine.getStreams("function somethingElse() {}", bridge(), "tt1", "movie")
        }
        assertTrue(error.message!!.contains("getStreams"))
    }

    @Test
    fun throwingPluginFailsClearly() {
        val script = "async function getStreams() { throw new Error('boom'); }"
        val error = assertFailsWith<IllegalStateException> {
            NuvioEngine.getStreams(script, bridge(), "tt1", "movie")
        }
        assertTrue(error.message!!.contains("boom"))
    }

    @Test
    fun sandboxBlocksHostAccess() {
        // Java.type must not exist: the plugin cannot reach Java classes or the file system.
        val script = """
            function getStreams() {
                try { Java.type('java.io.File'); return [{ name: 'escaped', url: 'https://x' }]; }
                catch (e) { return [{ name: 'blocked', url: 'https://x' }]; }
            }
        """.trimIndent()
        val streams = NuvioEngine.getStreams(script, bridge(), "tt1", "movie")
        assertEquals("blocked", streams[0].name)
    }

    @Test
    fun infiniteLoopIsStoppedByTheTimeout() {
        // A runaway plugin must not hang playback: the hard timeout interrupts the JS thread.
        val script = "function getStreams() { while (true) {} }"
        val startedAt = System.currentTimeMillis()
        val error = assertFailsWith<IllegalStateException> {
            NuvioEngine.getStreams(script, bridge(), "tt1", "movie", timeoutMs = 1500)
        }
        val elapsed = System.currentTimeMillis() - startedAt
        assertTrue(error.message!!.contains("1500"))
        assertTrue(elapsed < 10_000, "Le timeout a pris ${elapsed} ms")
    }
}
