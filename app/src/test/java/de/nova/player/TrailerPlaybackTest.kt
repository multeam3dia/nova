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

    @Test fun settingAndBackupKeepTheChoice() {
        val settings = Settings(trailerPlayback = TrailerPlayback.EXTERNAL.name)
        val backup = BackupLogic.settingsOf(settings)
        assertEquals("EXTERNAL", backup.trailerPlayback)
        val text = BackupLogic.encode(emptyList(), emptyList(), 1L, backup)
        assertEquals("EXTERNAL", BackupLogic.parse(text)!!.settings!!.trailerPlayback)
        assertNull(BackupSettings().trailerPlayback)
        assertNull(BackupLogic.settingsOf(Settings()).trailerPlayback)
    }
}
