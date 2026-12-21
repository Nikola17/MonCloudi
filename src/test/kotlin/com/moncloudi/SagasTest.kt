package com.moncloudi

import com.moncloudi.core.mapper
import com.moncloudi.providers.Enrichment
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TMDB collections (movie sagas): parsing, chronological order, absent collection. */
class SagasTest {
    private lateinit var server: HttpServer
    private lateinit var prevBase: String

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        prevBase = Enrichment.tmdbBase
        Enrichment.tmdbBase = "http://127.0.0.1:${server.address.port}"
        server.createContext("/collection/120") { exchange ->
            // Parts intentionally out of order: the engine must sort them chronologically.
            val body = """{
                "id": 120,
                "name": "Dune (collection)",
                "parts": [
                    {"title": "Dune : Deuxième partie", "release_date": "2024-03-01", "poster_path": "/dune2.jpg", "vote_average": 8.2},
                    {"title": "Dune", "release_date": "1984-12-14", "poster_path": "/dune1984.jpg", "vote_average": 6.4},
                    {"title": "Dune", "release_date": "2021-10-22", "poster_path": "/dune2021.jpg", "vote_average": 7.8},
                    {"title": "Dune : Part trois", "vote_average": 0.0},
                    {"poster_path": "/sans-titre.jpg"}
                ]
            }""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        server.stop(0)
        Enrichment.tmdbBase = prevBase
    }

    @Test
    fun collectionPartsAreParsedAndChronological() = runBlocking {
        val details = mapper.readTree("""{"belongs_to_collection": {"id": 120, "name": "Dune"}}""")
        val collection = Enrichment.collectionOf(details, "test-key")
        assertEquals(120, collection?.id)
        assertEquals("Dune (collection)", collection?.name)
        val parts = collection?.parts.orEmpty()
        // The node without any title is dropped; the dateless one sorts last; the rest is chronological.
        assertEquals(listOf(1984, 2021, 2024, null), parts.map { it.year })
        assertEquals("Dune", parts[0].title)
        assertEquals("https://image.tmdb.org/t/p/w342/dune1984.jpg", parts[0].posterUrl)
        assertEquals(6.4, parts[0].rating)
        assertEquals("Dune : Part trois", parts[3].title)
        assertNull(parts[3].rating)
    }

    @Test
    fun movieWithoutCollectionReturnsNull() = runBlocking {
        assertNull(Enrichment.collectionOf(mapper.readTree("{}"), "test-key"))
        assertNull(Enrichment.collectionOf(mapper.readTree("""{"belongs_to_collection": null}"""), "test-key"))
        assertNull(Enrichment.collectionOf(mapper.readTree("""{"belongs_to_collection": {"id": 0}}"""), "test-key"))
    }

    @Test
    fun brokenCollectionFetchReturnsNull() = runBlocking {
        // No server route for this id: the failure must not break the details page.
        val details = mapper.readTree("""{"belongs_to_collection": {"id": 999999, "name": "Nope"}}""")
        assertNull(Enrichment.collectionOf(details, "test-key"))
        assertTrue(true)
    }
}
