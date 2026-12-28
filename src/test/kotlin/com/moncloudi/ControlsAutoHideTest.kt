package com.moncloudi

import com.moncloudi.player.PlayerSurface
import com.moncloudi.ui.controlsAutoHide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Truth table and screen-coordinate anti-bounce tests for the player controls auto-hide. */
class ControlsAutoHideTest {
    @Test
    fun hidesOnlyWhenTheMouseReachesTheVideo() {
        assertTrue(controlsAutoHide(passthrough = true, pip = false, panelOpen = false, paused = false))
        assertFalse(controlsAutoHide(passthrough = false, pip = false, panelOpen = false, paused = false))
    }

    @Test
    fun staysVisibleInPipWithAPanelWhenPausedOrDragging() {
        assertFalse(controlsAutoHide(passthrough = true, pip = true, panelOpen = false, paused = false))
        assertFalse(controlsAutoHide(passthrough = true, pip = false, panelOpen = true, paused = false))
        assertFalse(controlsAutoHide(passthrough = true, pip = false, panelOpen = false, paused = true))
        assertFalse(controlsAutoHide(passthrough = true, pip = false, panelOpen = false, paused = false, dragging = true))
    }

    @Test
    fun ignoresStationaryOrTinyJitterAndWakesOnRealScreenMovement() {
        PlayerSurface.resetMouseTracking()
        val before = PlayerSurface.mouseTick

        // First sample only seeds the screen coordinates — never wakes controls.
        PlayerSurface.mouseActivityScreen(500, 500)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertEquals(before, PlayerSurface.mouseTick)

        // Identical screen coordinates (e.g. Windows synthetic WM_MOUSEMOVE when top bar hides)
        // or < 6 px micro-jitter must NOT bump mouseTick.
        PlayerSurface.mouseActivityScreen(500, 500)
        PlayerSurface.mouseActivityScreen(502, 501)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertEquals(before, PlayerSurface.mouseTick)

        // Genuine physical mouse movement (>= 6 px) wakes the controls.
        PlayerSurface.mouseActivityScreen(540, 500)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertTrue(PlayerSurface.mouseTick > before)
    }

    @Test
    fun windowsBorderlessFullscreenCoversEntireMonitorWithZeroInsets() {
        val os = System.getProperty("os.name").lowercase()
        if (!("win" in os) || java.awt.GraphicsEnvironment.isHeadless()) return
        val frame = javax.swing.JFrame("FullscreenTest").apply {
            setSize(800, 500)
            setLocation(80, 80)
            extendedState = java.awt.Frame.MAXIMIZED_BOTH
        }
        val state = androidx.compose.ui.window.WindowState(placement = androidx.compose.ui.window.WindowPlacement.Maximized)
        try {
            javax.swing.SwingUtilities.invokeAndWait { frame.isVisible = true }
            Thread.sleep(200)
            PlayerSurface.window = state
            PlayerSurface.awtWindow = frame

            javax.swing.SwingUtilities.invokeAndWait { PlayerSurface.switchFullscreen(true, hideControlsImmediately = true) }
            Thread.sleep(250)
            var fsInsets: java.awt.Insets? = null
            var fsBounds: java.awt.Rectangle? = null
            javax.swing.SwingUtilities.invokeAndWait {
                fsInsets = frame.insets
                fsBounds = frame.bounds
            }
            val screen = frame.graphicsConfiguration.bounds
            assertTrue(PlayerSurface.fullscreen)
            assertEquals(0, fsInsets!!.top, "La barre de titre Windows doit disparaître en plein écran")
            assertEquals(screen.width, fsBounds!!.width, "La largeur plein écran doit couvrir 100% du moniteur")
            assertEquals(screen.height, fsBounds!!.height, "La hauteur plein écran doit couvrir 100% du moniteur")

            javax.swing.SwingUtilities.invokeAndWait { PlayerSurface.switchFullscreen(false) }
            Thread.sleep(200)
            assertFalse(PlayerSurface.fullscreen)
        } finally {
            PlayerSurface.awtWindow = null
            PlayerSurface.window = null
            javax.swing.SwingUtilities.invokeAndWait { frame.dispose() }
        }
    }
}
