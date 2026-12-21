package de.nova.player.ui

/**
 * When the next-episode offer appears, like Streamflix Reborn: in the last
 * 30 seconds of the episode and on the end screen. The Streamflix prefetch runs
 * earlier, but the visible card uses the same 30 second minimum.
 */
internal const val NEXT_EPISODE_OFFER_BEFORE_END_MS = 30_000L

internal fun shouldShowNextEpisodeOffer(
    durationMs: Long,
    positionMs: Long,
    hasNext: Boolean,
    dismissed: Boolean,
    ended: Boolean
): Boolean {
    if (!hasNext || dismissed) return false
    if (ended) return true
    if (durationMs <= 0L) return false
    val remainingMs = durationMs - positionMs
    return remainingMs in 1..NEXT_EPISODE_OFFER_BEFORE_END_MS
}

internal fun nextEpisodeCountdownSeconds(
    durationMs: Long,
    positionMs: Long,
    ended: Boolean
): Int? {
    if (ended || durationMs <= 0L) return null
    val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
    if (remainingMs <= 0L) return null
    return ((remainingMs + 999L) / 1000L).toInt()
}

/**
 * The TV card is a visible preview in the last 30 seconds and must not take
 * remote focus. Only at the end may its buttons receive focus.
 */
internal fun nextEpisodePanelCanTakeFocus(isTv: Boolean, ended: Boolean): Boolean =
    !isTv || ended

internal fun canAutoContinue(
    autoplayNext: Boolean,
    hasSameSeasonNext: Boolean,
    hasNextSeasonNext: Boolean,
    autoplayNextSeason: Boolean
): Boolean = autoplayNext &&
    (hasSameSeasonNext || (autoplayNextSeason && hasNextSeasonNext))
