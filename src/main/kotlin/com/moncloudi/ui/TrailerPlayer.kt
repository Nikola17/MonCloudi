package com.moncloudi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.moncloudi.core.Logger
import com.moncloudi.core.PlayerKind
import com.moncloudi.player.ExternalPlayer
import com.moncloudi.player.MpvIpc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.DataInputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs
import kotlin.math.max

/** Decode profile matched to the stream's resolution and native cinema/video frame rate. */
internal data class TrailerDecodeProfile(val width: Int, val height: Int, val fps: Int)

internal fun targetFpsFor(sourceFps: Double): Int = when {
    sourceFps <= 24.5 -> 24
    sourceFps <= 26.0 -> 25
    else -> 30
}

/**
 * Picks a sharp, smooth decode profile:
 * - 1080p & 720p decode to crisp 1280x720 (supersampled from high-bitrate 1080p, native 1:1 for 720p)
 *   at the trailer's real native cadence (24 / 25 / 30 fps — zero 3:2 pulldown judder).
 * - 480p and 360p decode natively for minimal bandwidth and instant startup.
 */
internal fun decodeProfileFor(sourceHeight: Int, sourceFps: Double = 24.0): TrailerDecodeProfile {
    val fps = targetFpsFor(sourceFps)
    return when {
        sourceHeight >= 640 -> TrailerDecodeProfile(1280, 720, fps)
        sourceHeight >= 420 -> TrailerDecodeProfile(854, 480, fps)
        else -> TrailerDecodeProfile(640, 360, fps)
    }
}

/** Real-time audio master clock sampled from mpv's IPC so video frames glide into exact lip-sync. */
private data class AudioClock(val posSec: Double, val measuredNanos: Long, val active: Boolean) {
    fun estimateSec(nowNanos: Long = System.nanoTime()): Double =
        posSec + ((nowNanos - measuredNanos).coerceAtLeast(0L) / 1_000_000_000.0)
}

private class DecodedFrame(val frameIndex: Long, val bytes: ByteArray)

private const val QUEUE_CAPACITY = 14
private const val PREBUFFER_FRAMES = 4

