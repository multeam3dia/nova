package de.nova.player

import de.nova.player.data.QuickInfoArea
import de.nova.player.data.QuickInfoLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickInfoLogicTest {

    @Test
    fun delayChoicesStayInTheAllowedRange() {
        assertTrue(QuickInfoLogic.delayChoices.all { it in 1..15 })
        assertTrue(QuickInfoLogic.DEFAULT_DELAY_SECONDS in QuickInfoLogic.delayChoices)
        assertEquals(6, QuickInfoLogic.DEFAULT_DELAY_SECONDS)
        assertEquals(QuickInfoLogic.DEFAULT_DELAY_SECONDS, QuickInfoLogic.parseDelay(null))
        assertEquals(1, QuickInfoLogic.parseDelay(0))
        assertEquals(15, QuickInfoLogic.parseDelay(99))
        assertEquals(8, QuickInfoLogic.parseDelay(8))
    }

    @Test
    fun delayMsConvertsSeconds() {
        assertEquals(4_000L, QuickInfoLogic.delayMs(4))
        assertEquals(8_000L, QuickInfoLogic.delayMs(8))
        assertEquals("4 s", QuickInfoLogic.delayLabel(4))
    }

    @Test
    fun allAreasAreOnWithoutAStoredValue() {
        assertEquals(QuickInfoLogic.defaultAreas, QuickInfoLogic.parseAreas(null))
        for (area in QuickInfoArea.entries) {
            assertTrue(QuickInfoLogic.timeEnabled(QuickInfoLogic.defaultAreas, area))
        }
    }

    @Test
    fun storedAreasAreFilteredAndEmptyListIsValid() {
        val parsed = QuickInfoLogic.parseAreas("LIBRARY, SEARCH, UNKNOWN")
        assertEquals(setOf("LIBRARY", "SEARCH"), parsed)
        assertTrue(QuickInfoLogic.timeEnabled(parsed, QuickInfoArea.LIBRARY))
        assertFalse(QuickInfoLogic.timeEnabled(parsed, QuickInfoArea.HOME))
        assertEquals(emptySet<String>(), QuickInfoLogic.parseAreas(""))
    }

    @Test
    fun encodeAreasUsesStableOrder() {
        val encoded = QuickInfoLogic.encodeAreas(
            setOf(QuickInfoArea.SEARCH.name, QuickInfoArea.HOME.name)
        )
        assertEquals("HOME,SEARCH", encoded)
        assertEquals(setOf("HOME", "SEARCH"), QuickInfoLogic.parseAreas(encoded))
    }
}
