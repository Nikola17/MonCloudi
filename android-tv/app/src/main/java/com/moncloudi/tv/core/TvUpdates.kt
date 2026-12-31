package com.moncloudi.tv.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.app
import com.moncloudi.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class TvAppUpdate(
    val version: String,
    val releaseUrl: String,
    val apkUrl: String?,
    val apkName: String?,
    val notes: String,
    val sha256: String? = null,
    val isPrerelease: Boolean = false,
)

/**
 * In-app GitHub Releases updater for Android TV (mirrors Desktop Updates.kt):
 * supports both `"stable"` and `"beta"` (pre-release) update channels, verifies SHA-256 against
 * SHA256SUMS.txt when present, downloads the TV APK, and launches the package installer via FileProvider.
 */
object TvUpdates {
    private const val REPO = "Nikola17/MonCloudi"

    private data class SemVer(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preLabel: String?,
        val preNum: Int,
    ) : Comparable<SemVer> {
        override fun compareTo(other: SemVer): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            if (patch != other.patch) return patch.compareTo(other.patch)
            // Stable release (preLabel == null) is strictly newer than a prerelease of the same version
            if (preLabel == null && other.preLabel == null) return 0
            if (preLabel == null) return 1
            if (other.preLabel == null) return -1
            val cmp = preLabel.compareTo(other.preLabel, ignoreCase = true)
            return if (cmp != 0) cmp else preNum.compareTo(other.preNum)
        }
    }

    private fun parseSemVer(raw: String): SemVer {
        val clean = raw.trim().removePrefix("v").removePrefix("V")
        val core = clean.substringBefore('-')
        val pre = clean.substringAfter('-', "").takeIf { it.isNotBlank() }
        val parts = core.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val preLabel = pre?.takeWhile { !it.isDigit() }?.trimEnd('.', '-', '_')?.ifBlank { pre }
        val preNum = pre?.let { Regex("(\\d+)").findAll(it).lastOrNull()?.groupValues?.get(1)?.toIntOrNull() } ?: 0
        return SemVer(
            major = parts.getOrElse(0) { 0 },
            minor = parts.getOrElse(1) { 0 },
            patch = parts.getOrElse(2) { 0 },
            preLabel = preLabel,
            preNum = preNum,
        )
    }

    internal fun isNewer(remote: String, current: String): Boolean {
        if (remote.isBlank()) return false
        return parseSemVer(remote) > parseSemVer(current)
    }

    internal fun parseReleaseNode(root: JsonNode): TvAppUpdate? {
        if (root.path("draft").asBoolean(false)) return null
        val tag = root.path("tag_name").asText().trim()
        val version = tag.removePrefix("v").removePrefix("V")
        if (version.isBlank()) return null
        val assets = root.path("assets")
        val apkAsset = assets.firstOrNull { it.path("name").asText().endsWith("-android-tv.apk") }
            ?: assets.firstOrNull { it.path("name").asText() == "MonCloudi-android-tv.apk" }
        val apkName = apkAsset?.path("name")?.asText()?.ifBlank { null }
        val prerelease = root.path("prerelease").asBoolean(false) || version.contains('-')
        return TvAppUpdate(
            version = version,
            releaseUrl = root.path("html_url").asText("https://github.com/$REPO/releases/latest"),
            apkUrl = apkAsset?.path("browser_download_url")?.asText()?.takeIf { it.startsWith("http") },
            apkName = apkName,
            notes = root.path("body").asText("").take(1500),
            sha256 = null,
            isPrerelease = prerelease,
        )
    }

    /**
     * Pure selection helper (unit tested) supporting both `"stable"` and `"beta"` update channels.
     * Accepts either a single release JSON object or a JSON array from `/releases?per_page=10`.
     */
    internal fun selectRelease(
        json: String,
        currentVersion: String,
        channel: String = "stable",
    ): Pair<TvAppUpdate, String?>? {
        val root = tvMapper.readTree(json)
        val allowBeta = channel.equals("beta", ignoreCase = true)
        val nodes: List<JsonNode> = if (root.isArray) root.toList() else listOf(root)
        val best = nodes.mapNotNull { node ->
            val upd = parseReleaseNode(node) ?: return@mapNotNull null
            if (!allowBeta && upd.isPrerelease) return@mapNotNull null
            if (!isNewer(upd.version, currentVersion)) return@mapNotNull null
            val sumsUrl = node.path("assets")
                .firstOrNull { it.path("name").asText() == "SHA256SUMS.txt" }
                ?.path("browser_download_url")?.asText()?.takeIf { it.startsWith("http") }
            Triple(parseSemVer(upd.version), upd, sumsUrl)
        }.maxByOrNull { it.first } ?: return null
        return best.second to best.third
    }

    suspend fun check(
        currentVersion: String = BuildConfig.APP_VERSION,
        channel: String = TvStore.settings.updateChannel,
    ): TvAppUpdate? = withContext(Dispatchers.IO) {
        val allowBeta = channel.equals("beta", ignoreCase = true)
        val endpoint = if (allowBeta) {
            "https://api.github.com/repos/$REPO/releases?per_page=10"
        } else {
            "https://api.github.com/repos/$REPO/releases/latest"
        }
        val json = app.get(
            endpoint,
            headers = mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "MonCloudiTV/$currentVersion"),
            timeout = 15,
        ).text

        val (selected, sumsUrl) = selectRelease(json, currentVersion, channel) ?: return@withContext null
        val sha256 = if (selected.apkName != null && sumsUrl != null) {
            runCatching {
                val text = app.get(sumsUrl, timeout = 15).text
                text.lineSequence()
                    .map { it.trim().split(Regex("\\s+")) }
                    .firstOrNull { it.size >= 2 && it.last().removePrefix("*") == selected.apkName }
                    ?.firstOrNull()
                    ?.lowercase()
            }.getOrNull()
        } else null

        selected.copy(sha256 = sha256)
    }

    suspend fun downloadAndInstall(
        context: Context,
        update: TvAppUpdate,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val urlStr = update.apkUrl ?: error("APK Android TV absent de cette version")
            val dir = File(TvStore.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(dir, "MonCloudi-${update.version}-android-tv.apk")
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "MonCloudiTV/${BuildConfig.APP_VERSION}")
            }
            val total = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                apkFile.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        readTotal += n
                        if (total > 0) onProgress((readTotal.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            conn.disconnect()
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!update.sha256.isNullOrBlank() && actualHash != update.sha256) {
                apkFile.delete()
                error("Empreinte SHA-256 invalide")
            }

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        }
    }
}
