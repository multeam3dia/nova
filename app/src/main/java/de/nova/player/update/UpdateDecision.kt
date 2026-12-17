package de.nova.player.update

/**
 * Pure rules of the automatic update check. Separated from Android and
 * network code so the start conditions and the version comparison stay
 * easy to test.
 */
object UpdateDecision {

    /** What the automatic check should do before it talks to GitHub. */
    enum class Start {
        /** Ask GitHub for the newest release. */
        CHECK,
        /** The automatic check is switched off. */
        DISABLED,
        /** A release hint is already waiting for the user. */
        PENDING,
        /** "Später" in the update dialog is still active. */
        SNOOZED
    }

    /** What to do with the release that GitHub answered. */
    enum class Result {
        /** Show the update dialog. */
        SHOW,
        /** The installed version is already the newest one. */
        UP_TO_DATE,
        /** The user skipped this exact version in the update dialog. */
        SKIPPED_VERSION
    }

    fun beforeCheck(
        autoEnabled: Boolean,
        hasPending: Boolean,
        snoozeUntil: Long,
        now: Long
    ): Start = when {
        !autoEnabled -> Start.DISABLED
        hasPending -> Start.PENDING
        now < snoozeUntil -> Start.SNOOZED
        else -> Start.CHECK
    }

    fun afterFetch(
        tag: String,
        currentVersion: String,
        skippedVersion: String
    ): Result = when {
        !Version.isNewer(tag, currentVersion) -> Result.UP_TO_DATE
        tag == skippedVersion -> Result.SKIPPED_VERSION
        else -> Result.SHOW
    }
}