private fun destroyProcessAsync(process: Process?) {
    if (process == null) return
    CompletableFuture.runAsync {
        runCatching {
            process.destroy()
            if (!process.waitFor(300, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
        }
    }
}

/**
 * Plays an HD trailer smoothly behind Compose UI overlays:
 * - Decoupled producer/consumer ring buffer (14 pre-decoded frames in recycled ByteArrays) so HTTP
 *   chunk bursts never stall the screen.
 * - VSync-locked Compose frame presentation (`withFrameNanos`) at the trailer's native fps (24/25/30)
 *   with hardware bilinear filtering (`FilterQuality.Low`).
 * - Gentle PLL audio synchronization (zero bursts, zero frame-drop slideshows).
 * - 100% crash-safe Skia Bitmap lifecycle: pixels are ONLY installed on the Main thread and bitmaps
 *   are never prematurely closed while Skiko may still draw them (freed safely by Skiko's Cleaner).
 */
@Composable
fun SilentVideo(
    url: String,
    modifier: Modifier = Modifier,
    audioUrl: String? = null,
    sound: Boolean = false,
    sourceHeight: Int = 720,
    sourceFps: Double = 24.0,
    paused: Boolean = false,
    replayKey: Int = 0,
    alphaProvider: () -> Float = { 1f },
    onFirstFrame: () -> Unit = {},
    onProgress: (Double) -> Unit = {},
    onStallFallback: () -> Unit = {},
    onSmoothPlayback: () -> Unit = {},
    onEnded: () -> Unit = {},
) {
    val profile = remember(sourceHeight, sourceFps) { decodeProfileFor(sourceHeight, sourceFps) }
    val streamKey = "$url#$replayKey#${profile.width}x${profile.height}@${profile.fps}"

    // Three Skia bitmaps per decode profile: strictly mutated & drawn on the Main thread.
    // Never closed manually in DisposableEffect (prevents Skiko native use-after-free segfaults
    // during rapid quality switches; Skiko's Managed Cleaner reclaims them safely after draw).
    val info = remember(profile) { ImageInfo(profile.width, profile.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE) }
    val bitmaps = remember(profile) { List(3) { Bitmap().apply { allocPixels(info) } } }
    val images: List<ImageBitmap> = remember(profile) { bitmaps.map { it.asComposeImageBitmap() } }
    var shown by remember(streamKey) { mutableIntStateOf(-1) }

    val firstFrameCb by rememberUpdatedState(onFirstFrame)
    val progressCb by rememberUpdatedState(onProgress)
    val stallCb by rememberUpdatedState(onStallFallback)
    val smoothCb by rememberUpdatedState(onSmoothPlayback)
    val endedCb by rememberUpdatedState(onEnded)
    val pausedState by rememberUpdatedState(paused)
    val soundState by rememberUpdatedState(sound)

    val disposed = remember(streamKey) { AtomicBoolean(false) }
    val displayedFrames = remember(streamKey) { AtomicLong(0) }
    val firstFrameRendered = remember(streamKey) { AtomicBoolean(false) }
    val audioClock = remember(streamKey) { AtomicReference<AudioClock?>(null) }
    val process = remember(streamKey) { AtomicReference<Process?>(null) }
    val audio = remember(streamKey) { AtomicReference<Pair<Process, String>?>(null) }

    DisposableEffect(streamKey) {
        onDispose {
            disposed.set(true)
            shown = -1
            destroyProcessAsync(process.getAndSet(null))
            destroyProcessAsync(audio.getAndSet(null)?.first)
            audioClock.set(null)
        }
    }

    // Pause/resume synchronization with the audio process.
    LaunchedEffect(streamKey, paused) {
        val running = audio.get()?.takeIf { it.first.isAlive } ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            MpvIpc.send(running.second, listOf("set_property", "pause", paused))
            if (paused) audioClock.set(null)
        }
    }

    // Sound controller: pre-buffers audio alongside Frame #1 when sound is on, or syncs cleanly on unmute,
    // then continuously feeds the smooth PLL clock from mpv's audio time-pos.
    LaunchedEffect(streamKey, audioUrl, sound) {
        if (audioUrl == null || disposed.get()) return@LaunchedEffect
        val running = audio.get()?.takeIf { it.first.isAlive }
        if (running != null) {
            withContext(Dispatchers.IO) {
                MpvIpc.send(running.second, listOf("set_property", "mute", !sound))
                if (sound && !pausedState) {
                    val vPos = displayedFrames.get().toDouble() / profile.fps
                    MpvIpc.send(running.second, listOf("seek", vPos, "absolute+exact"), listOf("set_property", "pause", false))
                } else if (!sound) {
                    audioClock.set(null)
                }
            }
            if (sound) monitorAudioClock(running.first, running.second, audioClock, disposed) { pausedState }
            return@LaunchedEffect
        }
        if (!sound) return@LaunchedEffect

        val customMpv = com.moncloudi.core.Store.settings.takeIf { it.player == PlayerKind.MPV }?.playerPath
        val mpv = ExternalPlayer.findPlayer(PlayerKind.MPV, customMpv) ?: return@LaunchedEffect
        try {
            val started = withContext(Dispatchers.IO) {
                startAudioSynced(
                    mpv = mpv.path,
                    url = audioUrl,
                    holder = audio,
                    disposed = disposed,
                    videoStarted = { firstFrameRendered.get() },
                    videoTime = { displayedFrames.get().toDouble() / profile.fps },
                    isPaused = { pausedState },
                )
            }
            if (started != null && !disposed.get()) {
                monitorAudioClock(started.first, started.second, audioClock, disposed) { pausedState }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            destroyProcessAsync(audio.getAndSet(null)?.first)
            audioClock.set(null)
            throw e
        }
    }

    // Decoupled producer (IO mpv reader -> ring buffer) + VSync consumer (Compose Main thread).
    LaunchedEffect(streamKey) {
        val customMpv = com.moncloudi.core.Store.settings.takeIf { it.player == PlayerKind.MPV }?.playerPath
        val mpv = ExternalPlayer.findPlayer(PlayerKind.MPV, customMpv)
        if (mpv == null) {
            if (!disposed.get()) endedCb()
            return@LaunchedEffect
        }

        val frameBytes = profile.width * profile.height * 4
        val rowBytes = profile.width * 4
        val freeBuffers = ArrayBlockingQueue<ByteArray>(QUEUE_CAPACITY)
        val readyFrames = ArrayBlockingQueue<DecodedFrame>(QUEUE_CAPACITY)
        val producerDone = AtomicBoolean(false)

        val producerJob = launch(Dispatchers.IO) {
            var mpvProcess: Process? = null
            try {
                val started = ProcessBuilder(
                    mpv.path,
                    "--no-config",
                    "--terminal=no",
                    "--no-audio",
                    "--demuxer-thread=yes",
                    "--cache=yes",
                    "--demuxer-max-bytes=32MiB",
                    "--demuxer-readahead-secs=15",
                    "--vd-lavc-threads=4",
                    "--vd-lavc-fast",
                    "--o=-",
                    "--of=rawvideo",
                    "--ovc=rawvideo",
                    "--vf=scale=w=${profile.width}:h=${profile.height}:flags=bilinear:force_original_aspect_ratio=increase,crop=${profile.width}:${profile.height},fps=${profile.fps},format=bgra",
                    "--",
                    url,
                ).redirectError(ProcessBuilder.Redirect.DISCARD).start()

                if (disposed.get() || !isActive) {
                    destroyProcessAsync(started)
                    return@launch
                }
                mpvProcess = started
                process.set(started)

                val input = DataInputStream(started.inputStream.buffered(minOf(frameBytes, 512 * 1024)))
                var allocated = 0
                var produced = 0L

                while (isActive && !disposed.get()) {
                    var buf = freeBuffers.poll()
                    if (buf == null && allocated < QUEUE_CAPACITY) {
                        buf = ByteArray(frameBytes)
                        allocated++
                    }
                    while (buf == null && isActive && !disposed.get()) {
                        buf = freeBuffers.poll(80, TimeUnit.MILLISECONDS)
                    }
                    if (buf == null || disposed.get() || !isActive) break

                    input.readFully(buf)
                    produced++

                    val decoded = DecodedFrame(produced, buf)
                    while (isActive && !disposed.get() && !readyFrames.offer(decoded, 80, TimeUnit.MILLISECONDS)) {
                        // Queue full (consumer is paused or pacing ahead); wait cooperatively.
                    }
                }
            } catch (_: java.io.IOException) {
                // Normal EOF or process stopped.
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (!disposed.get()) Logger.error("Bande-annonce", t)
            } finally {
                producerDone.set(true)
                destroyProcessAsync(mpvProcess)
                process.compareAndSet(mpvProcess, null)
            }
        }

        var fellBack = false
        try {
            // Wait for a small pre-buffer (4 frames ≈ 160 ms) so playback starts rock-solid without stutter.
            val startWaitMs = System.currentTimeMillis()
            while (isActive && !disposed.get()) {
                val buffered = readyFrames.size
                if (buffered >= PREBUFFER_FRAMES || (producerDone.get() && buffered > 0)) break
                if (producerDone.get() && buffered == 0) break
                if (sourceHeight > 360 && System.currentTimeMillis() - startWaitMs > 7_500L) {
                    fellBack = true
                    break
                }
                delay(20)
            }

            if (fellBack) {
                if (!disposed.get() && isActive) stallCb()
                return@LaunchedEffect
            }
            if (disposed.get() || (producerDone.get() && readyFrames.isEmpty())) {
                if (!disposed.get() && isActive) endedCb()
                return@LaunchedEffect
            }

            // VSync-locked presentation loop on the Compose Main thread.
            var bitmapIndex = -1
            var playOriginNanos = 0L
            var pauseStartNanos = 0L
            var lastVsyncNanos = 0L
            var lastProgressMs = 0L
            var lastReseekMs = 0L
            var underrunStartMs = 0L
            var stallCount = 0
            var smoothNotified = false

            while (isActive && !disposed.get()) {
                var stopLoop = false
                withFrameNanos { frameNanos ->
                    if (disposed.get()) {
                        stopLoop = true
                        return@withFrameNanos
                    }
                    val prevVsync = lastVsyncNanos
                    lastVsyncNanos = frameNanos
                    val deltaNanos = if (prevVsync > 0L) (frameNanos - prevVsync).coerceIn(0L, 100_000_000L) else 0L

                    if (pausedState) {
                        if (pauseStartNanos == 0L) pauseStartNanos = frameNanos
                        return@withFrameNanos
                    }
                    if (pauseStartNanos != 0L) {
                        if (playOriginNanos != 0L) playOriginNanos += (frameNanos - pauseStartNanos)
                        pauseStartNanos = 0L
                    }

                    val nowMs = System.currentTimeMillis()

                    // Frame #1: anchor clock cleanly to this VSync.
                    if (playOriginNanos == 0L) {
                        val first = readyFrames.poll() ?: return@withFrameNanos
                        playOriginNanos = frameNanos
                        val target = 0
                        if (!bitmaps[target].isClosed) {
                            bitmaps[target].installPixels(info, first.bytes, rowBytes)
                            bitmaps[target].notifyPixelsChanged()
                        }
                        freeBuffers.offer(first.bytes)
                        bitmapIndex = target
                        displayedFrames.set(first.frameIndex)
                        firstFrameRendered.set(true)
                        shown = target
                        lastProgressMs = nowMs
                        firstFrameCb()
                        progressCb(first.frameIndex.toDouble() / profile.fps)
                        return@withFrameNanos
                    }

                    // Gentle Audio PLL: keeps lip-sync locked within ±45 ms without ever bursting or dropping 66% of frames.
                    val clock = audioClock.get()?.takeIf { it.active && soundState && !pausedState }
                    if (clock != null) {
                        val videoClockSec = (frameNanos - playOriginNanos) / 1_000_000_000.0
                        val liveAudioSec = clock.estimateSec(System.nanoTime())
                        val errorSec = videoClockSec - liveAudioSec
                        when {
                            abs(errorSec) <= 0.045 -> Unit // Within imperceptible lip-sync lock: pure VSync cadence.
                            abs(errorSec) <= 0.65 -> {
                                // Smooth 12% PLL nudge per VSync: converges in ~0.25s with zero visual stutter.
                                playOriginNanos += (errorSec * 0.12 * 1_000_000_000.0).toLong()
                            }
                            nowMs - lastReseekMs > 4_000L -> {
                                // Large offset after a stall: re-align audio cleanly once.
                                lastReseekMs = nowMs
                                val curSec = displayedFrames.get().toDouble() / profile.fps
                                audio.get()?.takeIf { it.first.isAlive }?.let { (_, ipc) ->
                                    CompletableFuture.runAsync {
                                        MpvIpc.send(ipc, listOf("seek", curSec, "absolute+exact"))
                                    }
                                }
                                audioClock.set(AudioClock(curSec, System.nanoTime(), true))
                                playOriginNanos = frameNanos - (curSec * 1_000_000_000.0).toLong()
                            }
                        }
                    }

                    val elapsedSec = ((frameNanos - playOriginNanos).coerceAtLeast(0L)) / 1_000_000_000.0
                    val wantedFrame = (elapsedSec * profile.fps).toLong() + 1L

                    // Drain any due frames; recycle intermediate skipped frames without touching Skia.
                    var toShow: DecodedFrame? = null
                    while (true) {
                        val next = readyFrames.peek() ?: break
                        if (next.frameIndex > wantedFrame) break
                        val popped = readyFrames.poll() ?: break
                        toShow?.let { freeBuffers.offer(it.bytes) }
                        toShow = popped
                    }

                    if (toShow != null) {
                        underrunStartMs = 0L
                        val target = (bitmapIndex + 1) % bitmaps.size
                        if (!bitmaps[target].isClosed) {
                            bitmaps[target].installPixels(info, toShow.bytes, rowBytes)
                            bitmaps[target].notifyPixelsChanged()
                        }
                        freeBuffers.offer(toShow.bytes)
                        bitmapIndex = target
                        displayedFrames.set(toShow.frameIndex)
                        shown = target

                        val videoSec = toShow.frameIndex.toDouble() / profile.fps
                        if (nowMs - lastProgressMs >= 400L) {
                            lastProgressMs = nowMs
                            progressCb(videoSec)
                        }
                        if (!smoothNotified && videoSec >= 10.0 && stallCount == 0) {
                            smoothNotified = true
                            smoothCb()
                        }
                    } else if (readyFrames.isEmpty()) {
                        if (producerDone.get()) {
                            stopLoop = true
                        } else {
                            // Genuine buffer underrun: hold clock steady so resumption never fast-forwards.
                            playOriginNanos += deltaNanos
                            if (underrunStartMs == 0L) {
                                underrunStartMs = nowMs
                            } else if (sourceHeight > 360 && nowMs - underrunStartMs > 2_200L) {
                                underrunStartMs = nowMs
                                stallCount++
                                if (stallCount >= 2) {
                                    fellBack = true
                                    stopLoop = true
                                }
                            }
                        }
                    }
                }
                if (stopLoop) break
            }
        } finally {
            producerJob.cancel()
            destroyProcessAsync(process.getAndSet(null))
            destroyProcessAsync(audio.getAndSet(null)?.first)
            audioClock.set(null)
            readyFrames.clear()
            freeBuffers.clear()
        }

        if (!disposed.get() && isActive) {
            if (fellBack) stallCb() else endedCb()
        }
    }

    Canvas(modifier) {
        val current = shown
        if (current !in images.indices) return@Canvas
        val a = alphaProvider().coerceIn(0f, 1f)
        if (a <= 0.005f) return@Canvas
        val dstW = size.width.toInt()
        val dstH = size.height.toInt()
        if (dstW <= 0 || dstH <= 0) return@Canvas
        // Hardware bilinear filtering (FilterQuality.Low) on 1280x720 HD gives crisp, silky-smooth 60+ fps compositing.
        val scale = max(size.width / profile.width, size.height / profile.height)
        val srcW = (size.width / scale).toInt().coerceIn(1, profile.width)
        val srcH = (size.height / scale).toInt().coerceIn(1, profile.height)
        drawImage(
            image = images[current],
            srcOffset = IntOffset((profile.width - srcW) / 2, (profile.height - srcH) / 2),
            srcSize = IntSize(srcW, srcH),
            dstSize = IntSize(dstW, dstH),
            alpha = a,
            filterQuality = FilterQuality.Low,
        )
    }
}

/** Hybrid sleep + short parkNanos avoids Windows 15.6 ms timer jitter during mid-trailer unmute alignment. */
private suspend fun sleepPreciseNanos(nanos: Long) {
    if (nanos <= 0L) return
    val deadline = System.nanoTime() + nanos
    val coarseMs = (nanos - 18_000_000L) / 1_000_000L
    if (coarseMs > 0L) delay(coarseMs)
    while (true) {
        val rem = deadline - System.nanoTime()
        if (rem <= 0L) break
        LockSupport.parkNanos(rem.coerceAtMost(2_000_000L))
    }
}

/**
 * Starts the audio mpv process tightly aligned to video:
 * - If video hasn't rendered Frame #1 yet: pre-buffers audio at 0.00 paused and releases it on Frame #1.
 * - If unmuted mid-trailer: starts slightly ahead, waits until video reaches that timestamp, then releases.
 */
private suspend fun startAudioSynced(
    mpv: String,
    url: String,
    holder: AtomicReference<Pair<Process, String>?>,
    disposed: AtomicBoolean,
    videoStarted: () -> Boolean,
    videoTime: () -> Double,
    isPaused: () -> Boolean,
): Pair<Process, String>? {
    if (disposed.get()) return null
    val ipc = MpvIpc.newServerPath()
    val preStart = !videoStarted()
    var target = if (preStart) 0.0 else videoTime() + AUDIO_LEAD
    val proc = ProcessBuilder(
        mpv,
        "--no-config",
        "--terminal=no",
        "--no-video",
        "--force-window=no",
        "--pause",
        "--volume=80",
        "--cache=yes",
        "--demuxer-readahead-secs=15",
        "--audio-stream-silence=yes",
        "--input-ipc-server=$ipc",
        "--start=" + "%.2f".format(java.util.Locale.ROOT, target),
        "--",
        url,
    ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()

    if (disposed.get()) {
        destroyProcessAsync(proc)
        return null
    }
    val pair = proc to ipc
    val previous = holder.getAndSet(pair)
    if (previous != null) destroyProcessAsync(previous.first)

    // Wait for audio demuxer to buffer and finish initial seek.
    val readyDeadline = System.currentTimeMillis() + 12_000
    while (proc.isAlive && !disposed.get() && System.currentTimeMillis() < readyDeadline) {
        val values = MpvIpc.get(ipc, "time-pos", "seeking")
        if (values["time-pos"]?.isNumber == true && values["seeking"]?.asBoolean() == false) break
        delay(80)
    }
    if (!proc.isAlive || disposed.get()) return null

    if (preStart) {
        val waitFrameDeadline = System.currentTimeMillis() + 10_000
        while (proc.isAlive && !disposed.get() && !videoStarted() && System.currentTimeMillis() < waitFrameDeadline) delay(20)
        if (!proc.isAlive || disposed.get()) return null
        val cur = videoTime()
        if (cur > 0.15) MpvIpc.send(ipc, listOf("seek", cur, "absolute+exact"))
        if (!isPaused()) MpvIpc.send(ipc, listOf("set_property", "pause", false))
        return pair
    }

    // Mid-trailer unmute: seek tight and unpause on the exact frame crossing.
    repeat(2) { attempt ->
        if (disposed.get() || !proc.isAlive) return null
        val waitSec = target - videoTime()
        if (waitSec >= -0.05) {
            if (waitSec > 0.0) sleepPreciseNanos((waitSec * 1_000_000_000.0).toLong())
            if (!isPaused() && !disposed.get()) MpvIpc.send(ipc, listOf("set_property", "pause", false))
            return pair
        }
        if (attempt == 0) {
            target = videoTime() + AUDIO_LEAD
            MpvIpc.send(ipc, listOf("seek", target, "absolute+exact"))
            val seekEnd = System.currentTimeMillis() + 4_000
            while (proc.isAlive && !disposed.get() && System.currentTimeMillis() < seekEnd) {
                val vals = MpvIpc.get(ipc, "seeking")
                if (vals["seeking"]?.asBoolean() == false) break
                delay(60)
            }
        } else {
            MpvIpc.send(ipc, listOf("seek", videoTime(), "absolute+exact"))
            if (!isPaused() && !disposed.get()) MpvIpc.send(ipc, listOf("set_property", "pause", false))
        }
    }
    return pair
}

/** Continuously samples audio `time-pos` every 250 ms for the gentle PLL lock. */
private suspend fun monitorAudioClock(
    process: Process,
    ipc: String,
    clock: AtomicReference<AudioClock?>,
    disposed: AtomicBoolean,
    isPaused: () -> Boolean,
) {
    withContext(Dispatchers.IO) {
        while (process.isAlive && !disposed.get() && isActive) {
            if (isPaused()) {
                clock.set(null)
                delay(250)
                continue
            }
            val vals = MpvIpc.get(ipc, "time-pos", "pause", "seeking")
            val pos = vals["time-pos"]?.takeIf { it.isNumber }?.asDouble()
            val paused = vals["pause"]?.asBoolean() ?: false
            val seeking = vals["seeking"]?.asBoolean() ?: false
            if (pos != null && !paused && !seeking) {
                clock.set(AudioClock(pos, System.nanoTime(), true))
            } else {
                clock.set(null)
            }
            delay(250)
        }
        clock.set(null)
    }
}

/** Short margin when unmuting mid-trailer so audio loads before crossing the video frame. */
private const val AUDIO_LEAD = 1.0
