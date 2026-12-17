package de.nova.player

import de.nova.player.update.UpdateCheckResult
import de.nova.player.update.UpdatePolicy
import de.nova.player.update.UpdateScheduler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateSchedulerTest {

    @Test
    fun checksAtStartThenOnTheTvInterval() = runTest {
        var checks = 0
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { true },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, checks)
    }

    @Test
    fun phoneUsesTheLongInterval() = runTest {
        var checks = 0
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { false },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(UpdatePolicy.PHONE_INTERVAL_MS - UpdatePolicy.TV_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, checks)
    }

    @Test
    fun failureRetriesQuicklyThenUsesTheIntervalAgain() = runTest {
        var checks = 0
        var result = UpdateCheckResult.FAILED
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; result },
            isTv = { true },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(2, checks)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(3, checks)

        result = UpdateCheckResult.CHECKED
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(4, checks)

        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(4, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(5, checks)
    }

    @Test
    fun returnToTheAppChecksAtOnceButNotMoreOftenThanTheGap() = runTest {
        var checks = 0
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { true },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        // Right after the start check, a return to the app does not ask again.
        scheduler.wake()
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(UpdatePolicy.RESUME_MIN_GAP_MS)
        scheduler.wake()
        runCurrent()
        assertEquals(2, checks)

        // The periodic wait starts again after the check on return.
        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(2, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(3, checks)
    }

    @Test
    fun manyFailuresFallBackToTheTvInterval() = runTest {
        var checks = 0
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.FAILED },
            isTv = { true },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(2, checks)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(3, checks)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(4, checks)
        advanceTimeBy(240_000)
        runCurrent()
        assertEquals(5, checks)
        advanceTimeBy(480_000)
        runCurrent()
        assertEquals(6, checks)

        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(6, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(7, checks)
    }

    @Test
    fun wakeDuringRetriesKeepsTheRetryWait() = runTest {
        var checks = 0
        var result = UpdateCheckResult.FAILED
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; result },
            isTv = { true },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        // The retry is due 30 s after the failure. A return to the app must
        // not start an extra request or drop that retry.
        advanceTimeBy(1_000)
        scheduler.wake()
        runCurrent()
        assertEquals(1, checks)

        result = UpdateCheckResult.CHECKED
        advanceTimeBy(29_000)
        runCurrent()
        assertEquals(2, checks)
    }

    @Test
    fun tvSwitchShortensTheWait() = runTest {
        var checks = 0
        var tv = false
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { tv },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        tv = true
        advanceTimeBy(1_000)
        scheduler.wake()
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS - 1_000 - 1)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, checks)
    }
}
