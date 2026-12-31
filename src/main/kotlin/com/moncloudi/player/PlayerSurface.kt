package com.moncloudi.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import com.moncloudi.core.Logger
import com.moncloudi.core.PlayerKind
import com.moncloudi.core.Store
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

/**
 * The video area inside the app's window (Windows and Linux): mpv draws into a native panel of the
 * window (`--wid`), so its controls, our buttons, the IPC and the live relay all stay the same.
 * Also handles full screen (the app's window goes full screen) and picture in picture (the window
 * shrinks to a small always-on-top player in a corner).
 */
object PlayerSurface {
    private val os = System.getProperty("os.name").lowercase()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val keys = Executors.newSingleThreadExecutor { Thread(it, "mpv-keys").apply { isDaemon = true } }

    /** macOS doesn't let another process draw inside a window: mpv keeps its own window there. */
    val supported = "win" in os || "linux" in os || "nux" in os

    val enabled get() = supported && Store.settings.playerInWindow && Store.settings.player == PlayerKind.MPV

    var active by mutableStateOf(false)
        private set
    var title by mutableStateOf("")
        private set
    var fullscreen by mutableStateOf(false)
        private set
    var pip by mutableStateOf(false)
        private set
    /** Whether the player top/bottom bars and cursor are currently shown (single source of truth). */
    var controlsVisible by mutableStateOf(true)
        private set
    /** Epoch ms of the last real user activity (mouse move >= 12 px, click, key, or pause/panel). */
    @Volatile var lastActivityAt: Long = 0L
        private set

    internal const val MOUSE_MOVE_THRESHOLD_PX = 12
    private var lastMouseScreenX = Int.MIN_VALUE
    private var lastMouseScreenY = Int.MIN_VALUE

    /** Records the current physical screen cursor without waking the controls. */
    fun seedMousePosition() {
        val loc = runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return
        lastMouseScreenX = loc.x
        lastMouseScreenY = loc.y
    }

    /**
     * Called from the single OS-level cursor poller (`MouseInfo`) using absolute screen
     * coordinates. Ignores stationary cursor and tiny (< 12 px) sensor/desk jitter; wakes the
     * bars and resets the 5-second idle timer immediately on genuine physical mouse movement.
     */
    fun mouseActivityScreen(screenX: Int, screenY: Int, nowMs: Long = System.currentTimeMillis()) {
        if (lastMouseScreenX == Int.MIN_VALUE) {
            lastMouseScreenX = screenX
            lastMouseScreenY = screenY
            return
        }
        val delta = kotlin.math.abs(screenX - lastMouseScreenX) + kotlin.math.abs(screenY - lastMouseScreenY)
        if (delta < MOUSE_MOVE_THRESHOLD_PX) return
        lastMouseScreenX = screenX
        lastMouseScreenY = screenY
        showControlsNow(nowMs)
    }

    /** Explicit user interaction (click, seek, volume, key): shows bars and restarts the 5 s timer. */
    fun showControlsNow(nowMs: Long = System.currentTimeMillis()) {
        lastActivityAt = nowMs
        if (!controlsVisible) ui { controlsVisible = true }
    }

    /** Keeps bars visible while paused, dragging a slider, in PiP, or with a side panel open. */
    fun keepControlsOpen(nowMs: Long = System.currentTimeMillis()) {
        lastActivityAt = nowMs
        if (!controlsVisible) ui { controlsVisible = true }
    }

    /** Immediately hides the top/bottom bars (e.g. when entering fullscreen). */
    fun hideControlsNow() {
        seedMousePosition()
        lastActivityAt = 0L
        if (controlsVisible) ui { controlsVisible = false }
    }

    /** Called periodically while playing normally: hides bars after [idleMs] without mouse/key activity. */
    fun tickControlsAutoHide(idleMs: Long, nowMs: Long = System.currentTimeMillis()) {
        if (!controlsVisible) return
        if (lastActivityAt == 0L) {
            lastActivityAt = nowMs
            return
        }
        if (nowMs - lastActivityAt >= idleMs) {
            ui { controlsVisible = false }
        }
    }

    /** Reset mouse & controls tracking state (used on player start/close and by unit tests). */
    internal fun resetMouseTracking(nowMs: Long = System.currentTimeMillis()) {
        lastMouseScreenX = Int.MIN_VALUE
        lastMouseScreenY = Int.MIN_VALUE
        lastActivityAt = nowMs
        ui { controlsVisible = true }
    }
    /** True while an EmbeddedPlayer side panel (Subtitles, Audio, Sources, Episodes, Settings, EPG) is open. */
    var panelOpen by mutableStateOf(false)

