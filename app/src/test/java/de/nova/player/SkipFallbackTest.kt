package de.nova.player

import de.nova.player.player.SkipFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipFallbackTest {

    @Test
    fun showsOnlyInRangeAndOnce() {
        assertFalse(SkipFallback.shouldShow(2_999, false))
        assertTrue(SkipFallback.shouldShow(3_000, false))
        assertTrue(SkipFallback.shouldShow(120_000, false))
        assertFalse(SkipFallback.shouldShow(120_001, false))
        assertFalse(SkipFallback.shouldShow(10_000, true))
        assertEquals(95_000, SkipFallback.target(10_000))
    }
}
