package com.moncloudi.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moncloudi.core.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Windows only. In embedded mode (`--wid`) mpv draws through its own child HWND inside our video
 * canvas, and that child swallows every mouse event: neither mpv (which ignores input in `--wid`
 * mode) nor Java ever sees them, so the video area felt dead — no click, no double-click, no
 * mouse-move controls. Disabling the child window (`EnableWindow(false)`) makes Windows skip it
 * during hit-testing, so mouse events fall through to our canvas: click = pause, double-click =
 * full screen, move = show the controls. Rendering is untouched (mpv draws on its own thread);
 * [restore] re-enables the window when playback stops. Everything is defensive: if JNA or the
 * window manipulation fails, the player keeps working with always-visible controls.
 */
object VideoInputPassThrough {
    private val isWindows = System.getProperty("os.name").lowercase().contains("win")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tracked = java.util.concurrent.CopyOnWriteArrayList<Long>()

    /** `EnableWindow` is not mapped by jna-platform: declared here against user32 directly. */
    private interface User32Extra : com.sun.jna.win32.StdCallLibrary {
        fun EnableWindow(hwnd: com.sun.jna.platform.win32.WinDef.HWND, enable: Boolean): Boolean
    }

    private val user32Extra: User32Extra? by lazy {
        runCatching { com.sun.jna.Native.load("user32", User32Extra::class.java) }.getOrNull()
    }

    /** True while a mpv child window has been made click-through (drives click/double-click on video). */
    var active by mutableStateOf(false)
        private set

    @Volatile private var suspendJob: kotlinx.coroutines.Job? = null

    private fun setActiveUi(value: Boolean) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) active = value
        else javax.swing.SwingUtilities.invokeLater { active = value }
    }

    /** Retries for a few seconds: mpv creates its child window a moment after starting. */
    fun apply(parentHwnd: Long?, mpvPid: Long) {
        if (!isWindows || parentHwnd == null || parentHwnd == 0L) return
        suspendJob?.cancel()
        setActiveUi(false)
        tracked.clear()
        scope.launch {
            try {
                repeat(20) {
                    if (disableChildWindows(parentHwnd, mpvPid)) {
                        setActiveUi(true)
                        Logger.info("Souris sur la vidéo activée (fenêtre mpv traversable aux clics)")
                        return@launch
                    }
                    Thread.sleep(250)
                }
                Logger.info("Fenêtre enfant mpv introuvable : la souris reste inactive sur la vidéo")
            } catch (t: Throwable) {
                Logger.info("Souris sur la vidéo indisponible : ${t.javaClass.simpleName} ${t.message}")
            }
        }
    }

    /** Re-enables the child windows tracked by [apply] (playback stopped or mpv exited). */
    fun restore() {
        if (!isWindows) return
        suspendJob?.cancel()
        if (tracked.isEmpty()) {
            setActiveUi(false)
            return
        }
        scope.launch {
            try {
                setEnabled(tracked.toList(), true)
            } catch (t: Throwable) {
                Logger.info("Restauration de la fenêtre mpv : ${t.message}")
            } finally {
                tracked.clear()
                setActiveUi(false)
            }
        }
    }

    /**
     * Re-enables the mpv child windows for a moment around a window transition (full screen,
     * picture in picture): a disabled child repaints badly while its parent is resized or moved
     * on Windows, which made the picture flicker and stutter. The pass-through is restored
     * afterwards; [active] stays true throughout so the controls keep their behavior.
     */
    fun suspendDuringTransition(ms: Long = 500) {
        if (!isWindows) return
        val hwnds = tracked.toList()
        if (hwnds.isEmpty()) return
        suspendJob?.cancel()
        suspendJob = scope.launch {
            runCatching { setEnabled(hwnds, true) }
            try {
                kotlinx.coroutines.delay(ms)
            } finally {
                if (tracked.isNotEmpty()) runCatching { setEnabled(tracked.toList(), false) }
            }
        }
    }

    private fun setEnabled(hwnds: List<Long>, enabled: Boolean) {
        val extra = user32Extra ?: return
        hwnds.forEach { hwnd ->
            runCatching {
                extra.EnableWindow(
                    com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer.createConstant(hwnd)),
                    enabled,
                )
            }
        }
    }

    /** Disables every child window of [parentHwnd] belonging to mpv's process. True if any was found. */
    private fun disableChildWindows(parentHwnd: Long, mpvPid: Long): Boolean {
        val user32 = com.sun.jna.platform.win32.User32.INSTANCE
        val extra = user32Extra ?: return false
        val parent = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer.createConstant(parentHwnd))
        var found = false
        user32.EnumChildWindows(parent, object : com.sun.jna.platform.win32.WinUser.WNDENUMPROC {
            override fun callback(hwnd: com.sun.jna.platform.win32.WinDef.HWND, data: com.sun.jna.Pointer?): Boolean {
                val pid = com.sun.jna.ptr.IntByReference()
                user32.GetWindowThreadProcessId(hwnd, pid)
                if (pid.value == mpvPid.toInt()) {
                    // Win32 EnableWindow returns the PREVIOUS disabled state (false when it was
                    // enabled before our call), NOT success — never gate tracking on its return value.
                    extra.EnableWindow(hwnd, false)
                    val addr = com.sun.jna.Pointer.nativeValue(hwnd.pointer)
                    if (!tracked.contains(addr)) tracked += addr
                    found = true
                }
                return true
            }
        }, null)
        return found
    }
}
