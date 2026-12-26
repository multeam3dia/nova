package de.nova.player

import de.nova.player.player.PlaybackStartTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStartTimingTest {

    @Test
    fun betweenComputesTheTimeToTheFirstPicture() {
        val timing = PlaybackStartTiming.between(
            startedAtMs = 1_000L,
            firstPictureAtMs = 5_500L,
            bufferedMs = 1_200L
        )
        assertEquals(4_500L, timing.toFirstPictureMs)
        assertEquals(1_200L, timing.bufferedMs)
        assertTrue(timing.isFast)
    }

    @Test
    fun negativeValuesBecomeZero() {
        val timing = PlaybackStartTiming.between(
            startedAtMs = 5_000L,
            firstPictureAtMs = 4_000L,
            bufferedMs = -10L
        )
        assertEquals(0L, timing.toFirstPictureMs)
        assertEquals(0L, timing.bufferedMs)
    }

    @Test
    fun fastStartNeedsAFastFirstPictureAndLittleBuffering() {
        assertTrue(PlaybackStartTiming(15_000L, 5_000L).isFast)
        assertFalse(PlaybackStartTiming(15_001L, 0L).isFast)
        assertTrue(PlaybackStartTiming(5_000L, 5_000L).isFast)
        assertFalse(PlaybackStartTiming(5_000L, 5_001L).isFast)
    }

    @Test
    fun unknownStartTimeIsNotAFastStart() {
        val timing = PlaybackStartTiming.between(
            startedAtMs = 0L,
            firstPictureAtMs = 100_000L,
            bufferedMs = 0L
        )
        assertFalse(timing.isFast)
    }
}
