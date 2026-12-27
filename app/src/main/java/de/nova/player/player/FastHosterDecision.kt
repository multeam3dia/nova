package de.nova.player.player

/** What happens to the remembered fast provider after the first picture. */
enum class FastHosterAction { REMEMBER, FORGET, KEEP }

object FastHosterDecision {

    /**
     * Decides after the first picture whether [startedHoster] replaces the
     * remembered provider, drops it, or leaves it alone. Offline playback never
     * changes the memory, and a fallback of another track or a start on another
     * track never stores a new provider. A slow start or long buffering drops
     * the entry when the remembered provider itself started on the selected
     * track, or when it was offered and did not start, [rememberedTried], also
     * after a fallback or recovery on another track.
     */
    fun decide(
        startedHoster: String,
        rememberedHoster: String,
        rememberedTried: Boolean,
        sameTrack: Boolean,
        fallback: Boolean,
        offline: Boolean,
        timing: PlaybackStartTiming
    ): FastHosterAction = when {
        offline || startedHoster.isBlank() || rememberedHoster.isBlank() -> FastHosterAction.KEEP
        timing.isFast ->
            if (!fallback && sameTrack) FastHosterAction.REMEMBER else FastHosterAction.KEEP
        rememberedTried -> FastHosterAction.FORGET
        rememberedHoster.equals(startedHoster, ignoreCase = true) && sameTrack ->
            FastHosterAction.FORGET
        else -> FastHosterAction.KEEP
    }
}
