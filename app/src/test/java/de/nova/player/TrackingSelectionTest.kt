package de.nova.player

import de.nova.player.data.Settings
import de.nova.player.tracking.AnimeTrackingMode
import de.nova.player.tracking.MediaScope
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingSelectionTest {
    private fun config(
        connected: Set<TrackingService> = setOf(TrackingService.SIMKL, TrackingService.MDBLIST),
        import: TrackingService? = TrackingService.SIMKL,
        anime: AnimeTrackingMode = AnimeTrackingMode.SIMKL_MDBLIST,
        parallel: Set<TrackingService> = emptySet()
    ) = TrackingConfig(true, connected, import, anime, parallel.isNotEmpty(), parallel)

    @Test fun offIgnoresAccounts() {
        val plan = TrackingSelection.plan(config().copy(enabled = false))
        assertFalse(plan.active)
        assertTrue(plan.importSource.values.all { it == null })
        assertTrue(plan.pushTargets.values.all { it.isEmpty() })
    }

    @Test fun simklImportSendsOnlyToSimklWithoutParallel() {
        val plan = TrackingSelection.plan(config())
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.VIDEO])
        assertEquals(setOf(TrackingService.SIMKL), plan.pushTargets[MediaScope.VIDEO])
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.ANIME])
    }

    @Test fun malAnimeCanSendInParallelToSimklButNotVideo() {
        val plan = TrackingSelection.plan(
            config(
                connected = setOf(TrackingService.SIMKL, TrackingService.MDBLIST, TrackingService.MAL),
                anime = AnimeTrackingMode.MAL,
                parallel = setOf(TrackingService.SIMKL)
            )
        )
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.VIDEO])
        assertEquals(TrackingService.MAL, plan.importSource[MediaScope.ANIME])
        assertEquals(setOf(TrackingService.SIMKL), plan.pushTargets[MediaScope.VIDEO])
        assertEquals(setOf(TrackingService.MAL, TrackingService.SIMKL), plan.pushTargets[MediaScope.ANIME])
    }

    @Test fun malOnlyConnectsNoVideoArea() {
        val plan = TrackingSelection.plan(
            config(connected = setOf(TrackingService.MAL), import = null, anime = AnimeTrackingMode.MAL)
        )
        assertTrue(plan.active)
        assertNull(plan.importSource[MediaScope.VIDEO])
        assertTrue(plan.pushTargets[MediaScope.VIDEO].orEmpty().isEmpty())
        assertEquals(TrackingService.MAL, plan.importSource[MediaScope.ANIME])
    }

    @Test fun parallelNeverWorksWithoutBaseSource() {
        val plan = TrackingSelection.plan(
            config(import = null, parallel = setOf(TrackingService.MDBLIST))
        )
        assertFalse(plan.active)
        assertTrue(plan.pushTargets.values.all { it.isEmpty() })
    }

    @Test fun malAnimeModeWithoutMalConnectionLeavesAnimeInactive() {
        val plan = TrackingSelection.plan(
            config(connected = setOf(TrackingService.SIMKL), import = TrackingService.SIMKL, anime = AnimeTrackingMode.MAL)
        )
        assertTrue(plan.active)
        assertEquals(TrackingService.SIMKL, plan.importSource[MediaScope.VIDEO])
        assertNull(plan.importSource[MediaScope.ANIME])
        assertTrue(plan.pushTargets[MediaScope.ANIME].orEmpty().isEmpty())
    }

    @Test fun malIsRejectedAsImportAndInVideoTargets() {
        val plan = TrackingSelection.plan(
            config(import = TrackingService.MAL, parallel = setOf(TrackingService.MAL))
        )
        assertFalse(plan.active)
        assertTrue(plan.pushTargets[MediaScope.VIDEO].orEmpty().isEmpty())
    }

    @Test fun singleConnectedVideoServiceIsUsedWithoutStoredChoice() {
        val plan = TrackingSelection.plan(config(connected = setOf(TrackingService.MDBLIST), import = null))
        assertTrue(plan.active)
        assertEquals(TrackingService.MDBLIST, plan.importSource[MediaScope.VIDEO])
        assertEquals(setOf(TrackingService.MDBLIST), plan.pushTargets[MediaScope.VIDEO])
    }

    @Test fun trackingGateNeedsEnabledAndConnectedAccount() {
        assertFalse(Settings().trackingEnabled)
        assertFalse(Settings().metadataServicesEnabled)
        assertTrue(Settings(trackingEnabled = true, trackingSimklAccessToken = "t").metadataServicesEnabled)
        assertFalse(Settings(trackingEnabled = false, trackingSimklAccessToken = "t").metadataServicesEnabled)
        assertTrue(Settings(externalMetadataEnabled = true).metadataServicesEnabled)
    }

    @Test fun ownTrackingKeyConnectsMdbListButMetadataKeyDoesNot() {
        assertTrue(Settings(trackingMdbListKey = "own").trackingConnectedServices.contains(TrackingService.MDBLIST))
        assertFalse(Settings(mdbListKey = "metadata").trackingConnectedServices.contains(TrackingService.MDBLIST))
    }

    @Test fun trackingConfigParsesOnlyValidSelectionValues() {
        val config = Settings(
            trackingEnabled = true,
            trackingSimklAccessToken = "t",
            trackingImportService = "MAL",
            trackingAnimeMode = "unbekannt",
            trackingParallelEnabled = true,
            trackingParallelTargets = "MAL, SIMKL, UNBEKANNT"
        ).trackingConfig()
        assertTrue(config.enabled)
        assertEquals(setOf(TrackingService.SIMKL), config.connected)
        assertNull(config.importService)
        assertEquals(AnimeTrackingMode.SIMKL_MDBLIST, config.animeMode)
        assertTrue(config.parallelEnabled)
        assertEquals(setOf(TrackingService.SIMKL, TrackingService.MAL), config.parallelTargets)
    }
}
