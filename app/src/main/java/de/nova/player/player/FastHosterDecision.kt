package de.nova.player.player

/** What happens to the remembered fast provider after the first picture. */
enum class FastHosterAction { REMEMBER, FORGET, KEEP }

object FastHosterDecision {

    /**
     * Decides after the first picture whether [startedHoster] replaces the
     * remembered provider, drops it, or leaves it alone. A fallback of another
     * track and offline playback never change the memory. A slow start or long
     * buffering of the remembered provider itself drops its entry.
     */
    fun decide(
        startedHoster: String,
        rememberedHoster: String,
        sameTrack: Boolean,
        fallback: Boolean,
        offline: Boolean,
        timing: PlaybackStartTiming
    ): FastHosterAction = when {
        offline || fallback || startedHoster.isBlank() || !sameTrack -> FastHosterAction.KEEP
        timing.isFast -> FastHosterAction.REMEMBER
        rememberedHoster.equals(startedHoster, ignoreCase = true) -> FastHosterAction.FORGET
        else -> FastHosterAction.KEEP
    }
}
