package com.moncloudi

import com.moncloudi.core.NuvioRepoEntry
import com.moncloudi.core.Settings
import com.moncloudi.providers.NuvioRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nuvio repository manifests: parsing, script download, caching, enable/disable rules. */
class NuvioRepositoryTest {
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

    private fun serve(path: String, body: String, status: Int = 200) {
        server.createContext(path) { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    private fun startServer() = server.start()

    @Test
    fun normalizeAppendsManifestJson() {
        assertEquals("https://example.com/repo/manifest.json", NuvioRepository.normalize("https://example.com/repo"))
        assertEquals("https://example.com/repo/manifest.json", NuvioRepository.normalize("https://example.com/repo/"))
        assertEquals("https://example.com/r.json", NuvioRepository.normalize("https://example.com/r.json"))
    }

    @Test
    fun fetchParsesManifestAndDownloadsScripts() = runBlocking {
        serve("/repo/manifest.json", """{
            "name": "Mon dépôt",
            "providers": [
                {"id": "p1", "name": "Plugin Un", "entry": "p1.js", "types": ["movie", "series"], "languages": ["fr"]},
                {"id": "p2", "name": "Plugin Deux", "entry": "sub/p2.js", "types": "movie"}
            ]
        }""".trimIndent())
        serve("/repo/p1.js", "function getStreams() { return []; }")
        serve("/repo/sub/p2.js", "function getStreams() { return []; }")
        startServer()

        val plugins = NuvioRepository.fetch("$base/repo")
        assertEquals(2, plugins.size)
        val p1 = plugins[0]
        assertEquals("p1", p1.id)
        assertEquals("Plugin Un", p1.name)
        assertEquals("$base/repo/p1.js", p1.entryUrl)
        assertEquals(listOf("movie", "series"), p1.types)
        assertEquals(listOf("fr"), p1.languages)
        assertEquals("function getStreams() { return []; }", p1.script)
        assertEquals("$base/repo/manifest.json|${p1.id}", p1.key)
        // Textual "types" is accepted too.
        assertEquals(listOf("movie"), plugins[1].types)
        // The cache holds the fetched plugins under the normalized URL.
        assertEquals(plugins, NuvioRepository.cached("$base/repo"))
        assertNull(NuvioRepository.errorOf("$base/repo"))
    }

    @Test
    fun fetchAcceptsABareArrayAndPluginsKey() = runBlocking {
        serve("/a.json", """[{"name": "Solo", "entry": "solo.js"}]""")
        serve("/solo.js", "function getStreams() { return []; }")
        serve("/b/manifest.json", """{"plugins": [{"id": "x", "entry": "x.js", "type": "series"}]}""")
        serve("/b/x.js", "function getStreams() { return []; }")
        startServer()

        val solo = NuvioRepository.fetch("$base/a.json")
        assertEquals(1, solo.size)
        assertEquals("Solo", solo[0].name)
        assertEquals(emptyList(), solo[0].types)
        val b = NuvioRepository.fetch("$base/b")
        assertEquals(listOf("series"), b[0].types)
    }

    @Test
    fun invalidManifestFailsClearly() = runBlocking {
        serve("/bad/manifest.json", """{"name": "Vide", "providers": []}""")
        startServer()
        val error = assertFailsWith<IllegalArgumentException> {
            NuvioRepository.fetch("$base/bad")
        }
        assertTrue(error.message!!.contains("aucun plugin"))
    }

    @Test
    fun oneBrokenScriptIsSkippedTheOthersLoad() = runBlocking {
        serve("/mix/manifest.json", """{"providers": [
            {"id": "ok", "name": "Ok", "entry": "ok.js"},
            {"id": "ko", "name": "Ko", "entry": "missing.js"}
        ]}""")
        serve("/mix/ok.js", "function getStreams() { return []; }")
        startServer()

        val plugins = NuvioRepository.fetch("$base/mix")
        assertEquals(1, plugins.size)
        assertEquals("ok", plugins[0].id)
    }

    @Test
    fun syncRemembersFailuresAndDropsRemovedRepos() = runBlocking {
        serve("/good/manifest.json", """{"providers": [{"id": "g", "entry": "g.js"}]}""")
        serve("/good/g.js", "function getStreams() { return []; }")
        startServer()

        NuvioRepository.sync(listOf(
            NuvioRepoEntry("$base/good", "Bon", enabled = true),
            NuvioRepoEntry("$base/absent", "Absent", enabled = true),
            NuvioRepoEntry("$base/off", "Éteint", enabled = false),
        ))
        assertEquals(1, NuvioRepository.cached("$base/good")?.size)
        assertTrue(NuvioRepository.errorOf("$base/absent") != null)
        assertNull(NuvioRepository.cached("$base/off"))

        // Removing the good repo drops its cache on the next sync.
        NuvioRepository.sync(emptyList())
        assertNull(NuvioRepository.cached("$base/good"))
        assertNull(NuvioRepository.errorOf("$base/absent"))
    }

    @Test
    fun enabledPluginsFiltersDisabledReposAndPlugins() = runBlocking {
        serve("/r/manifest.json", """{"providers": [
            {"id": "a", "name": "A", "entry": "a.js"},
            {"id": "b", "name": "B", "entry": "b.js"}
        ]}""")
        serve("/r/a.js", "function getStreams() { return []; }")
        serve("/r/b.js", "function getStreams() { return []; }")
        startServer()
        val plugins = NuvioRepository.fetch("$base/r")
        val repoUrl = "$base/r/manifest.json"

        val settings = Settings(
            nuvioRepos = listOf(NuvioRepoEntry(repoUrl, "R", enabled = true)),
            disabledNuvioPlugins = listOf(plugins[1].key),
        )
        val enabled = NuvioRepository.enabledPlugins(settings)
        assertEquals(listOf("a"), enabled.map { it.id })

        val repoOff = settings.copy(nuvioRepos = listOf(NuvioRepoEntry(repoUrl, "R", enabled = false)))
        assertTrue(NuvioRepository.enabledPlugins(repoOff).isEmpty())
    }
}