    /** True when the Live EPG Overlay (`G` shortcut or Guide button) is requested open in EmbeddedPlayer. */
    var epgOverlayOpen by mutableStateOf(false)

    /** True while a uosc popup menu inside mpv is open (Escape/Backspace must go to mpv, not close the video). */
    val menuOpen: Boolean get() = PlayerController.uoscMenuOpen

    /** Callback set by EmbeddedPlayer to re-focus the native VideoCanvas when a side panel closes. */
    @Volatile var onFocusVideo: (() -> Unit)? = null

    /** The app's main Compose WindowState, set by Main. */
    var window: WindowState? = null
    /** The underlying AWT/Compose window, set by Main for true borderless fullscreen on Windows. */
    @Volatile var awtWindow: java.awt.Window? = null

    /** Saved Win32 window state so borderless fullscreen restores cleanly without keeping a title bar or losing Maximized state. */
    private data class WinSavedState(
        val hwndAddr: Long,
        val style: Int,
        val exStyle: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
        val wasMaximized: Boolean,
    )
    private var winSaved: WinSavedState? = null

    @Volatile private var handle: Long? = null
    @Volatile private var waiting: CompletableDeferred<Long>? = null
    @Volatile private var process: Process? = null
    @Volatile var ipcPath: String? = null
        private set
    /** Last fullscreen value reported by mpv, to tell its initial observe reply from a real change. */
    @Volatile private var lastMpvFullscreen: Boolean? = null

    /** Window size and place before full screen / picture in picture, restored afterwards. */
    private var saved: Triple<WindowPlacement, DpSize, WindowPosition>? = null

    /** Updates the title shown in the embedded player bar (e.g. after next episode or channel zap). */
    fun updateTitle(newTitle: String) {
        ui { this.title = newTitle }
    }

    /**
     * Shows the video area and returns the native id mpv draws into, or null when it can't be had
     * (mpv then opens its own window). The video that was playing there is stopped first.
     */
    suspend fun acquire(title: String): Long? {
        if (!enabled) return null
        stopCurrent()
        handle?.takeIf { active }?.let { ui { this.title = title; this.panelOpen = false }; return it }
        val deferred = CompletableDeferred<Long>()
        waiting = deferred
        resetMouseTracking()
        ui {
            this.title = title
            this.panelOpen = false
            active = true
            window?.let { if (it.isMinimized) it.isMinimized = false }
        }
        val id = withTimeoutOrNull(5_000) { deferred.await() }
        if (id == null) {
            Logger.info("Zone vidéo indisponible : mpv s'ouvre dans sa propre fenêtre")
            ui { close() }
        }
        return id
    }

    /** Called by the video area once its native window exists. */
    fun attached(id: Long) {
        handle = id
        waiting?.complete(id)
    }

    fun detached() {
        handle = null
    }

