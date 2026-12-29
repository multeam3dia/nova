package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.tracking.BindingSyncState
import de.nova.player.tracking.MediaScope
import de.nova.player.tracking.ServiceReport
import de.nova.player.tracking.TrackingReport
import de.nova.player.tracking.TrackingBinding
import de.nova.player.tracking.TrackingDetailLogic
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingDetailLogicTest {
    private val plan = TrackingPlan(
        active = true,
        importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL, MediaScope.ANIME to TrackingService.MAL),
        pushTargets = mapOf(
            MediaScope.VIDEO to setOf(TrackingService.SIMKL),
            MediaScope.ANIME to setOf(TrackingService.MAL, TrackingService.SIMKL)
        )
    )

    @Test fun animeShowsMalAndParallelSimklButNeverParallelOnVideo() {
        assertEquals(setOf(TrackingService.MAL, TrackingService.SIMKL), TrackingDetailLogic.services(plan, Kind.ANIME))
        assertEquals(setOf(TrackingService.SIMKL), TrackingDetailLogic.services(plan, Kind.SERIES))
        assertEquals(emptySet<TrackingService>(), TrackingDetailLogic.services(TrackingPlan(), Kind.ANIME))
    }

    @Test fun labelShowsProgressOrUnboundState() {
        assertEquals("Simkl: 2/12", TrackingDetailLogic.label(TrackingService.SIMKL, 2, 12, true))
        assertEquals("MAL: 2/12", TrackingDetailLogic.label(TrackingService.MAL, 2, 12, true))
        assertEquals("Nicht zugeordnet", TrackingDetailLogic.label(TrackingService.MAL, 0, 12, false))
        assertEquals("Simkl: 0/12", TrackingDetailLogic.label(TrackingService.SIMKL, 0, 12, true))
        assertEquals("Simkl: 2", TrackingDetailLogic.label(TrackingService.SIMKL, 2, null, true))
    }

    @Test fun visibleHidesUnboundServicesWithoutLibraryEntry() {
        val binding = TrackingBinding("p", "/aot", TrackingService.SIMKL, "title", "r1", true, "STANDARD", "AoT", 1L)
        assertTrue(TrackingDetailLogic.visible(TrackingService.SIMKL, "/aot", listOf(binding), showUnbound = false))
        assertFalse(TrackingDetailLogic.visible(TrackingService.MAL, "/aot", listOf(binding), showUnbound = false))
        assertTrue(TrackingDetailLogic.visible(TrackingService.MAL, "/aot", listOf(binding), showUnbound = true))
        assertFalse(TrackingDetailLogic.visible(TrackingService.MAL, "/other", emptyList(), showUnbound = false))
    }

    @Test fun boundDetectsServiceBindingForSameTitleOnly() {
        val binding = TrackingBinding("p", "/aot", TrackingService.SIMKL, "title", "r1", true, "STANDARD", "AoT", 1L)
        assertFalse(TrackingDetailLogic.bound(TrackingService.SIMKL, "/aot", emptyList()))
        assertTrue(TrackingDetailLogic.bound(TrackingService.SIMKL, "/aot", listOf(binding)))
        assertFalse(TrackingDetailLogic.bound(TrackingService.MAL, "/aot", listOf(binding)))
        assertFalse(TrackingDetailLogic.bound(TrackingService.SIMKL, "/other", listOf(binding)))
    }

    @Test fun bindingSyncNoteExplainsClearedOpenMessage() {
        val ok = TrackingReport(
            1L, listOf(ServiceReport("SIMKL", 1L, ok = true, pushed = 1))
        )
        val running = BindingSyncState(
            1L, "p", TrackingService.SIMKL, "/aot", true, openBefore = 1
        )
        assertEquals("Abgleich läuft …", TrackingDetailLogic.bindingSyncNote(running)?.text)
        val cleared = running.copy(running = false, openAfter = 0, report = ok)
        val done = TrackingDetailLogic.bindingSyncNote(cleared)!!
        assertTrue(done.text.contains("Die offene Meldung ist weg"))
        assertFalse(done.failed)
        val none = cleared.copy(openBefore = 0)
        assertTrue(TrackingDetailLogic.bindingSyncNote(none)!!.text.contains("Keine offene Meldung"))
        val partial = cleared.copy(openBefore = 2, openAfter = 1)
        assertTrue(TrackingDetailLogic.bindingSyncNote(partial)!!.text.contains("1 von 2"))
        val remaining = cleared.copy(openBefore = 1, openAfter = 1)
        assertTrue(TrackingDetailLogic.bindingSyncNote(remaining)!!.text.contains("Meldung bleibt"))
    }

    @Test fun bindingSyncNoteShowsFailureReason() {
        val failedReport = TrackingReport(
            1L, listOf(ServiceReport("SIMKL", 1L, ok = false, failed = 1, error = "Simkl: HTTP 500"))
        )
        val state = BindingSyncState(
            2L, "p", TrackingService.SIMKL, "/aot", false,
            openBefore = 1, openAfter = 1, report = failedReport
        )
        val failed = TrackingDetailLogic.bindingSyncNote(state)!!
        assertTrue(failed.failed)
        assertEquals("Abgleich fehlgeschlagen: Simkl: HTTP 500", failed.text)
        val thrown = state.copy(report = null, error = "Simkl: HTTP 503")
        assertEquals("Abgleich fehlgeschlagen: Simkl: HTTP 503", TrackingDetailLogic.bindingSyncNote(thrown)?.text)
        val networkReport = TrackingReport(
            1L, listOf(ServiceReport("SIMKL", 1L, ok = false, failed = 1, error = "Netzwerkfehler"))
        )
        val network = state.copy(report = networkReport)
        assertEquals("Abgleich fehlgeschlagen: Simkl: Netzwerkfehler", TrackingDetailLogic.bindingSyncNote(network)?.text)
        val networkThrown = state.copy(report = null, error = "Simkl: Netzwerkfehler")
        assertEquals("Abgleich fehlgeschlagen: Simkl: Netzwerkfehler", TrackingDetailLogic.bindingSyncNote(networkThrown)?.text)
    }
}
