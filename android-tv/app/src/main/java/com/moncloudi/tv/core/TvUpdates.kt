package com.moncloudi.tv.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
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
)

/**
 * In-app GitHub Releases updater for Android TV (mirrors Desktop Updates.kt):
 * checks latest release, verifies SHA-256 against SHA256SUMS.txt when present,
 * downloads the TV APK, and launches the Android TV package installer via FileProvider.
 */
object TvUpdates {
    private const val REPO = "Nikola17/MonCloudi"

    internal fun isNewer(remote: String, current: String): Boolean {
        val r = remote.removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val c = current.removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val len = maxOf(r.size, c.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    suspend fun check(currentVersion: String = BuildConfig.APP_VERSION): TvAppUpdate? = withContext(Dispatchers.IO) {
        val json = app.get(
            "https://api.github.com/repos/$REPO/releases/latest",
            headers = mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "MonCloudiTV/$currentVersion"),
            timeout = 15,
        ).text
        val root = tvMapper.readTree(json)
        val tag = root.path("tag_name").asText().trim()
        val version = tag.removePrefix("v")
        if (version.isBlank() || !isNewer(version, currentVersion)) return@withContext null

        val assets = root.path("assets")
        val apkAsset = assets.firstOrNull { it.path("name").asText().endsWith("-android-tv.apk") }
            ?: assets.firstOrNull { it.path("name").asText() == "MonCloudi-android-tv.apk" }
        val sumsAsset = assets.firstOrNull { it.path("name").asText() == "SHA256SUMS.txt" }
        val apkName = apkAsset?.path("name")?.asText()?.ifBlank { null }
        val sha256 = if (apkName != null && sumsAsset != null) {
            runCatching {
                val text = app.get(sumsAsset.path("browser_download_url").asText(), timeout = 15).text
                text.lineSequence()
                    .map { it.trim().split(Regex("\\s+")) }
                    .firstOrNull { it.size >= 2 && it.last().removePrefix("*") == apkName }
                    ?.firstOrNull()
                    ?.lowercase()
            }.getOrNull()
        } else null

        TvAppUpdate(
            version = version,
            releaseUrl = root.path("html_url").asText("https://github.com/$REPO/releases/latest"),
            apkUrl = apkAsset?.path("browser_download_url")?.asText()?.takeIf { it.startsWith("http") },
            apkName = apkName,
            notes = root.path("body").asText("").take(1500),
            sha256 = sha256,
        )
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
