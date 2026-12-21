package de.nova.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The next-episode offer follows Streamflix: last 30 seconds and end screen. */
class NextEpisodeOfferLogicTest {

    @Test
    fun offerStartsAtThirtySecondsBeforeEnd() {
        assertFalse(shouldShowNextEpisodeOffer(1_200_000, 1_169_999, true, false, false))
        assertTrue(shouldShowNextEpisodeOffer(1_200_000, 1_170_000, true, false, false))
        assertTrue(shouldShowNextEpisodeOffer(1_200_000, 1_199_999, true, false, false))
        assertFalse(shouldShowNextEpisodeOffer(1_200_000, 1_200_000, true, false, false))
    }

    @Test
    fun noOfferWithoutNextEpisodeOrDuration() {
        assertFalse(shouldShowNextEpisodeOffer(1_200_000, 1_190_000, false, false, false))
        assertFalse(shouldShowNextEpisodeOffer(0, 0, true, false, false))
        assertFalse(shouldShowNextEpisodeOffer(1_200_000, 1_190_000, true, true, false))
        assertFalse(shouldShowNextEpisodeOffer(1_200_000, 1_200_000, true, true, true))
    }

    @Test
    fun offerStaysOnEndScreen() {
        assertTrue(shouldShowNextEpisodeOffer(1_200_000, 1_200_000, true, false, true))
        assertTrue(shouldShowNextEpisodeOffer(0, 0, true, false, true))
    }

    @Test
    fun countdownRoundsUpRemainingSeconds() {
        assertEquals(30, nextEpisodeCountdownSeconds(1_200_000, 1_170_000, false))
        assertEquals(30, nextEpisodeCountdownSeconds(1_200_000, 1_170_001, false))
        assertEquals(1, nextEpisodeCountdownSeconds(1_200_000, 1_199_999, false))
        assertNull(nextEpisodeCountdownSeconds(1_200_000, 1_200_000, false))
        assertNull(nextEpisodeCountdownSeconds(1_200_000, 1_200_000, true))
        assertNull(nextEpisodeCountdownSeconds(0, 0, false))
    }

    @Test
    fun tvPanelTakesFocusOnlyAtTheEnd() {
        assertTrue(nextEpisodePanelCanTakeFocus(isTv = false, ended = false))
        assertTrue(nextEpisodePanelCanTakeFocus(isTv = false, ended = true))
        assertFalse(nextEpisodePanelCanTakeFocus(isTv = true, ended = false))
        assertTrue(nextEpisodePanelCanTakeFocus(isTv = true, ended = true))
    }

    @Test
    fun autoContinueRespectsNextSeasonSetting() {
        assertTrue(canAutoContinue(true, true, false, false))
        assertTrue(canAutoContinue(true, false, true, true))
        assertFalse(canAutoContinue(true, false, true, false))
        assertFalse(canAutoContinue(false, true, true, true))
        assertFalse(canAutoContinue(true, false, false, true))
    }
}
