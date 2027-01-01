package com.moncloudi.tv.player

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.core.content.FileProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.File
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.TvType
import com.moncloudi.tv.core.ExternalSubtitle
import com.moncloudi.tv.core.LiveEpgSlot
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.LiveRecordingHandle
import com.moncloudi.tv.providers.StremioHub
import com.moncloudi.tv.providers.TvBingeMatcher
import com.moncloudi.tv.providers.TvDownloadManager
import com.moncloudi.tv.providers.TvEnrichment
import com.moncloudi.tv.providers.TvMediaServerSync
import com.moncloudi.tv.providers.TvTrackers
import com.moncloudi.tv.providers.TvWatchNext
import com.moncloudi.tv.ui.AppFonts
import com.moncloudi.tv.ui.CsColors
import com.moncloudi.tv.ui.Text
import com.moncloudi.tv.ui.TvButton
import com.moncloudi.tv.ui.TvFocusBox
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private enum class TrackPanel { NONE, SOURCES, AUDIO, SUBTITLES, SPEED, EPISODES, CHANNELS, EPG_OVERLAY }

internal data class BufferPresetConfig(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val playbackBufferMs: Int,
    val rebufferMs: Int,
)

internal fun bufferPresetConfig(preset: String): BufferPresetConfig = when (preset.lowercase()) {
    "low" -> BufferPresetConfig(3_000, 10_000, 1_000, 2_000)
    "large" -> BufferPresetConfig(30_000, 120_000, 4_000, 8_000)
    else -> BufferPresetConfig(15_000, 50_000, 2_500, 5_000)
}

internal fun formatAudioDelayMs(delayMs: Long): String = when {
    delayMs > 0L -> "+$delayMs ms"
    delayMs < 0L -> "−${abs(delayMs)} ms"
    else -> "0 ms"
}

/** Bounds consecutive auto-skip attempts on dead live channels so playback never infinite-loops. */
private object TvLiveDeadSkipState {
    private val streak = AtomicInteger(0)
    fun reset() { streak.set(0) }
    fun recordFailAndCanSkip(maxStreak: Int = 5): Boolean = streak.incrementAndGet() <= maxStreak
}

/**
 * Real-time PCM lip-sync AudioProcessor for Media3 1.6.1:
 * - Positive delayMs buffers PCM frames in a circular FIFO to delay audio cleanly without rebuffering.
 * - Negative delayMs trims initial PCM frames to advance audio relative to video.
 */
@OptIn(UnstableApi::class)
private class AudioDelayProcessor(
    private val delayMsProvider: () -> Long,
) : BaseAudioProcessor() {
    private var sampleRate = 48_000
    private var bytesPerFrame = 4
    private var ring = ByteArray(0)
    private var head = 0
    private var size = 0
    private var lastAppliedDelayMs = 0L
    private var dropBytesRemaining = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.bytesPerFrame <= 0) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        bytesPerFrame = inputAudioFormat.bytesPerFrame
        // Ring capacity up to 4 seconds of PCM audio
        val maxBytes = (sampleRate * 4 * bytesPerFrame).coerceAtLeast(bytesPerFrame * 1024)
        ring = ByteArray(maxBytes)
        head = 0
        size = 0
        lastAppliedDelayMs = delayMsProvider()
        dropBytesRemaining = if (lastAppliedDelayMs < 0L) msToAlignedBytes(abs(lastAppliedDelayMs)) else 0
        return inputAudioFormat
    }

    private fun msToAlignedBytes(ms: Long): Int {
        val frames = ((ms.coerceIn(0L, 3_500L) * sampleRate) / 1000L).toInt()
        return frames * bytesPerFrame
    }

    private fun writeRing(src: ByteBuffer, count: Int) {
        if (ring.isEmpty() || count <= 0) return
        val cap = ring.size
        var rem = count
        while (rem > 0) {
            val writePos = (head + size) % cap
            val space = cap - size
            if (space <= 0) {
                // Overwrite oldest frame if capacity hit
                head = (head + bytesPerFrame) % cap
                size -= bytesPerFrame
                continue
            }
            val chunk = min(rem, min(space, cap - writePos))
            src.get(ring, writePos, chunk)
            size += chunk
            rem -= chunk
        }
    }

    private fun readRing(dst: ByteBuffer, count: Int) {
        val cap = ring.size
        var rem = min(count, size)
        while (rem > 0) {
            val chunk = min(rem, cap - head)
            dst.put(ring, head, chunk)
            head = (head + chunk) % cap
            size -= chunk
            rem -= chunk
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val curDelay = delayMsProvider()
        if (curDelay != lastAppliedDelayMs) {
            if (curDelay < lastAppliedDelayMs && curDelay < 0L) {
                dropBytesRemaining += msToAlignedBytes(lastAppliedDelayMs.coerceAtMost(0L) - curDelay)
            } else if (curDelay >= 0L) {
                dropBytesRemaining = 0
            }
            lastAppliedDelayMs = curDelay
        }

        if (curDelay < 0L && dropBytesRemaining > 0) {
            val toDrop = min(remaining, dropBytesRemaining) / bytesPerFrame * bytesPerFrame
            if (toDrop > 0) {
                inputBuffer.position(inputBuffer.position() + toDrop)
                dropBytesRemaining -= toDrop
            }
        }

        val left = inputBuffer.remaining()
        if (left <= 0) return

        val targetDelayBytes = if (curDelay > 0L) msToAlignedBytes(curDelay) else 0
        if (targetDelayBytes == 0 && size == 0) {
            val out = replaceOutputBuffer(left)
            out.put(inputBuffer)
            out.flip()
            return
        }

        writeRing(inputBuffer, left)
        val avail = (size - targetDelayBytes).coerceAtLeast(0) / bytesPerFrame * bytesPerFrame
        if (avail > 0) {
            val out = replaceOutputBuffer(avail)
            readRing(out, avail)
            out.flip()
        }
    }

    override fun onFlush() {
        head = 0
        size = 0
        val d = delayMsProvider()
        lastAppliedDelayMs = d
        dropBytesRemaining = if (d < 0L) msToAlignedBytes(abs(d)) else 0
    }

    override fun onReset() {
        ring = ByteArray(0)
        head = 0
        size = 0
        dropBytesRemaining = 0
    }
}

private data class ExoTrackOption(
    val label: String,
    val group: Tracks.Group?,
    val trackIndex: Int,
    val selected: Boolean,
)

private val resizeModes = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT to "Ajuster",
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Remplir",
    AspectRatioFrameLayout.RESIZE_MODE_FILL to "Étirer",
)

private val speedOptions = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

/**
 * Computes the wall-clock finish label ("Fini à 21h45") accounting for playback speed and end credits
 * (-5 min for movies, -2 min for series/episodes when total duration > 2× credits).
 */
