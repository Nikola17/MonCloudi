package com.moncloudi.sync

import com.moncloudi.core.Logger
import com.moncloudi.player.MpvIpc
import com.moncloudi.player.PlaybackManager
import com.moncloudi.player.PlayerSurface
import com.moncloudi.player.RemoteControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Watch party: several screens watch the same title at the same moment. One computer hosts a
 * room on its [CompanionServer]; the others join it and correct their player when the drift
 * grows past [WatchParty.THRESHOLD_SECONDS]. The sync math is pure and unit-tested; the player
 * commands go through the same mpv IPC as the phone remote.
 */
object WatchParty {
    /** Drift tolerated before a correction seek, in seconds. */
    const val THRESHOLD_SECONDS = 1.5

    /** State of a room, as exchanged over HTTP. Position in seconds, [updatedAt] in epoch ms. */
    data class RoomState(
        val position: Double = 0.0,
        val playing: Boolean = false,
        val updatedAt: Long = 0L,
        val by: String = "",
    )

    /** Where the room should be at [now]: a playing room keeps advancing between updates. */
    fun targetPosition(room: RoomState, now: Long): Double =
        if (room.playing) room.position + (now - room.updatedAt).coerceAtLeast(0L) / 1000.0 else room.position

    /** True when the local position has drifted too far from the room. */
    fun needsSeek(localPosition: Double, room: RoomState, now: Long, threshold: Double = THRESHOLD_SECONDS): Boolean =
        room.updatedAt > 0 && kotlin.math.abs(localPosition - targetPosition(room, now)) > threshold

    /** The position to seek to, or null when the local player is close enough. */
    fun correction(localPosition: Double, room: RoomState, now: Long, threshold: Double = THRESHOLD_SECONDS): Double? =
        if (needsSeek(localPosition, room, now, threshold)) targetPosition(room, now) else null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var hostJob: Job? = null
    private var joinJob: Job? = null

    val hosting: String? get() = hostJob?.takeIf { it.isActive }?.let { hostRoom }
    val joining: String? get() = joinJob?.takeIf { it.isActive }?.let { joinRoom }
    private var hostRoom: String = ""
    private var joinRoom: String = ""

    /** Hosts a room: the local player's state is published to it every second. */
    @Synchronized
    fun host(room: String) {
        stopHosting()
        hostRoom = room
        hostJob = scope.launch {
            while (isActive) {
                runCatching {
                    val state = RemoteControl.state()
                    if (state["playing"] == true) {
                        val position = (state["position"] as? Number)?.toDouble() ?: return@runCatching
                        val paused = state["paused"] as? Boolean ?: false
                        CompanionServer.rooms[room] = RoomState(
                            position = position,
                            playing = !paused,
                            updatedAt = System.currentTimeMillis(),
                            by = "hote",
                        )
                    }
                }.onFailure { Logger.error("Watch Party (hôte)", it) }
                delay(1000)
            }
        }
        Logger.info("Watch Party : salon « $room » hébergé")
    }

    @Synchronized
    fun stopHosting() {
        hostJob?.cancel()
        hostJob = null
        if (hostRoom.isNotBlank()) CompanionServer.rooms.remove(hostRoom)
        hostRoom = ""
    }

    /**
     * Joins a room hosted on another computer: every second, the room state is pulled and the
     * local player is corrected (seek, pause) when it has drifted. Returns once stopped.
     */
    @Synchronized
    fun join(peerUrl: String, token: String, room: String) {
        stopJoining()
        joinRoom = room
        joinJob = scope.launch {
            while (isActive) {
                runCatching {
                    val state = withContext(Dispatchers.IO) {
                        CompanionClient.roomState(peerUrl, token, room)
                    } ?: return@runCatching
                    val ipc = PlayerSurface.ipcPath ?: PlaybackManager.currentIpc ?: return@runCatching
                    val values = MpvIpc.get(ipc, "time-pos", "pause")
                    val position = values["time-pos"]?.asDouble() ?: return@runCatching
                    val paused = values["pause"]?.asBoolean() ?: false
                    val now = System.currentTimeMillis()
                    // Pause / play follows the room.
                    if (state.playing == paused) {
                        MpvIpc.send(ipc, listOf("set_property", "pause", !state.playing))
                    }
                    correction(position, state, now)?.let { target ->
                        MpvIpc.send(ipc, listOf("seek", target, "absolute"))
                    }
                }.onFailure { Logger.error("Watch Party (invité)", it) }
                delay(1000)
            }
        }
        Logger.info("Watch Party : salon « $room » rejoint sur $peerUrl")
    }

    @Synchronized
    fun stopJoining() {
        joinJob?.cancel()
        joinJob = null
        joinRoom = ""
    }

    @Synchronized
    fun stopAll() {
        stopHosting()
        stopJoining()
    }
}
