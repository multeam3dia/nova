package de.nova.player.player

import de.nova.player.core.Hoster

/** One automatic resume attempt after a playback error. */
internal data class RecoveryAttempt(
    val number: Int,
    val target: String,
    val hoster: String,
    val track: String,
    val positionMs: Long,
    val reason: String
)

/**
 * Orders the automatic recovery after a playback error: reload the same stream
 * once, then try each remaining provider once, and keep the starting position.
 * One instance belongs to one episode.
 */
internal class PlaybackRecovery {
    private var streamRetried = false
    private val usedHosters = mutableSetOf<String>()
    private var attempts = 0

    /**
     * Starts a fresh list for the first stream of a playback or a manual retry.
     * Providers that already failed while loading the stream are skipped.
     */
    fun startFresh(
        hosterKey: String,
        failedHosters: Set<String> = emptySet()
    ) {
        usedHosters.clear()
        attempts = 0
        usedHosters.add(hosterKey)
        usedHosters.addAll(failedHosters)
        streamRetried = false
    }

    /** Gives a newly loaded provider its own single same-stream retry. */
    fun startProvider(hosterKey: String) {
        usedHosters.add(hosterKey)
        streamRetried = false
    }

    /** True only once for the current loaded stream. */
    fun takeSameStreamRetry(): Boolean {
        if (streamRetried) return false
        streamRetried = true
        return true
    }

    /**
     * Returns the next provider that was not tried yet and marks it as tried,
     * so a failed resolution does not select the same entry again.
     */
    fun nextHoster(candidates: List<Hoster>): Hoster? {
        val next = candidates.firstOrNull { hosterKey(it) !in usedHosters } ?: return null
        usedHosters.add(hosterKey(next))
        return next
    }

    fun recordAttempt(
        target: String,
        hoster: String,
        track: String,
        positionMs: Long,
        reason: String
    ): RecoveryAttempt {
        attempts += 1
        return RecoveryAttempt(
            number = attempts,
            target = target,
            hoster = hoster,
            track = track,
            positionMs = positionMs.coerceAtLeast(0L),
            reason = reason
        )
    }

    companion object {
        const val SAME_STREAM = "gleicher Stream"
        const val NEXT_PROVIDER = "nächster Anbieter"

        fun hosterKey(hoster: Hoster): String =
            hoster.name.trim().lowercase() + "|" + hoster.trackLabel.trim().lowercase()
    }
}

internal fun recoveryAttemptLine(attempt: RecoveryAttempt): String =
    "Automatische Wiederaufnahme: Versuch=${attempt.number}, Ziel=${attempt.target}, " +
        "Hoster=${attempt.hoster.ifBlank { "unbekannt" }}, " +
        "Spur=${attempt.track.ifBlank { "Standard" }}, " +
        "Grund=${attempt.reason}, Position=${attempt.positionMs} ms"

internal fun recoveryFailedLine(attempt: RecoveryAttempt, reason: String): String =
    "Automatische Wiederaufnahme fehlgeschlagen: Versuch=${attempt.number}, " +
        "Ziel=${attempt.target}, Hoster=${attempt.hoster.ifBlank { "unbekannt" }}, " +
        "Grund=$reason, Position=${attempt.positionMs} ms"

internal fun recoverySuccessLine(attempt: RecoveryAttempt): String =
    "Automatische Wiederaufnahme erfolgreich: Versuch=${attempt.number}, " +
        "Ziel=${attempt.target}, Hoster=${attempt.hoster.ifBlank { "unbekannt" }}, " +
        "Position=${attempt.positionMs} ms"

internal fun recoveryExhaustedLine(reason: String, track: String): String =
    "Automatische Wiederaufnahme beendet: kein weiterer Anbieter verfügbar, " +
        "Spur=${track.ifBlank { "Standard" }}, Grund=$reason"
