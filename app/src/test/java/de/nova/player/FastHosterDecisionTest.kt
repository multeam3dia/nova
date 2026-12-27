package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.player.FastHosterAction
import de.nova.player.player.FastHosterDecision
import de.nova.player.player.PlaybackStartTiming
import org.junit.Assert.assertEquals
import org.junit.Test

class FastHosterDecisionTest {

    private val fast = PlaybackStartTiming(toFirstPictureMs = 3_000L, bufferedMs = 500L)
    private val slow = PlaybackStartTiming(toFirstPictureMs = 20_000L, bufferedMs = 500L)
    private val buffering = PlaybackStartTiming(toFirstPictureMs = 3_000L, bufferedMs = 6_000L)

    private fun decide(
        started: String,
        remembered: String = "",
        tried: Boolean = false,
        sameTrack: Boolean = true,
        fallback: Boolean = false,
        offline: Boolean = false,
        timing: PlaybackStartTiming = fast
    ) = FastHosterDecision.decide(
        startedHoster = started,
        rememberedHoster = remembered,
        rememberedTried = tried,
        sameTrack = sameTrack,
        fallback = fallback,
        offline = offline,
        timing = timing
    )

    @Test
    fun fastStartRemembersTheStartedProvider() {
        assertEquals(FastHosterAction.REMEMBER, decide(started = "Filemoon", remembered = "VOE"))
    }

    @Test
    fun slowOrLongBufferingDropsOnlyTheRememberedProvider() {
        assertEquals(
            FastHosterAction.FORGET,
            decide(started = "VOE", remembered = "VOE", timing = slow)
        )
        assertEquals(
            FastHosterAction.FORGET,
            decide(started = "voe", remembered = "VOE", timing = buffering)
        )
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Filemoon", remembered = "VOE", timing = slow)
        )
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "VOE", remembered = "", timing = slow)
        )
    }

    @Test
    fun slowStartAfterTheRememberedProviderFailedOrLostDropsIt() {
        assertEquals(
            FastHosterAction.FORGET,
            decide(started = "Filemoon", remembered = "VOE", tried = true, timing = slow)
        )
        assertEquals(
            FastHosterAction.FORGET,
            decide(started = "Filemoon", remembered = "VOE", tried = true, timing = buffering)
        )
        // The remembered provider was not offered at all, so nothing is known.
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Filemoon", remembered = "VOE", tried = false, timing = slow)
        )
        // A fast start of another provider replaces the entry instead.
        assertEquals(
            FastHosterAction.REMEMBER,
            decide(started = "Filemoon", remembered = "VOE", tried = true, timing = fast)
        )
        // An empty memory has nothing to drop.
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Filemoon", remembered = "", tried = true, timing = slow)
        )
    }

    @Test
    fun fallbackOrOtherTrackNeverStoresButDropsAFailedRememberedProvider() {
        // A fast fallback of another track stores nothing.
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Filemoon", remembered = "VOE", sameTrack = false, fallback = true)
        )
        // A fast start on another track after recovery stores nothing.
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Filemoon", remembered = "VOE", sameTrack = false)
        )
        // The remembered provider started on another track, so it is not judged.
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "VOE", remembered = "VOE", sameTrack = false, timing = slow)
        )
        // The remembered provider failed; a slow fallback still drops it.
        assertEquals(
            FastHosterAction.FORGET,
            decide(
                started = "Filemoon",
                remembered = "VOE",
                tried = true,
                sameTrack = false,
                fallback = true,
                timing = slow
            )
        )
        // The remembered provider failed; a slow recovery on another track drops it.
        assertEquals(
            FastHosterAction.FORGET,
            decide(
                started = "Filemoon",
                remembered = "VOE",
                tried = true,
                sameTrack = false,
                timing = slow
            )
        )
        // A fallback of the remembered provider itself started slowly.
        assertEquals(
            FastHosterAction.FORGET,
            decide(started = "VOE", remembered = "VOE", fallback = true, timing = slow)
        )
    }

    @Test
    fun offeredForTrackNeedsTheNameOnTheSelectedTrack() {
        val candidates = listOf(
            Hoster("VOE", "Deutsch", "u1"),
            Hoster("Filemoon", "Englisch", "u2")
        )
        assertEquals(true, FastHosterDecision.offeredForTrack(candidates, "voe", "Deutsch"))
        assertEquals(false, FastHosterDecision.offeredForTrack(candidates, "Filemoon", "Deutsch"))
        assertEquals(true, FastHosterDecision.offeredForTrack(candidates, "Filemoon", "Englisch"))
        assertEquals(false, FastHosterDecision.offeredForTrack(candidates, "", "Deutsch"))
        assertEquals(false, FastHosterDecision.offeredForTrack(emptyList(), "VOE", "Deutsch"))
    }

    @Test
    fun noStartDropsTheRememberedProviderOnlyWhenItWasOffered() {
        assertEquals(
            FastHosterAction.FORGET,
            FastHosterDecision.decideWithoutStart(rememberedHoster = "VOE", rememberedTried = true)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decideWithoutStart(rememberedHoster = "VOE", rememberedTried = false)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decideWithoutStart(rememberedHoster = "", rememberedTried = true)
        )
    }

    @Test
    fun offlinePlaybackAndBlankInputsChangeNothing() {
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Offline", offline = true, timing = fast)
        )
        assertEquals(
            FastHosterAction.KEEP,
            decide(started = "Offline", remembered = "VOE", tried = true, offline = true, timing = slow)
        )
        assertEquals(FastHosterAction.KEEP, decide(started = "", remembered = "VOE", timing = slow))
    }
}
