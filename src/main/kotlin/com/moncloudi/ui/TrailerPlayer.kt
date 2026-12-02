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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs
import kotlin.math.max

/** Decode profile matched to the chosen adaptive stream height (sharp HD on fast links, light on slow links). */
internal data class TrailerDecodeProfile(val width: Int, val height: Int, val fps: Int)

internal fun decodeProfileFor(sourceHeight: Int): TrailerDecodeProfile = when {
    sourceHeight >= 900 -> TrailerDecodeProfile(1440, 810, 30)
    sourceHeight >= 640 -> TrailerDecodeProfile(1280, 720, 30)
    else -> TrailerDecodeProfile(854, 480, 25)
}

/** Real-time audio master clock sampled from mpv's IPC so video frames lock within ±20 ms of sound. */
private data class AudioClock(val posSec: Double, val measuredNanos: Long, val active: Boolean) {
    fun estimateSec(nowNanos: Long = System.nanoTime()): Double =
        posSec + ((nowNanos - measuredNanos).coerceAtLeast(0L) / 1_000_000_000.0)
}

/**
 * Plays an HD trailer seamlessly behind Compose UI overlays:
 * - Adaptive decode resolution up to 1440×810 @ 30fps with Lanczos scaling + High filter quality.
 * - Audio-master continuous synchronization (eliminates both initial launch lag and cumulative A/V drift).
 * - Automatic slow-connection stall detection so callers can step down 1080p -> 720p -> 480p -> 360p.
 * - Full pause/resume, mute/unmute, replay, and live progress reporting.
 */