    /** Follows the mpv drawing in the area: full screen, PiP, live track/sub/audio state, and exit. */
    fun follow(process: Process, ipcPath: String?) {
        this.process = process
        this.ipcPath = ipcPath
        if (ipcPath != null) PlayerController.attach(process, ipcPath)
        // Windows: make mpv's child window click-through so the mouse reaches the video canvas
        // (click = pause, double-click = full screen, move = show the controls).
        if (Store.settings.playerMousePassthrough) VideoInputPassThrough.apply(handle, process.pid())
        // "Plein écran" in the settings: the window goes full screen with the video (always on EDT/UI thread).
        ui { if (Store.settings.fullscreen && !fullscreen && !pip) switchFullscreen(true, hideControlsImmediately = false) }
        if (ipcPath != null) scope.launch {
            lastMpvFullscreen = null
            val watchedProps = (listOf("fullscreen") + PlayerController.observedProperties).distinct()
            MpvIpc.watch(
                ipcPath, process, watchedProps,
                onEvent = { name, args ->
                    if (name == "client-message" && args.firstOrNull() == "moncloudi-pip") ui { switchPip(pip = !pip) }
                    if (name == "client-message" && args.firstOrNull() == "moncloudi-back") stop()
                    // mpv is quitting: if a script holds it up, it is closed anyway after a moment.
                    if (name == "shutdown") scope.launch {
                        if (!process.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
                    }
                },
            ) { name, value ->
                if (name == "fullscreen" && process === this@PlayerSurface.process) {
                    val reported = value.asBoolean()
                    val previous = lastMpvFullscreen
                    lastMpvFullscreen = reported
                    if (previous == null) {
                        // Initial reply of observe_property, not a user action: adopt it silently.
                        // If it contradicts the app window (auto full screen on play), push the
                        // app's state to mpv instead of letting the reply drag the window back
                        // out of full screen — that race used to cancel the full screen at start.
                        if (reported != fullscreen) {
                            // `ipcPath` is smart-cast non-null here (the watch only runs when set).
                            scope.launch { MpvIpc.send(ipcPath, listOf("set_property", "fullscreen", fullscreen)) }
                        }
                    } else if (reported != previous) {
                        ui { switchFullscreen(reported) }
                    }
                } else {
                    PlayerController.onProperty(process, name, value)
                }
            }
        }
        scope.launch {
            process.waitFor()
            PlayerController.detach(process)
            if (this@PlayerSurface.process === process) {
                this@PlayerSurface.process = null
                this@PlayerSurface.ipcPath = null
                ui { close() }
            }
        }
    }

    /** "Retour" above the video: stops it and gives the app back (the video area goes away even if mpv is slow to quit). */
    fun stop() {
        scope.launch {
            stopCurrent()
            ui { if (process == null) close() }
        }
    }

    /** Synchronous shutdown used when the whole app is exiting (JVM shutdown hook / close-to-tray). */
    fun stopBlocking() {
        stopCurrent()
        ui { if (process == null) close() }
    }

    /** Window and Compose state are only changed on the interface thread. */
    private fun ui(block: () -> Unit) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) block() else javax.swing.SwingUtilities.invokeLater(block)
    }

    private fun stopCurrent() {
        VideoInputPassThrough.restore()
        val current = process ?: return
        process = null
        val path = ipcPath
        ipcPath = null
        PlayerController.detach(current)
        // A clean quit (exit code 0) is not taken for a playback failure.
        if (path != null && current.isAlive) MpvIpc.send(path, listOf("quit", 0))
        if (!runCatching { current.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)) {
            runCatching { current.descendants().forEach { it.destroyForcibly() } }
            runCatching { current.destroyForcibly() }
        }
    }

    private fun close() {
        VideoInputPassThrough.restore()
        awtWindow?.cursor = java.awt.Cursor.getDefaultCursor()
        if (pip || fullscreen) restoreWindow()
        pip = false
        fullscreen = false
        panelOpen = false
        epgOverlayOpen = false
        active = false
        waiting = null
        resetMouseTracking()
    }

    fun switchFullscreen(on: Boolean, hideControlsImmediately: Boolean = false) {
        if (on == fullscreen) {
            if (on && hideControlsImmediately) hideControlsNow()
            return
        }
        val state = window ?: return
        // A disabled mpv child flickers while its parent window is transformed: re-enable it
        // for the duration of the transition (pass-through comes back afterwards).
        VideoInputPassThrough.suspendDuringTransition()
        seedMousePosition()
        if (on) {
            if (pip) restoreWindow().also { pip = false }
            panelOpen = false
            saveWindow(state)
            if (!enterWinBorderlessFullscreen(awtWindow)) {
                state.placement = WindowPlacement.Fullscreen
            }
            if (hideControlsImmediately) hideControlsNow()
        } else {
            restoreWindow()
            showControlsNow()
        }
        fullscreen = on
        // Prevent an echo loop when mpv reports the property we just pushed back to us.
        lastMpvFullscreen = on
        ipcPath?.let { path -> scope.launch { MpvIpc.send(path, listOf("set_property", "fullscreen", on)) } }
        ui { onFocusVideo?.invoke() }
    }

    /** Picture in picture: a small player above the other windows, in the bottom-right corner. */
    fun switchPip(pip: Boolean) {
        if (pip == this.pip) return
        val state = window ?: return
        VideoInputPassThrough.suspendDuringTransition()
        if (pip) {
            panelOpen = false
            if (fullscreen) {
                restoreWindow()
                fullscreen = false
                lastMpvFullscreen = false
                ipcPath?.let { path -> scope.launch { MpvIpc.send(path, listOf("set_property", "fullscreen", false)) } }
            }
            saveWindow(state)
            val area = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            val size = DpSize(480.dp, 300.dp)
            state.placement = WindowPlacement.Floating
            state.size = size
            state.position = WindowPosition((area.x + area.width - 480 - 24).dp, (area.y + area.height - 300 - 24).dp)
        } else {
            restoreWindow()
        }
        this.pip = pip
        ui { onFocusVideo?.invoke() }
    }

    private fun saveWindow(state: WindowState) {
        if (saved == null) saved = Triple(state.placement, state.size, state.position)
    }

    private fun restoreWindow() {
        val state = window ?: return
        val restoredWin = exitWinBorderlessFullscreen(awtWindow, state)
        val (placement, size, position) = saved ?: return
        saved = null
        if (!restoredWin) {
            state.placement = WindowPlacement.Floating
            state.size = size
            state.position = position
            state.placement = placement
        } else {
            // Keep Compose's WindowState synchronized with the restored Win32 window.
            state.placement = placement
        }
    }

    /**
     * True borderless fullscreen on Windows via Win32 `SetWindowLong` + `SetWindowPos` on the
     * current monitor's full `rcMonitor` rect. Avoids OpenJDK/Skiko's `setFullScreenWindow` bug
     * on decorated `JFrame`s (which leaves the Windows title bar or taskbar visible and causes
     * DWM flicker with heavyweight `--wid` mpv child windows).
     */
    private fun enterWinBorderlessFullscreen(win: java.awt.Window?): Boolean {
        if (!("win" in os) || win == null || !win.isDisplayable) return false
        return runCatching {
            val ptr = com.sun.jna.Native.getComponentPointer(win) ?: return false
            val hwnd = com.sun.jna.platform.win32.WinDef.HWND(ptr)
            val user32 = com.sun.jna.platform.win32.User32.INSTANCE
            val style = user32.GetWindowLong(hwnd, com.sun.jna.platform.win32.WinUser.GWL_STYLE)
            val exStyle = user32.GetWindowLong(hwnd, com.sun.jna.platform.win32.WinUser.GWL_EXSTYLE)
            val rect = com.sun.jna.platform.win32.WinDef.RECT()
            user32.GetWindowRect(hwnd, rect)
            val wasMaximized = (style and WS_MAXIMIZE) != 0 ||
                (win is java.awt.Frame && (win.extendedState and java.awt.Frame.MAXIMIZED_BOTH) == java.awt.Frame.MAXIMIZED_BOTH)
            if (winSaved == null) {
                winSaved = WinSavedState(
                    hwndAddr = com.sun.jna.Pointer.nativeValue(ptr),
                    style = style,
                    exStyle = exStyle,
                    left = rect.left,
                    top = rect.top,
                    width = (rect.right - rect.left).coerceAtLeast(640),
                    height = (rect.bottom - rect.top).coerceAtLeast(360),
                    wasMaximized = wasMaximized,
                )
            }
            val hMon = user32.MonitorFromWindow(hwnd, com.sun.jna.platform.win32.WinUser.MONITOR_DEFAULTTONEAREST)
            val mi = com.sun.jna.platform.win32.WinUser.MONITORINFO()
            mi.cbSize = mi.size()
            if (!user32.GetMonitorInfo(hMon, mi).booleanValue()) return false
            val rc = mi.rcMonitor
            val fsStyle = style and (WS_CAPTION or WS_THICKFRAME or WS_MINIMIZEBOX or WS_MAXIMIZEBOX or WS_SYSMENU or WS_MAXIMIZE or WS_DLGFRAME or WS_BORDER).inv()
            val fsExStyle = exStyle and (WS_EX_DLGMODALFRAME or WS_EX_CLIENTEDGE or WS_EX_STATICEDGE or WS_EX_WINDOWEDGE).inv()
            user32.SetWindowLong(hwnd, com.sun.jna.platform.win32.WinUser.GWL_STYLE, fsStyle)
            user32.SetWindowLong(hwnd, com.sun.jna.platform.win32.WinUser.GWL_EXSTYLE, fsExStyle)
            user32.SetWindowPos(
                hwnd,
                com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer.createConstant(0)), // HWND_TOP
                rc.left,
                rc.top,
                rc.right - rc.left,
                rc.bottom - rc.top,
                SWP_NOOWNERZORDER or SWP_FRAMECHANGED or SWP_SHOWWINDOW,
            )
            win.revalidate()
            win.repaint()
            true
        }.onFailure { Logger.info("Plein écran Win32 indisponible (repli Compose) : ${it.message}") }
            .getOrDefault(false)
    }

    private fun exitWinBorderlessFullscreen(win: java.awt.Window?, state: WindowState): Boolean {
        val prev = winSaved ?: return false
        winSaved = null
        if (!("win" in os)) return false
        return runCatching {
            val ptr = win?.takeIf { it.isDisplayable }?.let { com.sun.jna.Native.getComponentPointer(it) }
                ?: com.sun.jna.Pointer.createConstant(prev.hwndAddr)
            val hwnd = com.sun.jna.platform.win32.WinDef.HWND(ptr)
            val user32 = com.sun.jna.platform.win32.User32.INSTANCE
            val restoreStyle = prev.style and WS_MAXIMIZE.inv()
            user32.SetWindowLong(hwnd, com.sun.jna.platform.win32.WinUser.GWL_STYLE, restoreStyle)
            user32.SetWindowLong(hwnd, com.sun.jna.platform.win32.WinUser.GWL_EXSTYLE, prev.exStyle)
            if (prev.wasMaximized) {
                user32.SetWindowPos(
                    hwnd,
                    null,
                    prev.left,
                    prev.top,
                    prev.width,
                    prev.height,
                    SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED,
                )
                user32.ShowWindow(hwnd, com.sun.jna.platform.win32.WinUser.SW_MAXIMIZE)
            } else {
                user32.SetWindowPos(
                    hwnd,
                    null,
                    prev.left,
                    prev.top,
                    prev.width,
                    prev.height,
                    SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED or SWP_SHOWWINDOW,
                )
            }
            win?.revalidate()
            win?.repaint()
            true
        }.onFailure {
            Logger.info("Restauration fenêtre Win32 : ${it.message}")
            state.placement = WindowPlacement.Maximized
        }.getOrDefault(false)
    }

    private const val WS_CAPTION = 0x00C00000
    private const val WS_THICKFRAME = 0x00040000
    private const val WS_MINIMIZEBOX = 0x00020000
    private const val WS_MAXIMIZEBOX = 0x00010000
    private const val WS_SYSMENU = 0x00080000
    private const val WS_MAXIMIZE = 0x01000000
    private const val WS_DLGFRAME = 0x00400000
    private const val WS_BORDER = 0x00800000
    private const val WS_EX_DLGMODALFRAME = 0x00000001
    private const val WS_EX_CLIENTEDGE = 0x00000200
    private const val WS_EX_STATICEDGE = 0x00020000
    private const val WS_EX_WINDOWEDGE = 0x00000100
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_FRAMECHANGED = 0x0020
    private const val SWP_SHOWWINDOW = 0x0040
    private const val SWP_NOOWNERZORDER = 0x0200

    /** A key pressed while the video area has the focus, passed on to mpv (`keypress`). */
    fun key(name: String) {
        val path = ipcPath ?: return
        keys.execute { MpvIpc.send(path, listOf("keypress", name)) }
    }

    /** mpv's name for an AWT key (null for keys it doesn't need). */
    fun mpvKey(code: Int, char: Char, ctrl: Boolean, alt: Boolean, shift: Boolean): String? {
        val special = when (code) {
            java.awt.event.KeyEvent.VK_SPACE -> "SPACE"
            java.awt.event.KeyEvent.VK_LEFT -> "LEFT"
            java.awt.event.KeyEvent.VK_RIGHT -> "RIGHT"
            java.awt.event.KeyEvent.VK_UP -> "UP"
            java.awt.event.KeyEvent.VK_DOWN -> "DOWN"
            java.awt.event.KeyEvent.VK_ENTER -> "ENTER"
            java.awt.event.KeyEvent.VK_ESCAPE -> "ESC"
            java.awt.event.KeyEvent.VK_PAGE_UP -> "PGUP"
            java.awt.event.KeyEvent.VK_PAGE_DOWN -> "PGDWN"
            java.awt.event.KeyEvent.VK_HOME -> "HOME"
            java.awt.event.KeyEvent.VK_END -> "END"
            java.awt.event.KeyEvent.VK_TAB -> "TAB"
            java.awt.event.KeyEvent.VK_BACK_SPACE -> "BS"
            java.awt.event.KeyEvent.VK_DELETE -> "DEL"
            in java.awt.event.KeyEvent.VK_F1..java.awt.event.KeyEvent.VK_F12 -> "F${code - java.awt.event.KeyEvent.VK_F1 + 1}"
            else -> null
        }
        val letter = if ((ctrl || alt) && (code in java.awt.event.KeyEvent.VK_A..java.awt.event.KeyEvent.VK_Z || code in java.awt.event.KeyEvent.VK_0..java.awt.event.KeyEvent.VK_9)) {
            code.toChar().lowercase()
        } else null
        val base = special ?: letter ?: char.takeIf { !it.isISOControl() && it != java.awt.event.KeyEvent.CHAR_UNDEFINED }?.toString() ?: return null
        val prefix = buildString {
            if (ctrl) append("Ctrl+")
            if (alt) append("Alt+")
            // Shift is already in the character for letters and symbols.
            if (shift && special != null) append("Shift+")
        }
        return prefix + base
    }
}
