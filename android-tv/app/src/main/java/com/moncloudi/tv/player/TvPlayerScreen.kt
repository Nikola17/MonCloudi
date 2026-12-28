package com.moncloudi.tv.player

import android.graphics.Typeface
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.providers.TvMediaServerSync
import com.moncloudi.tv.ui.CsColors
import com.moncloudi.tv.ui.Text
import com.moncloudi.tv.ui.TvButton
import com.moncloudi.tv.ui.TvFocusBox
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private enum class TrackPanel { NONE, SOURCES, AUDIO, SUBTITLES, SPEED }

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
 * Fullscreen Android TV Media3 ExoPlayer v3.8 with PC feature parity:
 * - Custom HTTP headers (`Referer`, `User-Agent`, `Cookie`) via OkHttpDataSource
 * - Automatic multi-source fallback when a link fails
 * - Playback speed (0.5x..2.0x), Aspect/Resize mode (Fit/Zoom/Fill), Audio & Subtitle track pickers
 * - Real-time PC Subtitle Style (`CaptionStyleCompat` size, color, outline, background, bold)
 * - 10-second Next Episode countdown card + auto-watched tracking
 * - Live TV channel zapping (CH+/CH- hardware keys + HUD buttons + live EPG programme pill)
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayerScreen(
    session: PlaySession,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val settings = TvStore.settings
    var sourceIndex by remember(session) { mutableIntStateOf(session.initialSourceIndex.coerceIn(0, (session.links.size - 1).coerceAtLeast(0))) }
    val failedSources = remember(session) { mutableSetOf<Int>() }
    var hudVisible by remember { mutableStateOf(true) }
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
    val providerRef = remember(session.apiName) { TvPluginManager.providers.firstOrNull { it.name == session.apiName } }

    val rootFocus = remember { FocusRequester() }
    val playBtnFocus = remember { FocusRequester() }
    val currentLink = session.links.getOrNull(sourceIndex) ?: session.links.first()

    val okHttp = remember {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val player = remember(session) {
        ExoPlayer.Builder(context).build().apply {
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
            delay(3_000)
            fallbackNotice = null
        }
    }

    // Load or switch active source with exact headers + external subtitles
    LaunchedEffect(session, sourceIndex) {
        errorMsg = null
        isBuffering = true
        val headers = buildMap {
            put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            putAll(currentLink.headers)
            if (currentLink.referer.isNotBlank() && !containsKey("Referer")) {
                put("Referer", currentLink.referer)
            }
        }
        val factory = DefaultMediaSourceFactory(
            OkHttpDataSource.Factory(okHttp).setDefaultRequestProperties(headers),
        )
        val subConfigs = session.subtitles.map { sub ->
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

        val keepPositionMs = if (posMs > 3_000L && !session.isLive) posMs else (session.resumeFromSec * 1000).toLong()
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
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    val d = player.duration
                    if (d > 0) durMs = d
                }
                if (state == Player.STATE_ENDED && !session.isLive) {
                    // Never mark short (<30 s) broken/error videos as watched or trigger an infinite next-episode loop.
                    if (player.duration >= 30_000L) {
                        TvStore.setWatched(session.apiName, session.episodeData, true)
                        if (TvStore.settings.autoPlayNextEpisode && session.nextEpisode != null) {
                            session.nextEpisode.invoke()
                        } else {
                            hudVisible = true
                        }
                    } else {
                        errorMsg = "Vidéo trop courte ou invalide — choisissez une autre source."
                        hudVisible = true
                    }
                }
            }

            override fun onTracksChanged(t: Tracks) {
                tracks = t
            }

            override fun onPlayerError(error: PlaybackException) {
                TvLogger.error("ExoPlayer error on ${currentLink.name}", error)
                // Auto-fallback : on ne revient jamais sur une source déjà en échec dans cette session.
                // failedSources n'est PAS réinitialisé sur STATE_READY (sinon boucle infinie entre sources).
                failedSources += sourceIndex
                val nextIdx = (1 until session.links.size)
                    .map { (sourceIndex + it) % session.links.size }
                    .firstOrNull { it !in failedSources }
                if (nextIdx != null) {
                    fallbackNotice = "Source « ${currentLink.name} » en échec — bascule sur ${session.links[nextIdx].name}…"
                    sourceIndex = nextIdx
                } else {
                    errorMsg = "Erreur lecture (${error.errorCodeName}) : ${error.cause?.localizedMessage ?: error.localizedMessage ?: "flux illisible"}"
                    hudVisible = true
                }
            }
        }
        player.addListener(listener)
        onDispose {
            runCatching { enhancer?.release(); enhancer = null }
            if (!session.isLive && player.duration > 10_000L && player.currentPosition > 5_000L) {
                val pSec = player.currentPosition / 1000.0
                val dSec = player.duration / 1000.0
                TvStore.updateProgress(session.apiName, session.episodeData, pSec, dSec)
                TvMediaServerSync.report(providerRef, session.episodeData, pSec, dSec, "stopped")
            }
            TvStore.flushWrites() // écriture immédiate (sur IO) de la progression à la fermeture
            player.removeListener(listener)
            player.release()
        }
    }

    // Periodic position & progress saver (+ Plex/Jellyfin reporting)
    LaunchedEffect(player) {
        var tick = 0
        while (true) {
            delay(1_000)
            posMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d > 0) durMs = d
            tick++
            if (!session.isLive && tick % 8 == 0 && durMs > 10_000L && posMs > 5_000L) {
                TvStore.updateProgress(session.apiName, session.episodeData, posMs / 1000.0, durMs / 1000.0)
                TvMediaServerSync.report(providerRef, session.episodeData, posMs / 1000.0, durMs / 1000.0, if (isPlaying) "playing" else "paused")
            }
        }
    }

    // Auto-hide HUD after 5 s of playback
    LaunchedEffect(hudVisible, isPlaying, activePanel) {
        if (hudVisible && isPlaying && activePanel == TrackPanel.NONE && errorMsg == null) {
            delay(5_000)
            hudVisible = false
        }
    }

    LaunchedEffect(hudVisible, activePanel) {
        if (hudVisible && activePanel == TrackPanel.NONE) {
            runCatching { playBtnFocus.requestFocus() }
        } else if (!hudVisible) {
            runCatching { rootFocus.requestFocus() }
        }
    }

    BackHandler {
        when {
            activePanel != TrackPanel.NONE -> activePanel = TrackPanel.NONE
            hudVisible && isPlaying && errorMsg == null -> hudVisible = false
            else -> onClose()
        }
    }

    val remainingSec = if (!session.isLive && durMs > 20_000L) ((durMs - posMs) / 1000L).coerceAtLeast(0L) else Long.MAX_VALUE
    val showNextCard = !nextCountdownDismissed && session.nextEpisode != null && TvStore.settings.autoPlayNextEpisode && remainingSec in 1L..15L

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
                if (activePanel != TrackPanel.NONE) activePanel = TrackPanel.NONE
                else hudVisible = !hudVisible
            }
            .onPreviewKeyEvent { keyEvent ->
                val native = keyEvent.nativeKeyEvent
                if (native.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (native.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        when {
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
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (player.isPlaying) player.pause() else player.play()
                        hudVisible = true
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (!hudVisible) {
                            if (player.isPlaying) player.pause() else player.play()
                            hudVisible = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        if ((!hudVisible || native.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) && !session.isLive) {
                            val step = when {
                                native.repeatCount >= 10 -> 600_000L
                                native.repeatCount >= 5 -> 300_000L
                                native.repeatCount >= 2 -> 120_000L
                                else -> 30_000L
                            }
                            val target = (player.currentPosition - step).coerceAtLeast(0L)
                            player.seekTo(target)
                            posMs = target
                            hudVisible = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if ((!hudVisible || native.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) && !session.isLive) {
                            val step = when {
                                native.repeatCount >= 10 -> 600_000L
                                native.repeatCount >= 5 -> 300_000L
                                native.repeatCount >= 2 -> 120_000L
                                else -> 30_000L
                            }
                            val target = (player.currentPosition + step).coerceAtMost(durMs.coerceAtLeast(player.currentPosition))
                            player.seekTo(target)
                            posMs = target
                            hudVisible = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> {
                        if (!hudVisible) {
                            hudVisible = true
                            true
                        } else false
                    }
                    else -> false
                }
            },
    ) {
        // ExoPlayer hardware surface with real-time PC Subtitle Style + Resize mode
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

        fallbackNotice?.let { notice ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CsColors.SurfaceHigh.copy(alpha = 0.94f))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(notice, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Stats for Nerds overlay (resolution, FPS, codecs, bitrate, buffer)
        if (showStats) {
            val vf = player.videoFormat
            val af = player.audioFormat
            val bufSec = ((player.bufferedPosition - posMs).coerceAtLeast(0L)) / 1000.0
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 84.dp, end = 28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                androidx.compose.material3.Text("Stats for Nerds", color = CsColors.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                androidx.compose.material3.Text("Vidéo : ${vf?.width ?: "?"}×${vf?.height ?: "?"} · ${vf?.frameRate?.takeIf { it > 0 }?.let { "%.2f fps".format(it) } ?: "—"} · ${vf?.sampleMimeType ?: "—"}", color = Color.White, fontSize = 11.sp)
                androidx.compose.material3.Text("Audio : ${af?.sampleMimeType ?: "—"} · ${af?.channelCount?.takeIf { it > 0 } ?: "?"}ch · ${if (nightMode) "Mode Nuit ON" else "Standard"}", color = Color.White, fontSize = 11.sp)
                androidx.compose.material3.Text("Débit : ${vf?.bitrate?.takeIf { it > 0 }?.let { "%.1f Mbit/s".format(it / 1_000_000.0) } ?: "—"} · Buffer : %.1f s".format(bufSec), color = CsColors.TextMuted, fontSize = 11.sp)
            }
        }

        // Universal Skip Intro / Credits Netflix-style button (Plex & Jellyfin markers)
        val activeSkip = remember(posMs, session.skipSegments) {
            val sec = posMs / 1000.0
            session.skipSegments.firstOrNull { sec in it.start..(it.stop - 0.5) }
        }
        if (activeSkip != null && activePanel == TrackPanel.NONE) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 144.dp)) {
                val lbl = when (activeSkip.kind) {
                    "ed" -> "Passer le générique"
                    "recap" -> "Passer le récap"
                    else -> "Passer l'intro"
                }
                TvButton(lbl, whiteHero = true, onClick = {
                    player.seekTo((activeSkip.stop * 1000.0).toLong())
                })
            }
        }

        // Next Episode 10-second countdown overlay (exact Netflix / PC feel)
        AnimatedVisibility(
            visible = showNextCard && activePanel == TrackPanel.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 152.dp),
        ) {
            Column(
                modifier = Modifier
                    .width(340.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(CsColors.Surface.copy(alpha = 0.95f))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Épisode suivant dans ${remainingSec} s", color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                session.nextEpisodeTitle?.let {
                    Text(it, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvButton("Lire maintenant", whiteHero = true, onClick = { session.nextEpisode?.invoke() }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                    TvButton("Rester", onClick = { nextCountdownDismissed = true }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }

        // Error recovery overlay
        errorMsg?.let { msg ->
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.80f)), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(CsColors.Surface).padding(28.dp).width(560.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Lecture impossible", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(msg, color = CsColors.TextMuted, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (session.links.size > 1) {
                            TvButton("Source suivante", primary = true, onClick = {
                                failedSources.clear() // choix manuel : réinitialise le suivi automatique
                                sourceIndex = (sourceIndex + 1) % session.links.size
                            })
                        }
                        TvButton("Réessayer", onClick = {
                            errorMsg = null
                            failedSources.remove(sourceIndex) // l'utilisateur demande explicitement de retenter cette source
                            player.prepare()
                            player.play()
                        })
                        TvButton("Fermer", onClick = onClose)
                    }
                }
            }
        }

        // Main D-Pad HUD
        AnimatedVisibility(visible = hudVisible && errorMsg == null, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                // Top bar: Back + Title + Live EPG pill + Source badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.88f), Color.Transparent)))
                        .padding(horizontal = 32.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TvButton("Retour", onClick = onClose, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) { fg ->
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = fg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(session.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(session.subtitle, session.liveProgramLabel).joinToString("  •  ")
                        if (sub.isNotBlank()) {
                            Text(sub, color = CsColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (session.isLive) {
                        androidx.compose.material3.Text(
                            "● EN DIRECT",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(CsColors.Error).padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    androidx.compose.material3.Text(
                        currentLink.name,
                        color = CsColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }

                // Bottom controls bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))))
                        .padding(horizontal = 32.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!session.isLive && durMs > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            androidx.compose.material3.Text(formatMs(posMs), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Slider(
                                value = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { frac ->
                                    val target = (frac * durMs).toLong()
                                    posMs = target
                                    player.seekTo(target)
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = CsColors.Primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            androidx.compose.material3.Text(formatMs(durMs), color = CsColors.TextMuted, fontSize = 13.sp)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (session.isLive && session.onPrevChannel != null) {
                            TvButton("Ch. préc.", onClick = { session.onPrevChannel.invoke() }, padding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.SkipPrevious, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                        if (!session.isLive) {
                            TvButton("-5m", onClick = {
                                val target = (player.currentPosition - 300_000L).coerceAtLeast(0L)
                                player.seekTo(target)
                                posMs = target
                            }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp))
                            TvButton("-10s", onClick = {
                                val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                                player.seekTo(target)
                                posMs = target
                            }, padding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.FastRewind, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                        TvButton(
                            label = if (isPlaying) "Pause" else "Lecture",
                            whiteHero = true,
                            modifier = Modifier.focusRequester(playBtnFocus),
                            onClick = { if (player.isPlaying) player.pause() else player.play() },
                        ) { fg ->
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = fg, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(5.dp))
                        }
                        if (!session.isLive) {
                            TvButton("+10s", onClick = {
                                val target = (player.currentPosition + 10_000L).coerceAtMost(durMs.coerceAtLeast(player.currentPosition))
                                player.seekTo(target)
                                posMs = target
                            }, padding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.FastForward, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            TvButton("+5m", onClick = {
                                val target = (player.currentPosition + 300_000L).coerceAtMost(durMs.coerceAtLeast(player.currentPosition))
                                player.seekTo(target)
                                posMs = target
                            }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp))
                        }
                        if (session.isLive && session.onNextChannel != null) {
                            TvButton("Ch. suiv.", onClick = { session.onNextChannel.invoke() }, padding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.SkipNext, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                        if (session.nextEpisode != null) {
                            TvButton("Ép. suivant", onClick = { session.nextEpisode.invoke() }, padding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.SkipNext, null, tint = fg, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        if (!session.isLive) {
                            TvButton("${speed}×", onClick = { activePanel = TrackPanel.SPEED }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.Speed, null, tint = fg, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                        TvButton(if (nightMode) "Nuit ON" else "Mode Nuit", primary = nightMode, onClick = {
                            nightMode = !nightMode
                            TvStore.updateSettings { it.copy(nightAudioMode = nightMode) }
                        }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp))
                        TvButton(if (showStats) "Stats ON" else "Stats", primary = showStats, onClick = {
                            showStats = !showStats
                            TvStore.updateSettings { it.copy(statsForNerds = showStats) }
                        }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp))
                        TvButton(resizeModes[resizeIndex].second, onClick = { resizeIndex = (resizeIndex + 1) % resizeModes.size }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) { fg ->
                            Icon(Icons.Default.AspectRatio, null, tint = fg, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        TvButton("Audio", onClick = { activePanel = TrackPanel.AUDIO }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) { fg ->
                            Icon(Icons.Default.Audiotrack, null, tint = fg, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        TvButton("Sous-titres", onClick = { activePanel = TrackPanel.SUBTITLES }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) { fg ->
                            Icon(Icons.Default.ClosedCaption, null, tint = fg, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        if (session.links.size > 1) {
                            TvButton("Sources (${session.links.size})", onClick = { activePanel = TrackPanel.SOURCES }, padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) { fg ->
                                Icon(Icons.Default.Settings, null, tint = fg, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                    }
                }
            }
        }

        // Right slide-over panels (Sources, Audio, Subtitles, Speed)
        if (activePanel != TrackPanel.NONE) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(24.dp)
                    .width(420.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(CsColors.Surface.copy(alpha = 0.97f))
                    .padding(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val panelTitle = when (activePanel) {
                        TrackPanel.SOURCES -> "Sources vidéo (${session.links.size})"
                        TrackPanel.AUDIO -> "Pistes audio"
                        TrackPanel.SUBTITLES -> "Sous-titres"
                        TrackPanel.SPEED -> "Vitesse de lecture"
                        TrackPanel.NONE -> ""
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(panelTitle, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                        TvButton("Fermer", onClick = { activePanel = TrackPanel.NONE }, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                    }

                    when (activePanel) {
                        TrackPanel.SOURCES -> {
                            LazyColumn(Modifier.height(340.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(session.links) { idx, link ->
                                    val selected = idx == sourceIndex
                                    TvFocusBox(
                                        onClick = {
                                            failedSources.clear() // choix manuel : réinitialise le suivi automatique
                                            sourceIndex = idx
                                            TvStore.setPreferredSource(session.apiName, session.itemUrl, link.name)
                                            activePanel = TrackPanel.NONE
                                        },
                                        containerColor = if (selected) CsColors.Primary.copy(alpha = 0.35f) else CsColors.SurfaceHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            androidx.compose.material3.Text(link.name, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (link.quality > 0) androidx.compose.material3.Text("${link.quality}p", color = CsColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        TrackPanel.SPEED -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                speedOptions.forEach { spd ->
                                    TvButton("${spd}×", primary = speed == spd, modifier = Modifier.fillMaxWidth(), onClick = {
                                        speed = spd
                                        activePanel = TrackPanel.NONE
                                    })
                                }
                            }
                        }

                        TrackPanel.AUDIO -> {
                            val opts = remember(tracks) { extractTrackOptions(tracks, C.TRACK_TYPE_AUDIO) }
                            if (opts.isEmpty()) {
                                Text("Une seule piste audio détectée.", color = CsColors.TextMuted)
                            } else {
                                LazyColumn(Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(opts) { _, opt ->
                                        TvFocusBox(
                                            onClick = {
                                                opt.group?.let { g ->
                                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, listOf(opt.trackIndex)))
                                                        .build()
                                                }
                                                activePanel = TrackPanel.NONE
                                            },
                                            containerColor = if (opt.selected) CsColors.Primary.copy(alpha = 0.35f) else CsColors.SurfaceHigh,
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            androidx.compose.material3.Text(opt.label, color = Color.White, modifier = Modifier.padding(14.dp))
                                        }
                                    }
                                }
                            }
                        }

                        TrackPanel.SUBTITLES -> {
                            val opts = remember(tracks) { extractTrackOptions(tracks, C.TRACK_TYPE_TEXT) }
                            val disabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                            LazyColumn(Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    TvFocusBox(
                                        onClick = {
                                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            activePanel = TrackPanel.NONE
                                        },
                                        containerColor = if (disabled) CsColors.Primary.copy(alpha = 0.35f) else CsColors.SurfaceHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text("Désactivés", color = Color.White, modifier = Modifier.padding(14.dp))
                                    }
                                }
                                itemsIndexed(opts) { _, opt ->
                                    TvFocusBox(
                                        onClick = {
                                            opt.group?.let { g ->
                                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, listOf(opt.trackIndex)))
                                                    .build()
                                            }
                                            activePanel = TrackPanel.NONE
                                        },
                                        containerColor = if (!disabled && opt.selected) CsColors.Primary.copy(alpha = 0.35f) else CsColors.SurfaceHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        androidx.compose.material3.Text(opt.label, color = Color.White, modifier = Modifier.padding(14.dp))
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

private fun formatMs(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
