package com.moncloudi.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fasterxml.jackson.databind.JsonNode
import com.moncloudi.core.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/** A track reported by mpv's `track-list` property (audio, subtitle or video). */
data class MpvTrack(
    val id: Int,
    val type: String,
    val title: String?,
    val lang: String?,
    val codec: String?,
    val channels: Int?,
    val external: Boolean,
    val selected: Boolean,
    val defaultTrack: Boolean,
    val forced: Boolean,
) {
    val label: String
        get() {
            val cleanTitle = title?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("http") }
            val langLabel = lang?.takeIf { it.isNotBlank() && it != "und" }?.let(OnlineSubtitles::displayLanguage)
            val base = when {
                cleanTitle != null && langLabel != null && !cleanTitle.contains(langLabel, ignoreCase = true) -> "$cleanTitle ($langLabel)"
                cleanTitle != null -> cleanTitle
                langLabel != null -> langLabel
                else -> "Piste $id"
            }
            val tags = buildList {
                if (forced) add("forcé")
                if (channels != null && channels > 2) add(if (channels == 6) "5.1" else "${channels}ch")
                if (external) add("externe")
            }
            return if (tags.isEmpty()) base else "$base · ${tags.joinToString(", ")}"
        }
}

enum class VideoAspectMode(val label: String, val aspectOverride: String, val panscan: Double) {
    AUTO("Auto (original)", "-1", 0.0),
    FILL("Remplir l'écran (sans bandes)", "-1", 1.0),
    RATIO_16_9("16:9", "16:9", 0.0),
    RATIO_4_3("4:3", "4:3", 0.0),
}

/** Live playback stats shown in the player panel (« Stats for nerds »). Raw mpv strings. */
data class PlayerStats(
    val fps: String? = null,
    val displayFps: String? = null,
    val cacheSpeed: String? = null,
    val avsync: String? = null,
    val hwdec: String? = null,
    val videoBitrate: String? = null,
    val audioBitrate: String? = null,
)

/** The mpv properties watched for the stats panel. */
val STATS_PROPERTIES = listOf(
    "estimated-vf-fps", "display-fps", "cache-speed", "avsync", "hwdec-current", "video-bitrate", "audio-bitrate",
)

/** The dynaudnorm filter chain of the night audio mode. */
const val NIGHT_AUDIO_FILTER = "lavfi=[dynaudnorm=f=150:g=15:p=0.9]"

/** True when an mpv `af` property value carries the night audio filter. Pure (unit tested). */
internal fun parseNightMode(afValue: String?): Boolean = afValue?.contains("dynaudnorm") == true

/** Builds the stats snapshot from raw property values (nulls stay null). Pure (unit tested). */
internal fun buildStats(raw: Map<String, String?>): PlayerStats = PlayerStats(
    fps = raw["estimated-vf-fps"],
    displayFps = raw["display-fps"],
    cacheSpeed = raw["cache-speed"],
    avsync = raw["avsync"],
    hwdec = raw["hwdec-current"],
    videoBitrate = raw["video-bitrate"],
    audioBitrate = raw["audio-bitrate"],
)

/** Formats a bit/s value (« 12300000 » or « 1.23E7 ») as « 12.3 Mbit/s ». Pure (unit tested). */
internal fun formatBitrate(raw: String?): String? {
    val bits = raw?.toDoubleOrNull() ?: return null
    if (bits <= 0) return null
    return if (bits >= 1_000_000) "%.1f Mbit/s".format(java.util.Locale.ROOT, bits / 1_000_000)
    else "%.0f kbit/s".format(java.util.Locale.ROOT, bits / 1_000)
}

/** Formats an fps value as « 23.98 fps ». Pure (unit tested). */
internal fun formatFps(raw: String?): String? {
    val fps = raw?.toDoubleOrNull() ?: return null
    if (fps <= 0) return null
    return "%.2f fps".format(java.util.Locale.ROOT, fps).replace(".00 fps", " fps")
}

/**
 * Cinema Finish Time: estimates real clock end time (« Fini à 22h45 »), subtracting typical end
 * credits (-5 min for movies, -2 min for series) and accounting for playback speed. Pure (unit tested).
 */
