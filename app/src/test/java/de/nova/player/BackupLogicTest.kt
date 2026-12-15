package de.nova.player

import de.nova.player.data.BackupLogic
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupLogicTest {

    private fun progress(key: String) = ProgressEntry(
        key = key,
        title = "Folge 1",
        showTitle = "Serie",
        url = key,
        source = "ANIWORLD",
        kind = "ANIME",
        season = 1,
        number = 1,
        positionMs = 600_000,
        durationMs = 1_440_000,
        updatedAt = 100
    )

    private fun watch(url: String) = WatchEntry(
        url = url,
        title = "Titel",
        source = "FILMO",
        kind = "MOVIE",
        addedAt = 200
    )

    @Test
    fun roundTripKeepsProgressAndWatchlist() {
        val text = BackupLogic.encode(
            listOf(progress("e1"), progress("e2")),
            listOf(watch("m1")),
            now = 123456L
        )
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertEquals(2, backup!!.progress.size)
        assertEquals(1, backup.watchlist.size)
        assertEquals(123456L, backup.exportedAt)
        assertEquals("Serie", backup.progress.first().showTitle)
        assertEquals("Titel", backup.watchlist.first().title)
    }

    @Test
    fun emptyBackupIsValid() {
        val text = BackupLogic.encode(emptyList(), emptyList(), now = 1L)
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertTrue(backup!!.progress.isEmpty())
        assertTrue(backup.watchlist.isEmpty())
    }

    @Test
    fun brokenTextAndUnknownFormatGiveNull() {
        assertNull(BackupLogic.parse("{ kaputt"))
        assertNull(BackupLogic.parse("{}"))
        assertNull(BackupLogic.parse("""{"format":99}"""))
    }

    @Test
    fun oldLibraryFileIsAccepted() {
        val old = """
            {
              "progress": {
                "e1": {
                  "key": "e1", "title": "Folge 1", "showTitle": "Serie", "url": "e1",
                  "source": "ANIWORLD", "kind": "ANIME", "season": 1, "number": 1,
                  "positionMs": 600000, "durationMs": 1440000, "updatedAt": 5
                }
              },
              "watchlist": {
                "m1": {
                  "url": "m1", "title": "Film", "source": "FILMO",
                  "kind": "MOVIE", "addedAt": 6
                }
              }
            }
        """.trimIndent()
        val backup = BackupLogic.parse(old)
        assertNotNull(backup)
        assertEquals(listOf("e1"), backup!!.progress.map { it.key })
        assertEquals(listOf("m1"), backup.watchlist.map { it.url })
    }

    @Test
    fun invalidEntriesAreDropped() {
        val text = """
            {
              "format": 1,
              "progress": [
                {"key": "", "title": "x", "showTitle": "x", "url": "u", "source": "ANIWORLD", "kind": "ANIME"},
                {"key": "k", "title": "x", "showTitle": "x", "url": "u", "source": "ANIWORLD", "kind": "ANIME"}
              ],
              "watchlist": [
                {"url": "m1", "title": " ", "source": "FILMO", "kind": "MOVIE"},
                {"url": "m2", "title": "Film", "source": "FILMO", "kind": "MOVIE"}
              ]
            }
        """.trimIndent()
        val backup = BackupLogic.parse(text)
        assertNotNull(backup)
        assertEquals(listOf("k"), backup!!.progress.map { it.key })
        assertEquals(listOf("m2"), backup.watchlist.map { it.url })
    }

    @Test
    fun fileNameHasTheDay() {
        val name = BackupLogic.fileName(0L)
        assertTrue(name.startsWith("nova-sicherung-"))
        assertTrue(name.endsWith(".json"))
        assertTrue(name.length > "nova-sicherung-.json".length)
    }
}
