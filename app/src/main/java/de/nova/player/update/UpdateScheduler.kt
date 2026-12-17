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
    /** A pending hint or "Später" keeps the check quiet for now. */
    SKIPPED
}

/**
 * Runs the automatic update checks for the whole app process. A paused screen
 * or the TV screen saver does not stop it. It checks at once at app start and
 * then after the device interval; a failure gets quick retries. A return to
 * the app asks for a check at once, but not more often than [minGapMs].
 *
 * [now] is a monotonic clock. The app passes `SystemClock.elapsedRealtime()`
 * so standby time counts as passed. The wait itself uses the coroutine delay,
 * which stops during deep sleep; a wake on resume catches that case.
 */
class UpdateScheduler(
    private val scope: CoroutineScope,
    private val check: suspend () -> UpdateCheckResult,
    private val isTv: suspend () -> Boolean,
    private val minGapMs: Long = UpdatePolicy.RESUME_MIN_GAP_MS,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var started = false
    private var tried = false
    private var triedAt = 0L

    /** Starts the loop once. Returns at once; the loop runs in [scope]. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            var failedTries = 0
            var scheduledFrom = now()
            var nextAt = scheduledFrom
            while (true) {
                val remaining = nextAt - now()
                if (remaining > 0L) {
                    withTimeoutOrNull(remaining) { wake.receive() }
                    if (now() < nextAt) {
                        // Woken early by a return to the app or a layout switch.
                        val checkNow = failedTries == 0 && allows()
                        if (!checkNow) {
                            // Keep the retries and the current wait. A switch
                            // to the TV layout can shorten the wait.
                            val tv = isTvSafe()
                            val shorter =
                                scheduledFrom + UpdatePolicy.nextDelayMs(failedTries, tv)
                            if (shorter < nextAt) nextAt = shorter
                            continue
                        }
                    }
                }
                val result = try {
                    check()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    UpdateCheckResult.FAILED
                }
                tried = true
                triedAt = now()
                failedTries = when (result) {
                    UpdateCheckResult.CHECKED -> 0
                    UpdateCheckResult.FAILED -> failedTries + 1
                    UpdateCheckResult.SKIPPED -> failedTries
                }
                val tv = isTvSafe()
                scheduledFrom = now()
                nextAt = scheduledFrom + UpdatePolicy.nextDelayMs(failedTries, tv)
            }
        }
    }

    /** A return to the app or a layout change asks for a check now. */
    fun wake() {
        wake.trySend(Unit)
    }

    /** True at least [minGapMs] after the last check, or before the first one. */
    private fun allows(): Boolean = !tried || now() - triedAt >= minGapMs

    private suspend fun isTvSafe(): Boolean = try {
        isTv()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        false
    }
}
