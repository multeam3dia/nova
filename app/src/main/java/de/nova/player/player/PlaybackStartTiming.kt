package de.nova.player.player

/**
 * Time from the start of a playback attempt until the first picture shows,
 * including the buffering before it.
 */
data class PlaybackStartTiming(
    val toFirstPictureMs: Long,
    val bufferedMs: Long
) {
    /**
     * True when the first picture came fast and with little buffering. Only then
     * a provider replaces the remembered fast provider of a title.
     */
    val isFast: Boolean
        get() = toFirstPictureMs in 0..MAX_FIRST_PICTURE_MS &&
            bufferedMs in 0..MAX_START_BUFFER_MS

    companion object {
        /** Longer starts do not replace the remembered provider. */
        const val MAX_FIRST_PICTURE_MS = 15_000L
        /** Buffering before the first picture that still counts as a fast start. */
        const val MAX_START_BUFFER_MS = 5_000L

        fun between(
            startedAtMs: Long,
            firstPictureAtMs: Long,
            bufferedMs: Long
        ): PlaybackStartTiming = PlaybackStartTiming(
            toFirstPictureMs = (firstPictureAtMs - startedAtMs).coerceAtLeast(0L),
            bufferedMs = bufferedMs.coerceAtLeast(0L)
        )
    }
}
