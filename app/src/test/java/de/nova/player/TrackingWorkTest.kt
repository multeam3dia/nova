package de.nova.player

import de.nova.player.tracking.MediaScope
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.work.TrackingWorkDecision
import de.nova.player.work.TrackingWorkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class TrackingWorkTest {

    @Test fun trackingOffNeverSyncsOrSchedulesEvenWithPlanLeftOver() {
        val leftover = TrackingPlan(
            active = true,
            importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL)
        )
        assertFalse(TrackingWorkPolicy.shouldSync(false, true, leftover))
        assertFalse(TrackingWorkPolicy.shouldSchedule(false, true, leftover))
    }

    @Test fun autoSyncOffAllowsManualSyncButNoBackgroundSchedule() {
        val plan = TrackingSelection.plan(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        )
        assertFalse(TrackingWorkPolicy.shouldSync(true, false, plan))
        assertFalse(TrackingWorkPolicy.shouldSchedule(true, false, plan))
        assertEquals(TrackingWorkDecision.MANUAL_ONLY, TrackingWorkPolicy.decision(true, false, plan))
    }

    @Test fun activeAutoSyncSchedules() {
        val plan = TrackingSelection.plan(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        )
        assertTrue(TrackingWorkPolicy.shouldSync(true, true, plan))
        assertTrue(TrackingWorkPolicy.shouldSchedule(true, true, plan))
    }

    @Test fun schedulerCancelsWhenOff() {
        assertEquals(
            TrackingWorkDecision.CANCEL,
            TrackingWorkPolicy.decision(false, true, TrackingPlan(active = true))
        )
        assertEquals(
            TrackingWorkDecision.SCHEDULE,
            TrackingWorkPolicy.decision(true, true, plan())
        )
    }

    @Test fun profileAggregationKeepsActiveAutoSyncScheduled() {
        val off = TrackingConfig(enabled = false)
        val manual = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.SIMKL),
            importService = TrackingService.SIMKL,
            autoSync = false
        )
        val auto = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.MDBLIST),
            importService = TrackingService.MDBLIST,
            autoSync = true
        )
        assertEquals(TrackingWorkDecision.CANCEL, TrackingWorkPolicy.decision(emptyList()))
        assertEquals(TrackingWorkDecision.CANCEL, TrackingWorkPolicy.decision(listOf(off)))
        assertEquals(TrackingWorkDecision.MANUAL_ONLY, TrackingWorkPolicy.decision(listOf(off, manual)))
        assertEquals(TrackingWorkDecision.SCHEDULE, TrackingWorkPolicy.decision(listOf(off, manual, auto)))
    }

    @Test fun activeProfilesSyncSkipsManualAndContinuesAfterAFailure() = runBlocking {
        val auto = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.SIMKL),
            importService = TrackingService.SIMKL,
            autoSync = true
        )
        val manual = auto.copy(autoSync = false)
        val configs = mapOf(
            "off" to TrackingConfig(enabled = false),
            "manual" to manual,
            "broken" to auto,
            "fails" to auto,
            "ok" to auto
        )
        val synced = mutableListOf<String>()
        TrackingWorkPolicy.syncActiveProfiles(
            profiles = listOf("off", "manual", "broken", "fails", "ok"),
            configFor = { profile ->
                if (profile == "broken") error("kaputt")
                configs.getValue(profile)
            },
            sync = { profile ->
                if (profile == "fails") error("sync kaputt")
                synced += profile
            }
        )
        assertEquals(listOf("ok"), synced)
    }

    private fun plan() = TrackingPlan(
        active = true,
        importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL)
    )
}
