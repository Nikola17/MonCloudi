package com.moncloudi.tv

import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.Profile
import com.moncloudi.tv.core.WatchProgress
import com.moncloudi.tv.plugins.RepositoryManager
import com.moncloudi.tv.providers.StremioApiProvider
import com.moncloudi.tv.providers.StremioHub
import com.moncloudi.tv.ui.ProfileAvatars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCoreTest {
    @Test
    fun has32DistinctIllustratedAvatars() {
        assertEquals(32, ProfileAvatars.all.size)
        assertEquals(32, ProfileAvatars.all.map { it.id }.distinct().size)
        val first = Profile(id = "1", name = "A", avatar = "classic_smile")
        val picked = ProfileAvatars.pickUnused(listOf(first))
        assertTrue(picked.id != "classic_smile")
    }

    @Test
    fun normalizesCloudStreamRepoUrlsAndShortCodes() {
        assertEquals(
            "https://raw.githubusercontent.com/Nikola17/cloudstream-frenchstream/main/repo.json",
            RepositoryManager.normalizeRepoUrl("cloudstreamrepo://raw.githubusercontent.com/Nikola17/cloudstream-frenchstream/main/repo.json"),
        )
        assertTrue(RepositoryManager.isShortCode("cspr"))
        assertTrue(RepositoryManager.isShortCode("!abc"))
        assertFalse(RepositoryManager.isShortCode("https://example.com/repo.json"))
    }

    @Test
    fun normalizesStremioManifestAndParsesQuality() {
        assertEquals("https://addon.example.com/manifest.json", StremioHub.normalizeManifestUrl("stremio://addon.example.com"))
        assertEquals(2160, StremioApiProvider.parseQuality("Movie.2026.2160p.UHD.mkv"))
        assertEquals(1080, StremioApiProvider.parseQuality("French Stream [FHD]"))
        assertEquals(720, StremioApiProvider.parseQuality("HD 720p"))
    }

    @Test
    fun parsesIptvHiddenKeywordsAndWatchProgress() {
        val acc = IptvAccount(hiddenKeywords = "DE, IT; Allemand , ")
        assertEquals(listOf("de", "it", "allemand"), acc.hiddenKeywordList)
        val p = WatchProgress(positionSec = 540.0, durationSec = 600.0)
        assertTrue(p.finished)
        assertEquals(0.9f, p.fraction, 0.01f)
    }
}
