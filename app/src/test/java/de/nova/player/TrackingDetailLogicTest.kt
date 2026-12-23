package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.tracking.MediaScope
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
}
