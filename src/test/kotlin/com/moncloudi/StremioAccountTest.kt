package com.moncloudi

import com.moncloudi.core.StremioAddonEntry
import com.moncloudi.core.mapper
import com.moncloudi.providers.StremioAccountClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StremioAccountTest {

    @Test
    fun `normalizeManifestUrl handles stremio scheme and trailing slashes`() {
        assertEquals(
            "https://v3-cinemeta.strem.io/manifest.json",
            StremioAccountClient.normalizeManifestUrl("stremio://v3-cinemeta.strem.io/manifest.json"),
        )
        assertEquals(
            "https://example.com/addon/manifest.json",
            StremioAccountClient.normalizeManifestUrl("https://example.com/addon/"),
        )
    }

    @Test
    fun `isSyncableAddon excludes local loopback and internal local files addon`() {
        assertTrue(StremioAccountClient.isSyncableAddon("https://v3-cinemeta.strem.io/manifest.json", "com.linvo.cinemeta"))
        assertTrue(StremioAccountClient.isSyncableAddon("stremio://addon.example.com/manifest.json", "org.example"))
        assertFalse(StremioAccountClient.isSyncableAddon("http://127.0.0.1:11470/local-addon/manifest.json", "org.stremio.local"))
        assertFalse(StremioAccountClient.isSyncableAddon("http://localhost:7000/manifest.json", "dev.local"))
        assertFalse(StremioAccountClient.isSyncableAddon("https://example.com/manifest.json", "org.stremio.local"))
    }

    @Test
    fun `parseAddonCollection extracts deduplicated remote addons`() {
        val json = """
            {
              "result": {
                "addons": [
                  {
                    "transportUrl": "https://v3-cinemeta.strem.io/manifest.json",
                    "manifest": { "id": "com.linvo.cinemeta", "name": "Cinemeta" }
                  },
                  {
                    "transportUrl": "stremio://v3-cinemeta.strem.io/manifest.json",
                    "manifest": { "id": "com.linvo.cinemeta", "name": "Cinemeta Duplicate" }
                  },
                  {
                    "transportUrl": "http://127.0.0.1:11470/local-addon/manifest.json",
                    "manifest": { "id": "org.stremio.local", "name": "Local Files" }
                  },
                  {
                    "transportUrl": "https://addons.example.com/catalog/manifest.json",
                    "manifest": { "id": "org.example.catalog", "name": "Open Catalog" }
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = StremioAccountClient.parseAddonCollection(mapper.readTree(json))
        assertEquals(2, parsed.size)
        assertEquals("Cinemeta", parsed[0].name)
        assertEquals("Open Catalog", parsed[1].name)
    }

    @Test
    fun `mergeAddons preserves manual addons and enabled toggles while pruning removed synced addons`() {
        val existing = listOf(
            StremioAddonEntry("https://manual.example.com/manifest.json", "Manual Addon", enabled = true, fromAccount = false),
            StremioAddonEntry("https://v3-cinemeta.strem.io/manifest.json", "Cinemeta", enabled = false, fromAccount = true),
            StremioAddonEntry("https://old.example.com/manifest.json", "Old Synced", enabled = true, fromAccount = true),
        )
        val remote = listOf(
            StremioAccountClient.RemoteAddon("https://v3-cinemeta.strem.io/manifest.json", "com.linvo.cinemeta", "Cinemeta"),
            StremioAccountClient.RemoteAddon("https://new.example.com/manifest.json", "org.new", "New Addon"),
        )

        val result = StremioAccountClient.mergeAddons(existing, remote)
        assertEquals(3, result.merged.size)
        assertEquals(1, result.added)
        assertEquals(1, result.removed)

        val manual = result.merged.first { it.name == "Manual Addon" }
        assertFalse(manual.fromAccount)
        assertTrue(manual.enabled)

        val cinemeta = result.merged.first { it.name == "Cinemeta" }
        assertTrue(cinemeta.fromAccount)
        assertFalse(cinemeta.enabled) // user's disabled toggle preserved!

        val added = result.merged.first { it.name == "New Addon" }
        assertTrue(added.fromAccount)
        assertTrue(added.enabled)
    }
}
