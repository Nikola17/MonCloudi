package com.moncloudi

import com.moncloudi.core.Settings
import com.moncloudi.core.Store
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Settings migrations, notably v5: films start in full screen. */
class SettingsMigrationTest {
    @Test
    fun v5ForcesFullscreenOnce() {
        val migrated = Store.migrate(Settings(settingsVersion = 4, fullscreen = false))
        assertTrue(migrated.fullscreen)
        assertEquals(5, migrated.settingsVersion)
    }

    @Test
    fun laterVersionsKeepTheUserChoice() {
        val migrated = Store.migrate(Settings(settingsVersion = 5, fullscreen = false))
        assertFalse(migrated.fullscreen)
        assertEquals(5, migrated.settingsVersion)
    }

    @Test
    fun olderVersionsGetEveryMigration() {
        val migrated = Store.migrate(Settings(settingsVersion = 1))
        assertTrue(migrated.autoPlayBestSource)
        assertTrue(migrated.playerInWindow)
        assertTrue(migrated.askProfileAtStartup)
        assertTrue(migrated.fullscreen)
        assertEquals(5, migrated.settingsVersion)
    }
}
