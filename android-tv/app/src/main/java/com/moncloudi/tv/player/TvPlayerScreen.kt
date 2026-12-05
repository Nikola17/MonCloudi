package com.moncloudi.tv.player

import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.moncloudi.tv.core.PlaySession
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.ui.TvButton
import com.moncloudi.tv.ui.TvColors
import com.moncloudi.tv.ui.TvFocusBox
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private enum class TrackPanel { NONE, SOURCES, AUDIO, SUBTITLES }

private data class ExoTrackOption(
    val label: String,
    val group: Tracks.Group?,
    val trackIndex: Int,
    val selected: Boolean,
)

/**
 * Fullscreen Android TV hardware-accelerated Media3 ExoPlayer with:
 * - Custom HTTP headers (`Referer`, `User-Agent`, `Cookie`) via OkHttpDataSource
 * - Native D-Pad remote controls (Center=Play/Pause, Left/Right=±10s, Up/Down=HUD, Back=Close)
 * - In-player Audio track, Subtitle track, and Source/Quality switchers
 * - Automatic watch-progress saving, resume, and next-episode trigger
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayerScreen(
    session: PlaySession,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var sourceIndex by remember(session) { mutableIntStateOf(0) }
    var hudVisible by remember { mutableStateOf(true) }
    var activePanel by remember { mutableStateOf(TrackPanel.NONE) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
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
            val audioLangs = TvStore.settings.audioLanguages.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
            val subLangs = TvStore.settings.subtitleLanguages.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toTypedArray()
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguages(*audioLangs)
                .setPreferredTextLanguages(*subLangs)
                .build()
        }
    }

    // Load or switch the active stream source with its exact HTTP headers + external subtitles.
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

        player.setMediaSource(factory.createMediaSource(itemBuilder.build()))
        player.prepare()
        if (sourceIndex == 0 && !session.isLive && session.resumeFromSec > 10.0) {
            player.seekTo((session.resumeFromSec * 1000.0).toLong())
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
                if (state == Player.STATE_ENDED && !session.isLive && TvStore.settings.autoPlayNextEpisode) {
                    session.nextEpisode?.invoke()
                }
            }

            override fun onTracksChanged(newTracks: Tracks) {
                tracks = newTracks
            }

            override fun onPlayerError(error: PlaybackException) {
                TvLogger.error("ExoPlayer error on ${currentLink.name}", error)
                if (sourceIndex + 1 < session.links.size) {
                    sourceIndex++
                } else {
                    errorMsg = "Erreur de lecture : ${error.localizedMessage ?: error.errorCodeName}"
                }
            }
        }
        player.addListener(listener)
        onDispose {
            val curSec = player.currentPosition / 1000.0
            val totalSec = player.duration.takeIf { it > 0 }?.div(1000.0) ?: 0.0
            if (!session.isLive && totalSec > 10.0) {
                TvStore.updateProgress(session.apiName, session.episodeData, curSec, totalSec)
            }
            player.removeListener(listener)
            player.release()
        }
    }

    // Periodic progress polling + HUD auto-hide while playing.
    LaunchedEffect(player, hudVisible, activePanel, isPlaying) {
        var idleTicks = 0
        while (true) {
            posMs = player.currentPosition.coerceAtLeast(0L)
            durMs = player.duration.coerceAtLeast(0L)
            if (!session.isLive && durMs > 10_000L && posMs > 5_000L && idleTicks % 10 == 0) {
                TvStore.updateProgress(session.apiName, session.episodeData, posMs / 1000.0, durMs / 1000.0)
            }
            if (hudVisible && activePanel == TrackPanel.NONE && isPlaying) {
                idleTicks++
                if (idleTicks >= 10) hudVisible = false
            } else {
                idleTicks = 0
            }
            delay(500)
        }
    }

    LaunchedEffect(hudVisible) {
        if (hudVisible && activePanel == TrackPanel.NONE) {
            runCatching { playBtnFocus.requestFocus() }
        } else if (!hudVisible) {
            runCatching { rootFocus.requestFocus() }
        }
    }

    fun collectTracks(type: Int): List<ExoTrackOption> {
        val list = mutableListOf<ExoTrackOption>()
        for (group in tracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val f = group.getTrackFormat(i)
                val label = listOfNotNull(
                    f.label?.takeIf { it.isNotBlank() },
                    f.language?.uppercase()?.takeIf { it.isNotBlank() && it != "UND" },
                    if (type == C.TRACK_TYPE_AUDIO && f.channelCount > 0) "${f.channelCount}ch" else null,
                ).distinct().joinToString(" · ").ifBlank { "Piste ${list.size + 1}" }
                list += ExoTrackOption(label, group, i, group.isTrackSelected(i))
            }
        }
        return list
    }

    BackHandler {
        when {
            activePanel != TrackPanel.NONE -> activePanel = TrackPanel.NONE
            else -> onClose()
        }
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
                if (activePanel != TrackPanel.NONE) activePanel = TrackPanel.NONE else hudVisible = !hudVisible
            }
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        if (activePanel != TrackPanel.NONE) {
                            activePanel = TrackPanel.NONE
                        } else if (hudVisible) {
                            hudVisible = false
                        } else {
                            onClose()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                        if (player.isPlaying) player.pause() else player.play()
                        hudVisible = true
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (!hudVisible) {
                            hudVisible = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        if (!hudVisible && !session.isLive) {
                            player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                            hudVisible = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if (!hudVisible && !session.isLive) {
                            player.seekTo((player.currentPosition + 10_000L).coerceAtMost(durMs.coerceAtLeast(player.currentPosition)))
                            hudVisible = true
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!hudVisible) {
                            hudVisible = true
                            true
                        } else false
                    }
                    else -> false
                }
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    keepScreenOn = true
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
        )

        if (isBuffering && errorMsg == null) {
            CircularProgressIndicator(
                color = TvColors.Primary,
                modifier = Modifier.align(Alignment.Center).size(56.dp),
            )
        }

        errorMsg?.let { err ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvColors.Surface.copy(alpha = 0.94f))
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(err, color = TvColors.Error, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (session.links.size > 1) {
                        TvButton("Changer de source", onClick = { activePanel = TrackPanel.SOURCES }, primary = true)
                    }
                    TvButton("Retour", onClick = onClose)
                }
            }
        }

        // Modern TV OSD overlay
        AnimatedVisibility(
            visible = hudVisible && activePanel == TrackPanel.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Top title bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                        .padding(horizontal = 36.dp, vertical = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TvFocusBox(onClick = onClose, shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Color.White, modifier = Modifier.padding(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(session.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val subLine = listOfNotNull(
                            session.subtitle,
                            currentLink.name,
                            if (currentLink.quality > 0) "${currentLink.quality}p" else null,
                        ).joinToString(" · ")
                        Text(subLine, fontSize = 14.sp, color = TvColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (session.isLive) {
                        Text(
                            "● EN DIRECT",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(TvColors.Error).padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                // Bottom seekbar & D-Pad action controls
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))))
                        .padding(horizontal = 36.dp, vertical = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (!session.isLive && durMs > 0L) {
                        val frac = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                        Slider(
                            value = frac,
                            onValueChange = { target ->
                                val seekMs = (target * durMs).toLong().coerceIn(0L, durMs)
                                posMs = seekMs
                                player.seekTo(seekMs)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = TvColors.Primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                            ),
                            modifier = Modifier.fillMaxWidth().height(28.dp),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatClock(posMs), color = Color.White, fontSize = 14.sp)
                            Text(formatClock(durMs), color = TvColors.TextMuted, fontSize = 14.sp)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!session.isLive) {
                            TvButton("-10s", onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
                                Icon(Icons.Default.FastRewind, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                        TvButton(
                            label = if (isPlaying) "Pause" else "Lecture",
                            onClick = { if (player.isPlaying) player.pause() else player.play() },
                            primary = true,
                            modifier = Modifier.focusRequester(playBtnFocus),
                        ) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        if (!session.isLive) {
                            TvButton("+10s", onClick = { player.seekTo((player.currentPosition + 10_000L).coerceAtMost(durMs.coerceAtLeast(player.currentPosition))) }) {
                                Icon(Icons.Default.FastForward, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                        session.nextEpisode?.let { next ->
                            TvButton("Épisode suivant", onClick = next) {
                                Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TvButton("Audio", onClick = { activePanel = TrackPanel.AUDIO }) {
                            Icon(Icons.Default.Audiotrack, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        TvButton("Sous-titres", onClick = { activePanel = TrackPanel.SUBTITLES }) {
                            Icon(Icons.Default.ClosedCaption, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        if (session.links.size > 1) {
                            TvButton("Sources (${session.links.size})", onClick = { activePanel = TrackPanel.SOURCES }) {
                                Icon(Icons.Default.Settings, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                        }
                    }
                }
            }
        }

        // Slide-over Audio / Subtitles / Sources selector panel
        if (activePanel != TrackPanel.NONE) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(32.dp)
                    .width(420.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvColors.Surface.copy(alpha = 0.96f))
                    .padding(22.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val heading = when (activePanel) {
                        TrackPanel.SOURCES -> "Sources (${session.links.size})"
                        TrackPanel.AUDIO -> "Pistes audio"
                        TrackPanel.SUBTITLES -> "Sous-titres"
                        TrackPanel.NONE -> ""
                    }
                    Text(heading, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)

                    when (activePanel) {
                        TrackPanel.SOURCES -> {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(340.dp)) {
                                itemsIndexed(session.links) { idx, link ->
                                    val selected = idx == sourceIndex
                                    TvFocusBox(
                                        onClick = {
                                            sourceIndex = idx
                                            activePanel = TrackPanel.NONE
                                        },
                                        containerColor = if (selected) TvColors.Primary.copy(alpha = 0.35f) else TvColors.SurfaceHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                (if (selected) "✓ " else "") + link.name,
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (link.quality > 0) {
                                                Text("${link.quality}p", color = TvColors.PrimarySoft, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        TrackPanel.AUDIO -> {
                            val opts = collectTracks(C.TRACK_TYPE_AUDIO)
                            if (opts.isEmpty()) {
                                Text("Une seule piste audio disponible.", color = TvColors.TextMuted)
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(320.dp)) {
                                    itemsIndexed(opts) { _, opt ->
                                        TvFocusBox(
                                            onClick = {
                                                opt.group?.let { g ->
                                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, opt.trackIndex))
                                                        .build()
                                                }
                                                activePanel = TrackPanel.NONE
                                            },
                                            containerColor = if (opt.selected) TvColors.Primary.copy(alpha = 0.35f) else TvColors.SurfaceHigh,
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            Text(
                                                (if (opt.selected) "✓ " else "") + opt.label,
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                modifier = Modifier.padding(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        TrackPanel.SUBTITLES -> {
                            val opts = collectTracks(C.TRACK_TYPE_TEXT)
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(320.dp)) {
                                item {
                                    TvFocusBox(
                                        onClick = {
                                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            activePanel = TrackPanel.NONE
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text("Désactiver les sous-titres", color = Color.White, fontSize = 15.sp, modifier = Modifier.padding(14.dp))
                                    }
                                }
                                itemsIndexed(opts) { _, opt ->
                                    TvFocusBox(
                                        onClick = {
                                            opt.group?.let { g ->
                                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, opt.trackIndex))
                                                    .build()
                                            }
                                            activePanel = TrackPanel.NONE
                                        },
                                        containerColor = if (opt.selected) TvColors.Primary.copy(alpha = 0.35f) else TvColors.SurfaceHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            (if (opt.selected) "✓ " else "") + opt.label,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            modifier = Modifier.padding(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                        TrackPanel.NONE -> Unit
                    }

                    TvButton("Fermer", onClick = { activePanel = TrackPanel.NONE }, padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp))
                }
            }
        }
    }
}

private fun formatClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
