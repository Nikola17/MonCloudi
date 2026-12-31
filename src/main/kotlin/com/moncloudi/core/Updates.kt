package com.moncloudi.core

import com.lagradost.cloudstream3.app
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

object Updates {
    data class Asset(val name: String, val url: String, val size: Long)

    data class Release(
        val version: String,
        val url: String,
        val notes: String?,
        /** Installer for this computer's system, when the release has one. */
        val installer: Asset? = null,
        val checksums: Asset? = null,
        val isPrerelease: Boolean = false,
    )

    data class DownloadProgress(
        val fraction: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val verifying: Boolean = false,
    )

    sealed class NoteItem {
        data class Heading(val text: String) : NoteItem()
        data class Bullet(val text: String) : NoteItem()
        data class Paragraph(val text: String) : NoteItem()
    }

    data class CheckResult(
        val latestVersion: String,
        val update: Release?,
    )

    internal var api = "https://api.github.com/repos/Nikola17/MonCloudi/releases/latest"
    internal var releasesApi = "https://api.github.com/repos/Nikola17/MonCloudi/releases?per_page=10"
    internal var webLatestUrl = "https://github.com/Nikola17/MonCloudi/releases/latest"

    private val os = System.getProperty("os.name").lowercase()
    private val isWindows = "win" in os
    private val isMac = "mac" in os
    private val arch = System.getProperty("os.arch").lowercase()

    val supportsAutoRestart: Boolean get() = isWindows

    /** Latest MonCloudi release on GitHub, if newer than [current]. */
    suspend fun check(current: String, channel: String = Store.settings.updateChannel): Release? =
        checkStatus(current, channel).update

    /**
     * Checks GitHub for the latest release with explicit `User-Agent`, no-cache headers, HTTP status
     * verification, beta prerelease channel support, and automatic redirect fallback if rate-limited (HTTP 403).
     */
    suspend fun checkStatus(current: String, channel: String = Store.settings.updateChannel): CheckResult {
        val beta = channel.equals("beta", ignoreCase = true)
        val endpoint = if (beta) releasesApi else api
        val request = Request.Builder()
            .url(endpoint)
            .header("User-Agent", "MonCloudi")
            .header("Accept", "application/vnd.github+json")
            .header("Cache-Control", "no-cache")
            .build()
        val response = app.baseClient.newCall(request).execute()
        response.use { res ->
            if (res.code == 403 && endpoint.contains("api.github.com") && !beta) {
                return checkViaWebRedirect(current)
            }
            if (!res.isSuccessful) error("HTTP ${res.code}")
            val body = res.body.string()
            return parseReleaseFromJson(body, current, beta)
        }
    }

    /** Parses either a single GitHub release object (stable) or a releases array (beta channel). Pure (unit tested). */
    internal fun parseReleaseFromJson(body: String, current: String, beta: Boolean): CheckResult {
        val root = mapper.readTree(body)
        val node = if (root.isArray) {
            val candidates = root.filter { !it.path("draft").asBoolean(false) }
                .filter { beta || !it.path("prerelease").asBoolean(false) }
            candidates.maxWithOrNull { a, b ->
                compareVersions(
                    a.path("tag_name").asText().removePrefix("v").trim(),
                    b.path("tag_name").asText().removePrefix("v").trim(),
                )
            } ?: error("Aucune version publiée sur GitHub")
        } else {
            root
        }
        val tag = node.get("tag_name")?.asText()?.removePrefix("v")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: error("Réponse GitHub invalide")
        if (!isNewer(tag, current)) return CheckResult(tag, null)
        val assets = node.path("assets").map {
            Asset(it.path("name").asText(), it.path("browser_download_url").asText(), it.path("size").asLong())
        }
        val release = Release(
            version = tag,
            url = node.get("html_url")?.asText().orEmpty(),
            notes = node.get("body")?.asText(),
            installer = installerNames(tag).firstNotNullOfOrNull { name -> assets.firstOrNull { it.name == name } },
            checksums = assets.firstOrNull { it.name == "SHA256SUMS.txt" },
            isPrerelease = node.path("prerelease").asBoolean(false) || "-" in tag,
        )
        return CheckResult(tag, release)
    }

