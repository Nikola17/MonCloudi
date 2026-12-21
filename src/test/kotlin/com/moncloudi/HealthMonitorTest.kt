package com.moncloudi

import com.moncloudi.core.MediaServerAccount
import com.moncloudi.core.MediaServerKind
import com.moncloudi.sync.HealthMonitor
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Health monitor against a live and a dead media server. */
class HealthMonitorTest {
    private lateinit var server: HttpServer

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = "{}".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    @Test
    fun mediaServerReachableAndNot() = runBlocking {
        val items = HealthMonitor.check(
            mediaAccounts = listOf(
                MediaServerAccount(
                    id = "a", kind = MediaServerKind.PLEX, name = "Plex Test",
                    serverUrl = "http://127.0.0.1:${server.address.port}",
                ),
                MediaServerAccount(
                    id = "b", kind = MediaServerKind.JELLYFIN, name = "JF Mort",
                    serverUrl = "http://127.0.0.1:1",
                ),
            ),
            iptvProviders = emptyList(),
        )
        assertTrue(items.first { it.name == "Serveur · Plex Test" }.ok)
        assertFalse(items.first { it.name == "Serveur · JF Mort" }.ok)
        assertTrue(items.any { it.name.startsWith("Pont PC") })
        assertTrue(items.any { it.name == "Cache disque" })
    }
}
