package de.nova.player

import de.nova.player.data.BackupLogic
import de.nova.player.data.BackupSettings
import de.nova.player.data.Settings
import de.nova.player.data.TrailerPlayback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrailerPlaybackTest {
    @Test fun defaultIsInAppOnTvAndExternalOnPhone() {
        assertEquals(TrailerPlayback.IN_APP, TrailerPlayback.resolve(null, tv = true))
        assertEquals(TrailerPlayback.EXTERNAL, TrailerPlayback.resolve(null, tv = false))
        assertEquals(TrailerPlayback.EXTERNAL, TrailerPlayback.resolve("", tv = false))
        assertEquals(TrailerPlayback.EXTERNAL, TrailerPlayback.resolve("EXTERNAL", tv = true))
        assertEquals(TrailerPlayback.IN_APP, TrailerPlayback.resolve("IN_APP", tv = false))
        assertEquals(TrailerPlayback.EXTERNAL, TrailerPlayback.resolve("kaputt", tv = false))
    }

    @Test fun phoneBackupCarriesNoTvChoiceAndKeepsThePhoneChoice() {
        val phoneBackup = BackupLogic.settingsOf(
            Settings(
                trailerPlaybackTv = TrailerPlayback.IN_APP.name,
                trailerPlaybackPhone = TrailerPlayback.EXTERNAL.name
            ),
            isTv = false
        )
        assertNull(phoneBackup.trailerPlaybackTv)
        assertEquals("EXTERNAL", phoneBackup.trailerPlaybackPhone)
        val text = BackupLogic.encode(emptyList(), emptyList(), 1L, phoneBackup)
        val parsed = BackupLogic.parse(text)!!.settings!!
        assertNull(parsed.trailerPlaybackTv)
        assertEquals("EXTERNAL", parsed.trailerPlaybackPhone)

        val tvBackup = BackupLogic.settingsOf(
            Settings(
                trailerPlaybackTv = TrailerPlayback.IN_APP.name,
                trailerPlaybackPhone = TrailerPlayback.EXTERNAL.name
            ),
            isTv = true
        )
        assertEquals("IN_APP", tvBackup.trailerPlaybackTv)
        assertNull(tvBackup.trailerPlaybackPhone)
        assertNull(BackupSettings().trailerPlaybackTv)
        assertNull(BackupSettings().trailerPlaybackPhone)
        assertNull(BackupLogic.settingsOf(Settings(), isTv = true).trailerPlaybackTv)
        assertNull(BackupLogic.settingsOf(Settings(), isTv = false).trailerPlaybackPhone)
    }

    @Test fun oldBackupWithSingleValueDoesNotChangeDeviceChoice() {
        val old = BackupLogic.parse(
            """{"format":1,"progress":[],"watchlist":[],"settings":{"trailerPlayback":"EXTERNAL"}}"""
        )
        assertEquals(null, old!!.settings!!.trailerPlaybackTv)
        assertEquals(null, old.settings!!.trailerPlaybackPhone)
    }
}
