package de.nova.player

import de.nova.player.player.SkipAction
import de.nova.player.player.SkipController
import de.nova.player.player.SkipSettings
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val intro = SkipStamp(SkipType.INTRO, 10_000, 40_000)
private val ending = SkipStamp(SkipType.ENDING, 1_380_000, 1_400_000)

class SkipControllerTest {

    @Test
    fun showsSegmentOnlyInsideAndNextEpisodeNearEnd() {
        var clock = 0L
        val c = SkipController(SkipSettings(autoEnabled = false), now = { clock })
        c.setStamps(listOf(intro, ending), fallback = false)
        assertFalse(c.onPosition(9_999, 1_400_000, true).visible)
        val state = c.onPosition(10_000, 1_400_000, true)
        assertTrue(state.visible)
        assertEquals("Intro überspringen", state.label)
        assertFalse(state.nextEpisode)
        val end = c.onPosition(1_380_000, 1_400_000, true)
        assertTrue(end.nextEpisode)
        assertEquals("Nächste Folge", end.label)
        assertFalse(c.onPosition(1_400_000, 1_400_000, true).visible)
    }

    @Test
    fun autoSkipCountsDownAndCancelDeclines() {
        var clock = 0L
        val c = SkipController(SkipSettings(autoEnabled = true, countdownSeconds = 5), now = { clock })
        c.setStamps(listOf(intro), fallback = false)
        val first = c.onPosition(10_000, 1_400_000, false)
        assertEquals(5, first.countdownSeconds)
        clock = 5_000
        c.onPosition(10_500, 1_400_000, false)
        assertEquals(SkipAction.SeekTo(40_500), c.consumeAutoAction())

        val c2 = SkipController(SkipSettings(autoEnabled = true, countdownSeconds = 5), now = { 0L })
        c2.setStamps(listOf(intro), fallback = false)
        c2.onPosition(10_000, 1_400_000, false)
        c2.onUserInteraction()
        assertNull(c2.consumeAutoAction())
        c2.onPosition(10_000, 1_400_000, false)
        assertNull(c2.onPosition(10_000, 1_400_000, false).countdownSeconds)
    }

    @Test
    fun manualSkipAndNextEpisode() {
        val c = SkipController(SkipSettings(autoEnabled = false))
        c.setStamps(listOf(intro, ending), fallback = false)
        c.onPosition(10_000, 1_400_000, true)
        assertEquals(SkipAction.SeekTo(40_500), c.onSkipPressed())
        c.onPosition(1_390_000, 1_400_000, true)
        assertEquals(SkipAction.NextEpisode, c.onSkipPressed())
    }

    @Test
    fun fallbackShowsOnceAndJumps() {
        val c = SkipController(SkipSettings(autoEnabled = true), now = { 0L })
        c.setStamps(emptyList(), fallback = true)
        val ui = c.onPosition(10_000, 1_400_000, true)
        assertTrue(ui.visible)
        assertTrue(ui.fallback)
        assertEquals("Überspringen", ui.label)
        assertNull(ui.countdownSeconds)
        assertEquals(SkipAction.SeekTo(95_000), c.onSkipPressed())
        assertFalse(c.onPosition(10_500, 1_400_000, true).visible)
    }

    @Test
    fun seekResetsAndClearsDeclinedWhenBeforeSegment() {
        var clock = 0L
        val c = SkipController(SkipSettings(autoEnabled = true, countdownSeconds = 5), now = { clock })
        c.setStamps(listOf(intro), fallback = false)
        c.onPosition(10_000, 1_400_000, false)
        c.onUserInteraction()
        c.onSeek(8_500)
        clock = 100
        val ui = c.onPosition(10_000, 1_400_000, false)
        assertEquals(5, ui.countdownSeconds)
    }
}