internal fun computeFinishLabel(
    positionMs: Long,
    durationMs: Long,
    isSeries: Boolean,
    speed: Float = 1.0f,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (durationMs <= 0L) return ""
    val creditsMs = if (isSeries) 120_000L else 300_000L
    val rawRemaining = (durationMs - positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    val trim = if (durationMs > creditsMs * 2L) creditsMs else 0L
    val effSpeed = if (speed > 0f) speed.toDouble() else 1.0
    val effectiveRemMs = ((rawRemaining - trim).coerceAtLeast(0L).toDouble() / effSpeed).toLong()
    val end = Instant.ofEpochMilli(nowMs + effectiveRemMs).atZone(zoneId)
    return "Fini à %02dh%02d".format(end.hour, end.minute)
}

/** Progressive fast-scrub escalation (30 s -> 2 min -> 5 min -> 10 min) matching Samsung TV & PC. */
internal fun computeScrubStep(streak: Int): Pair<Long, String> = when {
    streak >= 10 -> 600_000L to "10 min"
    streak >= 6 -> 300_000L to "5 min"
    streak >= 3 -> 120_000L to "2 min"
    else -> 30_000L to "30 s"
}

/**
 * Formats the player top-left subtitle line:
 * - Live TV: channel group + current EPG programme
 * - Series / Anime: episode label (e.g. "S1·E2 — Titre")
 * - Movies: "Réalisé par : <director>" (strictly omitted when director is unknown — never shows provider name)
 */
internal fun formatPlayerHeaderSubtitle(
    isLive: Boolean,
    isSeries: Boolean,
    episodeSubtitle: String?,
    director: String?,
    liveProgramLabel: String?,
): String = when {
    isLive -> listOfNotNull(
        episodeSubtitle?.trim()?.takeIf { it.isNotEmpty() },
        liveProgramLabel?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString("  •  ")
    isSeries -> episodeSubtitle?.trim().orEmpty()
    else -> director?.trim()?.takeIf { it.isNotEmpty() }?.let { "Réalisé par : $it" } ?: ""
}

internal fun formatSubDelay(delaySec: Float): String {
    val rounded = (delaySec * 10f).roundToInt() / 10f
    val sign = if (rounded > 0f) "+" else if (rounded < 0f) "−" else ""
    val abs = kotlin.math.abs(rounded)
    return "$sign${"%.1f".format(abs).replace('.', ',')} s"
}

internal fun formatMs(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/**
 * Lightweight ExoPlayer TextRenderer delegate applying a real-time subtitle sync offset
 * across BOTH embedded and external subtitles with zero rebuffering.
 */
@OptIn(UnstableApi::class)
private class OffsetTextRenderer(
    private val delegate: TextRenderer,
    private val offsetUsProvider: () -> Long,
) : Renderer by delegate {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        val offset = offsetUsProvider()
        val shifted = if (offset == 0L) positionUs else (positionUs - offset).coerceAtLeast(0L)
        delegate.render(shifted, elapsedRealtimeUs)
    }
}

/**
 * Fullscreen Android & Android TV Media3 ExoPlayer with Cinema-Grade OSD (Netflix / HBO Max / Disney+ / Prime Video):
 * - Auto-focus on circular Play/Pause hero button (OK -> OK flow from Details)
 * - Clean cinema header: circular back button, bold title, "Réalisé par : <director>" for movies (omitted if absent)
 * - Interactive D-Pad + Touch timeline with progressive fast scrubbing (30 s -> 10 min) + floating time bubble
 * - Bottom-right live "Fini à HHhMM" indicator (-5 min movies / -2 min series) right below the timeline
 * - Sleek borderless frosted cinema control dock (Left transport + Right tools)
 * - 5-second idle auto-hide (resets cleanly on any key press or touch)
 * - Slide-over drawers: Episodes, Sources, Audio, Subtitles (with live sync delay ±0.5 s + OpenSubtitles v3 online search), Speed, Live Channels
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayerScreen(
    session: PlaySession,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = TvStore.settings
    val isSeries = remember(session) {
        !session.isLive && (
            session.episodes.isNotEmpty() ||
                session.type in setOf(TvType.TvSeries, TvType.Anime, TvType.AsianDrama, TvType.Cartoon, TvType.OVA)
            )
    }

    var sourceIndex by remember(session) { mutableIntStateOf(session.initialSourceIndex.coerceIn(0, (session.links.size - 1).coerceAtLeast(0))) }
    val failedSources = remember(session) { mutableSetOf<Int>() }
    var hudVisible by remember { mutableStateOf(true) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }
    var activePanel by remember { mutableStateOf(TrackPanel.NONE) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var fallbackNotice by remember { mutableStateOf<String?>(null) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var speed by remember(session) { mutableFloatStateOf(if (session.isLive) 1.0f else settings.playbackSpeed) }
    var resizeIndex by remember { mutableIntStateOf(0) }
    var nextCountdownDismissed by remember(session) { mutableStateOf(false) }
    var nightMode by remember { mutableStateOf(settings.nightAudioMode) }
    var showStats by remember { mutableStateOf(settings.statsForNerds) }
    var enhancer by remember { mutableStateOf<LoudnessEnhancer?>(null) }

    // Subtitle sync delay (real-time via OffsetTextRenderer) + dynamic OpenSubtitles v3 lookup
    var subDelaySec by remember(session) { mutableFloatStateOf(settings.subtitleDelaySec) }
    val subtitleDelayUs = remember(session) { AtomicLong((settings.subtitleDelaySec * 1_000_000f).toLong()) }
    // Audio lip-sync delay (real-time via AudioDelayProcessor)
    var audioDelayMs by remember(session) { mutableLongStateOf(settings.audioDelayMs) }
    val audioDelayMsAtomic = remember(session) { AtomicLong(settings.audioDelayMs) }
    var extraSubtitles by remember(session) { mutableStateOf<List<ExternalSubtitle>>(emptyList()) }
    var onlineSubsLoading by remember(session) { mutableStateOf(false) }
    var subtitleReloadVersion by remember(session) { mutableIntStateOf(0) }

    // v5 Cinema Pro & Live TV Pro states
    var showStillWatching by remember(session) { mutableStateOf(false) }
    var prefetchedNext by remember(session) { mutableStateOf(false) }
    var scrobbledStart by remember(session) { mutableStateOf(false) }
    var numericChannelDigits by remember(session) { mutableStateOf("") }
    var liveEpgList by remember(session) { mutableStateOf(session.liveEpgSlots) }
    var activeRecording by remember(session) { mutableStateOf<LiveRecordingHandle?>(null) }
    var recordingSec by remember(session) { mutableLongStateOf(0L) }

    // Async director & IMDb ID backfill (for movies launched quickly before Details enrichment finished)
    var resolvedDirector by remember(session) { mutableStateOf(session.director) }
    var resolvedImdbId by remember(session) { mutableStateOf(session.imdbId) }

    // Progressive fast timeline scrubbing state
    var scrubMs by remember(session) { mutableStateOf<Long?>(null) }
    var scrubDir by remember(session) { mutableIntStateOf(0) }
    var scrubStreak by remember(session) { mutableIntStateOf(0) }
    var scrubLastAt by remember(session) { mutableLongStateOf(0L) }
    var scrubStepLabel by remember(session) { mutableStateOf("") }
    var timelineFocused by remember { mutableStateOf(false) }

    val providerRef = remember(session.apiName) { TvPluginManager.providers.firstOrNull { it.name == session.apiName } }
    val rootFocus = remember { FocusRequester() }
    val playBtnFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }
    val currentLink = session.links.getOrNull(sourceIndex) ?: session.links.first()

    fun bumpHud(show: Boolean = true) {
        if (show) hudVisible = true
        hudInteractionTick++
    }

    val okHttp = remember {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val player = remember(session) {
        val audioDelayProc = AudioDelayProcessor { audioDelayMsAtomic.get() }
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildTextRenderers(
                ctx: Context,
                output: TextOutput,
                outputLooper: Looper,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>,
            ) {
                val base = ArrayList<Renderer>()
                super.buildTextRenderers(ctx, output, outputLooper, extensionRendererMode, base)
                for (r in base) {
                    if (r is TextRenderer) {
                        out.add(OffsetTextRenderer(r) { subtitleDelayUs.get() })
                    } else {
                        out.add(r)
                    }
                }
            }

            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(ctx)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(audioDelayProc))
                .build()
        }
        val bufCfg = bufferPresetConfig(settings.networkBufferPreset)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(bufCfg.minBufferMs, bufCfg.maxBufferMs, bufCfg.playbackBufferMs, bufCfg.rebufferMs)
            .build()
        ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .build().apply {
            playWhenReady = true
            playbackParameters = PlaybackParameters(if (session.isLive) 1.0f else settings.playbackSpeed)
            videoChangeFrameRateStrategy = if (settings.autoFrameRate) {
                C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
            } else {
                C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            }
            val audioLangs = settings.audioLanguages.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
            val subLangs = settings.subtitleLanguages.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguages(*audioLangs)
                .setPreferredTextLanguages(*subLangs)
                .build()
        }
    }

    fun adjustAudioDelay(deltaMs: Long, reset: Boolean = false) {
        val next = if (reset) 0L else (audioDelayMs + deltaMs).coerceIn(-2_000L, 2_000L)
        audioDelayMs = next
        audioDelayMsAtomic.set(next)
        TvStore.updateSettings { it.copy(audioDelayMs = next) }
        fallbackNotice = "Décalage audio : ${formatAudioDelayMs(next)}"
        bumpHud(true)
    }

    fun quickToggleSubtitles() {
        val currentlyDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !currentlyDisabled)
            .build()
        fallbackNotice = if (currentlyDisabled) "Sous-titres activés" else "Sous-titres désactivés"
        bumpHud(true)
    }

    fun openInExternalPlayer() {
        runCatching {
            player.pause()
            val rawUri = Uri.parse(currentLink.url)
            val resolvedUri = if (rawUri.scheme == "file" && !rawUri.path.isNullOrBlank()) {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(rawUri.path!!))
            } else {
                rawUri
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(resolvedUri, "video/*")
                putExtra("title", session.title)
                if (rawUri.scheme == "file") {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (currentLink.headers.isNotEmpty() && rawUri.scheme != "file") {
                    val hdrArray = currentLink.headers.entries.flatMap { listOf(it.key, it.value) }.toTypedArray()
                    putExtra("headers", hdrArray)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Ouvrir avec un lecteur externe / Cast").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            fallbackNotice = "Aucun lecteur externe compatible trouvé"
        }
    }

    fun toggleLiveRecording() {
        val cur = activeRecording
        if (cur != null) {
            cur.stop()
            activeRecording = null
            recordingSec = 0L
            fallbackNotice = "Enregistrement DVR sauvegardé dans Téléchargements & DVR"
        } else {
            val handle = TvDownloadManager.startLiveRecording(
                context = context,
                channelTitle = session.title,
                programSubtitle = session.liveProgramLabel ?: session.subtitle,
                posterUrl = session.posterUrl,
                streamUrl = currentLink.url,
                headers = currentLink.headers,
            )
            activeRecording = handle
            recordingSec = 0L
            fallbackNotice = "● Enregistrement DVR démarré"
        }
        bumpHud(true)
    }

    fun openLiveEpgOverlay() {
        activePanel = if (activePanel == TrackPanel.EPG_OVERLAY) TrackPanel.NONE else TrackPanel.EPG_OVERLAY
        bumpHud(true)
        if (activePanel == TrackPanel.EPG_OVERLAY && session.onRefreshLiveEpg != null) {
            scope.launch {
                runCatching { session.onRefreshLiveEpg.invoke() }.onSuccess { if (it.isNotEmpty()) liveEpgList = it }
            }
        }
    }

    fun commitNumericChannel() {
        val digits = numericChannelDigits
        numericChannelDigits = ""
        val num = digits.toIntOrNull() ?: return
        val idx = num - 1
        if (idx in session.channels.indices && session.onPickChannel != null) {
            session.onPickChannel.invoke(idx)
        } else {
            fallbackNotice = "Chaîne #$num introuvable"
        }
    }

    fun stepScrub(dir: Int) {
        if (session.isLive || durMs <= 0L) {
            bumpHud(true)
            return
        }
        val now = System.currentTimeMillis()
        if (scrubDir != dir || (now - scrubLastAt) > 1_600L) {
            scrubStreak = 1
        } else {
            scrubStreak++
        }
        scrubDir = dir
        scrubLastAt = now
        val (stepMs, label) = computeScrubStep(scrubStreak)
        val base = scrubMs ?: player.currentPosition.coerceAtLeast(posMs)
        scrubMs = (base + dir * stepMs).coerceIn(0L, durMs)
        scrubStepLabel = (if (dir > 0) "+" else "−") + label
        bumpHud(true)
    }

    fun commitScrubNow() {
        val target = scrubMs ?: return
        scrubMs = null
        scrubStreak = 0
        scrubDir = 0
        scrubStepLabel = ""
        player.seekTo(target)
        posMs = target
        nextCountdownDismissed = false
        bumpHud(true)
    }

    fun cancelScrubNow() {
        scrubMs = null
        scrubStreak = 0
        scrubDir = 0
        scrubStepLabel = ""
    }

    fun adjustSubDelay(deltaSec: Float, reset: Boolean = false) {
        val next = if (reset) 0.0f else (((subDelaySec + deltaSec) * 10f).roundToInt() / 10f).coerceIn(-60f, 60f)
        subDelaySec = next
        subtitleDelayUs.set((next * 1_000_000f).toLong())
        TvStore.updateSettings { it.copy(subtitleDelaySec = next) }
        bumpHud(true)
    }

    fun fetchOnlineSubtitlesNow() {
        if (onlineSubsLoading) return
        scope.launch {
            onlineSubsLoading = true
            try {
                var imdb = resolvedImdbId
                if (imdb.isNullOrBlank()) {
                    val (dir, foundImdb) = TvEnrichment.findDirectorAndImdb(session.title, session.type, session.itemUrl)
                    if (!dir.isNullOrBlank() && resolvedDirector.isNullOrBlank()) resolvedDirector = dir
                    imdb = foundImdb
                    resolvedImdbId = foundImdb
                }
                if (imdb.isNullOrBlank()) {
                    fallbackNotice = "Aucun identifiant IMDb trouvé pour OpenSubtitles."
                    return@launch
                }
                val stremioType = if (isSeries) "series" else "movie"
                val found = StremioHub.fetchOnlineSubtitles(stremioType, imdb, session.season, session.episodeNumber)
                val existingUrls = (session.subtitles + extraSubtitles).map { it.url }.toHashSet()
                val added = found.filter { existingUrls.add(it.url) }
                if (added.isNotEmpty()) {
                    extraSubtitles = extraSubtitles + added
                    subtitleReloadVersion++
                    fallbackNotice = "${added.size} sous-titre(s) en ligne ajouté(s)"
                } else if (found.isNotEmpty()) {
                    fallbackNotice = "Sous-titres en ligne déjà chargés"
                } else {
                    fallbackNotice = "Aucun sous-titre en ligne trouvé"
                }
            } finally {
                onlineSubsLoading = false
            }
        }
    }

    // Backfill movie director & IMDb ID silently if not provided yet
    LaunchedEffect(session) {
        if (!session.isLive && (resolvedImdbId.isNullOrBlank() || (!isSeries && resolvedDirector.isNullOrBlank()))) {
            val (dir, imdb) = runCatching { TvEnrichment.findDirectorAndImdb(session.title, session.type, session.itemUrl) }.getOrDefault(null to null)
            if (!isSeries && resolvedDirector.isNullOrBlank() && !dir.isNullOrBlank()) resolvedDirector = dir
            if (resolvedImdbId.isNullOrBlank() && !imdb.isNullOrBlank()) resolvedImdbId = imdb
        }
    }

    // Auto-commit scrub preview after 900 ms of idle
    LaunchedEffect(scrubMs, scrubLastAt) {
        if (scrubMs != null) {
            delay(900)
            commitScrubNow()
        }
    }

    LaunchedEffect(nightMode, player.audioSessionId) {
        runCatching {
            val sid = player.audioSessionId
            if (sid != C.AUDIO_SESSION_ID_UNSET && sid != 0) {
                val le = enhancer ?: LoudnessEnhancer(sid).also { enhancer = it }
                le.setTargetGain(if (nightMode) 700 else 0)
                le.enabled = nightMode
            }
        }
    }

    LaunchedEffect(speed) {
        player.playbackParameters = PlaybackParameters(speed)
    }

    LaunchedEffect(fallbackNotice) {
        if (fallbackNotice != null) {
            delay(3_200)
            fallbackNotice = null
        }
    }

    // Load or switch active source (or reload when OpenSubtitles online tracks are added)
    LaunchedEffect(session, sourceIndex, subtitleReloadVersion) {
        errorMsg = null
        isBuffering = true
        val headers = buildMap {
            put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            putAll(currentLink.headers)
            if (currentLink.referer.isNotBlank() && !containsKey("Referer")) {
                put("Referer", currentLink.referer)
            }
        }
        val httpFactory = OkHttpDataSource.Factory(okHttp).setDefaultRequestProperties(headers)
        val factory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory))
        val mergedSubs = (session.subtitles + extraSubtitles).distinctBy { it.url }
        val subConfigs = mergedSubs.map { sub ->
            val mime = when {
                sub.url.contains(".vtt", true) -> MimeTypes.TEXT_VTT
                sub.url.contains(".ass", true) || sub.url.contains(".ssa", true) -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                .setMimeType(mime)
                .setLanguage(sub.lang.take(3).ifBlank { "fr" })
                .setLabel(sub.label)
                .build()
        }
        val itemBuilder = MediaItem.Builder()
            .setUri(Uri.parse(currentLink.url))
            .setSubtitleConfigurations(subConfigs)
        currentLink.mimeType?.let { itemBuilder.setMimeType(it) }

        val livePos = player.currentPosition.coerceAtLeast(posMs)
        val keepPositionMs = if (livePos > 3_000L && !session.isLive) livePos else (session.resumeFromSec * 1000).toLong()
        player.setMediaSource(factory.createMediaSource(itemBuilder.build()))
        player.prepare()
        if (!session.isLive && keepPositionMs > 3_000L) {
            player.seekTo(keepPositionMs)
        }
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!session.isLive && durMs > 10_000L && scrobbledStart) {
                    val pct = (player.currentPosition.toFloat() / durMs.toFloat()) * 100f
                    TvTrackers.scrobble(
                        action = if (playing) "start" else "pause",
                        title = session.title,
                        imdbId = resolvedImdbId,
                        isSeries = isSeries,
                        season = session.season,
                        episode = session.episodeNumber,
                        progressPercent = pct,
                    )
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    if (session.isLive) TvLiveDeadSkipState.reset()
                    val d = player.duration
                    if (d > 0) durMs = d
                    if (!session.isLive && !scrobbledStart) {
                        scrobbledStart = true
                        val pct = if (d > 0L) (player.currentPosition.toFloat() / d.toFloat()) * 100f else 0f
                        TvTrackers.scrobble("start", session.title, resolvedImdbId, isSeries, session.season, session.episodeNumber, pct)
                    }
                }
                if (state == Player.STATE_ENDED && !session.isLive) {
                    if (player.duration >= 30_000L) {
                        TvStore.setWatched(session.apiName, session.episodeData, true)
                        TvTrackers.scrobble("stop", session.title, resolvedImdbId, isSeries, session.season, session.episodeNumber, 100f)
                        val hasNext = session.onAutoNextEpisode != null || session.nextEpisode != null
                        if (TvStore.settings.autoPlayNextEpisode && hasNext) {
                            val limit = TvStore.settings.stillWatchingEpisodes
                            if (limit > 0 && (session.consecutiveAutoPlayCount + 1) >= limit) {
                                player.pause()
                                showStillWatching = true
                            } else {
                                session.onAutoNextEpisode?.invoke(session.consecutiveAutoPlayCount + 1)
                                    ?: session.nextEpisode?.invoke()
                            }
                        } else {
                            bumpHud(true)
                        }
                    } else {
                        errorMsg = "Vidéo trop courte ou invalide — choisissez une autre source."
                        bumpHud(true)
                    }
                }
            }

            override fun onTracksChanged(t: Tracks) {
                tracks = t
            }

            override fun onPlayerError(error: PlaybackException) {
                TvLogger.error("ExoPlayer error on ${currentLink.name}", error)
                failedSources += sourceIndex
                val nextIdx = (1 until session.links.size)
                    .map { (sourceIndex + it) % session.links.size }
                    .firstOrNull { it !in failedSources }
                if (nextIdx != null) {
                    fallbackNotice = "Source « ${currentLink.name} » en échec — bascule sur ${session.links[nextIdx].name}…"
                    sourceIndex = nextIdx
                } else if (session.isLive && TvStore.settings.autoSkipDeadChannels && session.onNextChannel != null && TvLiveDeadSkipState.recordFailAndCanSkip()) {
                    fallbackNotice = "Chaîne indisponible — passage automatique à la suivante…"
                    scope.launch {
                        delay(700)
                        session.onNextChannel.invoke()
                    }
                } else {
                    errorMsg = "Erreur lecture (${error.errorCodeName}) : ${error.cause?.localizedMessage ?: error.localizedMessage ?: "flux illisible"}"
                    bumpHud(true)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            runCatching { activeRecording?.stop(); activeRecording = null }
            runCatching { enhancer?.release(); enhancer = null }
            if (!session.isLive && player.duration > 10_000L && player.currentPosition > 5_000L) {
                val pSec = player.currentPosition / 1000.0
                val dSec = player.duration / 1000.0
                TvStore.updateProgress(session.apiName, session.episodeData, pSec, dSec)
                TvMediaServerSync.report(providerRef, session.episodeData, pSec, dSec, "stopped")
                val pct = ((pSec / dSec) * 100.0).toFloat()
                TvTrackers.scrobble("stop", session.title, resolvedImdbId, isSeries, session.season, session.episodeNumber, pct)
                TvWatchNext.syncContinueWatching(context)
            }
            TvStore.flushWrites()
            player.removeListener(listener)
            player.release()
        }
    }

    // Numeric channel entry auto-zap after 1.2 s
    LaunchedEffect(numericChannelDigits) {
        if (numericChannelDigits.isNotEmpty()) {
            delay(1_200)
            commitNumericChannel()
        }
    }

    // Periodic position, DVR timer, next-episode 45s prefetch, finish-time clock tick & progress saver
    var clockMinuteTick by remember { mutableLongStateOf(System.currentTimeMillis() / 30_000L) }
    LaunchedEffect(player) {
        var tick = 0
        while (true) {
            delay(1_000)
            posMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d > 0) durMs = d
            activeRecording?.let { rec -> recordingSec = rec.elapsedSec }
            clockMinuteTick = System.currentTimeMillis() / 30_000L
            tick++
            if (!session.isLive && !prefetchedNext && session.onPrefetchNextEpisode != null && durMs > 60_000L) {
                val rem = (durMs - posMs) / 1000L
                if (rem in 1L..45L) {
                    prefetchedNext = true
                    launch { runCatching { session.onPrefetchNextEpisode.invoke() } }
                }
            }
            if (!session.isLive && tick % 8 == 0 && durMs > 10_000L && posMs > 5_000L) {
                TvStore.updateProgress(session.apiName, session.episodeData, posMs / 1000.0, durMs / 1000.0)
                TvMediaServerSync.report(providerRef, session.episodeData, posMs / 1000.0, durMs / 1000.0, if (isPlaying) "playing" else "paused")
            }
        }
    }

    // Netflix / myCANAL 5-second idle auto-hide (resets cleanly on every key/touch interaction!)
    LaunchedEffect(hudVisible, hudInteractionTick, isPlaying, activePanel, scrubMs, errorMsg) {
        if (hudVisible && isPlaying && activePanel == TrackPanel.NONE && scrubMs == null && errorMsg == null) {
            delay(5_000)
            hudVisible = false
        }
    }

    // Smart TV D-Pad focus orchestration:
    // - Open player / close side panel -> ALWAYS land directly on Pause/Lecture (OK -> OK)
    // - Open side panel -> focus inside side panel
    // - Hide HUD -> focus root container so remote keys keep working seamlessly
    LaunchedEffect(hudVisible, activePanel) {
        when {
            activePanel != TrackPanel.NONE -> runCatching { panelFocus.requestFocus() }
            hudVisible -> runCatching { playBtnFocus.requestFocus() }
            else -> runCatching { rootFocus.requestFocus() }
        }
    }

    BackHandler {
        when {
            scrubMs != null -> cancelScrubNow()
            activePanel != TrackPanel.NONE -> activePanel = TrackPanel.NONE
            hudVisible && isPlaying && errorMsg == null -> hudVisible = false
            else -> onClose()
        }
    }

    val remainingSec = if (!session.isLive && durMs > 20_000L) ((durMs - posMs) / 1000L).coerceAtLeast(0L) else Long.MAX_VALUE
    val showNextCard = !nextCountdownDismissed && session.nextEpisode != null && TvStore.settings.autoPlayNextEpisode && remainingSec in 1L..15L
    val displayMs = scrubMs ?: posMs
    val finishLabel = remember(displayMs / 1000L, durMs, isSeries, speed, clockMinuteTick, session.isLive) {
        if (session.isLive) "" else computeFinishLabel(displayMs, durMs, isSeries, speed)
    }
    val headerSubtitle = remember(session.isLive, isSeries, session.subtitle, resolvedDirector, session.liveProgramLabel) {
        formatPlayerHeaderSubtitle(session.isLive, isSeries, session.subtitle, resolvedDirector, session.liveProgramLabel)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                when {
                    activePanel != TrackPanel.NONE -> {
                        activePanel = TrackPanel.NONE
                        bumpHud(true)
                    }
                    hudVisible -> hudVisible = false
                    else -> bumpHud(true)
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                val native = keyEvent.nativeKeyEvent
                if (native.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                if (hudVisible) hudInteractionTick++
                when (native.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        when {
                            scrubMs != null -> cancelScrubNow()
                            activePanel != TrackPanel.NONE -> activePanel = TrackPanel.NONE
                            hudVisible && isPlaying && errorMsg == null -> hudVisible = false
                            else -> onClose()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (session.isLive && session.onNextChannel != null) {
                            session.onNextChannel.invoke()
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (session.isLive && session.onPrevChannel != null) {
                            session.onPrevChannel.invoke()
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_TV_DATA_SERVICE, KeyEvent.KEYCODE_G -> {
                        if (session.isLive) {
                            openLiveEpgOverlay()
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_L -> {
                        if (session.isLive && session.onLastChannel != null) {
                            session.onLastChannel.invoke()
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_S -> {
                        quickToggleSubtitles()
                        true
                    }
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9,
                    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                        if (session.isLive && session.onPickChannel != null) {
                            val digit = if (native.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                                native.keyCode - KeyEvent.KEYCODE_0
                            } else {
                                native.keyCode - KeyEvent.KEYCODE_NUMPAD_0
                            }
                            if (numericChannelDigits.length < 4) {
                                numericChannelDigits += digit.toString()
                            }
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (player.isPlaying) player.pause() else player.play()
                        bumpHud(true)
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> {
                        player.play()
                        bumpHud(true)
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        player.pause()
                        bumpHud(true)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (numericChannelDigits.isNotEmpty()) {
                            commitNumericChannel()
                            true
                        } else if (scrubMs != null) {
                            commitScrubNow()
                            true
                        } else if (!hudVisible) {
                            if (player.isPlaying) player.pause() else player.play()
                            bumpHud(true)
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        val shouldScrub = !session.isLive && activePanel == TrackPanel.NONE &&
                            (!hudVisible || timelineFocused || native.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND)
                        if (shouldScrub) {
                            stepScrub(-1)
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        val shouldScrub = !session.isLive && activePanel == TrackPanel.NONE &&
                            (!hudVisible || timelineFocused || native.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                        if (shouldScrub) {
                            stepScrub(1)
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> {
                        if (!hudVisible) {
                            bumpHud(true)
                            true
                        } else false
                    }
                    else -> false
                }
            },
    ) {
        // Hardware ExoPlayer video surface with real-time Subtitle Style & aspect mode
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    this.player = player
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            },
            update = { view ->
                view.player = player
                view.resizeMode = resizeModes[resizeIndex].first
                view.subtitleView?.let { sv ->
                    val s = TvStore.settings
                    val bgAlpha = ((s.subtitleBackground.coerceIn(0, 100) / 100f) * 255).toInt()
                    val bgArgb = android.graphics.Color.argb(bgAlpha, 0, 0, 0)
                    val style = CaptionStyleCompat(
                        Color(s.subtitleColor).toArgb(),
                        bgArgb,
                        android.graphics.Color.TRANSPARENT,
                        CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                        Color(s.subtitleOutlineColor).toArgb(),
                        if (s.subtitleBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT,
                    )
                    sv.setStyle(style)
                    sv.setFractionalTextSize((s.subtitleSize / 1000f).coerceIn(0.035f, 0.095f))
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (isBuffering && errorMsg == null) {
            CircularProgressIndicator(
                color = CsColors.Primary,
                modifier = Modifier.align(Alignment.Center).size(52.dp),
            )
        }

        // Top-center floating toast pill (never overlaps bottom controls)
        fallbackNotice?.let { notice ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xF214141C))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(notice, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Always-visible Live DVR Recording indicator pill at top-right (even when HUD hides!)
        if (activeRecording != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CsColors.Error.copy(alpha = 0.92f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.FiberManualRecord, null, tint = Color.White, modifier = Modifier.size(12.dp))
                androidx.compose.material3.Text(
                    "REC ${formatMs(recordingSec * 1000L)}",
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        // Numeric channel entry OSD pill (0-9 remote keys)
        if (numericChannelDigits.isNotEmpty()) {
            val targetNum = numericChannelDigits.toIntOrNull()
            val previewName = targetNum?.let { session.channels.getOrNull(it - 1)?.name }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = if (activeRecording != null) 66.dp else 24.dp, end = 36.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF212141E))
                    .border(1.5.dp, CsColors.Primary, RoundedCornerShape(14.dp))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    androidx.compose.material3.Text(
                        "CH ${numericChannelDigits.padStart(3, '0')}",
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 2.sp,
                    )
                    if (!previewName.isNullOrBlank()) {
                        androidx.compose.material3.Text(previewName, color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // « Vous regardez toujours ? » Still-Watching modal overlay
        if (showStillWatching) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(CsColors.Surface)
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                        .padding(28.dp)
                        .widthIn(max = 520.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Vous regardez toujours ?", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(
                        session.nextEpisodeTitle?.let { "Prochain épisode : $it" } ?: "La lecture a été mise en pause après plusieurs épisodes consécutifs.",
                        color = CsColors.TextMuted,
                        fontSize = 14.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton("Continuer à regarder", whiteHero = true, onClick = {
                            showStillWatching = false
                            session.onAutoNextEpisode?.invoke(0) ?: session.nextEpisode?.invoke()
                        })
                        TvButton("Arrêter la lecture", onClick = {
                            showStillWatching = false
                            onClose()
                        })
                    }
                }
            }
        }

        // Stats for Nerds overlay
        if (showStats) {
            val vf = player.videoFormat
            val af = player.audioFormat
            val bufSec = ((player.bufferedPosition - posMs).coerceAtLeast(0L)) / 1000.0
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 92.dp, start = 36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xD80A0A10))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                androidx.compose.material3.Text("Stats for Nerds", color = CsColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                androidx.compose.material3.Text("Source : ${currentLink.name}", color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                androidx.compose.material3.Text("Vidéo : ${vf?.width ?: "?"}×${vf?.height ?: "?"} · ${vf?.frameRate?.takeIf { it > 0 }?.let { "%.2f fps".format(it) } ?: "—"} · ${vf?.sampleMimeType ?: "—"}", color = Color.White, fontSize = 11.sp)
                androidx.compose.material3.Text("Audio : ${af?.sampleMimeType ?: "—"} · ${af?.channelCount?.takeIf { it > 0 } ?: "?"}ch · ${if (nightMode) "Mode Nuit ON" else "Standard"}", color = Color.White, fontSize = 11.sp)
                androidx.compose.material3.Text("Débit : ${vf?.bitrate?.takeIf { it > 0 }?.let { "%.1f Mbit/s".format(it / 1_000_000.0) } ?: "—"} · Buffer : %.1f s".format(bufSec), color = CsColors.TextMuted, fontSize = 11.sp)
            }
        }

        // Universal Skip Intro / Credits Netflix-style button
        val activeSkip = remember(posMs, session.skipSegments) {
            val sec = posMs / 1000.0
            session.skipSegments.firstOrNull { sec in it.start..(it.stop - 0.5) }
        }
        if (activeSkip != null && activePanel == TrackPanel.NONE) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = 166.dp)) {
                val lbl = when (activeSkip.kind) {
                    "ed" -> "Passer le générique"
                    "recap" -> "Passer le récap"
                    else -> "Passer l'intro"
                }
                TvButton(lbl, whiteHero = true, onClick = {
                    player.seekTo((activeSkip.stop * 1000.0).toLong())
                    bumpHud(true)
                })
            }
        }

        // Next Episode 10-second countdown overlay
        AnimatedVisibility(
            visible = showNextCard && activePanel == TrackPanel.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = 168.dp),
        ) {
            Column(
                modifier = Modifier
                    .width(340.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF514141A))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Épisode suivant dans $remainingSec s", color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                session.nextEpisodeTitle?.let {
                    Text(it, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvButton("Lire maintenant", whiteHero = true, onClick = { session.nextEpisode?.invoke() }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                    TvButton("Annuler", onClick = { nextCountdownDismissed = true }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }

        // Error recovery overlay
        errorMsg?.let { msg ->
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.80f)), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(CsColors.Surface)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                        .padding(28.dp)
                        .widthIn(max = 560.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Lecture impossible", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(msg, color = CsColors.TextMuted, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (session.links.size > 1) {
                            TvButton("Source suivante", primary = true, onClick = {
                                failedSources.clear()
                                sourceIndex = (sourceIndex + 1) % session.links.size
                            })
                        }
                        TvButton("Réessayer", onClick = {
                            errorMsg = null
                            failedSources.remove(sourceIndex)
                            player.prepare()
                            player.play()
                        })
                        TvButton("Fermer", onClick = onClose)
                    }
                }
            }
        }

        // Cinema-Grade OSD Chrome (Netflix / HBO Max / Disney+ / Prime Video style)
        AnimatedVisibility(
            visible = (hudVisible || activePanel != TrackPanel.NONE) && errorMsg == null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.Black.copy(alpha = 0.82f),
                            0.16f to Color.Black.copy(alpha = 0.34f),
                            0.32f to Color.Transparent,
                            0.58f to Color.Transparent,
                            0.78f to Color.Black.copy(alpha = 0.58f),
                            1.00f to Color.Black.copy(alpha = 0.93f),
                        ),
                    ),
            ) {
                // Cinema Top Bar: circular back button + bold title + "Réalisé par : <director>" (movies)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 36.dp, vertical = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    OsdCircleIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Retour",
                        frosted = true,
                        onClick = onClose,
                    )
                    Column(Modifier.weight(1f)) {
                        androidx.compose.material3.Text(
                            text = session.title,
                            style = TextStyle(
                                fontFamily = AppFonts.Display,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                shadow = Shadow(Color.Black.copy(alpha = 0.78f), Offset(0f, 3f), 14f),
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (headerSubtitle.isNotEmpty()) {
                            androidx.compose.material3.Text(
                                text = headerSubtitle,
                                style = TextStyle(
                                    fontFamily = AppFonts.Body,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White.copy(alpha = 0.76f),
                                    shadow = Shadow(Color.Black.copy(alpha = 0.70f), Offset(0f, 2f), 8f),
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    if (session.isLive) {
                        androidx.compose.material3.Text(
                            "● EN DIRECT",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(CsColors.Error.copy(alpha = 0.92f))
                                .padding(horizontal = 13.dp, vertical = 5.dp),
                        )
                    }
                }

                // Cinema Bottom Zone: Interactive Timeline + Elapsed/Finish-time Row + Sleek Control Dock
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(start = 36.dp, end = 36.dp, bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!session.isLive) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            CinemaTimelineBar(
                                displayMs = displayMs,
                                durationMs = durMs,
                                isScrubbing = scrubMs != null,
                                scrubStepLabel = scrubStepLabel,
                                onFocusedChange = { focused ->
                                    timelineFocused = focused
                                    if (focused) bumpHud(true)
                                },
                                onActivate = {
                                    if (scrubMs != null) commitScrubNow()
                                    else {
                                        if (player.isPlaying) player.pause() else player.play()
                                        bumpHud(true)
                                    }
                                },
                                onTouchScrub = { targetMs ->
                                    scrubMs = targetMs
                                    scrubStepLabel = ""
                                    scrubLastAt = System.currentTimeMillis()
                                    bumpHud(true)
                                },
                                onTouchCommit = { targetMs ->
                                    scrubMs = null
                                    scrubStreak = 0
                                    scrubDir = 0
                                    scrubStepLabel = ""
                                    player.seekTo(targetMs)
                                    posMs = targetMs
                                    nextCountdownDismissed = false
                                    bumpHud(true)
                                },
                            )

                            // Sub-timeline row: elapsed / total on left + "Fini à HHhMM" strictly on bottom-right!
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    androidx.compose.material3.Text(
                                        text = formatMs(displayMs),
                                        style = TextStyle(
                                            fontFamily = AppFonts.Body,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                            color = Color.White,
                                        ),
                                    )
                                    androidx.compose.material3.Text(
                                        text = "/",
                                        fontSize = 12.5.sp,
                                        color = Color.White.copy(alpha = 0.36f),
                                    )
                                    androidx.compose.material3.Text(
                                        text = formatMs(durMs),
                                        style = TextStyle(
                                            fontFamily = AppFonts.Body,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFeatureSettings = "tnum",
                                            color = Color.White.copy(alpha = 0.56f),
                                        ),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    androidx.compose.material3.Text(
                                        text = "◀ ▶ Avance rapide (30 s → 10 min) · OK",
                                        fontSize = 11.5.sp,
                                        color = Color.White.copy(alpha = if (timelineFocused || scrubMs != null) 0.88f else 0.44f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (finishLabel.isNotEmpty()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(start = 12.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Schedule,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.70f),
                                            modifier = Modifier.size(15.dp),
                                        )
                                        androidx.compose.material3.Text(
                                            text = finishLabel,
                                            style = TextStyle(
                                                fontFamily = AppFonts.Body,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                                color = Color.White.copy(alpha = 0.86f),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Cinema Control Dock: Left Transport + Right Borderless Frosted Tools
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Left Transport
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!session.isLive) {
                                OsdCircleIconButton(
                                    icon = Icons.Default.Replay10,
                                    contentDescription = "Reculer de 10 s",
                                    onClick = {
                                        cancelScrubNow()
                                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                                        player.seekTo(target)
                                        posMs = target
                                        bumpHud(true)
                                    },
                                )
                            }
                            OsdHeroPlayButton(
                                isPlaying = isPlaying,
                                modifier = Modifier.focusRequester(playBtnFocus),
                                onClick = {
                                    if (player.isPlaying) player.pause() else player.play()
                                    bumpHud(true)
                                },
                            )
                            if (!session.isLive) {
                                OsdCircleIconButton(
                                    icon = Icons.Default.Forward10,
                                    contentDescription = "Avancer de 10 s",
                                    onClick = {
                                        cancelScrubNow()
                                        val target = (player.currentPosition + 10_000L).coerceAtMost(durMs.coerceAtLeast(player.currentPosition))
                                        player.seekTo(target)
                                        posMs = target
                                        bumpHud(true)
                                    },
                                )
                            }
                            if (session.nextEpisode != null) {
                                OsdToolPill(
                                    label = "Suivant",
                                    icon = Icons.Default.SkipNext,
                                    onClick = {
                                        bumpHud(true)
                                        session.nextEpisode.invoke()
                                    },
                                )
                            }
                            if (session.isLive) {
                                if (session.onPrevChannel != null) {
                                    OsdToolPill(label = "CH −", compact = true, onClick = { session.onPrevChannel.invoke() })
                                }
                                if (session.onNextChannel != null) {
                                    OsdToolPill(label = "CH +", compact = true, onClick = { session.onNextChannel.invoke() })
                                }
                                if (session.onLastChannel != null) {
                                    OsdToolPill(
                                        label = "Préc.",
                                        icon = Icons.Default.History,
                                        compact = true,
                                        onClick = { session.onLastChannel.invoke() },
                                    )
                                }
                                OsdToolPill(
                                    label = "Guide",
                                    icon = Icons.AutoMirrored.Filled.ViewList,
                                    active = activePanel == TrackPanel.EPG_OVERLAY,
                                    onClick = { openLiveEpgOverlay() },
                                )
                                if (session.channels.size > 1) {
                                    OsdToolPill(
                                        label = "Chaînes",
                                        icon = Icons.Default.LiveTv,
                                        active = activePanel == TrackPanel.CHANNELS,
                                        onClick = {
                                            activePanel = if (activePanel == TrackPanel.CHANNELS) TrackPanel.NONE else TrackPanel.CHANNELS
                                            bumpHud(true)
                                        },
                                    )
                                }
                                OsdToolPill(
                                    label = if (activeRecording != null) "STOP" else "REC",
                                    icon = if (activeRecording != null) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                                    active = activeRecording != null,
                                    compact = true,
                                    onClick = { toggleLiveRecording() },
                                )
                            }
                        }

                        // Right Borderless Frosted Tools (horizontally scrollable on narrow mobile screens)
                        Row(
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (session.episodes.size > 1 && session.onPickEpisode != null) {
                                OsdToolPill(
                                    label = "Épisodes",
                                    icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                                    active = activePanel == TrackPanel.EPISODES,
                                    onClick = {
                                        activePanel = if (activePanel == TrackPanel.EPISODES) TrackPanel.NONE else TrackPanel.EPISODES
                                        bumpHud(true)
                                    },
                                )
                            }
                            OsdToolPill(
                                label = "Sources",
                                icon = Icons.Default.Layers,
                                active = activePanel == TrackPanel.SOURCES,
                                onClick = {
                                    activePanel = if (activePanel == TrackPanel.SOURCES) TrackPanel.NONE else TrackPanel.SOURCES
                                    bumpHud(true)
                                },
                            )
                            OsdToolPill(
                                label = "Audio",
                                icon = Icons.AutoMirrored.Filled.VolumeUp,
                                active = activePanel == TrackPanel.AUDIO,
                                onClick = {
                                    activePanel = if (activePanel == TrackPanel.AUDIO) TrackPanel.NONE else TrackPanel.AUDIO
                                    bumpHud(true)
                                },
                            )
                            OsdToolPill(
                                label = "Sous-titres",
                                icon = Icons.Default.ClosedCaption,
                                active = activePanel == TrackPanel.SUBTITLES,
                                onLongClick = { quickToggleSubtitles() },
                                onClick = {
                                    activePanel = if (activePanel == TrackPanel.SUBTITLES) TrackPanel.NONE else TrackPanel.SUBTITLES
                                    bumpHud(true)
                                },
                            )
                            OsdCircleIconButton(
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Ouvrir dans un lecteur externe / Cast",
                                onClick = { openInExternalPlayer() },
                            )
                            Box(
                                Modifier
                                    .padding(horizontal = 3.dp)
                                    .width(1.dp)
                                    .height(22.dp)
                                    .background(Color.White.copy(alpha = 0.18f)),
                            )
                            if (!session.isLive) {
                                OsdToolPill(
                                    label = "${speed}×",
                                    compact = true,
                                    active = activePanel == TrackPanel.SPEED || speed != 1.0f,
                                    onClick = {
                                        activePanel = if (activePanel == TrackPanel.SPEED) TrackPanel.NONE else TrackPanel.SPEED
                                        bumpHud(true)
                                    },
                                )
                            }
                            OsdCircleIconButton(
                                icon = Icons.Default.Bedtime,
                                contentDescription = if (nightMode) "Mode Nuit activé" else "Mode Nuit",
                                active = nightMode,
                                onClick = {
                                    nightMode = !nightMode
                                    TvStore.updateSettings { it.copy(nightAudioMode = nightMode) }
                                    fallbackNotice = if (nightMode) "Mode Nuit Audio activé" else "Mode Nuit Audio désactivé"
                                    bumpHud(true)
                                },
                            )
                            OsdToolPill(
                                label = resizeModes[resizeIndex].second,
                                icon = Icons.Default.AspectRatio,
                                compact = true,
                                onClick = {
                                    resizeIndex = (resizeIndex + 1) % resizeModes.size
                                    fallbackNotice = "Format : ${resizeModes[resizeIndex].second}"
                                    bumpHud(true)
                                },
                            )
                            OsdCircleIconButton(
                                icon = Icons.Default.Info,
                                contentDescription = "Stats for Nerds",
                                active = showStats,
                                onClick = {
                                    showStats = !showStats
                                    TvStore.updateSettings { it.copy(statsForNerds = showStats) }
                                    bumpHud(true)
                                },
                            )
                        }
                    }
                }
            }
        }

        // Right Cinema Slide-Over Panels (Sources, Audio, Subtitles + Delay + OpenSubtitles, Episodes, Speed, Channels)
        if (activePanel != TrackPanel.NONE) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = 24.dp, end = 32.dp, bottom = 152.dp)
                    .widthIn(min = 320.dp, max = 430.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF20C0E16))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { bumpHud(true) }
                    .padding(18.dp),
            ) {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val panelTitle = when (activePanel) {
                        TrackPanel.SOURCES -> "Sources (${session.links.size})"
                        TrackPanel.AUDIO -> "Audio"
                        TrackPanel.SUBTITLES -> "Sous-titres"
                        TrackPanel.SPEED -> "Vitesse de lecture"
                        TrackPanel.EPISODES -> "Épisodes (${session.episodes.size})"
                        TrackPanel.CHANNELS -> "Chaînes TV (${session.channels.size})"
                        TrackPanel.EPG_OVERLAY -> "Guide EPG en direct"
                        TrackPanel.NONE -> ""
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            panelTitle,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        OsdCircleIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Fermer",
                            frosted = true,
                            sizeDp = 36,
                            onClick = { activePanel = TrackPanel.NONE },
                        )
                    }

                    when (activePanel) {
                        TrackPanel.SOURCES -> {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                itemsIndexed(session.links) { idx, link ->
                                    val selected = idx == sourceIndex
                                    OsdPanelRow(
                                        label = link.name,
                                        trailingBadge = when {
                                            selected -> "Actif"
                                            link.quality > 0 -> "${link.quality}p"
                                            else -> null
                                        },
                                        selected = selected,
                                        modifier = if (idx == 0) Modifier.focusRequester(panelFocus) else Modifier,
                                        onClick = {
                                            failedSources.clear()
                                            sourceIndex = idx
                                            TvStore.setPreferredSource(session.apiName, session.itemUrl, link.name)
                                            activePanel = TrackPanel.NONE
                                        },
                                    )
                                }
                            }
                        }

                        TrackPanel.SPEED -> {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                itemsIndexed(speedOptions) { idx, spd ->
                                    val selected = speed == spd
                                    OsdPanelRow(
                                        label = "${spd}×",
                                        trailingBadge = if (selected) "Actif" else null,
                                        selected = selected,
                                        modifier = if (idx == 0) Modifier.focusRequester(panelFocus) else Modifier,
                                        onClick = {
                                            speed = spd
                                            TvStore.updateSettings { it.copy(playbackSpeed = spd) }
                                            activePanel = TrackPanel.NONE
                                        },
                                    )
                                }
                            }
                        }

                        TrackPanel.AUDIO -> {
                            val opts = remember(tracks) { extractTrackOptions(tracks, C.TRACK_TYPE_AUDIO) }
                            // Real-time Audio Lip-Sync Delay (-50 ms / 0 ms / +50 ms)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "Synchro audio : ${formatAudioDelayMs(audioDelayMs)}",
                                    color = CsColors.TextMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                OsdToolPill(label = "−50 ms", compact = true, onClick = { adjustAudioDelay(-50L) })
                                OsdToolPill(label = "0 ms", compact = true, onClick = { adjustAudioDelay(0L, reset = true) })
                                OsdToolPill(label = "+50 ms", compact = true, onClick = { adjustAudioDelay(50L) })
                            }
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))

                            if (opts.isEmpty()) {
                                Box(Modifier.weight(1f).padding(8.dp)) {
                                    Text("Piste audio par défaut uniquement.", color = CsColors.TextMuted, fontSize = 13.5.sp)
                                }
                            } else {
                                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    itemsIndexed(opts) { idx, opt ->
                                        OsdPanelRow(
                                            label = opt.label,
                                            trailingBadge = if (opt.selected) "Actif" else null,
                                            selected = opt.selected,
                                            modifier = if (idx == 0) Modifier.focusRequester(panelFocus) else Modifier,
                                            onClick = {
                                                opt.group?.let { g ->
                                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, listOf(opt.trackIndex)))
                                                        .build()
                                                }
                                                activePanel = TrackPanel.NONE
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        TrackPanel.SUBTITLES -> {
                            val opts = remember(tracks) { extractTrackOptions(tracks, C.TRACK_TYPE_TEXT) }
                            val disabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)

                            // Real-time subtitle sync delay bar (-0.5 s / 0 s / +0.5 s)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "Décalage : ${formatSubDelay(subDelaySec)}",
                                    color = CsColors.TextMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                OsdToolPill(label = "−0,5 s", compact = true, onClick = { adjustSubDelay(-0.5f) })
                                OsdToolPill(label = "0 s", compact = true, onClick = { adjustSubDelay(0f, reset = true) })
                                OsdToolPill(label = "+0,5 s", compact = true, onClick = { adjustSubDelay(0.5f) })
                            }
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))

                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                item {
                                    OsdPanelRow(
                                        label = "Désactivés",
                                        trailingBadge = if (disabled) "Actif" else null,
                                        selected = disabled,
                                        modifier = Modifier.focusRequester(panelFocus),
                                        onClick = {
                                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            activePanel = TrackPanel.NONE
                                        },
                                    )
                                }
                                if (!session.isLive) {
                                    item {
                                        OsdPanelRow(
                                            label = if (onlineSubsLoading) "Recherche OpenSubtitles…" else "↻ Rechercher des sous-titres en ligne",
                                            selected = false,
                                            leadingIcon = Icons.Default.Refresh,
                                            onClick = { fetchOnlineSubtitlesNow() },
                                        )
                                    }
                                }
                                itemsIndexed(opts) { _, opt ->
                                    val isActive = !disabled && opt.selected
                                    OsdPanelRow(
                                        label = opt.label,
                                        trailingBadge = if (isActive) "Actif" else null,
                                        selected = isActive,
                                        onClick = {
                                            opt.group?.let { g ->
                                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, listOf(opt.trackIndex)))
                                                    .build()
                                            }
                                            activePanel = TrackPanel.NONE
                                        },
                                    )
                                }
                            }
                        }

                        TrackPanel.EPISODES -> {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                itemsIndexed(session.episodes) { idx, ep ->
                                    val active = idx == session.currentEpisodeIndex
                                    val lbl = buildString {
                                        append(ep.label)
                                        if (!ep.title.isNullOrBlank()) append(" · ${ep.title}")
                                    }
                                    OsdPanelRow(
                                        label = lbl,
                                        trailingBadge = if (active) "En cours" else null,
                                        selected = active,
                                        modifier = if (idx == 0) Modifier.focusRequester(panelFocus) else Modifier,
                                        onClick = {
                                            activePanel = TrackPanel.NONE
                                            session.onPickEpisode?.invoke(idx)
                                        },
                                    )
                                }
                            }
                        }

                        TrackPanel.CHANNELS -> {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                itemsIndexed(session.channels.take(150)) { idx, ch ->
                                    val active = idx == session.currentChannelIndex
                                    OsdPanelRow(
                                        label = "${idx + 1}. ${ch.name}",
                                        trailingBadge = if (active) "En direct" else null,
                                        selected = active,
                                        modifier = if (idx == 0) Modifier.focusRequester(panelFocus) else Modifier,
                                        onClick = {
                                            activePanel = TrackPanel.NONE
                                            session.onPickChannel?.invoke(idx)
                                        },
                                    )
                                }
                            }
                        }

                        TrackPanel.EPG_OVERLAY -> {
                            val slots: List<LiveEpgSlot> = liveEpgList.ifEmpty {
                                session.channels.mapIndexed { idx, ch ->
                                    LiveEpgSlot(
                                        channelIndex = idx,
                                        channelName = ch.name,
                                        group = ch.group.orEmpty(),
                                        currentTitle = if (idx == session.currentChannelIndex) session.liveProgramLabel else null,
                                    )
                                }
                            }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(slots.take(150)) { idx, slot ->
                                    val active = slot.channelIndex == session.currentChannelIndex
                                    TvFocusBox(
                                        onClick = {
                                            activePanel = TrackPanel.NONE
                                            session.onPickChannel?.invoke(slot.channelIndex)
                                        },
                                        containerColor = if (active) CsColors.Primary.copy(alpha = 0.28f) else CsColors.SurfaceHigh.copy(alpha = 0.78f),
                                        focusedColor = CsColors.Primary.copy(alpha = 0.45f),
                                        unfocusedBorderColor = if (active) CsColors.Primary else Color.White.copy(alpha = 0.10f),
                                        focusScale = 1.02f,
                                        modifier = (if (idx == 0) Modifier.focusRequester(panelFocus) else Modifier).fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                androidx.compose.material3.Text(
                                                    "${slot.channelIndex + 1}",
                                                    color = CsColors.Primary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                androidx.compose.material3.Text(
                                                    slot.channelName,
                                                    color = Color.White,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (!slot.currentTime.isNullOrBlank()) {
                                                    androidx.compose.material3.Text(slot.currentTime, color = CsColors.TextMuted, fontSize = 10.5.sp)
                                                }
                                            }
                                            if (!slot.currentTitle.isNullOrBlank()) {
                                                androidx.compose.material3.Text(
                                                    "En cours : ${slot.currentTitle}",
                                                    color = Color(0xFFE0E0EA),
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (!slot.nextTitle.isNullOrBlank()) {
                                                androidx.compose.material3.Text(
                                                    "Ensuite : ${slot.nextTitle}",
                                                    color = CsColors.TextMuted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (slot.progress > 0f) {
                                                LinearProgressIndicator(
                                                    progress = { slot.progress },
                                                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                                                    color = CsColors.Primary,
                                                    trackColor = Color.White.copy(alpha = 0.20f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        TrackPanel.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun CinemaTimelineBar(
    displayMs: Long,
    durationMs: Long,
    isScrubbing: Boolean,
    scrubStepLabel: String,
    onFocusedChange: (Boolean) -> Unit,
    onActivate: () -> Unit,
    onTouchScrub: (Long) -> Unit,
    onTouchCommit: (Long) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { onFocusedChange(focused) }

    val active = focused || isScrubbing
    val trackHeight by animateDpAsState(if (active) 9.dp else 5.dp, label = "trackH")
    val thumbSize by animateDpAsState(if (active) 20.dp else 14.dp, label = "thumbSz")
    val pct = if (durationMs > 0L) (displayMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    var barWidthPx by remember { mutableIntStateOf(1) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isScrubbing) 56.dp else 28.dp),
    ) {
        val totalWidthDp = maxWidth

        // Floating scrub preview pill above thumb
        if (isScrubbing && durationMs > 0L) {
            val bubbleText = formatMs(displayMs) + if (scrubStepLabel.isNotEmpty()) "  ($scrubStepLabel)" else ""
            val clampedPct = pct.coerceIn(0.08f, 0.92f)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (totalWidthDp * clampedPct - 66.dp).coerceIn(0.dp, (totalWidthDp - 140.dp).coerceAtLeast(0.dp)))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xF20E0F16))
                    .border(1.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                androidx.compose.material3.Text(
                    text = bubbleText,
                    style = TextStyle(
                        fontFamily = AppFonts.Display,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                        color = Color.White,
                    ),
                    maxLines = 1,
                )
            }
        }

        // Interactive bar track (D-Pad focusable + Touch tap & drag)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
                .focusable(interactionSource = interaction)
                .clickable(interactionSource = interaction, indication = null, onClick = onActivate)
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs > 0L) {
                            val frac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            onTouchCommit((frac * durationMs).toLong())
                        }
                    }
                }
                .pointerInput(durationMs) {
                    var lastDragMs = 0L
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (durationMs > 0L) {
                                val frac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                                lastDragMs = (frac * durationMs).toLong()
                                onTouchScrub(lastDragMs)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            if (durationMs > 0L) {
                                val frac = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                                lastDragMs = (frac * durationMs).toLong()
                                onTouchScrub(lastDragMs)
                            }
                        },
                        onDragEnd = {
                            if (durationMs > 0L) onTouchCommit(lastDragMs)
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // Track background
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = if (active) 0.34f else 0.24f)),
            ) {
                // Active fill
                Box(
                    modifier = Modifier
                        .fillMaxWidth(pct)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (active) Brush.horizontalGradient(listOf(Color.White, Color.White))
                            else Brush.horizontalGradient(listOf(CsColors.Primary, Color(0xFF8C9EFF))),
                        ),
                )
            }

            // Circular thumb
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            ((barWidthPx * pct) - (thumbSize.toPx() / 2f))
                                .roundToInt()
                                .coerceIn(0, (barWidthPx - thumbSize.toPx().roundToInt()).coerceAtLeast(0)),
                            0,
                        )
                    }
                    .size(thumbSize)
                    .shadow(if (active) 10.dp else 4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
                    .then(
                        if (active) Modifier.border(3.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                        else Modifier,
                    ),
            )
        }
    }
}

@Composable
private fun OsdHeroPlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.10f else 1f, label = "playScale")
    Box(
        modifier = modifier
            .scale(scale)
            .size(54.dp)
            .shadow(if (focused) 14.dp else 8.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.White)
            .border(
                BorderStroke(if (focused) 3.dp else 0.dp, if (focused) CsColors.Primary else Color.Transparent),
                CircleShape,
            )
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Lecture",
            tint = Color(0xFF09090D),
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun OsdCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    frosted: Boolean = false,
    sizeDp: Int = 42,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "iconScale")
    val bg = when {
        focused -> Color.White.copy(alpha = 0.22f)
        active -> Color.White.copy(alpha = 0.14f)
        frosted -> Color.White.copy(alpha = 0.09f)
        else -> Color.Transparent
    }
    val borderColor = when {
        focused -> Color.White
        frosted -> Color.White.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .scale(scale)
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(if (focused) 1.8.dp else 1.dp, borderColor), CircleShape)
            .focusable(interactionSource = interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (focused || active) Color.White else Color.White.copy(alpha = 0.86f),
            modifier = Modifier.size((sizeDp * 0.54f).dp),
        )
        if (active) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(CsColors.Primary),
            )
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OsdToolPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    compact: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "toolScale")
    val bg = when {
        focused -> Color.White.copy(alpha = 0.22f)
        active -> Color.White.copy(alpha = 0.15f)
        else -> Color.Transparent
    }
    Row(
        modifier = modifier
            .scale(scale)
            .height(40.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(
                BorderStroke(if (focused) 1.8.dp else 1.dp, if (focused) Color.White else Color.Transparent),
                RoundedCornerShape(999.dp),
            )
            .focusable(interactionSource = interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = if (compact) 11.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (focused || active) Color.White else Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(18.dp),
            )
        }
        androidx.compose.material3.Text(
            text = label,
            style = TextStyle(
                fontFamily = AppFonts.Body,
                fontSize = 13.sp,
                fontWeight = if (focused || active) FontWeight.SemiBold else FontWeight.Medium,
                fontFeatureSettings = if (compact) "tnum" else null,
                color = if (focused || active) Color.White else Color.White.copy(alpha = 0.88f),
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun OsdPanelRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingBadge: String? = null,
    leadingIcon: ImageVector? = null,
) {
    TvFocusBox(
        onClick = onClick,
        containerColor = if (selected) CsColors.Primary.copy(alpha = 0.28f) else CsColors.SurfaceHigh,
        focusedColor = CsColors.Primary.copy(alpha = 0.45f),
        unfocusedBorderColor = if (selected) CsColors.Primary else Color.Transparent,
        focusScale = 1.02f,
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
            androidx.compose.material3.Text(
                text = label,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!trailingBadge.isNullOrBlank()) {
                val isOk = selected
                androidx.compose.material3.Text(
                    text = trailingBadge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isOk) Color(0xFF81C784) else CsColors.Primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isOk) Color(0x3D4CAF50) else CsColors.Primary.copy(alpha = 0.18f))
                        .border(1.dp, if (isOk) Color(0x734CAF50) else Color.Transparent, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun extractTrackOptions(tracks: Tracks, trackType: Int): List<ExoTrackOption> {
    val out = mutableListOf<ExoTrackOption>()
    for (group in tracks.groups) {
        if (group.type != trackType) continue
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val fmt = group.getTrackFormat(i)
            val parts = listOfNotNull(
                fmt.label?.takeIf { it.isNotBlank() },
                fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(),
                fmt.channelCount.takeIf { it > 0 && trackType == C.TRACK_TYPE_AUDIO }?.let { "${it}ch" },
            )
            val label = parts.joinToString(" · ").ifBlank { "Piste ${out.size + 1}" }
            out += ExoTrackOption(label, group, i, group.isTrackSelected(i))
        }
    }
    return out
}
