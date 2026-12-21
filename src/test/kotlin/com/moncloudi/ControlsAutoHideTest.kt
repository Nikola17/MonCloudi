package com.moncloudi

import com.moncloudi.ui.controlsAutoHide
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Truth table of the player controls auto-hide decision. */
class ControlsAutoHideTest {
    @Test
    fun hidesOnlyWhenTheMouseReachesTheVideo() {
        assertTrue(controlsAutoHide(passthrough = true, pip = false, panelOpen = false, paused = false))
        assertFalse(controlsAutoHide(passthrough = false, pip = false, panelOpen = false, paused = false))
    }

    @Test
    fun staysVisibleInPipWithAPanelOrWhenPaused() {
        assertFalse(controlsAutoHide(passthrough = true, pip = true, panelOpen = false, paused = false))
        assertFalse(controlsAutoHide(passthrough = true, pip = false, panelOpen = true, paused = false))
        assertFalse(controlsAutoHide(passthrough = true, pip = false, panelOpen = false, paused = true))
    }
}
