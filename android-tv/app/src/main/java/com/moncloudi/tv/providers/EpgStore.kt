package com.moncloudi.tv.providers

import android.util.Xml
import com.lagradost.cloudstream3.app
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

/** One TV programme in the EPG grid (exact mirror of Desktop's `Programme`). */
data class TvProgramme(
    val title: String,
    val startMs: Long,
    val stopMs: Long,
    val description: String? = null,
    val category: String? = null,
) {
    fun activeAt(nowMs: Long): Boolean = nowMs in startMs until stopMs
    fun progressAt(nowMs: Long): Float =
        if (stopMs <= startMs) 0f else ((nowMs - startMs).toFloat() / (stopMs - startMs).toFloat()).coerceIn(0f, 1f)
}

/**
 * Streaming XMLTV parser + 6-hour disk cache for Android TV (mirrors Desktop `Epg.kt`).
 * Supports both plain XMLTV and `.xml.gz` feeds from M3U `url-tvg` or Xtream `xmltv.php`.
 */
object XmlTvParser {
    private val fmtWithTz = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    private val fmtNoTz = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

    internal fun parseTimeMs(raw: String?): Long? {
        val s = raw?.trim()?.takeIf { it.length >= 14 } ?: return null
        return runCatching {
            if (s.length >= 19 && (s[15] == '+' || s[15] == '-')) {
                ZonedDateTime.parse(s.take(20), fmtWithTz).toInstant().toEpochMilli()
            } else {
                ZonedDateTime.parse(s.take(14), fmtNoTz).toInstant().toEpochMilli()
            }
        }.getOrNull()
    }

    /**
     * Parses XMLTV keeping programmes within `[windowStartMs, windowEndMs]` so even 50 MB EPG files
     * stay tiny and fast in memory on Android TV boxes.
     */
    fun parse(
        input: InputStream,
        windowStartMs: Long = System.currentTimeMillis() - 6 * 3600_000L,
        windowEndMs: Long = System.currentTimeMillis() + 36 * 3600_000L,
    ): Map<String, List<TvProgramme>> {
        val result = HashMap<String, MutableList<TvProgramme>>()
        val parser: XmlPullParser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, "UTF-8")

        var inProgramme = false
        var channelId = ""
        var startMs = 0L
        var stopMs = 0L
        var title: String? = null
        var desc: String? = null
        var category: String? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "programme" -> {
                        val s = parseTimeMs(parser.getAttributeValue(null, "start"))
                        val e = parseTimeMs(parser.getAttributeValue(null, "stop"))
                        val ch = parser.getAttributeValue(null, "channel")?.trim().orEmpty()
                        if (s != null && e != null && e > s && ch.isNotEmpty() && e >= windowStartMs && s <= windowEndMs) {
                            inProgramme = true
                            channelId = ch.lowercase()
                            startMs = s
                            stopMs = e
                            title = null
                            desc = null
                            category = null
                        } else {
                            inProgramme = false
                        }
                    }
                    "title" -> if (inProgramme && title == null) title = runCatching { parser.nextText().trim() }.getOrNull()
                    "desc" -> if (inProgramme && desc == null) desc = runCatching { parser.nextText().trim().ifBlank { null } }.getOrNull()
                    "category" -> if (inProgramme && category == null) category = runCatching { parser.nextText().trim().ifBlank { null } }.getOrNull()
                }
                XmlPullParser.END_TAG -> if (parser.name == "programme" && inProgramme) {
                    val t = title?.takeIf { it.isNotBlank() }
                    if (t != null) {
                        result.getOrPut(channelId) { mutableListOf() } += TvProgramme(t, startMs, stopMs, desc, category)
                    }
                    inProgramme = false
                }
            }
            event = parser.next()
        }
        result.values.forEach { it.sortBy(TvProgramme::startMs) }
        return result
    }
}

class EpgStore(private val accountKey: String) {
    private val mutex = Mutex()
    @Volatile private var cached: Map<String, List<TvProgramme>>? = null
    @Volatile private var loadedAt: Long = 0L

    private fun diskFile(): File {
        val safe = accountKey.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(File(TvStore.cacheDir, "epg").apply { mkdirs() }, "epg-$safe.xml")
    }

    suspend fun ensure(url: String?, headers: Map<String, String> = emptyMap()): Map<String, List<TvProgramme>> {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - loadedAt < 3 * 3600_000L }?.let { return it }
        if (url.isNullOrBlank()) return emptyMap()
        return mutex.withLock {
            cached?.takeIf { System.currentTimeMillis() - loadedAt < 3 * 3600_000L }?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val file = diskFile()
                val fresh = file.isFile && file.length() > 100 && (System.currentTimeMillis() - file.lastModified() < 6 * 3600_000L)
                if (!fresh) {
                    runCatching {
                        val res = app.get(url, headers = headers, timeout = 35)
                        if (res.code in 200..299) {
                            val bytes = res.body.bytes()
                            val xmlBytes = if (url.endsWith(".gz", true) || (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())) {
                                GZIPInputStream(bytes.inputStream()).readBytes()
                            } else bytes
                            file.writeBytes(xmlBytes)
                        }
                    }.onFailure { TvLogger.error("Download EPG $url", it) }
                }
                if (!file.isFile || file.length() < 50) return@withContext emptyMap()
                val parsed = runCatching {
                    file.inputStream().buffered().use { XmlTvParser.parse(it) }
                }.onFailure { TvLogger.error("Parse EPG ${file.name}", it) }.getOrDefault(emptyMap())
                cached = parsed
                loadedAt = System.currentTimeMillis()
                TvLogger.info("EPG $accountKey : ${parsed.size} chaînes chargées")
                parsed
            }
        }
    }

    fun currentProgramme(channelKey: String?, nowMs: Long = System.currentTimeMillis()): TvProgramme? {
        val key = channelKey?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        return cached?.get(key)?.firstOrNull { it.activeAt(nowMs) }
    }
}
