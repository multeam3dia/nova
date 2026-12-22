package de.nova.player

import de.nova.player.tracking.ServiceReport
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingSettingsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingSettingsLogicTest {
    @Test fun accountStatusExplainsMissingClientId() {
        assertEquals("Verbunden", TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, true, true))
        assertEquals("Nicht verbunden", TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, false, true))
        assertEquals("Client-ID fehlt", TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, false, false))
    }

    @Test fun importChoicesNeverContainMal() {
        val all = setOf(TrackingService.SIMKL, TrackingService.MDBLIST, TrackingService.MAL)
        assertEquals(listOf(TrackingService.SIMKL, TrackingService.MDBLIST), TrackingSettingsLogic.importServices(all))
    }

    @Test fun deviceConnectStaysDisabledWhileStartingOrCodeIsActive() {
        assertFalse(TrackingSettingsLogic.connectEnabled(hasDeviceCode = true, starting = false))
        assertFalse(TrackingSettingsLogic.connectEnabled(hasDeviceCode = false, starting = true))
        assertFalse(TrackingSettingsLogic.connectEnabled(hasDeviceCode = true, starting = true))
        assertTrue(TrackingSettingsLogic.connectEnabled(hasDeviceCode = false, starting = false))
    }

    @Test fun reportTextIsShortAndContainsNoSecrets() {
        val lines = TrackingSettingsLogic.reportLines(listOf(
            ServiceReport("SIMKL", 1L, true, imported = 2, pushed = 3, failed = 0),
            ServiceReport("MDBLIST", 2L, false, failed = 1, error = "HTTP 401")
        ))
        assertEquals("Simkl: 2 importiert, 3 gesendet, 0 Fehler", lines[0])
        assertEquals("MDBList: 0 importiert, 0 gesendet, 1 Fehler", lines[1])
        assertFalse(lines.joinToString().contains("token"))
    }
}
