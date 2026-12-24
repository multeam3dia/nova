package de.nova.player

import de.nova.player.data.ButtonHelpArea
import de.nova.player.data.ButtonHelpLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ButtonHelpLogicTest {

    @Test
    fun startAndSettingsAreOffWithoutAStoredValue() {
        val areas = ButtonHelpLogic.parseAreas(null)
        assertEquals(ButtonHelpLogic.defaultAreas, areas)
        assertFalse(ButtonHelpLogic.enabled(areas, ButtonHelpArea.HOME))
        assertFalse(ButtonHelpLogic.enabled(areas, ButtonHelpArea.SETTINGS))
        for (area in ButtonHelpArea.entries) {
            if (area != ButtonHelpArea.HOME && area != ButtonHelpArea.SETTINGS) {
                assertTrue(ButtonHelpLogic.enabled(areas, area))
            }
        }
    }

    @Test
    fun storedAreasAreFilteredAndEmptyListIsValid() {
        val parsed = ButtonHelpLogic.parseAreas("LIBRARY, DETAIL, UNKNOWN")
        assertEquals(setOf("LIBRARY", "DETAIL"), parsed)
        assertTrue(ButtonHelpLogic.enabled(parsed, ButtonHelpArea.LIBRARY))
        assertFalse(ButtonHelpLogic.enabled(parsed, ButtonHelpArea.HOME))
        assertEquals(emptySet<String>(), ButtonHelpLogic.parseAreas(""))
    }

    @Test
    fun encodeAreasUsesStableOrder() {
        val encoded = ButtonHelpLogic.encodeAreas(
            setOf(ButtonHelpArea.SETTINGS.name, ButtonHelpArea.SEARCH.name)
        )
        assertEquals("SEARCH,SETTINGS", encoded)
        assertEquals(setOf("SEARCH", "SETTINGS"), ButtonHelpLogic.parseAreas(encoded))
    }

    @Test
    fun oldOffSwitchKeepsEveryAreaOff() {
        assertEquals(emptySet<String>(), ButtonHelpLogic.parseLegacy(false))
        assertEquals(ButtonHelpLogic.defaultAreas, ButtonHelpLogic.parseLegacy(true))
        assertEquals(ButtonHelpLogic.defaultAreas, ButtonHelpLogic.parseLegacy(null))
    }
}
