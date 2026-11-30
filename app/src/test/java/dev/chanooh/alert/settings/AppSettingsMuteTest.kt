package dev.chanooh.alert.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsMuteTest {
    @Test
    fun temporaryMuteExpiresAutomatically() {
        val now = 1_000_000L
        val activeMute = AppSettings(silentModeEnabled = false, muteUntilMillis = now + 15 * 60_000L)
        assertTrue(activeMute.isEffectivelySilent(now))
        assertEquals(15 * 60_000L, activeMute.remainingMuteMillis(now))

        val expiredMute = AppSettings(silentModeEnabled = false, muteUntilMillis = now - 1L)
        assertFalse(expiredMute.isEffectivelySilent(now))
        assertEquals(0L, expiredMute.remainingMuteMillis(now))
    }

    @Test
    fun permanentSilentOverridesTimestamp() {
        val now = 1_000_000L
        val permanent = AppSettings(silentModeEnabled = true, muteUntilMillis = 0L)
        assertTrue(permanent.isEffectivelySilent(now))
        assertEquals(0L, permanent.remainingMuteMillis(now))
    }
}
