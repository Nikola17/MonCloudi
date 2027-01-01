package com.moncloudi.tv.providers

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import com.moncloudi.tv.core.OfflineDownloadEntry
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ActiveDownloadState(
    val id: String,
    val title: String,
    val subtitle: String?,
    val posterUrl: String?,
    val progress: Float,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val paused: Boolean = false,
    val isRecording: Boolean = false,
    val status: String = "Téléchargement…",
)

class LiveRecordingHandle(
    val id: String,
    val file: File,
    val startedAtMs: Long,
    private val bytesCounter: AtomicLong,
    private val stopFlag: AtomicBoolean,
    private val job: Job,
    private val onFinalize: () -> Unit,
) {
    val elapsedSec: Long get() = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
    val bytesWritten: Long get() = bytesCounter.get()
    val isRunning: Boolean get() = !stopFlag.get() && job.isActive

    fun stop() {
        if (stopFlag.compareAndSet(false, true)) {
            job.cancel()
            onFinalize()
        }
    }
}

/**
 * Offline VOD Downloader (direct MP4/MKV/TS + HLS `.m3u8` segment stitching) & Live DVR Recorder.
 * Saves VOD files under `externalFilesDir("Downloads")` and live DVR files under `externalFilesDir("Recordings")`.
 */
object TvDownloadManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val activeDownloads = mutableStateMapOf<String, ActiveDownloadState>()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val pausedFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val cancelledFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val partFiles = ConcurrentHashMap<String, File>()

    private fun sanitizeFilename(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').take(60).ifBlank { "media" }

    fun downloadsDir(context: Context? = TvStore.appContext): File {
        val ext = context?.getExternalFilesDir("Downloads")
        return (ext ?: File(TvStore.cacheDir, "Downloads")).apply { mkdirs() }
    }

    fun recordingsDir(context: Context? = TvStore.appContext): File {
        val ext = context?.getExternalFilesDir("Recordings")
        return (ext ?: File(TvStore.cacheDir, "Recordings")).apply { mkdirs() }
    }

    /** Resolves HLS media segment URLs from an `.m3u8` playlist (or picks highest-bandwidth variant). */
    internal fun parseHlsSegments(m3u8Text: String, baseUrl: String): Pair<List<String>, String?> {
        val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList<String>() to null
        val lines = m3u8Text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        // Check if master playlist with variants
        var bestBandwidth = -1L
        var bestVariant: String? = null
        for (i in lines.indices) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val nextLine = lines.getOrNull(i + 1)?.takeIf { !it.startsWith("#") }
                if (nextLine != null && bw >= bestBandwidth) {
                    bestBandwidth = bw
                    bestVariant = runCatching { URL(base, nextLine).toString() }.getOrNull()
                }
            }
        }
        if (bestVariant != null) return emptyList<String>() to bestVariant

        val segments = lines.filterNot { it.startsWith("#") }.mapNotNull { seg ->
            runCatching { URL(base, seg).toString() }.getOrNull()
        }
        return segments to null
    }

    fun startVodDownload(
        context: Context? = TvStore.appContext,
        title: String,
        subtitle: String?,
        posterUrl: String?,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val id = UUID.randomUUID().toString().take(8)
        val isHls = url.contains(".m3u8", ignoreCase = true)
        val ext = when {
            isHls -> "ts"
            url.contains(".mkv", true) -> "mkv"
            url.contains(".webm", true) -> "webm"
            url.contains(".ts", true) -> "ts"
            else -> "mp4"
        }
        val safeName = sanitizeFilename(listOfNotNull(title, subtitle).joinToString("_"))
        val outFile = File(downloadsDir(context), "${safeName}_$id.$ext")
        val partFile = File(downloadsDir(context), "${safeName}_$id.$ext.part")
        val paused = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        pausedFlags[id] = paused
        cancelledFlags[id] = cancelled
        partFiles[id] = partFile

        activeDownloads[id] = ActiveDownloadState(
            id = id,
            title = title,
            subtitle = subtitle,
            posterUrl = posterUrl,
            progress = 0f,
            bytesDownloaded = 0L,
            totalBytes = 0L,
            paused = false,
            isRecording = false,
            status = "Démarrage…",
        )

        val job = scope.launch {
            try {
                if (isHls) {
                    downloadHls(id, url, headers, partFile, paused, cancelled)
                } else {
                    downloadDirect(id, url, headers, partFile, paused, cancelled)
                }
                currentCoroutineContext().ensureActive()
                if (cancelled.get()) throw CancellationException("Téléchargement annulé")
                if (outFile.exists()) outFile.delete()
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                val finalSize = outFile.length()
                if (cancelled.get() || finalSize <= 0L) {
                    runCatching { outFile.delete() }
                    throw CancellationException("Téléchargement annulé")
                }
                TvStore.upsertOfflineDownload(
                    OfflineDownloadEntry(
                        id = id,
                        title = title,
                        subtitle = subtitle,
                        posterUrl = posterUrl,
                        filePath = outFile.absolutePath,
                        sourceUrl = url,
                        isRecording = false,
                        createdAt = System.currentTimeMillis(),
                        sizeBytes = finalSize,
                        status = "COMPLETED",
                    ),
                )
                activeDownloads.remove(id)
            } catch (_: CancellationException) {
                runCatching { partFile.delete() }
                runCatching { outFile.delete() }
                activeDownloads.remove(id)
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                if (cancelled.get()) {
                    runCatching { outFile.delete() }
                    activeDownloads.remove(id)
                } else {
                    TvLogger.error("Download $title", t)
                    activeDownloads[id] = activeDownloads[id]?.copy(status = "Échec : ${t.message}") ?: return@launch
                }
            } finally {
                activeCalls.remove(id)
                jobs.remove(id)
                pausedFlags.remove(id)
                cancelledFlags.remove(id)
                partFiles.remove(id)
            }
        }
        jobs[id] = job
        return id
    }

    private suspend fun downloadDirect(
        id: String,
        url: String,
        headers: Map<String, String>,
        outFile: File,
        paused: AtomicBoolean,
        cancelled: AtomicBoolean,
    ) {
        if (cancelled.get()) throw CancellationException("Cancelled")
        val reqBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val call = client.newCall(reqBuilder.build())
        activeCalls[id] = call
        try {
            call.execute().use { resp ->
                if (cancelled.get()) throw CancellationException("Cancelled")
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body ?: error("Corps vide")
                val total = body.contentLength().coerceAtLeast(0L)
                var downloaded = 0L
                var lastUiAt = 0L
                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (cancelled.get()) throw CancellationException("Cancelled")
                            while (paused.get()) {
                                currentCoroutineContext().ensureActive()
                                if (cancelled.get()) throw CancellationException("Cancelled")
                                activeDownloads[id]?.let { cur ->
                                    activeDownloads[id] = cur.copy(paused = true, status = "En pause")
                                }
                                delay(200)
                            }
                            val n = input.read(buf)
                            if (cancelled.get()) throw CancellationException("Cancelled")
                            if (n < 0) break
                            if (n == 0) continue
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastUiAt >= 250) {
                                lastUiAt = now
                                val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                activeDownloads[id]?.let { cur ->
                                    activeDownloads[id] = cur.copy(
                                        progress = frac,
                                        bytesDownloaded = downloaded,
                                        totalBytes = total,
                                        paused = false,
                                        status = if (total > 0) "${(frac * 100).toInt()} %" else "${downloaded / (1024 * 1024)} Mo",
                                    )
                                }
                            }
                        }
                    }
                }
                if (cancelled.get()) throw CancellationException("Cancelled")
                if (total > 0L && downloaded < total) error("Téléchargement interrompu ($downloaded / $total octets)")
            }
        } finally {
            activeCalls.remove(id, call)
        }
    }

    private suspend fun downloadHls(
        id: String,
        playlistUrl: String,
        headers: Map<String, String>,
        outFile: File,
        paused: AtomicBoolean,
        cancelled: AtomicBoolean,
    ) {
        fun fetchText(u: String): String {
            if (cancelled.get()) throw CancellationException("Cancelled")
            val rb = Request.Builder().url(u)
            headers.forEach { (k, v) -> rb.header(k, v) }
            val call = client.newCall(rb.build())
            activeCalls[id] = call
            try {
                call.execute().use { r ->
                    if (cancelled.get()) throw CancellationException("Cancelled")
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    return r.body?.string().orEmpty()
                }
            } finally {
                activeCalls.remove(id, call)
            }
        }
        var currentUrl = playlistUrl
        var (segments, variant) = parseHlsSegments(fetchText(currentUrl), currentUrl)
        if (variant != null) {
            currentUrl = variant
            segments = parseHlsSegments(fetchText(currentUrl), currentUrl).first
        }
        if (segments.isEmpty()) error("Playlist HLS vide")

        var totalBytes = 0L
        FileOutputStream(outFile).use { output ->
            for (idx in segments.indices) {
                currentCoroutineContext().ensureActive()
                if (cancelled.get()) throw CancellationException("Cancelled")
                while (paused.get()) {
                    currentCoroutineContext().ensureActive()
                    if (cancelled.get()) throw CancellationException("Cancelled")
                    activeDownloads[id]?.let { cur ->
                        activeDownloads[id] = cur.copy(paused = true, status = "En pause")
                    }
                    delay(200)
                }
                val segUrl = segments[idx]
                val rb = Request.Builder().url(segUrl)
                headers.forEach { (k, v) -> rb.header(k, v) }
                val call = client.newCall(rb.build())
                activeCalls[id] = call
                try {
                    call.execute().use { resp ->
                        if (cancelled.get()) throw CancellationException("Cancelled")
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (cancelled.get()) throw CancellationException("Cancelled")
                            if (bytes != null && bytes.isNotEmpty()) {
                                output.write(bytes)
                                totalBytes += bytes.size
                            }
                        }
                    }
                } finally {
                    activeCalls.remove(id, call)
                }
                val frac = ((idx + 1).toFloat() / segments.size.toFloat()).coerceIn(0f, 1f)
                activeDownloads[id]?.let { cur ->
                    activeDownloads[id] = cur.copy(
                        progress = frac,
                        bytesDownloaded = totalBytes,
                        totalBytes = 0L,
                        paused = false,
                        status = "HLS ${idx + 1}/${segments.size} (${(frac * 100).toInt()} %)",
                    )
                }
            }
        }
        if (cancelled.get()) throw CancellationException("Cancelled")
    }

    fun togglePause(id: String) {
        val flag = pausedFlags[id] ?: return
        val next = !flag.get()
        flag.set(next)
        activeDownloads[id] = activeDownloads[id]?.copy(paused = next, status = if (next) "En pause" else "Reprise…") ?: return
    }

    fun cancel(id: String) {
        cancelledFlags[id]?.set(true)
        activeCalls.remove(id)?.cancel()
        jobs.remove(id)?.cancel(CancellationException("Téléchargement annulé"))
        pausedFlags.remove(id)
        activeDownloads.remove(id)
        partFiles.remove(id)?.let { runCatching { it.delete() } }
    }

    fun deleteEntry(entry: OfflineDownloadEntry) {
        runCatching { File(entry.filePath).delete() }
        TvStore.removeOfflineDownload(entry.id)
    }

    /**
     * Starts a Live DVR recording streaming HTTP/TS (or HLS variant) directly into
     * `context.getExternalFilesDir("Recordings")`. Stopping persists an [OfflineDownloadEntry]
     * playable offline from the Downloads / DVR screen.
     */
    fun startLiveRecording(
        context: Context,
        channelTitle: String,
        programSubtitle: String?,
        posterUrl: String?,
        streamUrl: String,
        headers: Map<String, String> = emptyMap(),
    ): LiveRecordingHandle {
        val id = "rec_${UUID.randomUUID().toString().take(8)}"
        val startedAt = System.currentTimeMillis()
        val safeName = sanitizeFilename(channelTitle)
        val outFile = File(recordingsDir(context), "${safeName}_$startedAt.ts")
        val bytesCounter = AtomicLong(0L)
        val stopFlag = AtomicBoolean(false)

        val finalizeEntry: () -> Unit = {
            val size = outFile.length()
            val durSec = ((System.currentTimeMillis() - startedAt) / 1000.0).coerceAtLeast(1.0)
            if (size > 4096L) {
                TvStore.upsertOfflineDownload(
                    OfflineDownloadEntry(
                        id = id,
                        title = channelTitle,
                        subtitle = programSubtitle ?: "Enregistrement DVR",
                        posterUrl = posterUrl,
                        filePath = outFile.absolutePath,
                        sourceUrl = streamUrl,
                        isRecording = true,
                        createdAt = startedAt,
                        sizeBytes = size,
                        durationSec = durSec,
                        status = "COMPLETED",
                    ),
                )
            } else {
                runCatching { outFile.delete() }
            }
        }

        val job = scope.launch {
            try {
                // Prefer raw MPEG-TS stream when Xtream .m3u8 URL is used for seamless DVR capture
                val recordUrl = if (streamUrl.endsWith(".m3u8", true) && "/live/" in streamUrl) {
                    streamUrl.removeSuffix(".m3u8") + ".ts"
                } else streamUrl

                val rb = Request.Builder().url(recordUrl)
                headers.forEach { (k, v) -> rb.header(k, v) }
                if (!headers.containsKey("User-Agent")) {
                    rb.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) MonCloudiTV/5.0")
                }

                if (recordUrl.contains(".m3u8", true)) {
                    recordLiveHls(recordUrl, headers, outFile, bytesCounter, stopFlag)
                } else {
                    client.newCall(rb.build()).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val input = resp.body?.byteStream() ?: error("Flux vide")
                        FileOutputStream(outFile).use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (isActive && !stopFlag.get()) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                bytesCounter.addAndGet(n.toLong())
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Normal stop
            } catch (t: Throwable) {
                TvLogger.error("Live DVR recording $channelTitle", t)
            } finally {
                if (stopFlag.compareAndSet(false, true)) {
                    finalizeEntry()
                }
            }
        }

        return LiveRecordingHandle(
            id = id,
            file = outFile,
            startedAtMs = startedAt,
            bytesCounter = bytesCounter,
            stopFlag = stopFlag,
            job = job,
            onFinalize = finalizeEntry,
        )
    }

    private suspend fun recordLiveHls(
        playlistUrl: String,
        headers: Map<String, String>,
        outFile: File,
        bytesCounter: AtomicLong,
        stopFlag: AtomicBoolean,
    ) {
        val seen = LinkedHashSet<String>()
        var mediaUrl = playlistUrl
        FileOutputStream(outFile).use { out ->
            while (!stopFlag.get()) {
                val rb = Request.Builder().url(mediaUrl)
                headers.forEach { (k, v) -> rb.header(k, v) }
                val text = client.newCall(rb.build()).execute().use { r ->
                    if (!r.isSuccessful) "" else r.body?.string().orEmpty()
                }
                val (segs, variant) = parseHlsSegments(text, mediaUrl)
                if (variant != null) {
                    mediaUrl = variant
                    continue
                }
                for (seg in segs) {
                    if (stopFlag.get()) break
                    if (!seen.add(seg)) continue
                    if (seen.size > 400) seen.remove(seen.first())
                    val srb = Request.Builder().url(seg)
                    headers.forEach { (k, v) -> srb.header(k, v) }
                    runCatching {
                        client.newCall(srb.build()).execute().use { resp ->
                            val b = resp.body?.bytes()
                            if (resp.isSuccessful && b != null && b.isNotEmpty()) {
                                out.write(b)
                                bytesCounter.addAndGet(b.size.toLong())
                            }
                        }
                    }
                }
                delay(2_000)
            }
        }
    }
}
