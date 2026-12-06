package com.moncloudi.tv

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.moncloudi.tv.core.IptvAccount
import com.moncloudi.tv.core.Profile
import com.moncloudi.tv.core.SavedItem
import com.moncloudi.tv.core.StremioAddonEntry
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.TvUpdates
import com.moncloudi.tv.core.WatchProgress
import com.moncloudi.tv.core.WatchStatus
import com.moncloudi.tv.core.tvMapper
import com.moncloudi.tv.plugins.RepositoryManager
import com.moncloudi.tv.providers.StremioApiProvider
import com.moncloudi.tv.providers.StremioHub
import com.moncloudi.tv.providers.TvStremioAccountClient
import com.moncloudi.tv.providers.XmlTvParser
import com.moncloudi.tv.ui.CsColors
import com.moncloudi.tv.ui.ProfileAvatars
import com.moncloudi.tv.ui.TvI18n
import com.moncloudi.tv.ui.mergeSearchResults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TvCoreTest {
    @Test
    fun has32DistinctIllustratedAvatarsAndPcThemes() {
        assertEquals(32, ProfileAvatars.all.size)
        assertEquals(32, ProfileAvatars.all.map { it.id }.distinct().size)
        assertEquals(6, CsColors.themeChoices.size)
        assertEquals(10, CsColors.primaryChoices.size)
        assertEquals(7, TvI18n.languages.size)
        val first = Profile(id = "1", name = "A", avatar = "classic_smile")
        val picked = ProfileAvatars.pickUnused(listOf(first))
        assertTrue(picked.id != "classic_smile")
    }

    @Test
    fun normalizesCloudStreamRepoUrlsAndShortCodes() {
        assertEquals(
            "https://example.com/open-movies/repo.json",
            RepositoryManager.normalizeRepoUrl("cloudstreamrepo://example.com/open-movies/repo.json"),
        )
        assertTrue(RepositoryManager.isShortCode("cspr"))
        assertTrue(RepositoryManager.isShortCode("!abc"))
        assertFalse(RepositoryManager.isShortCode("https://example.com/repo.json"))
    }

    @Test
    fun normalizesStremioManifestAndParsesQuality() {
        assertEquals("https://addon.example.com/manifest.json", StremioHub.normalizeManifestUrl("stremio://addon.example.com"))
        assertEquals(2160, StremioApiProvider.parseQuality("Movie.2026.2160p.UHD.mkv"))
        assertEquals(1080, StremioApiProvider.parseQuality("Open Stream [FHD]"))
        assertEquals(720, StremioApiProvider.parseQuality("HD 720p"))
    }

    @Test
    fun syncsAndMergesStremioAccountAddonsCleanly() {
        val json = """
            {
              "result": {
                "addons": [
                  { "transportUrl": "https://v3-cinemeta.strem.io/manifest.json", "manifest": { "id": "com.linvo.cinemeta", "name": "Cinemeta" } },
                  { "transportUrl": "http://127.0.0.1:11470/local-addon/manifest.json", "manifest": { "id": "org.stremio.local", "name": "Local" } },
                  { "transportUrl": "stremio://open.example.com/manifest.json", "manifest": { "id": "org.open", "name": "Open Addon" } }
                ]
              }
            }
        """.trimIndent()
        val remote = TvStremioAccountClient.parseAddonCollection(tvMapper.readTree(json))
        assertEquals(2, remote.size)

        val existing = listOf(
            StremioAddonEntry("https://manual.example.com/manifest.json", "Manual", enabled = true, fromAccount = false),
            StremioAddonEntry("https://v3-cinemeta.strem.io/manifest.json", "Cinemeta", enabled = false, fromAccount = true),
            StremioAddonEntry("https://removed.example.com/manifest.json", "Removed", enabled = true, fromAccount = true),
        )
        val res = TvStremioAccountClient.mergeAddons(existing, remote)
        assertEquals(3, res.merged.size)
        assertEquals(1, res.added)
        assertEquals(1, res.removed)
        assertFalse(res.merged.first { it.name == "Cinemeta" }.enabled)
        assertTrue(res.merged.any { it.name == "Manual" && !it.fromAccount })
    }

    @Test
    fun parsesIptvHiddenKeywordsAndWatchProgress() {
        val acc = IptvAccount(hiddenKeywords = "DE, IT; Allemand , ")
        assertEquals(listOf("de", "it", "allemand"), acc.hiddenKeywordList)
        val p = WatchProgress(positionSec = 540.0, durationSec = 600.0)
        assertTrue(p.finished)
        assertEquals(0.9f, p.fraction, 0.01f)
    }

    @Test
    fun comparesSemanticVersionsForInAppUpdater() {
        assertTrue(TvUpdates.isNewer("3.8.0", "3.7.0"))
        assertTrue(TvUpdates.isNewer("3.8.1", "3.8.0"))
        assertTrue(TvUpdates.isNewer("4.0.0", "3.9.9"))
        assertFalse(TvUpdates.isNewer("3.8.0", "3.8.0"))
        assertFalse(TvUpdates.isNewer("3.7.0", "3.8.0"))
    }

    @Test
    fun parsesXmlTvTimestamps() {
        val msTz = XmlTvParser.parseTimeMs("20261206183000 +0100")
        val msUtc = XmlTvParser.parseTimeMs("20261206173000")
        assertNotNull(msTz)
        assertEquals(msUtc, msTz)
        assertNull(XmlTvParser.parseTimeMs("invalid"))
    }

    @Test
    fun mergesDuplicateSearchResultsAcrossProviders() {
        val api1 = object : MainAPI() { override var name = "Addon A" }
        val api2 = object : MainAPI() { override var name = "Addon B" }
        val r1 = api1.newMovieSearchResponse("Tears of Steel", "https://a/1", TvType.Movie) { year = 2012 }
        val r2 = api2.newMovieSearchResponse("Tears of Steel", "https://b/1", TvType.Movie) { year = 2012 }
        val r3 = api1.newMovieSearchResponse("Sintel", "https://a/2", TvType.Movie) { year = 2010 }

        val merged = mergeSearchResults(listOf(r3, r1, r2))
        assertEquals(2, merged.size)
        // Multi-source match ranks first (exact PC behavior)
        assertEquals("Tears of Steel", merged[0].first().name)
        assertEquals(2, merged[0].size)
        assertEquals("Sintel", merged[1].first().name)
    }

    @Test
    fun persistsCollectionsStatusesQueueParentalAndStats() {
        val tmpRoot = Files.createTempDirectory("moncloudi-tv-root").toFile()
        val tmpCache = Files.createTempDirectory("moncloudi-tv-cache").toFile()
        try {
            TvStore.initWithDirs(tmpRoot, tmpCache)
            val adult = Profile(id = "alex", name = "Alex", avatar = "classic_3d")
            val kids = Profile(id = "kids", name = "Enfants", avatar = "animal_fox", kids = true)
            TvStore.updateSettings { it.copy(profiles = listOf(adult, kids), currentProfile = "kids", parentalPin = "1234") }
            assertEquals("1234", TvStore.pinRequiredFor(adult))
            assertNull(TvStore.pinRequiredFor(kids))

            TvStore.switchProfile("alex")
            val item = SavedItem("Open Movies", "Tears of Steel", "https://ex/tos", null, TvType.Movie, 2012)
            TvStore.toggleFavorite(item)
            TvStore.setStatus(item, WatchStatus.WATCHING)
            TvStore.toggleQueued(item)
            val col = TvStore.createCollection("Sci-Fi")
            TvStore.toggleInCollection(col.id, item)
            TvStore.recordHistory(item, null, "https://ex/tos")
            TvStore.updateProgress("Open Movies", "https://ex/tos", 600.0, 620.0)

            assertTrue(TvStore.isFavorite("Open Movies", "https://ex/tos"))
            assertEquals(WatchStatus.WATCHING, TvStore.statusOf("Open Movies", "https://ex/tos"))
            assertTrue(TvStore.isQueued("Open Movies", "https://ex/tos"))
            assertTrue(TvStore.isWatched("Open Movies", "https://ex/tos"))
            val stats = TvStore.computeStats()
            assertEquals(10L, stats.totalWatchMinutes)
            assertEquals(1, stats.favoritesCount)
            assertEquals(1, stats.collectionsCount)
            assertEquals(1, stats.moviesCount)

            val backup = TvStore.exportBackupFile()
            assertTrue(backup.isFile && backup.length() > 50)
        } finally {
            tmpRoot.deleteRecursively()
            tmpCache.deleteRecursively()
        }
    }
}
