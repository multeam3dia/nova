package de.nova.player

import de.nova.player.player.FastHosterAction
import de.nova.player.player.FastHosterDecision
import de.nova.player.player.PlaybackStartTiming
import org.junit.Assert.assertEquals
import org.junit.Test

class FastHosterDecisionTest {

    private val fast = PlaybackStartTiming(toFirstPictureMs = 3_000L, bufferedMs = 500L)
    private val slow = PlaybackStartTiming(toFirstPictureMs = 20_000L, bufferedMs = 500L)
    private val buffering = PlaybackStartTiming(toFirstPictureMs = 3_000L, bufferedMs = 6_000L)

    @Test
    fun fastStartRemembersTheStartedProvider() {
        assertEquals(
            FastHosterAction.REMEMBER,
            FastHosterDecision.decide(
                startedHoster = "Filemoon",
                rememberedHoster = "VOE",
                sameTrack = true,
                fallback = false,
                offline = false,
                timing = fast
            )
        )
    }

    @Test
    fun slowOrLongBufferingDropsOnlyTheRememberedProvider() {
        assertEquals(
            FastHosterAction.FORGET,
            FastHosterDecision.decide("VOE", "VOE", true, false, false, slow)
        )
        assertEquals(
            FastHosterAction.FORGET,
            FastHosterDecision.decide("voe", "VOE", true, false, false, buffering)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("Filemoon", "VOE", true, false, false, slow)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("VOE", "", true, false, false, slow)
        )
    }

    @Test
    fun fallbackOtherTrackAndOfflineNeverChangeTheMemory() {
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("VOE", "VOE", true, true, false, slow)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("VOE", "VOE", false, false, false, slow)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("VOE", "VOE", false, false, false, fast)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("Offline", "", true, false, true, fast)
        )
        assertEquals(
            FastHosterAction.KEEP,
            FastHosterDecision.decide("", "", true, false, false, fast)
        )
    }
}
