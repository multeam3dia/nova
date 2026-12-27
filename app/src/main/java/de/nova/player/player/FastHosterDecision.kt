package de.nova.player.player

import de.nova.player.core.Hoster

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

    /** True when [rememberedHoster] is offered in [candidates] for the selected [track]. */
    fun offeredForTrack(
        candidates: List<Hoster>,
        rememberedHoster: String,
        track: String
    ): Boolean = rememberedHoster.isNotBlank() && candidates.any {
        it.name.equals(rememberedHoster, ignoreCase = true) &&
            PlaybackChoice.matchesTrack(track, it)
    }

    /**
     * Decides when no provider starts, for example because the selected track
     * is missing. If the remembered provider was offered, [rememberedTried],
     * every offered provider failed to resolve, so its entry is dropped.
     */
    fun decideWithoutStart(
        rememberedHoster: String,
        rememberedTried: Boolean
    ): FastHosterAction =
        if (rememberedHoster.isNotBlank() && rememberedTried) FastHosterAction.FORGET
        else FastHosterAction.KEEP
}
