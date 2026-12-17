package de.nova.player.update

/** Timing rules for the automatic update check. */
object UpdatePolicy {
    /** While the app stays open, a phone looks for a new release this often. */
    const val PHONE_INTERVAL_MS = 6L * 60L * 60L * 1000L

    /** A TV checks more often while the app is open. */
    const val TV_INTERVAL_MS = 30L * 60L * 1000L

    /** No second successful check right after start or resume. */
    const val MIN_GAP_MS = 15L * 60L * 1000L

    /** Shortest wait after a failed check. Each further failure doubles it. */
    const val RETRY_MIN_MS = 30L * 1000L

    /** After this many failed rounds the normal interval applies again. */
    const val MAX_RETRIES = 5

    fun intervalMs(isTv: Boolean): Long = if (isTv) TV_INTERVAL_MS else PHONE_INTERVAL_MS

    /** Wait after [failedTries] failed checks in a row. */
    fun retryDelayMs(failedTries: Int): Long {
        val shift = (failedTries - 1).coerceIn(0, 5)
        return (RETRY_MIN_MS shl shift).coerceAtMost(MIN_GAP_MS)
    }

    /**
     * Wait before the next automatic check. A successful check or too many
     * failures in a row use the normal TV/phone interval again.
     */
    fun nextDelayMs(failedTries: Int, isTv: Boolean): Long =
        if (failedTries <= 0 || failedTries > MAX_RETRIES) intervalMs(isTv)
        else retryDelayMs(failedTries)

    /** The update dialog waits while an episode or film plays. */
    fun showDialog(inPlayer: Boolean): Boolean = !inPlayer
}

/**
 * Remembers the time of the last successful update check. A failed check,
 * for example at start before the network is ready, does not start the gap,
 * so the next check can try again at once.
 */
class UpdateGate(
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private var checkedAt = 0L

    /** True when a check may run now. */
    fun allowsCheck(): Boolean {
        if (checkedAt == 0L) return true
        return now() - checkedAt >= UpdatePolicy.MIN_GAP_MS
    }

    /** Starts the gap. Call only after GitHub gave an answer. */
    fun markSuccess() {
        checkedAt = now()
    }
}
