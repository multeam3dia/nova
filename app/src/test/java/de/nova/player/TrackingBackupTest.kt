package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.data.BackupLogic
import de.nova.player.data.Settings
import de.nova.player.tracking.TrackingApiException
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingDisconnect
import de.nova.player.tracking.TrackingErrors
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.work.TrackingWorkDecision
import de.nova.player.work.TrackingWorkPolicy
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingBackupTest {
    @Test fun backupIncludesSelectionButNoSecrets() {
        val settings = Settings(
            trackingEnabled = true,
            trackingImportService = "SIMKL",
            trackingAnimeMode = "MAL",
            trackingParallelEnabled = true,
            trackingParallelTargets = "SIMKL,MDBLIST",
            trackingAutoSync = false,
            trackingPlaybackProgress = false,
            trackingSimklAccessToken = "secret-simkl",
            trackingSimklRefreshToken = "secret-refresh",
            trackingMalAccessToken = "secret-mal",
            trackingMdbListAccessToken = "secret-mdblist",
            trackingMdbListKey = "secret-key"
        )
        val backup = BackupLogic.settingsOf(settings, isTv = false)
        val encoded = BackupLogic.encode(emptyList(), emptyList(), 1L, backup)
        assertFalse(encoded.contains("secret"))
        assertTrue(encoded.contains("\"trackingEnabled\":true"))
        assertTrue(encoded.contains("\"trackingAnimeMode\":\"MAL\""))
        assertEquals("SIMKL,MDBLIST", backup.trackingParallelTargets)
        assertEquals(false, backup.trackingAutoSync)
        val old = BackupLogic.parse("""{"format":1,"progress":[],"watchlist":[]}""")
        assertNotNull(old)
        assertNull(old!!.settings)
    }

    @Test fun errorsNeverExposeTokensOrQuery() {
        val message = TrackingErrors.publicMessage(
            TrackingService.MDBLIST,
            HttpError(401, "https://api.mdblist.com/sync/watched?apikey=secret&cursor=x")
        )
        assertEquals("MDBList: HTTP 401", message)
        assertFalse(message.contains("secret"))
        assertFalse(message.contains("cursor"))
        val auth = TrackingErrors.publicMessage(
            TrackingService.SIMKL,
            IllegalStateException("Bearer secret-token failed at https://api.simkl.com?client_id=cid")
        )
        assertFalse(auth.contains("secret"))
        assertFalse(auth.contains("client_id"))
    }

    @Test fun storedNonHttpErrorsShowSafeDetailWithoutSecrets() {
        assertEquals(
            "Simkl: Anmeldung erneuern",
            TrackingErrors.publicMessage("SIMKL", "Anmeldung erneuern")
        )
        assertEquals(
            "MDBList: Netzwerkfehler",
            TrackingErrors.publicMessage("MDBLIST", "Netzwerkfehler")
        )
        assertEquals("MAL: HTTP 401", TrackingErrors.publicMessage("MAL", "HTTP 401"))
        assertEquals(
            "Simkl: HTTP 401",
            TrackingErrors.publicMessage("SIMKL", "Simkl: HTTP 401")
        )
        assertEquals(
            "MAL hat keinen Pausenstand",
            TrackingErrors.publicMessage("MAL", "MAL hat keinen Pausenstand")
        )
        assertEquals("Simkl: Fehler", TrackingErrors.publicMessage("SIMKL", "Simkl: Fehler"))
        val unsafe = TrackingErrors.publicMessage(
            "SIMKL",
            "Bearer secret-token failed at https://api.simkl.com?client_id=cid"
        )
        assertEquals("Simkl: Fehler", unsafe)
        assertFalse(unsafe.contains("secret"))
        assertFalse(unsafe.contains("client_id"))
        assertEquals(
            "Simkl: Fehler",
            TrackingErrors.publicMessage("SIMKL", "api.simkl.com/oauth2/token")
        )
        assertEquals(
            "Simkl: Fehler",
            TrackingErrors.publicMessage("SIMKL", "Schlüssel=geheim")
        )
    }

    @Test fun networkFailuresShowNetworkErrorReason() {
        assertEquals(
            "Simkl: Netzwerkfehler",
            TrackingErrors.publicMessage(
                TrackingService.SIMKL,
                TrackingApiException(0, null, "Netzwerkfehler")
            )
        )
        val io = TrackingErrors.publicMessage(
            TrackingService.MDBLIST,
            IOException("failed at https://api.mdblist.com?apikey=secret")
        )
        assertEquals("MDBList: Netzwerkfehler", io)
        assertFalse(io.contains("secret"))
        assertEquals(
            "MAL: Netzwerkfehler",
            TrackingErrors.publicMessage(
                TrackingService.MAL,
                IllegalStateException("wrap", UnknownHostException("api.myanimelist.net"))
            )
        )
        val unsafe = TrackingErrors.publicMessage(
            TrackingService.SIMKL,
            TrackingApiException(0, null, "Bearer secret-token at https://api.simkl.com")
        )
        assertEquals("Simkl: Fehler", unsafe)
    }

    @Test fun disconnectClearsServiceStateAndCancelsWhenNoAccountRemains() = runBlocking {
        val connected = mutableSetOf(TrackingService.SIMKL, TrackingService.MDBLIST)
        val log = mutableListOf<String>()
        val decisions = mutableListOf<TrackingWorkDecision>()
        val disconnect = TrackingDisconnect(
            clearTokens = { profile, service -> log += "tokens:$profile:${service.name}"; connected -= service },
            clearKey = { profile -> log += "key:$profile" },
            clearService = { profile, service -> log += "service:$profile:${service.name}" },
            config = {
                TrackingConfig(
                    true,
                    connected.toSet(),
                    TrackingService.SIMKL,
                    parallelEnabled = true,
                    parallelTargets = setOf(TrackingService.MDBLIST)
                )
            },
            decision = {
                TrackingWorkPolicy.decision(it.enabled, it.autoSync, TrackingSelection.plan(it))
            },
            applyScheduler = { decisions += it }
        )
        assertEquals(
            TrackingWorkDecision.SCHEDULE,
            disconnect.run("p", TrackingService.MDBLIST)
        )
        assertEquals(listOf("tokens:p:MDBLIST", "key:p", "service:p:MDBLIST"), log)
        assertEquals(TrackingWorkDecision.CANCEL, disconnect.run("p", TrackingService.SIMKL))
        assertEquals(listOf(TrackingWorkDecision.SCHEDULE, TrackingWorkDecision.CANCEL), decisions)
        assertEquals(
            listOf(
                "tokens:p:MDBLIST",
                "key:p",
                "service:p:MDBLIST",
                "tokens:p:SIMKL",
                "service:p:SIMKL"
            ),
            log
        )
    }
}
