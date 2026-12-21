package com.moncloudi

import com.moncloudi.core.Settings
import com.moncloudi.core.Store
import com.moncloudi.core.UserLibrary
import com.moncloudi.core.mapper
import com.moncloudi.plugins.PluginManager
import com.moncloudi.sync.CompanionClient
import com.moncloudi.sync.CompanionServer
import com.moncloudi.sync.SyncSnapshot
import com.moncloudi.sync.WatchParty
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The companion server end to end: auth, sync routes, bridge routes, watch-party rooms. */
class CompanionServerTest {
    private val token = "test-token-123"
    private val auth = mapOf("X-MonCloudi-Token" to token)
    private lateinit var savedSettings: Settings
    private var savedLibrary: UserLibrary? = null
    private lateinit var base: String

    /** A fake provider exposing one movie, served by the bridge routes. */
    private val fake = object : MainAPI() {
        override var name = "TestBridge"
        override var lang = "fr"
        override val hasMainPage = true
        override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
        override val mainPage = listOf(MainPageData("Films", "films", false))

        private fun movie() = newMovieSearchResponse("Film", "https://site/film", TvType.Movie, fix = false) {
            posterUrl = "https://img/p.jpg"
        }

        override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse =
            newHomePageResponse(HomePageList("Films", listOf(movie()), false))

        override suspend fun search(query: String): List<SearchResponse> = listOf(movie())

        override suspend fun load(url: String): LoadResponse =
            newMovieLoadResponse("Film", url, TvType.Movie, "data-1") {
                plot = "Résumé"
                year = 2024
            }

        override suspend fun loadLinks(
            data: String,
            isCasting: Boolean,
            subtitleCallback: (SubtitleFile) -> Unit,
            callback: (ExtractorLink) -> Unit,
        ): Boolean {
            callback(newExtractorLink(name, "Test · Direct", "http://example.test/film.mp4", ExtractorLinkType.VIDEO) {
                quality = 1080
            })
            return true
        }
    }

    @BeforeTest
    fun start() {
        savedSettings = Store.settings
        savedLibrary = Store.library
        Store.updateSettings { it.copy(companionToken = token, companionEnabled = false) }
        val port = CompanionServer.start(0)!!
        base = "http://127.0.0.1:$port"
        APIHolder.allProviders.add(fake)
        PluginManager.notifyProvidersChanged()
    }

    @AfterTest
    fun stop() {
        APIHolder.allProviders.remove(fake)
        PluginManager.notifyProvidersChanged()
        CompanionServer.stop()
        WatchParty.stopAll()
        Store.updateSettings { savedSettings }
        savedLibrary?.let { before -> if (Store.library != before) Store.replaceLibrary(before) }
    }

    @Test
    fun rejectsRequestsWithoutToken() = runBlocking {
        assertEquals(401, app.get("$base/api/sync/bundle", timeout = 5).code)
        assertEquals(401, app.get("$base/api/bridge/providers", timeout = 5).code)
    }

    @Test
    fun bundleReturnsTheSnapshot() = runBlocking {
        val response = app.get("$base/api/sync/bundle", headers = auth, timeout = 5)
        assertEquals(200, response.code)
        val json = mapper.readTree(response.text)
        assertTrue(json.has("library"))
        assertTrue(json.has("taste"))
        assertTrue(json.path("device").asText().isNotBlank())
    }

    @Test
    fun mergeKeepsTheLocalLibrary() = runBlocking {
        val before = Store.library
        val response = app.post(
            "$base/api/sync/merge",
            headers = auth + ("Content-Type" to "application/json"),
            requestBody = mapper.writeValueAsString(SyncSnapshot()).toRequestBody("application/json".toMediaType()),
            timeout = 5,
        )
        assertEquals(200, response.code)
        val favoriteUrls = mapper.readTree(response.text).path("library").path("favorites").map { it.path("url").asText() }
        assertTrue(favoriteUrls.containsAll(before.favorites.map { it.url }))
        if (Store.library != before) Store.replaceLibrary(before)
    }

    @Test
    fun bridgeListsProviders() = runBlocking {
        val response = app.get("$base/api/bridge/providers", headers = auth, timeout = 5)
        assertEquals(200, response.code)
        val names = mapper.readTree(response.text).map { it.path("name").asText() }
        assertTrue("TestBridge" in names)
    }

    @Test
    fun bridgeSearchesAndOpensDetails() = runBlocking {
        val search = app.get("$base/api/bridge/search?provider=TestBridge&q=film", headers = auth, timeout = 5)
        assertEquals(200, search.code)
        val items = mapper.readTree(search.text)
        assertEquals("Film", items[0].path("name").asText())
        assertEquals("https://site/film", items[0].path("url").asText())

        val url = URLEncoder.encode("https://site/film", Charsets.UTF_8)
        val details = app.get("$base/api/bridge/details?provider=TestBridge&url=$url", headers = auth, timeout = 5)
        assertEquals(200, details.code)
        val json = mapper.readTree(details.text)
        assertEquals("Film", json.path("name").asText())
        assertEquals("Résumé", json.path("plot").asText())
        assertEquals(2024, json.path("year").asInt())
    }

    @Test
    fun bridgeResolvesStreams() = runBlocking {
        val response = app.get("$base/api/bridge/streams?provider=TestBridge&data=data-1", headers = auth, timeout = 5)
        assertEquals(200, response.code)
        val links = mapper.readTree(response.text)
        assertEquals("http://example.test/film.mp4", links[0].path("url").asText())
        assertEquals(1080, links[0].path("quality").asInt())
    }

    @Test
    fun bridgeServesHomeRows() = runBlocking {
        val response = app.get("$base/api/bridge/home?provider=TestBridge", headers = auth, timeout = 5)
        assertEquals(200, response.code)
        val pages = mapper.readTree(response.text)
        assertEquals("Films", pages[0].path("rows")[0].path("name").asText())
        assertEquals("Film", pages[0].path("rows")[0].path("items")[0].path("name").asText())
    }

    @Test
    fun watchPartyRoomsKeepTheNewestState() = runBlocking {
        assertEquals(404, app.get("$base/api/watchparty/salon", headers = auth, timeout = 5).code)
        suspend fun post(state: WatchParty.RoomState) = app.post(
            "$base/api/watchparty/salon",
            headers = auth + ("Content-Type" to "application/json"),
            requestBody = mapper.writeValueAsString(state).toRequestBody("application/json".toMediaType()),
            timeout = 5,
        )
        assertEquals(200, post(WatchParty.RoomState(42.0, true, 123L, "test")).code)
        val read = app.get("$base/api/watchparty/salon", headers = auth, timeout = 5)
        assertEquals(42.0, mapper.readTree(read.text).path("position").asDouble(), 0.001)
        // An older update does not overwrite the newer state.
        post(WatchParty.RoomState(10.0, false, 100L, "test"))
        val after = app.get("$base/api/watchparty/salon", headers = auth, timeout = 5)
        assertEquals(42.0, mapper.readTree(after.text).path("position").asDouble(), 0.001)
    }

    @Test
    fun clientSyncsWithTheServer() = runBlocking {
        val before = Store.library
        val status = CompanionClient.syncWith(base, token)
        assertTrue(status.startsWith("Synchronisé"), status)
        if (Store.library != before) Store.replaceLibrary(before)
    }
}