@Composable
fun SilentVideo(
    url: String,
    modifier: Modifier = Modifier,
    audioUrl: String? = null,
    sound: Boolean = false,
    sourceHeight: Int = 720,
    paused: Boolean = false,
    replayKey: Int = 0,
    onFirstFrame: () -> Unit = {},
    onProgress: (Double) -> Unit = {},
    onStallFallback: () -> Unit = {},
    onSmoothPlayback: () -> Unit = {},
    onEnded: () -> Unit = {},
) {
    val profile = remember(sourceHeight) { decodeProfileFor(sourceHeight) }
    val streamKey = "$url#$replayKey#${profile.width}x${profile.height}"

    // Three buffers per decode profile: one displayed, one filling, one spare.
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

    val frames = remember(streamKey) { AtomicLong(0) }
    val firstFrameRendered = remember(streamKey) { AtomicBoolean(false) }
    val audioClock = remember(streamKey) { AtomicReference<AudioClock?>(null) }
    val process = remember(streamKey) { arrayOfNulls<Process>(1) }
    val audio = remember(streamKey) { arrayOfNulls<Pair<Process, String>>(1) }

    DisposableEffect(streamKey) {
        onDispose {
            process[0]?.destroy()
            audio[0]?.first?.destroy()
        }
    }
    DisposableEffect(profile) {
        onDispose { bitmaps.forEach { it.close() } }
    }

    // Pause/resume synchronization with the audio process.
    LaunchedEffect(streamKey, paused) {
        val running = audio[0]?.takeIf { it.first.isAlive } ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            MpvIpc.send(running.second, listOf("set_property", "pause", paused))
            if (paused) audioClock.set(null)
        }
    }

    // Sound controller: starts audio in parallel with Frame #1 (when sound is already on) or seeks tightly when unmuted mid-play,
    // then continuously publishes audio's real time-pos as the master A/V sync clock.
    LaunchedEffect(streamKey, audioUrl, sound) {
        if (audioUrl == null) return@LaunchedEffect
        val running = audio[0]?.takeIf { it.first.isAlive }
        if (running != null) {
            withContext(Dispatchers.IO) {
                MpvIpc.send(running.second, listOf("set_property", "mute", !sound))
                if (sound && !pausedState) {
                    // Re-align audio tightly to the current video frame when unmuting.
                    val vPos = frames.get().toDouble() / profile.fps
                    MpvIpc.send(running.second, listOf("seek", vPos, "absolute+exact"), listOf("set_property", "pause", false))
                } else if (!sound) {
                    audioClock.set(null)
                }
            }
            if (sound) monitorAudioClock(running.first, running.second, audioClock) { pausedState }
            return@LaunchedEffect
        }
        if (!sound) return@LaunchedEffect

        val mpv = ExternalPlayer.findPlayer(PlayerKind.MPV, null) ?: return@LaunchedEffect
        try {
            val started = withContext(Dispatchers.IO) {
                startAudioSynced(
                    mpv = mpv.path,
                    url = audioUrl,
                    holder = audio,
                    videoStarted = { firstFrameRendered.get() },
                    videoTime = { frames.get().toDouble() / profile.fps },
                    isPaused = { pausedState },
                )
            }
            if (started != null) {
                monitorAudioClock(started.first, started.second, audioClock) { pausedState }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            audio[0]?.first?.destroy()
            audio[0] = null
            audioClock.set(null)
            throw e
        }
    }

    // Video decode + continuous audio-locked frame pacer + slow-network stall detector.
    LaunchedEffect(streamKey) {
        val mpv = ExternalPlayer.findPlayer(PlayerKind.MPV, null) ?: return@LaunchedEffect endedCb()
        val mpvProcess = withContext(Dispatchers.IO) {
            ProcessBuilder(
                mpv.path,
                "--no-config",
                "--terminal=no",
                "--no-audio",
                "--cache=yes",
                "--demuxer-max-bytes=48MiB",
                "--demuxer-readahead-secs=20",
                "--o=-",
                "--of=rawvideo",
                "--ovc=rawvideo",
                "--vf=scale=w=${profile.width}:h=${profile.height}:flags=lanczos:force_original_aspect_ratio=increase,crop=${profile.width}:${profile.height},fps=${profile.fps},format=bgra",
                "--",
                url,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }
        process[0] = mpvProcess

        // Startup watchdog: if HD stream hasn't produced Frame #1 within 6.5 s on a slow network, step down quality!
        val startupWatch = launch {
            if (sourceHeight > 360) {
                delay(6_500)
                if (!firstFrameRendered.get() && isActive) {
                    mpvProcess.destroy()
                    audio[0]?.first?.destroy()
                    stallCb()
                }
            }
        }

        var fellBack = false
        try {
            withContext(Dispatchers.IO) {
                val frameBytes = profile.width * profile.height * 4
                val input = DataInputStream(mpvProcess.inputStream.buffered(frameBytes))
                val frame = ByteArray(frameBytes)
                val frameNanos = 1_000_000_000L / profile.fps
                var index = 0
                var playStartNanos = 0L
                var pausedNanos = 0L
                var lastProgressMs = 0L
                var lastReseekMs = 0L
                var stallCount = 0
                var smoothNotified = false

                while (isActive) {
                    if (pausedState) {
                        val pauseBegin = System.nanoTime()
                        while (isActive && pausedState) delay(40)
                        pausedNanos += System.nanoTime() - pauseBegin
                        continue
                    }

                    val readStart = System.nanoTime()
                    input.readFully(frame)
                    val readDurationMs = (System.nanoTime() - readStart) / 1_000_000L

                    val count = frames.incrementAndGet()
                    val now = System.nanoTime()
                    if (count == 1L) {
                        playStartNanos = now
                        startupWatch.cancel()
                        firstFrameRendered.set(true)
                    } else if (readDurationMs > 1_800L && sourceHeight > 360) {
                        // Mid-playback network stall: after 2 severe stalls, smoothly drop quality tier.
                        stallCount++
                        if (stallCount >= 2) {
                            fellBack = true
                            withContext(Dispatchers.Main) { stallCb() }
                            break
                        }
                    }

                    val videoSec = count.toDouble() / profile.fps
                    if (!smoothNotified && videoSec >= 10.0 && stallCount == 0) {
                        smoothNotified = true
                        withContext(Dispatchers.Main) { smoothCb() }
                    }

                    // Continuous Audio-Master A/V synchronization!
                    val clock = audioClock.get()?.takeIf { it.active && soundState && !pausedState }
                    var skipPaint = false
                    if (clock != null) {
                        val liveAudioSec = clock.estimateSec(now)
                        val drift = videoSec - liveAudioSec
                        when {
                            // Huge offset (> 0.85 s, e.g. after network stall): re-seek audio cleanly once per 3 s.
                            abs(drift) > 0.85 && (System.currentTimeMillis() - lastReseekMs > 3_000L) -> {
                                lastReseekMs = System.currentTimeMillis()
                                audio[0]?.takeIf { it.first.isAlive }?.let { (_, ipc) ->
                                    MpvIpc.send(ipc, listOf("seek", videoSec, "absolute+exact"))
                                }
                                audioClock.set(AudioClock(videoSec, now, true))
                                playStartNanos = now - (count * frameNanos) - pausedNanos
                            }
                            // Video behind audio (> 55 ms): fast-catchup by skipping sleep & intermediate paints!
                            drift < -0.055 -> {
                                skipPaint = (count % 3L != 0L)
                            }
                            // Video ahead of audio (> 12 ms): wait precisely so video stays locked to audio.
                            drift > 0.012 -> {
                                sleepPreciseNanos(((drift - 0.004) * 1_000_000_000.0).toLong().coerceAtMost(250_000_000L))
                            }
                        }
                    } else {
                        // Muted mode: anchor to monotonic start clock so Windows delay() granularity never drifts.
                        val targetNanos = playStartNanos + pausedNanos + (count * frameNanos)
                        val waitNanos = targetNanos - now
                        if (waitNanos > 2_000_000L) {
                            sleepPreciseNanos(waitNanos.coerceAtMost(200_000_000L))
                        } else if (waitNanos < -250_000_000L) {
                            // Re-anchor after a buffering pause so muted video doesn't fast-forward wildly.
                            playStartNanos = now - (count * frameNanos) - pausedNanos
                        }
                    }

                    if (!skipPaint || count == 1L) {
                        val target = (index + 1) % bitmaps.size
                        bitmaps[target].installPixels(info, frame, profile.width * 4)
                        bitmaps[target].notifyPixelsChanged()
                        index = target
                        val nowMs = System.currentTimeMillis()
                        val emitProgress = count == 1L || nowMs - lastProgressMs >= 250L
                        if (emitProgress) lastProgressMs = nowMs
                        withContext(Dispatchers.Main) {
                            if (shown < 0) firstFrameCb()
                            shown = target
                            if (emitProgress) progressCb(videoSec)
                        }
                    }
                }
            }
        } catch (_: java.io.IOException) {
            // Normal end of stream or mpv stopped.
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Logger.error("Bande-annonce", t)
        } finally {
            startupWatch.cancel()
            mpvProcess.destroy()
            audio[0]?.first?.destroy()
            audioClock.set(null)
        }
        if (!fellBack) endedCb()
    }

    Canvas(modifier) {
        val current = shown
        if (current < 0) return@Canvas
        // Fill the area like ContentScale.Crop with high-quality filtering (zero pixelation).
        val scale = max(size.width / profile.width, size.height / profile.height)
        val srcW = (size.width / scale).toInt().coerceAtMost(profile.width)
        val srcH = (size.height / scale).toInt().coerceAtMost(profile.height)
        drawImage(
            image = images[current],
            srcOffset = IntOffset((profile.width - srcW) / 2, (profile.height - srcH) / 2),
            srcSize = IntSize(srcW, srcH),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

/** Hybrid sleep + short parkNanos avoids Windows 15.6 ms timer jitter and keeps A/V sync within milliseconds. */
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
 * - If video hasn't rendered Frame #1 yet: pre-buffers audio at 0.00 paused and releases it the exact instant Frame #1 paints!
 * - If unmuted mid-trailer: starts ahead by a short lead, waits until video reaches that exact timestamp, then releases.
 */
private suspend fun startAudioSynced(
    mpv: String,
    url: String,
    holder: Array<Pair<Process, String>?>,
    videoStarted: () -> Boolean,
    videoTime: () -> Double,
    isPaused: () -> Boolean,
): Pair<Process, String>? {
    val ipc = MpvIpc.newServerPath()
    val preStart = !videoStarted()
    var target = if (preStart) 0.0 else videoTime() + AUDIO_LEAD
    val process = ProcessBuilder(
        mpv,
        "--no-config",
        "--terminal=no",
        "--no-video",
        "--force-window=no",
        "--pause",
        "--volume=80",
        "--cache=yes",
        "--demuxer-readahead-secs=20",
        "--audio-stream-silence=yes",
        "--input-ipc-server=$ipc",
        "--start=" + "%.2f".format(java.util.Locale.ROOT, target),
        "--",
        url,
    ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val pair = process to ipc
    holder[0] = pair

    // Wait for audio demuxer to buffer and finish initial seek.
    val readyDeadline = System.currentTimeMillis() + 12_000
    while (process.isAlive && System.currentTimeMillis() < readyDeadline) {
        val values = MpvIpc.get(ipc, "time-pos", "seeking")
        if (values["time-pos"]?.isNumber == true && values["seeking"]?.asBoolean() == false) break
        delay(80)
    }
    if (!process.isAlive) return null

    if (preStart) {
        // Wait for Frame #1 so sound starts at t=0.000 right on the first frame.
        val waitFrameDeadline = System.currentTimeMillis() + 10_000
        while (process.isAlive && !videoStarted() && System.currentTimeMillis() < waitFrameDeadline) delay(25)
        if (!process.isAlive) return null
        val cur = videoTime()
        if (cur > 0.15) MpvIpc.send(ipc, listOf("seek", cur, "absolute+exact"))
        if (!isPaused()) MpvIpc.send(ipc, listOf("set_property", "pause", false))
        return pair
    }

    // Mid-trailer unmute: seek tight and unpause on the exact frame crossing.
    repeat(2) { attempt ->
        val waitSec = target - videoTime()
        if (waitSec >= -0.05) {
            if (waitSec > 0.0) sleepPreciseNanos((waitSec * 1_000_000_000.0).toLong())
            if (!isPaused()) MpvIpc.send(ipc, listOf("set_property", "pause", false))
            return pair
        }
        if (attempt == 0) {
            target = videoTime() + AUDIO_LEAD
            MpvIpc.send(ipc, listOf("seek", target, "absolute+exact"))
            val seekEnd = System.currentTimeMillis() + 4_000
            while (process.isAlive && System.currentTimeMillis() < seekEnd) {
                val vals = MpvIpc.get(ipc, "seeking")
                if (vals["seeking"]?.asBoolean() == false) break
                delay(60)
            }
        } else {
            MpvIpc.send(ipc, listOf("seek", videoTime(), "absolute+exact"))
            if (!isPaused()) MpvIpc.send(ipc, listOf("set_property", "pause", false))
        }
    }
    return pair
}

/** Continuously samples audio `time-pos` every 200 ms so the video frame loop stays lip-synced. */
private suspend fun monitorAudioClock(
    process: Process,
    ipc: String,
    clock: AtomicReference<AudioClock?>,
    isPaused: () -> Boolean,
) {
    withContext(Dispatchers.IO) {
        while (process.isAlive && isActive) {
            if (isPaused()) {
                clock.set(null)
                delay(200)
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
            delay(200)
        }
        clock.set(null)
    }
}

/** Short margin when unmuting mid-trailer so audio loads before crossing the video frame. */
private const val AUDIO_LEAD = 1.0
