package de.nova.player.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Result of one automatic update check. */
enum class UpdateCheckResult {
    /** GitHub answered, or the check found nothing newer. */
    CHECKED,
    /** The check failed and should be tried again soon. */
    FAILED,
    /** A pending hint, "Später" or a skipped version keeps the check quiet. */
    SKIPPED
}

/**
 * Runs the automatic update checks for the whole app process. A paused screen
 * or the TV screen saver does not stop it. It checks at once at app start and
 * then after the device interval; a failure gets quick retries.
 *
 * A TV checks on every return to the app without a time lock. A phone keeps
 * [PHONE_GAP_MS] between automatic checks. The last attempt is stored through
 * [lastAttemptAt] and [markAttempt] (wall clock), so the phone lock also holds
 * across an app restart. While [enabled] is false no automatic check runs.
 *
 * [now] is a monotonic clock. The app passes `SystemClock.elapsedRealtime()`
 * so standby time counts as passed. The wait itself uses the coroutine delay,
 * which stops during deep sleep; a wake on resume catches that case.
 */
class UpdateScheduler(
    private val scope: CoroutineScope,
    private val check: suspend () -> UpdateCheckResult,
    private val isTv: suspend () -> Boolean,
    private val enabled: suspend () -> Boolean = { true },
    private val minGapMs: Long = UpdatePolicy.PHONE_MIN_GAP_MS,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallNow: () -> Long = { System.currentTimeMillis() },
    private val lastAttemptAt: suspend () -> Long = { 0L },
    private val markAttempt: suspend (Long) -> Unit = {}
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var started = false

    /** Starts the loop once. Returns at once; the loop runs in [scope]. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            var failedTries = 0
            var scheduledFrom = now()
            var nextAt = scheduledFrom
            var tried = false
            var triedAt = 0L
            var loaded = false

            fun allowed(tv: Boolean): Boolean =
                tv || !tried || now() - triedAt >= minGapMs

            fun delayAfter(tv: Boolean, base: Long): Long {
                var at = base + UpdatePolicy.nextDelayMs(failedTries, tv)
                if (!tv) {
                    val gapEnd = triedAt + minGapMs
                    if (at < gapEnd) at = gapEnd
                }
                return at
            }

            while (true) {
                val tvAtStart = isTvSafe()
                if (!enabledSafe()) {
                    failedTries = 0
                    loaded = false
                    wake.receive()
                    nextAt = now()
                    continue
                }
                if (!loaded) {
                    loaded = true
                    val last = try {
                        lastAttemptAt()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        0L
                    }
                    if (!tvAtStart && last > 0L) {
                        // Count the stored wall-clock time against the phone
                        // lock, also when the clock was moved backwards.
                        val passed = (wallNow() - last).let { if (it < 0L) minGapMs else it }
                        tried = true
                        triedAt = now() - passed
                        if (passed < minGapMs) {
                            // The first check waits until the stored lock ends.
                            val gapEnd = triedAt + minGapMs
                            if (gapEnd > nextAt) nextAt = gapEnd
                        }
                    }
                }
                val remaining = nextAt - now()
                var early = false
                if (remaining > 0L) {
                    early = withTimeoutOrNull(remaining) { wake.receive() } != null
                }
                val at = now()
                if (early && at < nextAt) {
                    // Woken early by a return to the app, a layout change or
                    // the setting switch.
                    val tv = isTvSafe()
                    if (!enabledSafe()) continue
                    if (failedTries == 0) {
                        if (!allowed(tv)) {
                            val gapEnd = triedAt + minGapMs
                            if (gapEnd < nextAt) nextAt = gapEnd
                            continue
                        }
                        // A wake that arrives just after a check (for example
                        // the resume signal of the same app start) must not
                        // cause an immediate second request on a TV.
                        if (tv && tried && now() - triedAt < TV_WAKE_SETTLE_MS) continue
                        // Allowed: run the check now.
                    } else {
                        // Keep the retries; a switch to the TV layout can
                        // shorten the wait.
                        val shorter = delayAfter(tv, scheduledFrom)
                        if (shorter < nextAt) nextAt = shorter
                        continue
                    }
                } else if (at < nextAt) {
                    continue
                }
                if (!enabledSafe()) continue
                val tv = isTvSafe()
                if (!allowed(tv)) {
                    val gapEnd = triedAt + minGapMs
                    if (gapEnd < nextAt) nextAt = gapEnd
                    continue
                }
                // Drop wake signals from the app start or from during the
                // check, so they do not start a second check right away.
                drainWake()
                val result = try {
                    check()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    UpdateCheckResult.FAILED
                }
                drainWake()
                tried = true
                triedAt = now()
                try {
                    markAttempt(wallNow())
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // The in-memory lock still works if storing fails.
                }
                failedTries = when (result) {
                    UpdateCheckResult.CHECKED -> 0
                    UpdateCheckResult.FAILED -> failedTries + 1
                    UpdateCheckResult.SKIPPED -> failedTries
                }
                val tvAfter = isTvSafe()
                scheduledFrom = now()
                nextAt = delayAfter(tvAfter, scheduledFrom)
            }
        }
    }

    /** A return to the app, a layout change or a setting change asks for a check. */
    fun wake() {
        wake.trySend(Unit)
    }

    private fun drainWake() {
        while (wake.tryReceive().isSuccess) {
            // Drop stale signals.
        }
    }

    private suspend fun enabledSafe(): Boolean = try {
        enabled()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        true
    }

    private suspend fun isTvSafe(): Boolean = try {
        isTv()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        false
    }

    private companion object {
        /** Short settle time that swallows a duplicate resume signal at start. */
        const val TV_WAKE_SETTLE_MS = 1_000L
    }
}
