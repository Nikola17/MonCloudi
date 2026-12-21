package com.moncloudi

import com.moncloudi.sync.WatchParty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure sync math of the watch party. */
class WatchPartyTest {
    private val now = 1_000_000L

    @Test
    fun playingRoomKeepsAdvancing() {
        val room = WatchParty.RoomState(position = 100.0, playing = true, updatedAt = now - 5000)
        assertEquals(105.0, WatchParty.targetPosition(room, now), 0.001)
    }

    @Test
    fun pausedRoomStaysPut() {
        val room = WatchParty.RoomState(position = 100.0, playing = false, updatedAt = now - 60_000)
        assertEquals(100.0, WatchParty.targetPosition(room, now), 0.001)
    }

    @Test
    fun smallDriftNeedsNoSeek() {
        val room = WatchParty.RoomState(position = 100.0, playing = false, updatedAt = now)
        assertFalse(WatchParty.needsSeek(100.5, room, now))
        assertNull(WatchParty.correction(100.5, room, now))
    }

    @Test
    fun largeDriftIsCorrected() {
        val room = WatchParty.RoomState(position = 100.0, playing = false, updatedAt = now)
        assertTrue(WatchParty.needsSeek(110.0, room, now))
        assertEquals(100.0, WatchParty.correction(110.0, room, now)!!, 0.001)
    }

    @Test
    fun emptyRoomNeverCorrects() {
        assertFalse(WatchParty.needsSeek(50.0, WatchParty.RoomState(), now))
    }

    @Test
    fun thresholdBoundary() {
        val room = WatchParty.RoomState(position = 100.0, playing = false, updatedAt = now)
        assertFalse(WatchParty.needsSeek(101.5, room, now))
        assertTrue(WatchParty.needsSeek(101.6, room, now))
    }
}
