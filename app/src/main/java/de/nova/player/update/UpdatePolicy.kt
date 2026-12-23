package de.nova.player.update

/** Timing rules for the automatic update check. */
object UpdatePolicy {
    /** While the app stays open, a phone looks for a new release this often. */
    const val PHONE_INTERVAL_MS = 6L * 60L * 60L * 1000L

    /**
     * A TV checks more often while the app is open. 5 minutes is the current
     * test value and can be raised again later.
     */
    const val TV_INTERVAL_MS = 5L * 60L * 1000L

    /**
     * On a phone two automatic checks are at least this far apart, also across
     * an app restart. On a TV there is no such lock.
     */
    const val PHONE_MIN_GAP_MS = 2L * 60L * 1000L

    /** Shortest wait after a failed check. Each further failure doubles it. */
    const val RETRY_MIN_MS = 30L * 1000L

    /** Longest wait between the quick retries after failures. */
    const val RETRY_MAX_MS = 8L * 60L * 1000L

    /** After this many failed rounds the normal interval applies again. */
    const val MAX_RETRIES = 5

    /**
     * After the installer was started, no automatic check shows the dialog
     * again for a while. This stops a second dialog while the installer is
     * open or right after the user returns from it.
     */
    const val INSTALL_QUIET_MS = 10L * 60L * 1000L

    fun intervalMs(isTv: Boolean): Long = if (isTv) TV_INTERVAL_MS else PHONE_INTERVAL_MS

    /** Wait after [failedTries] failed checks in a row. */
    fun retryDelayMs(failedTries: Int): Long {
        val shift = (failedTries - 1).coerceIn(0, 4)
        return (RETRY_MIN_MS shl shift).coerceAtMost(RETRY_MAX_MS)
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

    /**
     * A new APK is loaded quietly in the background only when the user allows
     * it and the connection is not metered. Mobile data stays free.
     */
    fun shouldPreload(enabled: Boolean, unmetered: Boolean): Boolean = enabled && unmetered
}
