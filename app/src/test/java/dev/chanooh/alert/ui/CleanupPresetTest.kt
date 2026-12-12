package dev.chanooh.alert.ui

import dev.chanooh.alert.alert.AlertHistoryItem
import dev.chanooh.alert.alert.AlertLevel
import dev.chanooh.alert.alert.CleanupPreset
import dev.chanooh.alert.alert.matchesCleanupPreset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPresetTest {
    @Test
    fun cleanupPresetsMatchExpectedItems() {
        val now = 100_000_000L
        val dayMs = 24 * 60 * 60 * 1000L
        val infoItem = AlertHistoryItem("i", AlertLevel.INFO, "info", "msg", now - 1000L, acknowledged = true, read = true)
        val warningItem = AlertHistoryItem("w", AlertLevel.WARNING, "warn", "msg", now - 1000L, acknowledged = true, read = false)
        val oldReadUrgent = AlertHistoryItem("u", AlertLevel.URGENT, "urg", "msg", now - dayMs - 1000L, acknowledged = true, read = true)
        val freshReadUrgent = AlertHistoryItem("u2", AlertLevel.URGENT, "urg2", "msg", now - 1000L, acknowledged = true, read = true)

        assertTrue(matchesCleanupPreset(infoItem, CleanupPreset.INFO_ONLY, now))
        assertFalse(matchesCleanupPreset(warningItem, CleanupPreset.INFO_ONLY, now))

        assertTrue(matchesCleanupPreset(infoItem, CleanupPreset.INFO_AND_WARNING, now))
        assertTrue(matchesCleanupPreset(warningItem, CleanupPreset.INFO_AND_WARNING, now))
        assertFalse(matchesCleanupPreset(oldReadUrgent, CleanupPreset.INFO_AND_WARNING, now))

        assertTrue(matchesCleanupPreset(oldReadUrgent, CleanupPreset.OLD_READ_24H, now))
        assertFalse(matchesCleanupPreset(freshReadUrgent, CleanupPreset.OLD_READ_24H, now))
        assertFalse(matchesCleanupPreset(warningItem, CleanupPreset.OLD_READ_24H, now))

        assertTrue(matchesCleanupPreset(freshReadUrgent, CleanupPreset.ALL_ACKNOWLEDGED, now))
    }
}
