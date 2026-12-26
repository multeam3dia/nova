package de.nova.player.player

import de.nova.player.core.Hoster

/**
 * Chooses which hoster entries to try for a playback. The selected audio track
 * comes first; the preferred hoster only decides the order within that track.
 */
object PlaybackChoice {

    /**
     * True when [hoster] offers the selected [track].
     *
     * "Deutsch" means German audio, so a "Deutsch · Untertitel" entry does not
     * count: that track has subtitles and no German dub. "Untertitel" matches
     * every subtitle track, "Englisch" every English track.
     */
    fun matchesTrack(track: String, hoster: Hoster): Boolean {
        val wanted = track.trim()
        val label = hoster.trackLabel.trim()
        if (wanted.equals("Deutsch", ignoreCase = true)) {
            return label.contains("Deutsch", ignoreCase = true) &&
                !label.contains("Untertitel", ignoreCase = true)
        }
        return label.contains(wanted, ignoreCase = true)
    }

    /**
     * Hoster entries with the selected track, the fastest known hoster for the
     * title first, then the preferred hoster.
     */
    fun trackHosters(
        hosters: List<Hoster>,
        track: String,
        preferredHoster: String,
        fastHoster: String = ""
    ): List<Hoster> = hosters
        .filter { matchesTrack(track, it) }
        .sortedWith(hosterOrder(preferredHoster, fastHoster))

    /**
     * All entries as a fallback when the selected track is not available. The
     * fastest known hoster comes first, then the preferred hoster, the rest
     * keep the page order.
     */
    fun fallbackHosters(
        hosters: List<Hoster>,
        preferredHoster: String,
        fastHoster: String = ""
    ): List<Hoster> = hosters.sortedWith(hosterOrder(preferredHoster, fastHoster))

    private fun hosterOrder(preferredHoster: String, fastHoster: String): Comparator<Hoster> =
        compareBy {
            when {
                fastHoster.isNotBlank() && it.name.equals(fastHoster, ignoreCase = true) -> 0
                it.name.equals(preferredHoster, ignoreCase = true) -> 1
                else -> 2
            }
        }

    /**
     * Entry order for automatic recovery after a playback error: the selected
     * track first, then every remaining provider on the page, so no provider
     * is left out when the stream breaks.
     */
    fun recoveryHosters(
        hosters: List<Hoster>,
        track: String,
        preferredHoster: String
    ): List<Hoster> {
        val selected = trackHosters(hosters, track, preferredHoster)
        val selectedKeys = selected.map { PlaybackRecovery.hosterKey(it) }.toSet()
        val rest = fallbackHosters(hosters, preferredHoster)
            .filter { PlaybackRecovery.hosterKey(it) !in selectedKeys }
        return selected + rest
    }
}
