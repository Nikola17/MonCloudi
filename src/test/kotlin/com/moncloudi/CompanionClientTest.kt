package com.moncloudi

import com.moncloudi.sync.CompanionClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pairing URIs of the companion server. */
class CompanionClientTest {
    @Test
    fun pairingRoundTrip() {
        val uri = CompanionClient.pairingUri("http://192.168.1.12:8787", "abc123token")
        val parsed = CompanionClient.parsePairing(uri)!!
        assertEquals("http://192.168.1.12:8787", parsed.first)
        assertEquals("abc123token", parsed.second)
    }

    @Test
    fun pairingTrimsTrailingSlash() {
        val parsed = CompanionClient.parsePairing(CompanionClient.pairingUri("http://192.168.1.12:8787/", "tok"))!!
        assertEquals("http://192.168.1.12:8787", parsed.first)
    }

    @Test
    fun pairingEncodesSpecialCharacters() {
        val parsed = CompanionClient.parsePairing(CompanionClient.pairingUri("http://10.0.0.2:8787", "t&k=en"))!!
        assertEquals("t&k=en", parsed.second)
    }

    @Test
    fun pairingRejectsMalformed() {
        assertNull(CompanionClient.parsePairing("https://evil.example/"))
        assertNull(CompanionClient.parsePairing("moncloudi://companion?url=http://x&token="))
        assertNull(CompanionClient.parsePairing("moncloudi://companion?token=abc"))
        assertNull(CompanionClient.parsePairing("moncloudi://companion?url=ftp://x&token=abc"))
    }
}
