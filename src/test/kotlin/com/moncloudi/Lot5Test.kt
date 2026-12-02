package com.moncloudi

import com.moncloudi.core.CrashReport
import com.moncloudi.core.Updates
import com.moncloudi.ui.APP_VERSION
import com.moncloudi.ui.CloudStreamTheme
import com.moncloudi.ui.UpdateDialog
import com.moncloudi.ui.formatInlineMarkdown
import com.sun.net.httpserver.HttpServer
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Lot5Test {
    private lateinit var server: HttpServer
    private val installer = ByteArray(300_000) { (it % 251).toByte() }
    private var served = installer

    @BeforeTest
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        val name = Updates.installerNames("9.9.0").firstOrNull() ?: "MonCloudi-9.9.0-amd64.deb"
        val sha = MessageDigest.getInstance("SHA-256").digest(installer).joinToString("") { "%02x".format(it) }
        server.createContext("/") { exchange ->
            val body = when (exchange.requestURI.path) {
                "/latest" -> """{"tag_name":"v9.9.0","html_url":"$base/page","body":"Nouveautés","assets":[
                    {"name":"$name","browser_download_url":"$base/files/$name","size":${installer.size}},
                    {"name":"SHA256SUMS.txt","browser_download_url":"$base/files/SHA256SUMS.txt","size":100}]}""".toByteArray()
                "/files/SHA256SUMS.txt" -> "0123  autre.zip\n$sha  $name\n".toByteArray()
                "/files/$name" -> served
                else -> ByteArray(0)
            }
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        Updates.api = "$base/latest"
    }

    @AfterTest
    fun stop() = server.stop(0)

    @Test
    fun downloadsAndChecksTheInstaller() = runBlocking {
        val upToDate = Updates.checkStatus("9.9.0")
        assertEquals("9.9.0", upToDate.latestVersion)
        assertNull(upToDate.update)
        assertNull(Updates.check("9.9.0"))
        val release = assertNotNull(Updates.check("2.5.0"))
        assertEquals("9.9.0", release.version)
        if (release.installer == null) return@runBlocking // system without a package format we publish
        var last = 0f
        val file = Updates.download(release) { last = it }
        assertTrue(file.readBytes().contentEquals(installer))
        assertEquals(1f, last)

        // A file that does not match SHA256SUMS.txt is refused and deleted.
        served = installer.copyOf().also { it[1000] = 42 }
        assertFailsWith<IllegalStateException> { Updates.download(release) }
        assertFalse(file.exists())
    }

    @Test
    fun actorImageHelpersAndZeroConfigEnrichment() = runBlocking {
        assertEquals(
            "https://m.media-amazon.com/images/M/abc._V1_UX300_.jpg",
            com.moncloudi.providers.Enrichment.resizeImdbPhoto("https://m.media-amazon.com/images/M/abc._V1_.jpg", 300),
        )
        assertEquals(
            "https://commons.wikimedia.org/wiki/Special:FilePath/Actor.jpg?width=260",
            com.moncloudi.providers.Enrichment.wikimediaThumbUrl("http://commons.wikimedia.org/wiki/Special:FilePath/Actor.jpg", 260),
        )
        if (System.getProperty("test.network") == "true") {
            val prevKey = com.moncloudi.core.Store.settings.tmdbApiKey
            try {
                com.moncloudi.core.Store.updateSettings { it.copy(tmdbApiKey = "") }
                val actor = assertNotNull(com.moncloudi.providers.Enrichment.personDetailsFor("Leonardo DiCaprio"))
                assertNotNull(actor.photo, "La photo de l'acteur doit être trouvée sans clé TMDB")
                assertTrue(actor.credits.size >= 5, "La filmographie doit contenir les derniers films sans clé TMDB")
                val years = actor.credits.mapNotNull { it.year }
                assertTrue(years.first() >= 2020, "Les films les plus récents doivent apparaître en premier ($years)")
            } finally {
                com.moncloudi.core.Store.updateSettings { it.copy(tmdbApiKey = prevKey) }
            }
        }
    }

    @Test
    fun reportsHideSecrets() {
        val log = """
            GET http://srv.example:8080/live/jean.dupont/S3cretPass/1234.ts
            GET http://srv.example:8080/player_api.php?username=jean.dupont&password=S3cretPass&action=get_live_streams
            https://api.themoviedb.org/3/movie/1?api_key=abcdef123456&language=fr-FR
            Authorization: Bearer eyJhbGciOi.secret.token
            Erreur avec le jeton tok_ABCDEF
            http://user:pw@host/path
        """.trimIndent()
        val cleaned = CrashReport.redact(log, listOf("tok_ABCDEF", "S3cretPass"))
        listOf("jean.dupont", "S3cretPass", "abcdef123456", "eyJhbGciOi", "tok_ABCDEF", "user:pw").forEach {
            assertFalse(it in cleaned, "« $it » visible :\n$cleaned")
        }
        assertTrue("action=get_live_streams" in cleaned && "language=fr-FR" in cleaned && "/1234.ts" in cleaned)
    }

    @Test
    fun issueLinkFitsAndKeepsTheError() {
        val report = "MonCloudi 2.6.0\nErreur :\njava.lang.IllegalStateException: boom\n\nFin du journal :\n" +
            (1..400).joinToString("\n") { "[10:00:00] ligne de journal numéro $it avec un peu de texte" }
        val url = CrashReport.issueUrl("Plantage : boom", report)
        assertTrue(url.length <= 7_500)
        val body = URLDecoder.decode(url.substringAfter("&body="), Charsets.UTF_8)
        assertTrue("IllegalStateException: boom" in body && "numéro 400" in body && "numéro 1 " !in body)
    }

    @Test
    fun appVersionMatchesGradleVersion() {
        val gradle = File("build.gradle.kts").readText()
        val expected = Regex("""^version\s*=\s*"([^"]+)"""", RegexOption.MULTILINE)
            .find(gradle)?.groupValues?.get(1)
        assertNotNull(expected, "version absent de build.gradle.kts")
        assertEquals(expected, APP_VERSION, "APP_VERSION doit toujours correspondre à build.gradle.kts")
        assertFalse(Updates.isNewer(expected, APP_VERSION))
    }

    @Test
    fun parseNotesExtractsChangelogAndDropsDownloadBoilerplate() {
        val oldReleaseBody = """
            **Windows :** téléchargez `MonCloudi-3.4.2-setup.exe` et lancez-le.
            Version sans installation : `MonCloudi-3.4.2-portable.zip`.

            **Linux :** `MonCloudi-3.4.2-amd64.deb` (`sudo apt install ./MonCloudi-*.deb`).
            Installez aussi mpv : `sudo apt install mpv`.
        """.trimIndent()
        assertTrue(Updates.parseNotes(oldReleaseBody).isEmpty(), "La notice d'installation ne doit pas polluer la popup")

        val richReleaseBody = """
            ### Nouveautés

            - **Mise à jour automatique** corrigée (`APP_VERSION` synchronisé avec Gradle)
            - Fenêtre de mise à jour modernisée avec [notes propres](https://github.com/Nikola17/MonCloudi)

            ---

            ### Téléchargement manuel

            **Windows :** téléchargez `MonCloudi-3.4.3-setup.exe` et lancez-le.
        """.trimIndent()
        val parsed = Updates.parseNotes(richReleaseBody)
        assertEquals(2, parsed.size)
        assertEquals(
            Updates.NoteItem.Bullet("**Mise à jour automatique** corrigée (`APP_VERSION` synchronisé avec Gradle)"),
            parsed[0],
        )
        assertEquals(
            Updates.NoteItem.Bullet("Fenêtre de mise à jour modernisée avec notes propres"),
            parsed[1],
        )

        val formatted = formatInlineMarkdown("**Mise à jour** via `setup.exe`")
        assertEquals("Mise à jour via  setup.exe ", formatted.text)
        assertFalse("**" in formatted.text)
        assertFalse("`" in formatted.text)
        assertEquals("76,8 Mo", Updates.formatSize(76_800_000L))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun updateDialogRendersCleanlyWithoutRawMarkdown() = runComposeUiTest {
        val release = Updates.Release(
            version = "9.9.0",
            url = "https://github.com/Nikola17/MonCloudi/releases/tag/v9.9.0",
            notes = """
                ### Nouveautés
                - **Mise à jour automatique** fiabilisée
                ---
                **Linux :** `sudo apt install mpv`
            """.trimIndent(),
            installer = Updates.Asset("MonCloudi-9.9.0-setup.exe", "https://example.invalid/setup.exe", 76_400_000L),
            checksums = Updates.Asset("SHA256SUMS.txt", "https://example.invalid/SHA256SUMS.txt", 128L),
        )
        setContent {
            CloudStreamTheme {
                UpdateDialog(release = release, onDismiss = {})
            }
        }
        onNodeWithText("MonCloudi 9.9.0 est disponible").assertIsDisplayed()
        onNodeWithText("v$APP_VERSION").assertIsDisplayed()
        onNodeWithText("v9.9.0").assertIsDisplayed()
        onNodeWithText("NOUVEAUTÉS").assertIsDisplayed()
        onNodeWithText("Mise à jour automatique fiabilisée").assertIsDisplayed()
        onNodeWithText("Installer maintenant").assertIsDisplayed()
        onNodeWithText("Plus tard").assertIsDisplayed()
    }
}
