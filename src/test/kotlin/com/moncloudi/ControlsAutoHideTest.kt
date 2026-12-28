package com.moncloudi

import com.moncloudi.player.PlayerSurface
import com.moncloudi.ui.CONTROLS_IDLE_MS
import com.moncloudi.ui.controlsAutoHide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Truth table and Netflix/myCANAL 5-second auto-hide state machine tests. */
class ControlsAutoHideTest {
    @Test
    fun hidesOnlyWhenTheMouseReachesTheVideo() {
        assertEquals(5_000L, CONTROLS_IDLE_MS)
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
    fun hidesAfter5SecondsIdleIgnoresJitterAndWakesOnRealMovement() {
        val t0 = 1_000_000L
        PlayerSurface.resetMouseTracking(nowMs = t0)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertTrue(PlayerSurface.controlsVisible)

        // Seed cursor at (500, 500) — does not alter visibility.
        PlayerSurface.mouseActivityScreen(500, 500, nowMs = t0 + 100)
        // Before 5 s idle: still visible.
        PlayerSurface.tickControlsAutoHide(CONTROLS_IDLE_MS, nowMs = t0 + 4_900)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertTrue(PlayerSurface.controlsVisible)

        // Small micro-jitter (< 12 px) must NOT reset the 5 s countdown.
        PlayerSurface.mouseActivityScreen(505, 503, nowMs = t0 + 4_950)
        PlayerSurface.tickControlsAutoHide(CONTROLS_IDLE_MS, nowMs = t0 + 5_000)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertFalse(PlayerSurface.controlsVisible, "Les barres doivent disparaître après 5 s d'inactivité")

        // Stationary or < 12 px micro-jitter while hidden must NOT wake the bars.
        PlayerSurface.mouseActivityScreen(500, 500, nowMs = t0 + 5_200)
        PlayerSurface.mouseActivityScreen(504, 504, nowMs = t0 + 5_400)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertFalse(PlayerSurface.controlsVisible, "Un micro-mouvement ne doit pas réveiller les barres")

        // Genuine physical mouse movement (>= 12 px) wakes the bars immediately.
        PlayerSurface.mouseActivityScreen(540, 500, nowMs = t0 + 6_000)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertTrue(PlayerSurface.controlsVisible, "Un vrai mouvement de souris doit réafficher les barres")

        // And 5 s later with no movement, they hide again cleanly.
        PlayerSurface.tickControlsAutoHide(CONTROLS_IDLE_MS, nowMs = t0 + 11_000)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertFalse(PlayerSurface.controlsVisible, "Les barres doivent se recacher 5 s après le dernier mouvement")

        // keepControlsOpen (e.g. pause / side panel) re-shows and gives a fresh 5 s window on release.
        PlayerSurface.keepControlsOpen(nowMs = t0 + 12_000)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertTrue(PlayerSurface.controlsVisible)
        PlayerSurface.tickControlsAutoHide(CONTROLS_IDLE_MS, nowMs = t0 + 16_900)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertTrue(PlayerSurface.controlsVisible)
        PlayerSurface.tickControlsAutoHide(CONTROLS_IDLE_MS, nowMs = t0 + 17_000)
        javax.swing.SwingUtilities.invokeAndWait {}
        assertFalse(PlayerSurface.controlsVisible)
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
            assertFalse(PlayerSurface.controlsVisible, "Les barres doivent disparaître immédiatement en entrant en plein écran")
            assertEquals(0, fsInsets!!.top, "La barre de titre Windows doit disparaître en plein écran")
            assertEquals(screen.width, fsBounds!!.width, "La largeur plein écran doit couvrir 100% du moniteur")
            assertEquals(screen.height, fsBounds!!.height, "La hauteur plein écran doit couvrir 100% du moniteur")

            javax.swing.SwingUtilities.invokeAndWait { PlayerSurface.switchFullscreen(false) }
            Thread.sleep(200)
            assertFalse(PlayerSurface.fullscreen)
            assertTrue(PlayerSurface.controlsVisible)
        } finally {
            PlayerSurface.awtWindow = null
            PlayerSurface.window = null
            javax.swing.SwingUtilities.invokeAndWait { frame.dispose() }
        }
    }
}
