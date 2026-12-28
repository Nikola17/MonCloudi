package com.moncloudi.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.lagradost.cloudstream3.app
import com.moncloudi.providers.JellyfinProvider
import com.moncloudi.providers.PlexProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/**
 * Timeline thumbnail preview (Trickplay / BIF) for Plex & Jellyfin streams:
 * - Plex: parses standard Roku/Plex `.bif` binary index files.
 * - Jellyfin: fetches & crops tiles from `Videos/{id}/Trickplay/{width}/{index}.jpg`.
 */
object Trickplay {

    interface Source {
        suspend fun thumbnailAt(seconds: Double): ImageBitmap?
    }

    /** Plex `.bif` binary index in memory (typically 1–4 MB, instantaneous seek preview). */
    class BifSource(private val bytes: ByteArray) : Source {
        internal data class Frame(val tsMs: Long, val offset: Int, val length: Int)
        private val frames: List<Frame> = parseBif(bytes)

        override suspend fun thumbnailAt(seconds: Double): ImageBitmap? = withContext(Dispatchers.IO) {
            if (frames.isEmpty()) return@withContext null
            val targetMs = (seconds * 1000.0).toLong().coerceAtLeast(0L)
            val idx = frames.binarySearch { it.tsMs.compareTo(targetMs) }
            val pos = if (idx >= 0) idx else (-idx - 2).coerceIn(0, frames.lastIndex)
            val f = frames[pos]
            if (f.offset < 0 || f.length <= 0 || f.offset + f.length > bytes.size) return@withContext null
            runCatching {
                org.jetbrains.skia.Image.makeFromEncoded(bytes.copyOfRange(f.offset, f.offset + f.length)).toComposeImageBitmap()
            }.getOrNull()
        }

        companion object {
            /** Parses standard BIF magic header (0x89 B I F \r \n 0x1a \n) + frame table. */
            internal fun parseBif(bytes: ByteArray): List<Frame> {
                if (bytes.size < 64) return emptyList()
                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                if (bytes[1] != 'B'.code.toByte() || bytes[2] != 'I'.code.toByte() || bytes[3] != 'F'.code.toByte()) return emptyList()
                val count = buf.getInt(12).coerceIn(0, 50_000)
                val multiplier = buf.getInt(16).let { if (it <= 0) 1000 else it }.toLong()
                val entries = ArrayList<Pair<Long, Int>>(count + 1)
                var pos = 64
                for (i in 0..count) {
                    if (pos + 8 > bytes.size) break
                    val ts = buf.getInt(pos).toLong() and 0xFFFFFFFFL
                    val offset = buf.getInt(pos + 4)
                    entries += (ts * multiplier) to offset
                    pos += 8
                }
                if (entries.size < 2) return emptyList()
                val result = ArrayList<Frame>(entries.size - 1)
                for (i in 0 until entries.size - 1) {
                    val (tsMs, off) = entries[i]
                    val nextOff = entries[i + 1].second
                    if (tsMs == 0xFFFFFFFFL * multiplier || nextOff <= off) break
                    result += Frame(tsMs, off, nextOff - off)
                }
                return result
            }
        }
    }

    /** Jellyfin Trickplay sprite sheet cropper with small LRU sheet cache. */
    class JellyfinSource(private val spec: JellyfinProvider.TrickplaySpec) : Source {
        private val sheets = object : LinkedHashMap<Int, java.awt.image.BufferedImage>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, java.awt.image.BufferedImage>?) = size > 8
        }

        override suspend fun thumbnailAt(seconds: Double): ImageBitmap? = withContext(Dispatchers.IO) {
            val frameIndex = ((seconds * 1000.0) / spec.intervalMs.coerceAtLeast(1000)).toInt().coerceAtLeast(0)
            val perSheet = (spec.tileWidth * spec.tileHeight).coerceAtLeast(1)
            val sheetIndex = frameIndex / perSheet
            val inSheet = frameIndex % perSheet
            val col = inSheet % spec.tileWidth
            val row = inSheet / spec.tileWidth
            val sheet = synchronized(sheets) { sheets[sheetIndex] } ?: run {
                val url = spec.tileUrlTemplate.replace("{index}", sheetIndex.toString())
                val fetched = runCatching {
                    val resp = app.get(url, timeout = 10)
                    if (resp.code !in 200..299) null else ImageIO.read(ByteArrayInputStream(resp.body.bytes()))
                }.getOrNull() ?: return@withContext null
                synchronized(sheets) { sheets[sheetIndex] = fetched }
                fetched
            }
            val cellW = (sheet.width / spec.tileWidth).coerceAtLeast(1)
            val cellH = (sheet.height / spec.tileHeight).coerceAtLeast(1)
            val x = (col * cellW).coerceIn(0, (sheet.width - cellW).coerceAtLeast(0))
            val y = (row * cellH).coerceIn(0, (sheet.height - cellH).coerceAtLeast(0))
            runCatching {
                val crop = sheet.getSubimage(x, y, cellW, cellH)
                val out = java.io.ByteArrayOutputStream()
                ImageIO.write(crop, "jpg", out)
                org.jetbrains.skia.Image.makeFromEncoded(out.toByteArray()).toComposeImageBitmap()
            }.getOrNull()
        }
    }

    /** Loads the trickplay source for a playback request (Plex BIF or Jellyfin Trickplay), or null. */
    suspend fun loadFor(request: PlayRequest): Source? = withContext(Dispatchers.IO) {
        if (request.isLive) return@withContext null
        val data = request.playable.data
        when (val api = request.api) {
            is PlexProvider -> {
                if (!data.startsWith("plex|")) return@withContext null
                val url = api.bifIndexUrl(data.removePrefix("plex|")) ?: return@withContext null
                val resp = runCatching { app.get(url, timeout = 12) }.getOrNull() ?: return@withContext null
                if (resp.code !in 200..299) return@withContext null
                val bytes = runCatching { resp.body.bytes() }.getOrNull() ?: return@withContext null
                if (BifSource.parseBif(bytes).isEmpty()) null else BifSource(bytes)
            }
            is JellyfinProvider -> {
                if (!data.startsWith("jf|")) return@withContext null
                val spec = api.trickplaySpec(data.removePrefix("jf|")) ?: return@withContext null
                JellyfinSource(spec)
            }
            else -> null
        }
    }
}
