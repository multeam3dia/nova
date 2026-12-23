package de.nova.player

import de.nova.player.update.UpdatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {

    @Test
    fun tvChecksEveryFiveMinutesAndPhoneEverySixHours() {
        assertEquals(6L * 60L * 60L * 1000L, UpdatePolicy.intervalMs(isTv = false))
        assertEquals(5L * 60L * 1000L, UpdatePolicy.intervalMs(isTv = true))
        assertTrue(UpdatePolicy.TV_INTERVAL_MS < UpdatePolicy.PHONE_INTERVAL_MS)
    }

    @Test
    fun phoneKeepsTwoMinutesBetweenChecks() {
        assertEquals(2L * 60L * 1000L, UpdatePolicy.PHONE_MIN_GAP_MS)
    }

    @Test
    fun retryDelayGrowsAndStopsAtTheMaximum() {
        assertEquals(30_000L, UpdatePolicy.retryDelayMs(1))
        assertEquals(60_000L, UpdatePolicy.retryDelayMs(2))
        assertEquals(120_000L, UpdatePolicy.retryDelayMs(3))
        assertEquals(240_000L, UpdatePolicy.retryDelayMs(4))
        assertEquals(480_000L, UpdatePolicy.retryDelayMs(5))
        assertEquals(UpdatePolicy.RETRY_MAX_MS, UpdatePolicy.retryDelayMs(6))
        assertEquals(UpdatePolicy.RETRY_MAX_MS, UpdatePolicy.retryDelayMs(99))
        assertEquals(30_000L, UpdatePolicy.retryDelayMs(0))
    }

    @Test
    fun nextDelayUsesShortRetriesThenTheDeviceInterval() {
        assertEquals(UpdatePolicy.intervalMs(isTv = false), UpdatePolicy.nextDelayMs(0, isTv = false))
        assertEquals(UpdatePolicy.intervalMs(isTv = true), UpdatePolicy.nextDelayMs(0, isTv = true))
        assertEquals(30_000L, UpdatePolicy.nextDelayMs(1, isTv = true))
        assertEquals(480_000L, UpdatePolicy.nextDelayMs(5, isTv = false))
        assertEquals(UpdatePolicy.TV_INTERVAL_MS, UpdatePolicy.nextDelayMs(6, isTv = true))
        assertEquals(UpdatePolicy.PHONE_INTERVAL_MS, UpdatePolicy.nextDelayMs(6, isTv = false))
        assertEquals(UpdatePolicy.PHONE_INTERVAL_MS, UpdatePolicy.nextDelayMs(99, isTv = false))
    }

    @Test
    fun preloadNeedsTheSettingAndAnUnmeteredConnection() {
        assertTrue(UpdatePolicy.shouldPreload(enabled = true, unmetered = true))
        assertFalse(UpdatePolicy.shouldPreload(enabled = false, unmetered = true))
        assertFalse(UpdatePolicy.shouldPreload(enabled = true, unmetered = false))
        assertFalse(UpdatePolicy.shouldPreload(enabled = false, unmetered = false))
    }

    @Test
    fun dialogWaitsDuringPlayback() {
        assertTrue(UpdatePolicy.showDialog(inPlayer = false))
        assertFalse(UpdatePolicy.showDialog(inPlayer = true))
    }

}