    /** Fallback when `api.github.com` is rate-limited: follows `/releases/latest` redirect to `/releases/tag/vX.Y.Z`. */
    private fun checkViaWebRedirect(current: String): CheckResult {
        val noRedirectClient = app.baseClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val req = Request.Builder().url(webLatestUrl).header("User-Agent", "MonCloudi").build()
        noRedirectClient.newCall(req).execute().use { res ->
            val location = res.header("Location") ?: error("Limite API GitHub atteinte (HTTP 403)")
            val tag = location.substringAfterLast("/tag/").removePrefix("v").substringBefore("?").trim()
            if (tag.isEmpty() || tag == location) error("Impossible de lire la dernière version")
            if (!isNewer(tag, current)) return CheckResult(tag, null)
            val installerName = installerNames(tag).firstOrNull()
            val dlBase = "https://github.com/Nikola17/MonCloudi/releases/download/v$tag"
            return CheckResult(
                tag,
                Release(
                    version = tag,
                    url = location,
                    notes = null,
                    installer = installerName?.let { Asset(it, "$dlBase/$it", 0L) },
                    checksums = Asset("SHA256SUMS.txt", "$dlBase/SHA256SUMS.txt", 0L),
                ),
            )
        }
    }

    /** Release files that install this version here, best first (names given by the build, see build.yml). */
    internal fun installerNames(version: String): List<String> = when {
        isWindows -> listOf(if ("aarch64" in arch || "arm64" in arch) "MonCloudi-$version-arm64-setup.exe" else "MonCloudi-$version-setup.exe")
        isMac -> listOf(if ("aarch64" in arch || "arm64" in arch) "MonCloudi-$version-macos-arm64.dmg" else "MonCloudi-$version-macos-x64.dmg")
        File("/usr/bin/dpkg").exists() -> listOf("MonCloudi-$version-amd64.deb")
        File("/usr/bin/rpm").exists() -> listOf("MonCloudi-$version-x86_64.rpm")
        else -> emptyList()
    }

    /**
     * Downloads the installer and checks it against the release's SHA256SUMS.txt: a file that does
     * not match is deleted and never run.
     */
    fun download(release: Release, onProgress: (Float) -> Unit = {}): File =
        downloadDetailed(release) { onProgress(it.fraction) }

