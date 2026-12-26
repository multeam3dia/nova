package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.player.PlaybackChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackChoiceTest {

    private fun hoster(name: String, track: String) = Hoster(name, track, "url")

    @Test
    fun germanTrackDoesNotCountAsSubtitleTrack() {
        assertTrue(PlaybackChoice.matchesTrack("Deutsch", hoster("VOE", "Deutsch")))
        assertTrue(PlaybackChoice.matchesTrack("Deutsch", hoster("VOE", "Deutsch · Synchron")))
        assertFalse(PlaybackChoice.matchesTrack("Deutsch", hoster("VOE", "Deutsch · Untertitel")))
        assertTrue(PlaybackChoice.matchesTrack("Untertitel", hoster("VOE", "Deutsch · Untertitel")))
        assertTrue(PlaybackChoice.matchesTrack("Englisch", hoster("VOE", "Englisch")))
        assertTrue(PlaybackChoice.matchesTrack("Englisch", hoster("VOE", "Englisch · Untertitel")))
    }

    @Test
    fun selectedTrackWinsOverPreferredHosterWithOtherTrack() {
        val hosters = listOf(
            hoster("VOE", "Deutsch · Untertitel"),
            hoster("Filemoon", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.trackHosters(hosters, "Deutsch", "VOE")
        assertEquals(listOf("Filemoon"), result.map { it.name })
    }

    @Test
    fun preferredHosterComesFirstWithinTheSelectedTrack() {
        val hosters = listOf(
            hoster("Filemoon", "Deutsch · Synchron"),
            hoster("VOE", "Deutsch · Synchron"),
            hoster("Vidmoly", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.trackHosters(hosters, "Deutsch", "VOE")
        assertEquals(listOf("VOE", "Filemoon", "Vidmoly"), result.map { it.name })
    }

    @Test
    fun otherHostersWithTheTrackAreFoundWhenPreferredIsMissing() {
        val hosters = listOf(
            hoster("Doodstream", "Englisch"),
            hoster("Filemoon", "Englisch")
        )
        val result = PlaybackChoice.trackHosters(hosters, "Englisch", "VOE")
        assertEquals(listOf("Doodstream", "Filemoon"), result.map { it.name })
    }

    @Test
    fun noTrackAnywhereLeavesNoTrackHosterAndShowDialog() {
        val hosters = listOf(
            hoster("VOE", "Deutsch · Untertitel"),
            hoster("Filemoon", "Englisch")
        )
        assertTrue(PlaybackChoice.trackHosters(hosters, "Deutsch", "VOE").isEmpty())
    }

    @Test
    fun recoveryTriesSelectedTrackFirstThenAllRemainingProviders() {
        val hosters = listOf(
            hoster("Filemoon", "Englisch"),
            hoster("VOE", "Deutsch · Synchron"),
            hoster("Doodstream", "Englisch"),
            hoster("Byse", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.recoveryHosters(hosters, "Deutsch", "VOE")
        assertEquals(
            listOf("VOE", "Byse", "Filemoon", "Doodstream"),
            result.map { it.name }
        )
    }

    @Test
    fun fallbackPutsPreferredHosterFirstAndKeepsPageOrder() {
        val hosters = listOf(
            hoster("Filemoon", "Englisch"),
            hoster("VOE", "Deutsch · Untertitel"),
            hoster("Doodstream", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.fallbackHosters(hosters, "VOE")
        assertEquals(listOf("VOE", "Filemoon", "Doodstream"), result.map { it.name })
    }

    @Test
    fun rememberedFastHosterComesFirstWithinTheSelectedTrack() {
        val hosters = listOf(
            hoster("Filemoon", "Deutsch · Synchron"),
            hoster("VOE", "Deutsch · Synchron"),
            hoster("Vidmoly", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.trackHosters(
            hosters,
            "Deutsch",
            "VOE",
            fastHoster = "Vidmoly"
        )
        assertEquals(listOf("Vidmoly", "VOE", "Filemoon"), result.map { it.name })
    }

    @Test
    fun rememberedFastHosterOfAnotherTrackIsNotUsed() {
        val hosters = listOf(
            hoster("Filemoon", "Englisch"),
            hoster("VOE", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.trackHosters(
            hosters,
            "Deutsch",
            "VOE",
            fastHoster = "Filemoon"
        )
        assertEquals(listOf("VOE"), result.map { it.name })
    }

    @Test
    fun fallbackPutsRememberedFastHosterBeforeThePreferredOne() {
        val hosters = listOf(
            hoster("Filemoon", "Englisch"),
            hoster("VOE", "Deutsch · Untertitel"),
            hoster("Doodstream", "Deutsch · Synchron")
        )
        val result = PlaybackChoice.fallbackHosters(hosters, "VOE", fastHoster = "Doodstream")
        assertEquals(listOf("Doodstream", "VOE", "Filemoon"), result.map { it.name })
    }
}
