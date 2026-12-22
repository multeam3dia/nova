package de.nova.player

import de.nova.player.tracking.ServiceReport
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingSettingsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun syncBlockedMessageExplainsMissingImportSource() {
        val both = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.SIMKL, TrackingService.MDBLIST),
            importService = null
        )
        assertEquals(
            "Bitte eine Importquelle wählen.",
            TrackingSettingsLogic.syncBlockedMessage(both, TrackingSelection.plan(both))
        )
        val picked = both.copy(importService = TrackingService.SIMKL)
        assertNull(TrackingSettingsLogic.syncBlockedMessage(picked, TrackingSelection.plan(picked)))
        val none = TrackingConfig(enabled = true)
        assertEquals(
            "Kein Dienst verbunden.",
            TrackingSettingsLogic.syncBlockedMessage(none, TrackingSelection.plan(none))
        )
    }

    @Test fun reportTextIsShortAndContainsNoSecrets() {
        val lines = TrackingSettingsLogic.reportLines(listOf(
            ServiceReport("SIMKL", 1L, true, imported = 2, pushed = 3, failed = 0, unassigned = 4),
            ServiceReport("MDBLIST", 2L, false, failed = 1, error = "HTTP 401")
        ))
        assertEquals("Simkl: 2 importiert, 3 gesendet, 0 Fehler, 4 nicht zugeordnet", lines[0])
        assertEquals("MDBList: 0 importiert, 0 gesendet, 1 Fehler", lines[1])
        assertFalse(lines.joinToString().contains("token"))
    }

    @Test fun reportMessagesAddSafeErrorsAfterCounts() {
        val messages = TrackingSettingsLogic.reportMessages(listOf(
            ServiceReport("SIMKL", 1L, true, imported = 2, pushed = 3),
            ServiceReport("MDBLIST", 2L, false, failed = 1, error = "HTTP 429"),
            ServiceReport("MAL", 3L, false, failed = 1, error = "MAL hat keinen Pausenstand")
        ))
        assertEquals(
            listOf(
                "Simkl: 2 importiert, 3 gesendet, 0 Fehler",
                "MDBList: 0 importiert, 0 gesendet, 1 Fehler",
                "MAL: 0 importiert, 0 gesendet, 1 Fehler",
                "MDBList: HTTP 429",
                "MAL hat keinen Pausenstand"
            ),
            messages
        )
    }
}