    fun downloadDetailed(release: Release, onProgress: (DownloadProgress) -> Unit = {}): File {
        val installer = release.installer ?: error("Pas d'installateur pour ce système")
        val sums = release.checksums ?: error("Empreintes SHA-256 absentes de la version")
        val expected = fetch(sums.url).use { response ->
            response.body.string().lineSequence()
                .map { it.trim().split(Regex("\\s+"), limit = 2) }
                .firstOrNull { it.size == 2 && it[1].removePrefix("*") == installer.name }?.get(0)?.lowercase()
        } ?: error("Empreinte de ${installer.name} introuvable")
        val dir = File(AppDirs.cache, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, installer.name)
        val digest = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L
        var total = installer.size
        fetch(installer.url).use { response ->
            total = response.body.contentLength().takeIf { it > 0 } ?: installer.size
            response.body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        downloaded += n
                        val fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                        onProgress(DownloadProgress(fraction, downloaded, total))
                    }
                }
            }
        }
        onProgress(DownloadProgress(1f, downloaded, maxOf(total, downloaded), verifying = true))
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != expected) {
            file.delete()
            error("Fichier téléchargé corrompu (empreinte SHA-256 différente)")
        }
        return file
    }

    private fun fetch(url: String) = app.baseClient.newCall(Request.Builder().url(url).header("User-Agent", "MonCloudi").build())
        .execute().also { if (!it.isSuccessful) { it.close(); error("HTTP ${it.code}") } }

    /** Opens the installer (Windows setup, .dmg, or the system's package installer); the app then quits. */
    fun launch(installer: File) {
        val command = when {
            // Inno Setup: progress window only, closes any lingering app instance, logs install output, then restarts MonCloudi.
            isWindows -> listOf(
                installer.path,
                "/SILENT",
                "/SP-",
                "/NOCANCEL",
                "/CLOSEAPPLICATIONS",
                "/FORCECLOSEAPPLICATIONS",
                "/LOG=${File(AppDirs.logs, "update-install.log").path}",
                "/LANG=" + if (com.moncloudi.ui.I18n.language == "fr") "fr" else "en",
            )
            isMac -> listOf("open", installer.path)
            else -> listOf("xdg-open", installer.path)
        }
        ProcessBuilder(command).start()
        Logger.info("Installateur lancé : ${installer.name}")
    }

    private val mdLink = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val hrLine = Regex("""^[-*_]{3,}$""")
    private val boilerplateStarts = listOf(
        "**windows", "**linux", "**macos",
        "windows :", "linux :", "macos :",
        "les versions suivantes s'installent",
        "le moteur torrent et le lecteur",
        "les empreintes sha-256",
    )
    private val ignoredHeadings = setOf("nouveautés", "nouveautes", "changements", "changelog", "what's new", "release notes")

    /**
     * Extracts human-readable changelog items from a GitHub release body, discarding manual
     * platform download boilerplate (Windows/Linux/macOS install instructions and SHA-256 notes).
     */
    fun parseNotes(raw: String?): List<NoteItem> {
        if (raw.isNullOrBlank()) return emptyList()
        val items = mutableListOf<NoteItem>()
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (hrLine.matches(line)) break
            val lower = line.lowercase()
            if (boilerplateStarts.any { lower.startsWith(it) }) break
            if (line.startsWith("#")) {
                val heading = cleanLine(line.trimStart('#').trim())
                val hLower = heading.lowercase()
                if ("téléchargement" in hLower || "telechargement" in hLower || "installation" in hLower || "manual download" in hLower) break
                if (heading.isNotEmpty() && hLower !in ignoredHeadings && !hLower.startsWith("moncloudi ")) {
                    items += NoteItem.Heading(heading)
                }
                continue
            }
            if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")) {
                val bullet = cleanLine(line.drop(2).trim())
                if (bullet.isNotEmpty()) items += NoteItem.Bullet(bullet)
                continue
            }
            val paragraph = cleanLine(line)
            if (paragraph.isNotEmpty()) items += NoteItem.Paragraph(paragraph)
        }
        return items
    }

    private fun cleanLine(text: String): String =
        mdLink.replace(text, "$1").trim()

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes >= 1_000_000L -> "%.1f Mo".format(java.util.Locale.FRANCE, bytes / 1_000_000.0)
        else -> "${(bytes / 1_000L).coerceAtLeast(1)} Ko"
    }

    /** Semver comparison supporting optional prerelease suffixes (`5.0.0 > 5.0.0-beta.2 > 5.0.0-beta.1 > 4.6.7`). */
    fun compareVersions(candidate: String, current: String): Int {
        fun split(v: String): Pair<List<Int>, String?> {
            val clean = v.removePrefix("v").trim()
            val core = clean.substringBefore('-')
            val pre = clean.substringAfter('-', "").ifBlank { null }
            return core.split('.').map { it.toIntOrNull() ?: 0 } to pre
        }
        val (aCore, aPre) = split(candidate)
        val (bCore, bPre) = split(current)
        for (i in 0 until maxOf(aCore.size, bCore.size)) {
            val x = aCore.getOrElse(i) { 0 }
            val y = bCore.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        if (aPre == bPre) return 0
        if (aPre == null) return 1 // stable > prerelease of same version
        if (bPre == null) return -1
        val aParts = aPre.split('.', '-')
        val bParts = bPre.split('.', '-')
        for (i in 0 until maxOf(aParts.size, bParts.size)) {
            val x = aParts.getOrNull(i) ?: return -1
            val y = bParts.getOrNull(i) ?: return 1
            val xi = x.toIntOrNull()
            val yi = y.toIntOrNull()
            val cmp = if (xi != null && yi != null) xi.compareTo(yi) else x.compareTo(y, ignoreCase = true)
            if (cmp != 0) return cmp
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean = compareVersions(candidate, current) > 0
}
