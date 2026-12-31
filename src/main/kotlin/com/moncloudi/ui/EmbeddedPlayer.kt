package com.moncloudi.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moncloudi.core.Store
import com.moncloudi.player.OnlineSubtitles
import com.moncloudi.player.PlaybackManager
import com.moncloudi.player.PlayerController
import com.moncloudi.player.PlayerSurface
import com.moncloudi.player.VideoInputPassThrough
import com.moncloudi.player.VideoAspectMode
import com.lagradost.cloudstream3.utils.Qualities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.roundToInt

private enum class PlayerPanel(val title: String) {
    SUBTITLES("Sous-titres"),
    AUDIO("Pistes audio"),
    SOURCES("Sources (VF / VOSTFR)"),
    EPISODES("Épisodes"),
    EPG_GUIDE("Guide TV en direct (G)"),
    SETTINGS("Lecture & Image"),
}

/**
 * The integrated video player inside MonCloudi's window: a dark top bar with direct access to
 * Audio, Subtitles (+ delay/size/file/OpenSubtitles), Sources (VF/VOSTFR), Episodes, Speed/Zoom,
 * PiP and Fullscreen, a Netflix-style bottom control bar (progress, play/pause, ±10 s, next
 * episode, volume, full screen), and a non-overlapping side panel beside the native mpv
 * SwingPanel — nothing is ever drawn over the video, so Windows heavyweight rendering never
 * clips the controls nor eats their clicks.
 */
@Composable
fun EmbeddedPlayer(modifier: Modifier = Modifier) {
    var activePanel by remember { mutableStateOf<PlayerPanel?>(null) }

    // Sync Escape handling & Live EPG overlay shortcut (G) with Main.kt.
    LaunchedEffect(activePanel) {
        PlayerSurface.panelOpen = activePanel != null
        PlayerSurface.epgOverlayOpen = activePanel == PlayerPanel.EPG_GUIDE
        if (activePanel == null) PlayerSurface.onFocusVideo?.invoke()
    }
    LaunchedEffect(PlayerSurface.panelOpen) {
        if (!PlayerSurface.panelOpen && activePanel != null) activePanel = null
    }
    LaunchedEffect(PlayerSurface.epgOverlayOpen) {
        if (PlayerSurface.epgOverlayOpen && activePanel != PlayerPanel.EPG_GUIDE) {
            activePanel = PlayerPanel.EPG_GUIDE
            PlayerSurface.showControlsNow()
        } else if (!PlayerSurface.epgOverlayOpen && activePanel == PlayerPanel.EPG_GUIDE) {
            activePanel = null
        }
    }
    LaunchedEffect(PlayerSurface.fullscreen, PlayerSurface.pip) {
        if (PlayerSurface.pip) activePanel = null
        else if (PlayerSurface.fullscreen && activePanel != PlayerPanel.EPG_GUIDE) activePanel = null
    }

    // Controls visibility, Netflix / myCANAL style:
    // - Shown on startup and whenever the user genuinely moves the mouse (>= 12 px) or interacts.
    // - Automatically hidden along with the mouse cursor after 5 seconds without touching the mouse
    //   (both in fullscreen and windowed mode), leaving 100 % pure video.
    // - Hidden immediately when entering fullscreen via button, double-click, F or F11.
    // - Kept open while paused, dragging the timeline/volume, in PiP, or with a side panel open.
    val canTrackMouse = remember { !java.awt.GraphicsEnvironment.isHeadless() } || VideoInputPassThrough.active
    var sliderDragging by remember { mutableStateOf(false) }

    // Single deterministic 100 ms loop driving both physical cursor polling (OS screen coordinates,
    // immune to Swing/Windows synthetic resize mouse events) and the 5-second idle auto-hide.
    LaunchedEffect(PlayerSurface.active) {
        if (!PlayerSurface.active) return@LaunchedEffect
        val headless = java.awt.GraphicsEnvironment.isHeadless()
        if (!headless) PlayerSurface.seedMousePosition()
        while (PlayerSurface.active) {
            kotlinx.coroutines.delay(100)
            if (!headless) {
                val win = PlayerSurface.awtWindow
                if (win == null || win.isActive) {
                    val loc = runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull()
                    if (loc != null && (win == null || win.bounds.contains(loc))) {
                        PlayerSurface.mouseActivityScreen(loc.x, loc.y)
                    }
                }
            }
            val canAutoHideNow = controlsAutoHide(
                passthrough = canTrackMouse,
                pip = PlayerSurface.pip,
                panelOpen = activePanel != null,
                paused = PlayerController.paused,
                dragging = sliderDragging,
            )
            if (!canAutoHideNow) {
                PlayerSurface.keepControlsOpen()
            } else {
                PlayerSurface.tickControlsAutoHide(CONTROLS_IDLE_MS)
            }
        }
    }

    val barsVisible = PlayerSurface.controlsVisible

    // Hide the mouse pointer across the whole window too (not only over VideoCanvas) whenever the
    // bars vanish, so a cursor left parked on the top/bottom bar disappears cleanly like Netflix.
    LaunchedEffect(barsVisible) {
        val win = PlayerSurface.awtWindow ?: return@LaunchedEffect
        win.cursor = if (barsVisible) java.awt.Cursor.getDefaultCursor() else VideoCanvas.blankCursor
    }
    DisposableEffect(Unit) {
        onDispose {
            PlayerSurface.awtWindow?.cursor = java.awt.Cursor.getDefaultCursor()
        }
    }

    fun togglePanel(panel: PlayerPanel) {
        activePanel = if (activePanel == panel) null else panel
        PlayerSurface.showControlsNow()
    }

    val nowPlaying = PlaybackManager.nowPlaying
    val sources = PlaybackManager.availableSources
    val isLive = nowPlaying?.request?.isLive == true

    // Keep controls awake on real clicks on the bars (never on hover or layout events).
    val barClickActivity = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                    PlayerSurface.showControlsNow()
                }
            }
        }
    }

    // The bars never overlap the video: on Windows mpv renders through a heavyweight child window
    // that would both hide anything drawn over it and eat its clicks. Showing/hiding the bars
    // resizes the video area cleanly to 100 % of the screen when hidden.
    Box(modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            if (barsVisible) {
                PlayerTopBar(nowPlaying, sources, isLive, activePanel, ::togglePanel, barClickActivity)
            }
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black)) {
                    SwingPanel(
                        modifier = Modifier.fillMaxSize(),
                        factory = { VideoCanvas() },
                        update = { canvas -> canvas.setCursorHidden(!barsVisible) },
                    )
                }
                val panel = activePanel
                if (panel != null && !PlayerSurface.pip) {
                    PlayerSidePanel(
                        panel = panel,
                        onClose = { activePanel = null },
                    )
                }
            }
            if (barsVisible && !PlayerSurface.pip) {
                PlayerBottomBar(nowPlaying, isLive, barClickActivity, onDraggingChange = { sliderDragging = it })
            }
        }
        PlaybackManager.stillWatchingPrompt?.let { StillWatchingDialog(it) }
    }
}

