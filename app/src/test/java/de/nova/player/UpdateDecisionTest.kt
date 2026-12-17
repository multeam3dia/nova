package de.nova.player

import de.nova.player.update.UpdateDecision
import de.nova.player.update.UpdateDecision.Result
import de.nova.player.update.UpdateDecision.Start
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateDecisionTest {

    @Test
    fun startCheckRunsOnlyWhenEnabledAndNotBlocked() {
        assertEquals(
            Start.CHECK,
            UpdateDecision.beforeCheck(
                autoEnabled = true,
                hasPending = false,
                snoozeUntil = 0L,
                now = 1_000L
            )
        )
        assertEquals(
            Start.DISABLED,
            UpdateDecision.beforeCheck(
                autoEnabled = false,
                hasPending = false,
                snoozeUntil = 0L,
                now = 1_000L
            )
        )
        assertEquals(
            Start.PENDING,
            UpdateDecision.beforeCheck(
                autoEnabled = true,
                hasPending = true,
                snoozeUntil = 0L,
                now = 1_000L
            )
        )
        assertEquals(
            Start.SNOOZED,
            UpdateDecision.beforeCheck(
                autoEnabled = true,
                hasPending = false,
                snoozeUntil = 2_000L,
                now = 1_000L
            )
        )
        assertEquals(
            Start.CHECK,
            UpdateDecision.beforeCheck(
                autoEnabled = true,
                hasPending = false,
                snoozeUntil = 1_000L,
                now = 1_000L
            )
        )
    }

    @Test
    fun newerTagOfSameOrOlderVersionIsUpToDate() {
        assertEquals(Result.SHOW, UpdateDecision.afterFetch("v0.9.15", "0.9.14", ""))
        assertEquals(Result.UP_TO_DATE, UpdateDecision.afterFetch("v0.9.14", "0.9.14", ""))
        assertEquals(Result.UP_TO_DATE, UpdateDecision.afterFetch("v0.9.13", "0.9.14", ""))
    }

    @Test
    fun skippedTagIsHiddenButANewerOneShows() {
        assertEquals(
            Result.SKIPPED_VERSION,
            UpdateDecision.afterFetch("v0.9.15", "0.9.14", "v0.9.15")
        )
        assertEquals(
            Result.SHOW,
            UpdateDecision.afterFetch("v0.9.16", "0.9.14", "v0.9.15")
        )
    }
}
