package de.nova.player

import de.nova.player.update.UpdateCheckResult
import de.nova.player.update.UpdatePolicy
import de.nova.player.update.UpdateScheduler
import kotlinx.coroutines.CompletableDeferred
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
    fun tvReturnChecksAtOnceEveryTime() = runTest {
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

        // A late resume signal from the same app start does not double check.
        scheduler.wake()
        runCurrent()
        assertEquals(1, checks)

        // No time lock on TV: a return checks anyway.
        advanceTimeBy(1_000)
        scheduler.wake()
        runCurrent()
        assertEquals(2, checks)

        advanceTimeBy(1_000)
        scheduler.wake()
        runCurrent()
        assertEquals(3, checks)
    }

    @Test
    fun phoneReturnWaitsTwoMinutesBetweenChecks() = runTest {
        var checks = 0
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { false },
            now = { testScheduler.currentTime },
            wallNow = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        // Right after the start check a return does not ask GitHub again.
        scheduler.wake()
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(UpdatePolicy.PHONE_MIN_GAP_MS - 1)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, checks)

        // After the full gap a return checks at once.
        advanceTimeBy(UpdatePolicy.PHONE_MIN_GAP_MS)
        scheduler.wake()
        runCurrent()
        assertEquals(3, checks)
    }

    @Test
    fun phoneLockHoldsAcrossRestartWithStoredTime() = runTest {
        var checks = 0
        var stored = 1_000_000L - 30_000L
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { false },
            now = { testScheduler.currentTime },
            wallNow = { 1_000_000L + testScheduler.currentTime },
            lastAttemptAt = { stored },
            markAttempt = { stored = it }
        )
        scheduler.start()
        runCurrent()
        // The last automatic check was 30 s ago, so the first check waits.
        assertEquals(0, checks)
        advanceTimeBy(90_000 - 1)
        runCurrent()
        assertEquals(0, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, checks)
        // The new attempt time was stored.
        assertEquals(1_000_000L + testScheduler.currentTime, stored)
    }

    @Test
    fun tvIgnoresStoredPhoneTime() = runTest {
        var checks = 0
        var stored = 1_000_000L - 1_000L
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { true },
            now = { testScheduler.currentTime },
            wallNow = { 1_000_000L + testScheduler.currentTime },
            lastAttemptAt = { stored },
            markAttempt = { stored = it }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)
        assertEquals(1_000_000L + testScheduler.currentTime, stored)
    }

    @Test
    fun wakeDuringTheCheckDoesNotStartASecondCheck() = runTest {
        var checks = 0
        var gate: CompletableDeferred<Unit>? = CompletableDeferred()
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = {
                checks++
                gate?.await()
                UpdateCheckResult.CHECKED
            },
            isTv = { true },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)
        // The startup wake arrives while the first check is running.
        scheduler.wake()
        gate?.complete(Unit)
        gate = null
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(1, checks)

        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS - 2_000)
        runCurrent()
        assertEquals(2, checks)
    }

    @Test
    fun disabledSkipsAllChecksUntilEnabledAgain() = runTest {
        var checks = 0
        var enabled = false
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { true },
            enabled = { enabled },
            now = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(0, checks)
        advanceTimeBy(UpdatePolicy.TV_INTERVAL_MS * 3)
        runCurrent()
        assertEquals(0, checks)
        scheduler.wake()
        runCurrent()
        assertEquals(0, checks)

        enabled = true
        scheduler.wake()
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
    fun phoneRetriesAlsoKeepTheTwoMinuteGap() = runTest {
        var checks = 0
        var result = UpdateCheckResult.FAILED
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; result },
            isTv = { false },
            now = { testScheduler.currentTime },
            wallNow = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        // The 30 s retry waits until the 2-minute phone gap has passed.
        advanceTimeBy(UpdatePolicy.PHONE_MIN_GAP_MS - 1)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, checks)

        result = UpdateCheckResult.CHECKED
        advanceTimeBy(UpdatePolicy.PHONE_MIN_GAP_MS)
        runCurrent()
        assertEquals(3, checks)

        advanceTimeBy(UpdatePolicy.PHONE_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(3, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(4, checks)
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
    fun switchToTvChecksAtOnce() = runTest {
        var checks = 0
        var tv = false
        val scheduler = UpdateScheduler(
            scope = backgroundScope,
            check = { checks++; UpdateCheckResult.CHECKED },
            isTv = { tv },
            now = { testScheduler.currentTime },
            wallNow = { testScheduler.currentTime }
        )
        scheduler.start()
        runCurrent()
        assertEquals(1, checks)

        // On the phone the return would wait; as a TV it checks at once.
        advanceTimeBy(1_000)
        tv = true
        scheduler.wake()
        runCurrent()
        assertEquals(2, checks)

        // And the next quick return on TV checks again.
        advanceTimeBy(1_000)
        scheduler.wake()
        runCurrent()
        assertEquals(3, checks)
    }
}