fun formatFinishTime(
    positionSec: Double,
    durationSec: Double,
    isSeries: Boolean,
    speed: Double = 1.0,
    now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
): String? {
    if (durationSec <= 0.0 || positionSec < 0.0) return null
    val effectiveSpeed = speed.coerceIn(0.25, 3.0)
    val rawRemaining = ((durationSec - positionSec).coerceAtLeast(0.0) / effectiveSpeed).toLong()
    val creditOffsetSec = if (isSeries) 120L else 300L
    val adjustedRemaining = if (rawRemaining > creditOffsetSec) rawRemaining - creditOffsetSec else rawRemaining
    val end = now.plusSeconds(adjustedRemaining)
    return "Fini à %02dh%02d".format(end.hour, end.minute)
}

/** The display refresh rate (Hz) of the main screen, null when unavailable (headless…). */
internal fun currentRefreshRate(): Int? = runCatching {
    java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
        .defaultScreenDevice.displayMode.refreshRate
        .takeIf { it in 23..360 }
}.getOrNull()

/**
 * Live state and reliable IPC controls for the running mpv player (tracks, audio, subtitles,
 * delay/scale, speed, volume, aspect ratio, and uosc menu visibility).
 */
object PlayerController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var currentProcess: Process? = null
    @Volatile private var currentIpc: String? = null

    var tracks by mutableStateOf<List<MpvTrack>>(emptyList())
        private set
    var activeAudioId by mutableStateOf<Int?>(null)
        private set
    var activeSubId by mutableStateOf<Int?>(null)
        private set
    var subVisible by mutableStateOf(true)
        private set
    var subDelay by mutableDoubleStateOf(0.0)
        private set
    var subScale by mutableDoubleStateOf(1.0)
        private set
    var audioDelay by mutableDoubleStateOf(0.0)
        private set
    /** Last non-null subtitle track id so quick ON/OFF toggle restores the exact track. */
    @Volatile private var lastSubId: Int? = null
    /** Active Live DVR stream recording (`stream-record`). */
    var isRecording by mutableStateOf(false)
        private set
    var recordingStartedAt by mutableStateOf<Long?>(null)
        private set
    var recordingPath by mutableStateOf<String?>(null)
        private set
    var speed by mutableDoubleStateOf(1.0)
        private set
    var volume by mutableIntStateOf(100)
        private set
    var muted by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var aspectMode by mutableStateOf(VideoAspectMode.AUTO)
        private set
    var loadingOnlineSubtitles by mutableStateOf(false)
        internal set
    /** Night audio mode (dynaudnorm) currently active in mpv. */
    var nightMode by mutableStateOf(false)
        private set
    /** Live playback stats (null when the player is not running). */
    var stats by mutableStateOf<PlayerStats?>(null)
        private set
    private val rawStats = mutableMapOf<String, String?>()

    /** True while a uosc popup menu (Subtitles, Audio, Sources, etc.) is open inside mpv. */
    @Volatile var uoscMenuOpen: Boolean = false
        private set

    val audioTracks: List<MpvTrack> get() = tracks.filter { it.type == "audio" }
    val subtitleTracks: List<MpvTrack> get() = tracks.filter { it.type == "sub" }

    val observedProperties = listOf(
        "track-list", "aid", "sid", "sub-visibility", "sub-delay", "sub-scale", "audio-delay",
        "speed", "volume", "mute", "pause", "video-aspect-override", "panscan",
        "user-data/uosc/menu/type", "af",
    ) + STATS_PROPERTIES

    fun attach(process: Process, ipcPath: String) {
        currentProcess = process
        currentIpc = ipcPath
        resetState()
    }

    fun detach(process: Process) {
        if (currentProcess === process) {
            currentProcess = null
            currentIpc = null
            resetState()
        }
    }

    private fun resetState() {
        uoscMenuOpen = false
        lastSubId = null
        ui {
            tracks = emptyList()
            activeAudioId = null
            activeSubId = null
            subVisible = true
            subDelay = 0.0
            subScale = 1.0
            audioDelay = Store.settings.audioDelaySec
            isRecording = false
            recordingStartedAt = null
            recordingPath = null
            speed = 1.0
            volume = 100
            muted = false
            paused = false
            aspectMode = VideoAspectMode.AUTO
            loadingOnlineSubtitles = false
            nightMode = false
            stats = null
            rawStats.clear()
        }
    }

    /** Called by the IPC property watcher whenever one of [observedProperties] changes in mpv. */
    fun onProperty(process: Process, name: String, value: JsonNode) {
        if (process !== currentProcess) return
        when (name) {
            "user-data/uosc/menu/type" -> {
                uoscMenuOpen = !value.isNull && value.asText("").isNotBlank()
            }
            "track-list" -> {
                val parsed = parseTracks(value)
                ui { tracks = parsed }
            }
            "aid" -> ui { activeAudioId = value.takeIf { it.isInt || it.isLong }?.asInt() }
            "sid" -> ui {
                val id = value.takeIf { it.isInt || it.isLong }?.asInt()
                activeSubId = id
                if (id != null) lastSubId = id
            }
            "sub-visibility" -> ui { subVisible = value.asBoolean(true) }
            "sub-delay" -> ui { subDelay = (value.asDouble(0.0) * 100.0).roundToInt() / 100.0 }
            "sub-scale" -> ui { subScale = (value.asDouble(1.0) * 100.0).roundToInt() / 100.0 }
            "audio-delay" -> ui { audioDelay = (value.asDouble(0.0) * 1000.0).roundToInt() / 1000.0 }
            "speed" -> ui { speed = (value.asDouble(1.0) * 100.0).roundToInt() / 100.0 }
            "volume" -> ui { volume = value.asDouble(100.0).roundToInt().coerceIn(0, 150) }
            "mute" -> ui { muted = value.asBoolean(false) }
            "pause" -> ui { paused = value.asBoolean(false) }
            "af" -> ui { nightMode = parseNightMode(value.takeIf { !it.isNull }?.asText()) }
            in STATS_PROPERTIES -> {
                val text = value.takeIf { !it.isNull }?.let { if (it.isTextual) it.asText() else it.toString() }
                ui {
                    rawStats[name] = text
                    stats = buildStats(rawStats)
                }
            }
            "panscan", "video-aspect-override" -> {
                val ps = if (name == "panscan") value.asDouble(0.0) else null
                val ar = if (name == "video-aspect-override") value.asText("-1") else null
                ui {
                    aspectMode = when {
                        ps != null && ps > 0.5 -> VideoAspectMode.FILL
                        ar == "16:9" || ar == "1.777778" -> VideoAspectMode.RATIO_16_9
                        ar == "4:3" || ar == "1.333333" -> VideoAspectMode.RATIO_4_3
                        ps != null && ps <= 0.5 && aspectMode == VideoAspectMode.FILL -> VideoAspectMode.AUTO
                        ar == "-1" && aspectMode != VideoAspectMode.FILL -> VideoAspectMode.AUTO
                        else -> aspectMode
                    }
                }
            }
        }
    }

    internal fun parseTracks(node: JsonNode): List<MpvTrack> {
        if (!node.isArray) return emptyList()
        return node.mapNotNull { item ->
            val id = item.get("id")?.asInt() ?: return@mapNotNull null
            val type = item.get("type")?.asText() ?: return@mapNotNull null
            MpvTrack(
                id = id,
                type = type,
                title = item.get("title")?.takeIf { !it.isNull }?.asText(),
                lang = item.get("lang")?.takeIf { !it.isNull }?.asText(),
                codec = item.get("codec")?.takeIf { !it.isNull }?.asText(),
                channels = item.get("audio-channels")?.takeIf { it.isInt }?.asInt(),
                external = item.path("external").asBoolean(false),
                selected = item.path("selected").asBoolean(false),
                defaultTrack = item.path("default").asBoolean(false),
                forced = item.path("forced").asBoolean(false),
            )
        }
    }

    // ----- Reliable IPC actions -----

    private fun ipc(): String? = currentIpc ?: PlayerSurface.ipcPath ?: PlaybackManager.currentIpc

    fun selectAudio(id: Int) {
        val path = ipc() ?: return
        val label = audioTracks.firstOrNull { it.id == id }?.label ?: "Piste $id"
        ui { activeAudioId = id }
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "aid", id))
            MpvIpc.toScript(path, "status", "Audio : $label")
        }
    }

    fun selectSubtitle(id: Int?) {
        val path = ipc() ?: return
        val label = if (id == null) "Désactivés" else subtitleTracks.firstOrNull { it.id == id }?.label ?: "Piste $id"
        ui {
            activeSubId = id
            if (id != null) {
                lastSubId = id
                subVisible = true
            }
        }
        scope.launch {
            if (id == null) {
                MpvIpc.send(path, listOf("set_property", "sid", "no"))
            } else {
                MpvIpc.send(
                    path,
                    listOf("set_property", "sid", id),
                    listOf("set_property", "sub-visibility", true),
                )
            }
            MpvIpc.toScript(path, "status", "Sous-titres : $label")
        }
    }

    /** Quick ON/OFF toggle for subtitles (long-press ST button or V shortcut), restoring the last track. */
    fun toggleSubtitles() {
        val path = ipc() ?: return
        if (activeSubId != null && subVisible) {
            ui { subVisible = false }
            scope.launch {
                MpvIpc.send(path, listOf("set_property", "sub-visibility", false))
                MpvIpc.toScript(path, "status", "Sous-titres : Masqués")
            }
            return
        }
        val targetId = activeSubId ?: lastSubId ?: run {
            val wanted = OnlineSubtitles.wantedLanguages()
            subtitleTracks.firstOrNull { OnlineSubtitles.inferLangCode(it.lang ?: it.title) in wanted }?.id
                ?: subtitleTracks.firstOrNull()?.id
        }
        if (targetId != null) {
            selectSubtitle(targetId)
        } else {
            scope.launch { MpvIpc.toScript(path, "status", "Aucune piste de sous-titres disponible") }
        }
    }

    /** Audio lip-sync delay (mpv `audio-delay`, in seconds, persisted across sessions). */
    fun changeAudioDelay(seconds: Double) {
        val rounded = (seconds.coerceIn(-5.0, 5.0) * 1000.0).roundToInt() / 1000.0
        ui { audioDelay = rounded }
        Store.updateSettings { it.copy(audioDelaySec = rounded) }
        val path = ipc() ?: return
        val ms = (rounded * 1000.0).roundToInt()
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "audio-delay", rounded))
            MpvIpc.toScript(path, "status", "Décalage audio : %+d ms".format(ms))
        }
    }

    fun adjustAudioDelay(deltaSec: Double) = changeAudioDelay(audioDelay + deltaSec)

    /** Live DVR recording via mpv's `stream-record` IPC property, saving to `AppDirs.downloads/Recordings/`. */
    fun toggleRecording(channelName: String) {
        val path = ipc() ?: return
        if (isRecording) {
            ui {
                isRecording = false
                recordingStartedAt = null
            }
            scope.launch {
                MpvIpc.send(path, listOf("set_property", "stream-record", ""))
                MpvIpc.toScript(path, "status", "Enregistrement sauvegardé")
            }
            return
        }
        val safeName = channelName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").trim('_').ifBlank { "Live" }.take(50)
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val dir = com.moncloudi.core.AppDirs.recordings
        val file = File(dir, "${safeName}_$stamp.ts")
        ui {
            isRecording = true
            recordingStartedAt = System.currentTimeMillis()
            recordingPath = file.absolutePath
        }
        scope.launch {
            val ok = MpvIpc.send(path, listOf("set_property", "stream-record", file.absolutePath))
            if (ok) {
                MpvIpc.toScript(path, "status", "● REC démarré : ${file.name}")
            } else {
                ui {
                    isRecording = false
                    recordingStartedAt = null
                    recordingPath = null
                }
                MpvIpc.toScript(path, "status", "Impossible de démarrer l'enregistrement")
            }
        }
    }

    fun changeSubDelay(seconds: Double) {
        val path = ipc() ?: return
        val rounded = (seconds * 100.0).roundToInt() / 100.0
        ui { subDelay = rounded }
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "sub-delay", rounded))
            MpvIpc.toScript(path, "status", "Décalage sous-titres : %+.2f s".format(rounded))
        }
    }

    fun adjustSubDelay(delta: Double) = changeSubDelay(subDelay + delta)

    fun changeSubScale(scale: Double) {
        val path = ipc() ?: return
        val clamped = ((scale.coerceIn(0.5, 2.0)) * 100.0).roundToInt() / 100.0
        ui { subScale = clamped }
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "sub-scale", clamped))
            MpvIpc.toScript(path, "status", "Taille sous-titres : ${(clamped * 100).roundToInt()} %")
        }
    }

    fun adjustSubScale(delta: Double) = changeSubScale(subScale + delta)

    fun addLocalSubtitle(file: File) {
        val path = ipc() ?: return
        if (!file.isFile) return
        scope.launch {
            MpvIpc.send(
                path,
                listOf("sub-add", file.absolutePath, "select", file.nameWithoutExtension),
                listOf("set_property", "sub-visibility", true),
            )
            MpvIpc.toScript(path, "status", "Sous-titres chargés : ${file.name}")
        }
    }

    fun changeSpeed(value: Double) {
        val path = ipc() ?: return
        val clamped = value.coerceIn(0.25, 3.0)
        ui { speed = clamped }
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "speed", clamped))
            MpvIpc.toScript(path, "status", "Vitesse : ${clamped}x".replace(".0x", "x"))
        }
    }

    fun setAspect(mode: VideoAspectMode) {
        val path = ipc() ?: return
        ui { aspectMode = mode }
        scope.launch {
            MpvIpc.send(
                path,
                listOf("set_property", "video-aspect-override", mode.aspectOverride),
                listOf("set_property", "panscan", mode.panscan),
            )
            MpvIpc.toScript(path, "status", "Format : ${mode.label}")
        }
    }

    fun changeVolume(vol: Int) {
        val path = ipc() ?: return
        val clamped = vol.coerceIn(0, 150)
        ui { volume = clamped; if (clamped > 0) muted = false }
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "volume", clamped), listOf("set_property", "mute", false))
        }
    }

    fun toggleMute() {
        val path = ipc() ?: return
        val next = !muted
        ui { muted = next }
        scope.launch { MpvIpc.send(path, listOf("set_property", "mute", next)) }
    }

    /** Night audio mode: dynaudnorm (boosted voices, compressed peaks), toggled live in mpv. */
    fun applyNightMode(enabled: Boolean) {
        val path = ipc() ?: return
        ui { nightMode = enabled }
        Store.updateSettings { it.copy(nightAudioMode = enabled) }
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "af", if (enabled) NIGHT_AUDIO_FILTER else ""))
            MpvIpc.toScript(path, "status", if (enabled) "Mode nuit audio activé" else "Mode nuit audio désactivé")
        }
    }

    /** AFR: match the display refresh rate to the video, applied live (needs a running player). */
    fun applyAutoFrameRate(enabled: Boolean) {
        Store.updateSettings { it.copy(autoFrameRate = enabled) }
        val path = ipc() ?: return
        if (!enabled) {
            scope.launch { MpvIpc.send(path, listOf("set_property", "display-fps", 0)) }
            return
        }
        val hz = currentRefreshRate() ?: return
        scope.launch {
            MpvIpc.send(path, listOf("set_property", "display-fps", hz))
            MpvIpc.toScript(path, "status", "AFR : ${hz} Hz")
        }
    }

    /** Applies a GLSL video shader preset (Anime4K / CAS / none) live in mpv and persists it. */
    fun applyShaderPreset(presetId: String) {
        Store.updateSettings { it.copy(videoShaderPreset = presetId) }
        val path = ipc() ?: return
        val value = ShaderPresets.cliValue(presetId).orEmpty()
        scope.launch {
            if (value.isBlank()) {
                MpvIpc.send(path, listOf("change-list", "glsl-shaders", "clr", ""))
            } else {
                MpvIpc.send(path, listOf("change-list", "glsl-shaders", "set", value))
            }
            MpvIpc.toScript(path, "status", "Shader GPU : ${ShaderPresets.labelOf(presetId)}")
        }
    }

    fun togglePause() {
        val path = ipc() ?: return
        scope.launch { MpvIpc.send(path, listOf("cycle", "pause")) }
    }

    /** Seeks relative to the current position (the ±10 s buttons, the arrow keys). */
    fun seekBy(seconds: Double) {
        val path = ipc() ?: return
        scope.launch { MpvIpc.send(path, listOf("seek", seconds, "relative")) }
    }

    /** Seeks to an absolute position in seconds (the progress bar). */
    fun seekTo(seconds: Double) {
        val path = ipc() ?: return
        scope.launch { MpvIpc.send(path, listOf("seek", seconds.coerceAtLeast(0.0), "absolute")) }
    }

    private fun ui(block: () -> Unit) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeLater(block)
    }
}