/** Delay after which the player controls hide themselves once the mouse stops moving (Netflix / myCANAL style). */
internal const val CONTROLS_IDLE_MS = 5_000L

/** Pure decision of the auto-hiding controls, unit-tested: true when they may hide after idle. */
internal fun controlsAutoHide(
    passthrough: Boolean,
    pip: Boolean,
    panelOpen: Boolean,
    paused: Boolean,
    dragging: Boolean = false,
): Boolean = passthrough && !pip && !panelOpen && !paused && !dragging

@Composable
private fun PlayerTopBar(
    nowPlaying: com.moncloudi.player.NowPlaying?,
    sources: List<com.lagradost.cloudstream3.utils.ExtractorLink>,
    isLive: Boolean,
    activePanel: PlayerPanel?,
    togglePanel: (PlayerPanel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val audioTracks = PlayerController.audioTracks
    val subTracks = PlayerController.subtitleTracks
    val activeSub = subTracks.firstOrNull { it.id == PlayerController.activeSubId && PlayerController.subVisible }
    val activeAudio = audioTracks.firstOrNull { it.id == PlayerController.activeAudioId || it.selected }

    Row(
        modifier
            .fillMaxWidth()
            .height(if (PlayerSurface.pip) 36.dp else 52.dp)
            .background(Color(0xFF0E0E12))
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = PlayerSurface::stop) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, I18n.tr("Fermer la vidéo"), tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = PlayerSurface.title,
                color = Color.White,
                style = if (PlayerSurface.pip) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!PlayerSurface.pip && nowPlaying != null) {
                Text(
                    text = nowPlaying.sourceName,
                    color = CsColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!PlayerSurface.pip) {
            if (isLive) {
                val recording = PlayerController.isRecording
                val recStarted = PlayerController.recordingStartedAt
                var recElapsedSec by remember(recording, recStarted) { mutableStateOf(0L) }
                LaunchedEffect(recording, recStarted) {
                    if (!recording || recStarted == null) {
                        recElapsedSec = 0L
                        return@LaunchedEffect
                    }
                    while (PlayerController.isRecording) {
                        recElapsedSec = ((System.currentTimeMillis() - recStarted) / 1000L).coerceAtLeast(0L)
                        kotlinx.coroutines.delay(1000)
                    }
                }
                val recLabel = if (recording) {
                    val m = recElapsedSec / 60
                    val s = recElapsedSec % 60
                    "● REC %02d:%02d".format(m, s)
                } else "REC"
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (recording) Color(0xFFD32F2F) else Color.White.copy(alpha = 0.08f))
                        .border(1.dp, if (recording) Color(0xFFFF6659) else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable {
                            PlayerController.toggleRecording(nowPlaying?.request?.response?.name ?: PlayerSurface.title)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        AppIcons.FiberManualRecord,
                        null,
                        tint = if (recording) Color.White else Color(0xFFE53935),
                        modifier = Modifier.size(13.dp),
                    )
                    Text(recLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                if (PlaybackManager.canZapLastChannel) {
                    PlayerBarPill(
                        icon = AppIcons.History,
                        label = PlaybackManager.lastChannelName?.take(16)?.let { "↩ $it" } ?: "Précédente",
                        active = false,
                        onClick = { PlaybackManager.zapToLastChannel() },
                    )
                }
                PlayerBarPill(
                    icon = AppIcons.Tv,
                    label = "Guide (G)",
                    active = activePanel == PlayerPanel.EPG_GUIDE,
                    onClick = { togglePanel(PlayerPanel.EPG_GUIDE) },
                )
            }
            if (sources.size > 1) {
                PlayerBarPill(
                    icon = AppIcons.Tune,
                    label = "Sources (${sources.size})",
                    active = activePanel == PlayerPanel.SOURCES,
                    onClick = { togglePanel(PlayerPanel.SOURCES) },
                )
            }
            PlayerBarPill(
                icon = AppIcons.GraphicEq,
                label = activeAudio?.lang?.takeIf { it.isNotBlank() && it != "und" }
                    ?.let { "Audio · ${it.uppercase().take(3)}" } ?: "Audio",
                active = activePanel == PlayerPanel.AUDIO,
                onClick = { togglePanel(PlayerPanel.AUDIO) },
            )
            if (!isLive) {
                PlayerBarPill(
                    icon = AppIcons.Subtitles,
                    label = if (activeSub != null) {
                        "ST · ${(activeSub.lang ?: "ON").uppercase().take(3)}"
                    } else if (subTracks.isNotEmpty()) {
                        "ST (${subTracks.size})"
                    } else {
                        "Sous-titres"
                    },
                    active = activePanel == PlayerPanel.SUBTITLES,
                    highlight = activeSub != null,
                    onLongClick = { PlayerController.toggleSubtitles() },
                    onClick = { togglePanel(PlayerPanel.SUBTITLES) },
                )
            }
            if (!isLive && PlaybackManager.nowPlaying?.request?.queue?.size?.let { it > 1 } == true) {
                PlayerBarPill(
                    icon = AppIcons.PlaylistPlay,
                    label = "Épisodes",
                    active = activePanel == PlayerPanel.EPISODES,
                    onClick = { togglePanel(PlayerPanel.EPISODES) },
                )
            }
            IconButton(onClick = { togglePanel(PlayerPanel.SETTINGS) }) {
                Icon(
                    AppIcons.AspectRatio,
                    I18n.tr("Lecture & Image"),
                    tint = if (activePanel == PlayerPanel.SETTINGS) CsColors.Primary else Color.White,
                )
            }
        }
        IconButton(onClick = { PlayerSurface.switchPip(!PlayerSurface.pip) }) {
            Icon(
                if (PlayerSurface.pip) AppIcons.OpenInFull else AppIcons.PictureInPicture,
                I18n.tr(if (PlayerSurface.pip) "Agrandir" else "Image dans l'image"),
                tint = Color.White,
            )
        }
        if (!PlayerSurface.pip) {
            IconButton(onClick = {
                val entering = !PlayerSurface.fullscreen
                PlayerSurface.switchFullscreen(entering, hideControlsImmediately = entering)
            }) {
                Icon(
                    if (PlayerSurface.fullscreen) AppIcons.FullscreenExit else AppIcons.Fullscreen,
                    I18n.tr(if (PlayerSurface.fullscreen) "Quitter le plein écran" else "Plein écran"),
                    tint = Color.White,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerBarPill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    highlight: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> CsColors.Primary.copy(alpha = 0.25f)
        highlight -> Color.White.copy(alpha = 0.14f)
        else -> Color.White.copy(alpha = 0.07f)
    }
    val border = if (active) CsColors.Primary else Color.Transparent
    val tint = if (active || highlight) Color.White else Color(0xFFD8D8E0)
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = if (active) CsColors.Primary else tint, modifier = Modifier.size(17.dp))
        Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * Netflix-style control bar under the video: progress bar with times, play/pause, ±10 s,
 * next episode, volume and full screen. Never overlaps the video (see [EmbeddedPlayer]).
 */
@Composable
private fun PlayerBottomBar(
    nowPlaying: com.moncloudi.player.NowPlaying?,
    isLive: Boolean,
    modifier: Modifier = Modifier,
    onDraggingChange: (Boolean) -> Unit = {},
) {
    val position = nowPlaying?.position ?: 0.0
    val duration = nowPlaying?.duration ?: 0.0
    val paused = PlayerController.paused
    val volume = PlayerController.volume
    val muted = PlayerController.muted
    val request = nowPlaying?.request
    val hasNext = request != null && request.index + 1 < request.queue.size
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }

    // Safety net: if the bottom bar unmounts or Material3 Slider drops onValueChangeFinished (e.g.
    // single click or pointer released outside the window), never leave sliderDragging stuck true.
    DisposableEffect(Unit) {
        onDispose { onDraggingChange(false) }
    }
    LaunchedEffect(dragging, dragValue) {
        if (!dragging) return@LaunchedEffect
        kotlinx.coroutines.delay(1_200)
        if (dragging) {
            PlayerController.seekTo(dragValue.toDouble())
            dragging = false
            onDraggingChange(false)
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .background(Color(0xFF0E0E12))
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        if (isLive) {
            // Mini-EPG (en cours / à suivre) and start-over for the channel being played.
            var epg by remember(request) { mutableStateOf<Pair<com.moncloudi.providers.Programme?, com.moncloudi.providers.Programme?>?>(null) }
            var startOver by remember(request) { mutableStateOf<com.moncloudi.player.PlayRequest?>(null) }
            LaunchedEffect(request) {
                val live = request ?: return@LaunchedEffect
                withContext(Dispatchers.IO) {
                    // Load guide first when needed so Mini-EPG displays immediately on first channel open.
                    epg = runCatching { com.moncloudi.player.LiveTv.nowNext(live, loadGuideIfNeeded = true) }.getOrNull()
                    startOver = runCatching { com.moncloudi.player.LiveTv.startOverRequest(live) }.getOrNull()
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFE53935)))
                Spacer(Modifier.width(6.dp))
                Text("EN DIRECT", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val line = epg?.let { (current, next) ->
                    buildString {
                        current?.let { append(" · ").append(it.title) }
                        next?.let { append("   →   ").append(it.title) }
                    }
                }.orEmpty()
                if (line.isNotBlank()) {
                    Text(
                        line, color = CsColors.TextMuted, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 10.dp),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                startOver?.let { startRequest ->
                    PlayerSeekPill("Recommencer") { PlaybackManager.request(startRequest) }
                }
            }
        } else if (duration > 0.0) {
            var trickplay by remember(request?.playable?.data) { mutableStateOf<com.moncloudi.player.Trickplay.Source?>(null) }
            var previewThumb by remember(request?.playable?.data) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
            LaunchedEffect(request?.playable?.data) {
                val req = request ?: return@LaunchedEffect
                trickplay = runCatching { com.moncloudi.player.Trickplay.loadFor(req) }.getOrNull()
            }
            LaunchedEffect(dragging, dragValue, trickplay) {
                val src = trickplay
                if (dragging && src != null) {
                    previewThumb = runCatching { src.thumbnailAt(dragValue.toDouble()) }.getOrNull()
                } else {
                    previewThumb = null
                }
            }
            if (dragging) {
                Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xEE101018))
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        previewThumb?.let { bmp ->
                            androidx.compose.foundation.Image(
                                bitmap = bmp,
                                contentDescription = null,
                                modifier = Modifier.width(180.dp).height(101.dp).clip(RoundedCornerShape(6.dp)),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(formatTime(dragValue.toDouble()), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatTime(if (dragging) dragValue.toDouble() else position),
                    color = CsColors.TextMuted, fontSize = 12.sp, modifier = Modifier.width(52.dp),
                )
                Slider(
                    value = if (dragging) dragValue else position.toFloat().coerceIn(0f, duration.toFloat()),
                    onValueChange = {
                        if (!dragging) onDraggingChange(true)
                        dragging = true
                        dragValue = it
                    },
                    onValueChangeFinished = {
                        PlayerController.seekTo(dragValue.toDouble())
                        dragging = false
                        onDraggingChange(false)
                    },
                    valueRange = 0f..duration.toFloat(),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatTime(duration),
                    color = CsColors.TextMuted, fontSize = 12.sp, modifier = Modifier.width(52.dp), textAlign = TextAlign.End,
                )
            }
            val isSeries = (request?.queue?.size ?: 0) > 1 || request?.playable?.season != null
            val finishText = com.moncloudi.player.formatFinishTime(
                positionSec = if (dragging) dragValue.toDouble() else position,
                durationSec = duration,
                isSeries = isSeries,
                speed = PlayerController.speed,
            )
            if (finishText != null) {
                Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) {
                    Text(finishText, color = CsColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(onClick = PlayerController::togglePause) {
                Icon(
                    if (paused) AppIcons.Play else AppIcons.Pause,
                    I18n.tr(if (paused) "Lecture" else "Pause"),
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            if (!isLive) {
                PlayerSeekPill("−10 s") { PlayerController.seekBy(-10.0) }
                PlayerSeekPill("+10 s") { PlayerController.seekBy(10.0) }
            }
            if (hasNext) {
                PlayerSeekPill("Épisode suivant") { PlaybackManager.nextEpisodeInPlayer() }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = PlayerController::toggleMute, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (muted || volume == 0) AppIcons.VolumeOff else AppIcons.VolumeUp,
                    I18n.tr(if (muted) "Rétablir le son" else "Muet"),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
            Slider(
                value = if (muted) 0f else volume.toFloat(),
                onValueChange = {
                    PlayerSurface.showControlsNow()
                    PlayerController.changeVolume(it.roundToInt())
                },
                valueRange = 0f..150f,
                modifier = Modifier.width(90.dp),
            )
            IconButton(onClick = {
                val entering = !PlayerSurface.fullscreen
                PlayerSurface.switchFullscreen(entering, hideControlsImmediately = entering)
            }) {
                Icon(
                    if (PlayerSurface.fullscreen) AppIcons.FullscreenExit else AppIcons.Fullscreen,
                    I18n.tr(if (PlayerSurface.fullscreen) "Quitter le plein écran" else "Plein écran"),
                    tint = Color.White,
                )
            }
        }
    }
}

@Composable
private fun PlayerSeekPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color(0xFFD8D8E0), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerSidePanel(panel: PlayerPanel, onClose: () -> Unit) {
    Column(
        Modifier
            .width(if (panel == PlayerPanel.EPG_GUIDE) 390.dp else 340.dp)
            .fillMaxHeight()
            .background(if (panel == PlayerPanel.EPG_GUIDE) Color(0xE80B0C14) else Color(0xFF13131A))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(panel.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, I18n.tr("Fermer"), tint = CsColors.TextMuted, modifier = Modifier.size(18.dp))
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color.White.copy(alpha = 0.08f))

        when (panel) {
            PlayerPanel.SUBTITLES -> SubtitlesPanelContent()
            PlayerPanel.AUDIO -> AudioPanelContent()
            PlayerPanel.SOURCES -> SourcesPanelContent(onPicked = onClose)
            PlayerPanel.EPISODES -> EpisodesPanelContent(onPicked = onClose)
            PlayerPanel.EPG_GUIDE -> LiveEpgOverlayContent(onPicked = onClose)
            PlayerPanel.SETTINGS -> QuickSettingsPanelContent()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitlesPanelContent() {
    val tracks = PlayerController.subtitleTracks
    val activeId = PlayerController.activeSubId.takeIf { PlayerController.subVisible }
    val delaySec = PlayerController.subDelay
    val scale = PlayerController.subScale

    Column(Modifier.fillMaxSize()) {
        // Quick ON/OFF toggle (also available by long-pressing ST or pressing V).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallActionChip(
                label = if (activeId != null) "Sous-titres : ON (clic pour masquer)" else "Sous-titres : OFF (clic pour activer)",
                highlighted = activeId != null,
            ) { PlayerController.toggleSubtitles() }
        }
        Spacer(Modifier.height(10.dp))
        // Quick subtitle delay & scale controls
        Text("Synchronisation", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallActionChip("-0.25 s") { PlayerController.adjustSubDelay(-0.25) }
            SmallActionChip(
                "%+.2f s".format(delaySec),
                highlighted = delaySec != 0.0,
            ) { PlayerController.changeSubDelay(0.0) }
            SmallActionChip("+0.25 s") { PlayerController.adjustSubDelay(0.25) }
        }
        Spacer(Modifier.height(10.dp))
        Text("Taille", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallActionChip("A-") { PlayerController.adjustSubScale(-0.1) }
            SmallActionChip("${(scale * 100).roundToInt()} %", highlighted = scale != 1.0) { PlayerController.changeSubScale(1.0) }
            SmallActionChip("A+") { PlayerController.adjustSubScale(0.1) }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { PlaybackManager.reloadOnlineSubtitles() },
                enabled = !PlayerController.loadingOnlineSubtitles,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (PlayerController.loadingOnlineSubtitles) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text("Sous-titres en ligne", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = {
                    val chooser = JFileChooser().apply {
                        dialogTitle = "Charger un fichier de sous-titres"
                        fileFilter = FileNameExtensionFilter("Sous-titres (.srt, .vtt, .ass, .ssa)", "srt", "vtt", "ass", "ssa", "sub")
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        PlayerController.addLocalSubtitle(chooser.selectedFile)
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("Fichier .srt/.vtt", fontSize = 12.sp)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.08f))

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                PanelChoiceRow(
                    title = "Désactivés",
                    subtitle = "Masquer les sous-titres",
                    selected = activeId == null,
                    onClick = { PlayerController.selectSubtitle(null) },
                )
            }
            if (tracks.isEmpty()) {
                item {
                    Text(
                        if (PlayerController.loadingOnlineSubtitles) "Recherche de sous-titres en cours…"
                        else "Aucune piste de sous-titres détectée pour le moment.",
                        color = CsColors.TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                    )
                }
            } else {
                items(tracks, key = { it.id }) { track ->
                    PanelChoiceRow(
                        title = track.label,
                        subtitle = listOfNotNull(track.codec?.uppercase(), track.lang?.let(OnlineSubtitles::displayLanguage)).distinct().joinToString(" · "),
                        selected = activeId == track.id,
                        onClick = { PlayerController.selectSubtitle(track.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioPanelContent() {
    val tracks = PlayerController.audioTracks
    val activeId = PlayerController.activeAudioId
    val sources = PlaybackManager.availableSources
    val audioDelayMs = (PlayerController.audioDelay * 1000.0).roundToInt()

    Column(Modifier.fillMaxSize()) {
        Text("Synchro audio (Lip-Sync)", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallActionChip("−50 ms") { PlayerController.adjustAudioDelay(-0.05) }
            SmallActionChip(
                if (audioDelayMs == 0) "0 ms" else "%+d ms".format(audioDelayMs),
                highlighted = audioDelayMs != 0,
            ) { PlayerController.changeAudioDelay(0.0) }
            SmallActionChip("+50 ms") { PlayerController.adjustAudioDelay(0.05) }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.08f))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (tracks.isEmpty()) {
                item {
                    Text("Chargement des pistes audio…", color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                }
            } else {
                items(tracks, key = { it.id }) { track ->
                    val isSelected = if (activeId != null) track.id == activeId else track.selected
                    PanelChoiceRow(
                        title = track.label,
                        subtitle = listOfNotNull(track.codec?.uppercase(), track.channels?.let { "${it}ch" }).joinToString(" · "),
                        selected = isSelected,
                        onClick = { PlayerController.selectAudio(track.id) },
                    )
                }
            }
            if (tracks.size <= 1 && sources.size > 1) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Ce flux ne contient qu'une piste audio. Utilisez l'onglet « Sources » en haut pour basculer entre VF et VOSTFR.",
                        color = CsColors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.05f)).padding(10.dp),
                    )
                }
            }
        }
    }
}

/** Transparent live EPG overlay inside the player (G shortcut or Guide button) for instant channel zapping. */
@Composable
private fun LiveEpgOverlayContent(onPicked: () -> Unit) {
    val request = PlaybackManager.nowPlaying?.request
    val currentUrl = request?.response?.url
    val iptvProviders = remember { com.moncloudi.player.LiveTv.iptvProviders() }
    val activeProvider = (request?.api as? com.moncloudi.providers.IptvProvider) ?: iptvProviders.firstOrNull()
    var channels by remember(activeProvider) { mutableStateOf<List<com.moncloudi.providers.IptvProvider.GuideChannel>>(emptyList()) }
    var programmes by remember(activeProvider) { mutableStateOf<Map<String, List<com.moncloudi.providers.Programme>>>(emptyMap()) }
    var search by remember { mutableStateOf("") }
    var loading by remember(activeProvider) { mutableStateOf(true) }

    LaunchedEffect(activeProvider) {
        val prov = activeProvider ?: run { loading = false; return@LaunchedEffect }
        loading = true
        channels = withContext(Dispatchers.IO) { runCatching { prov.channels() }.getOrDefault(emptyList()) }
        programmes = withContext(Dispatchers.IO) { runCatching { prov.loadGuide() }.getOrDefault(emptyMap()) }
        loading = false
    }

    val now = System.currentTimeMillis()
    val filtered = remember(channels, programmes, search) {
        val q = search.trim().lowercase()
        val list = if (q.isBlank()) channels else channels.filter { ch ->
            ch.name.lowercase().contains(q) ||
                ch.category.lowercase().contains(q) ||
                ch.epgId?.lowercase()?.let { programmes[it] }?.firstOrNull { it.isOn(now) }?.title?.lowercase()?.contains(q) == true
        }
        list.take(150)
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            singleLine = true,
            placeholder = { Text("Filtrer chaînes ou programme…", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
        } else if (activeProvider == null || filtered.isEmpty()) {
            Text("Aucune chaîne IPTV disponible.", color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                itemsIndexed(filtered, key = { i, ch -> "$i/${ch.url}" }) { _, ch ->
                    val currentProg = ch.epgId?.lowercase()?.let { programmes[it] }?.firstOrNull { it.isOn(now) }
                    val nextProg = ch.epgId?.lowercase()?.let { programmes[it] }?.firstOrNull { it.start >= now }
                    val isCurrent = ch.url == currentUrl
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isCurrent) CsColors.Primary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.05f))
                            .border(1.dp, if (isCurrent) CsColors.Primary else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable {
                                if (!isCurrent) PlaybackManager.zapToChannel(activeProvider, ch.url)
                                onPicked()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                ch.name,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(ch.category, color = CsColors.TextMuted, fontSize = 10.sp, maxLines = 1)
                        }
                        if (currentProg != null) {
                            Text(
                                currentProg.title,
                                color = Color(0xFFDDE3FF),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.12f))) {
                                Box(Modifier.fillMaxWidth(currentProg.progress(now)).fillMaxHeight().background(CsColors.Primary))
                            }
                            nextProg?.let {
                                Text("Ensuite : ${it.title}", color = CsColors.TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcesPanelContent(onPicked: () -> Unit) {
    val sources = PlaybackManager.availableSources
    val currentUrl = PlaybackManager.currentSourceUrl
    val currentName = PlaybackManager.nowPlaying?.sourceName

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (sources.isEmpty()) {
            item {
                Text("Aucune autre source disponible.", color = CsColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
            }
        } else {
            itemsIndexed(sources, key = { i, link -> "$i/" + link.url }) { _, link ->
                val selected = link.url == currentUrl || (currentUrl == null && link.name == currentName)
                val quality = Qualities.getStringByInt(link.quality).ifBlank { link.type.name }
                val host = runCatching { java.net.URI(link.url).host?.removePrefix("www.") }.getOrNull().orEmpty()
                PanelChoiceRow(
                    title = link.name,
                    subtitle = listOf(quality, host).filter { it.isNotBlank() }.joinToString(" · "),
                    selected = selected,
                    onClick = {
                        if (!selected) PlaybackManager.switchSource(link)
                        onPicked()
                    },
                )
            }
        }
    }
}

@Composable
private fun EpisodesPanelContent(onPicked: () -> Unit) {
    val request = PlaybackManager.nowPlaying?.request ?: return
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(request.queue, key = { idx, ep -> "$idx-${ep.data}" }) { index, ep ->
            val current = index == request.index
            val watched = Store.isWatched(request.api.name, ep.data)
            PanelChoiceRow(
                title = ep.label ?: ep.title,
                subtitle = when {
                    current -> "En cours de lecture"
                    watched -> "Déjà vu"
                    else -> ""
                },
                selected = current,
                onClick = {
                    if (!current) PlaybackManager.switchEpisode(index)
                    onPicked()
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickSettingsPanelContent() {
    val speed = PlayerController.speed
    val volume = PlayerController.volume
    val muted = PlayerController.muted
    val aspect = PlayerController.aspectMode
    val isLive = PlaybackManager.nowPlaying?.request?.isLive == true

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Volume
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { PlayerController.toggleMute() }, modifier = Modifier.size(32.dp)) {
                Icon(if (muted || volume == 0) AppIcons.VolumeOff else AppIcons.VolumeUp, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Slider(
                value = volume.toFloat(),
                onValueChange = { PlayerController.changeVolume(it.roundToInt()) },
                valueRange = 0f..150f,
                modifier = Modifier.weight(1f),
            )
            Text(if (muted) "Muet" else "$volume %", color = Color.White, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        }

        if (!isLive) {
            Text("Vitesse de lecture", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0).forEach { s ->
                    SmallActionChip(
                        label = "${s}x".replace(".0x", "x"),
                        highlighted = kotlin.math.abs(speed - s) < 0.02,
                    ) { PlayerController.changeSpeed(s) }
                }
            }
        }

        Text("Format d'image & Zoom", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            VideoAspectMode.entries.forEach { mode ->
                PanelChoiceRow(
                    title = mode.label,
                    subtitle = "",
                    selected = aspect == mode,
                    onClick = { PlayerController.setAspect(mode) },
                )
            }
        }

        Text("Audio & Affichage", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        val audioDelayMs = (PlayerController.audioDelay * 1000.0).roundToInt()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Lip-Sync", color = CsColors.TextMuted, fontSize = 11.sp, modifier = Modifier.width(56.dp))
            SmallActionChip("−50 ms") { PlayerController.adjustAudioDelay(-0.05) }
            SmallActionChip(if (audioDelayMs == 0) "0 ms" else "%+d ms".format(audioDelayMs), highlighted = audioDelayMs != 0) {
                PlayerController.changeAudioDelay(0.0)
            }
            SmallActionChip("+50 ms") { PlayerController.adjustAudioDelay(0.05) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelChoiceRow(
                title = "Mode nuit (voix boostées)",
                subtitle = "Compresse les pics sonores, idéal le soir",
                selected = PlayerController.nightMode,
                onClick = { PlayerController.applyNightMode(!PlayerController.nightMode) },
            )
            PanelChoiceRow(
                title = "AFR (fréquence d'affichage auto)",
                subtitle = "Adapte l'écran au fps de la vidéo",
                selected = Store.settings.autoFrameRate,
                onClick = { PlayerController.applyAutoFrameRate(!Store.settings.autoFrameRate) },
            )
            PanelChoiceRow(
                title = "Stats for nerds",
                subtitle = "fps, débit, cache, décodage matériel",
                selected = Store.settings.statsForNerds,
                onClick = { Store.updateSettings { it.copy(statsForNerds = !it.statsForNerds) } },
            )
        }
        Text("Upscaling & Shaders (Anime4K / CAS)", color = CsColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            com.moncloudi.player.ShaderPresets.all.forEach { preset ->
                SmallActionChip(
                    label = preset.label.substringBefore(" ("),
                    highlighted = Store.settings.videoShaderPreset == preset.id,
                ) { PlayerController.applyShaderPreset(preset.id) }
            }
        }
        if (Store.settings.statsForNerds) {
            val stats = PlayerController.stats
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                StatLine("FPS vidéo", com.moncloudi.player.formatFps(stats?.fps))
                StatLine("FPS écran", com.moncloudi.player.formatFps(stats?.displayFps))
                StatLine("Débit vidéo", com.moncloudi.player.formatBitrate(stats?.videoBitrate))
                StatLine("Débit audio", com.moncloudi.player.formatBitrate(stats?.audioBitrate))
                StatLine("Cache réseau", stats?.cacheSpeed)
                StatLine("Synchro A/V", stats?.avsync)
                StatLine("Décodage", stats?.hwdec)
            }
        }
    }
}

@Composable
private fun StatLine(label: String, value: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = CsColors.TextMuted, fontSize = 12.sp)
        Text(value ?: "—", color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun SmallActionChip(label: String, highlighted: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlighted) CsColors.Primary else Color.White.copy(alpha = 0.09f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun PanelChoiceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) CsColors.Primary.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.04f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (selected) Color.White else Color(0xFFE5E5EC),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = CsColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.Check, null, tint = CsColors.Primary, modifier = Modifier.size(18.dp))
        }
    }
}

/** Native panel handed to mpv; keys typed while it has the focus go to mpv. */
private class VideoCanvas : NativeCanvas() {
    /** Pending single-click action: cancelled when a double-click follows within 300 ms. */
    private var pendingClick: javax.swing.Timer? = null

    init {
        background = java.awt.Color.BLACK
        isFocusable = true
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val special = e.keyCode in specialKeys || e.isControlDown || e.isAltDown
                if (!special) return
                PlayerSurface.mpvKey(e.keyCode, e.keyChar, e.isControlDown, e.isAltDown, e.isShiftDown)?.let(PlayerSurface::key)
                e.consume()
            }

            override fun keyTyped(e: KeyEvent) {
                if (e.isControlDown || e.isAltDown || e.keyChar == ' ' || e.keyChar.isISOControl()) return
                PlayerSurface.key(e.keyChar.toString())
                e.consume()
            }
        })
        addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mousePressed(e: java.awt.event.MouseEvent) {
                requestFocusInWindow()
            }

            // Like any video player: single click toggles pause, double-click toggles full screen.
            // The single click waits 300 ms so a double-click doesn't pause on the way.
            // (These events only fire where the mouse actually reaches the canvas: Windows with
            // the pass-through enabled, or platforms where the embedded window gets input.)
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                if (e.button != java.awt.event.MouseEvent.BUTTON1) return
                if (e.clickCount >= 2) {
                    pendingClick?.stop()
                    pendingClick = null
                    val entering = !PlayerSurface.fullscreen
                    PlayerSurface.switchFullscreen(entering, hideControlsImmediately = entering)
                } else {
                    pendingClick?.stop()
                    pendingClick = javax.swing.Timer(300) { PlayerController.togglePause() }.apply {
                        isRepeats = false
                        start()
                    }
                }
            }
        })
        // Physical mouse movement is tracked solely by EmbeddedPlayer's OS-level MouseInfo poller
        // in screen coordinates so hiding/showing the bars (which moves/resizes this Canvas) can
        // never emit synthetic WM_MOUSEMOVE events that bounce the bars back onto the screen.
    }

    private var cursorHidden = false

    /** Hides the mouse pointer over the video while the player bars are hidden (cinema feel). */
    fun setCursorHidden(hidden: Boolean) {
        if (cursorHidden == hidden) return
        cursorHidden = hidden
        cursor = if (hidden) blankCursor else java.awt.Cursor.getDefaultCursor()
    }

    override fun addNotify() {
        super.addNotify()
        PlayerSurface.onFocusVideo = { SwingUtilities.invokeLater { requestFocusInWindow() } }
        // The native window exists once added; its id can be read a moment later.
        SwingUtilities.invokeLater(::publish)
    }

    private fun publish(attempt: Int = 0) {
        val id = nativeId().takeIf { it != 0L }
        if (id != null) {
            PlayerSurface.attached(id)
            requestFocusInWindow()
        } else if (attempt < 20) {
            javax.swing.Timer(100) { publish(attempt + 1) }.apply { isRepeats = false; start() }
        }
    }

    override fun removeNotify() {
        PlayerSurface.onFocusVideo = null
        PlayerSurface.detached()
        super.removeNotify()
    }

    companion object {
        internal val blankCursor: java.awt.Cursor by lazy {
            runCatching {
                val img = java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                java.awt.Toolkit.getDefaultToolkit().createCustomCursor(img, java.awt.Point(0, 0), "blank")
            }.getOrElse { java.awt.Cursor.getDefaultCursor() }
        }
        private val specialKeys = setOf(
            KeyEvent.VK_SPACE, KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_UP, KeyEvent.VK_DOWN, KeyEvent.VK_ENTER,
            KeyEvent.VK_ESCAPE, KeyEvent.VK_PAGE_UP, KeyEvent.VK_PAGE_DOWN, KeyEvent.VK_HOME, KeyEvent.VK_END, KeyEvent.VK_TAB,
            KeyEvent.VK_BACK_SPACE, KeyEvent.VK_DELETE,
        ) + (KeyEvent.VK_F1..KeyEvent.VK_F12)
    }
}
