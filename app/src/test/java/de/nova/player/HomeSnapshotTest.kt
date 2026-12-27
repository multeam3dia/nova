package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.PopularRow
import de.nova.player.core.SourceId
import de.nova.player.data.HomeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSnapshotTest {

    private var file: String? = null
    private var clock = 1_000_000L

    private fun snapshot() = HomeSnapshot(
        read = { file },
        write = { file = it },
        now = { clock }
    )

    private fun rows(title: String): List<PopularRow> = listOf(
        PopularRow(
            "Beliebt",
            listOf(Card(title, "https://example.test/title", null, SourceId.FILMO, Kind.MOVIE))
        )
    )

    @Test
    fun rowsStayAcrossARestart() {
        val first = snapshot()
        first.put(Kind.MOVIE, rows("Film"))
        assertNull(first.rows(Kind.SERIES))
        val again = snapshot()
        assertEquals("Film", again.rows(Kind.MOVIE)?.firstOrNull()?.cards?.firstOrNull()?.title)
        assertEquals(clock, again.savedAt(Kind.MOVIE))
        assertEquals(setOf(Kind.MOVIE), again.kinds())
    }

    @Test
    fun emptyRowsDoNotOverwriteTheSavedState() {
        val snap = snapshot()
        snap.put(Kind.SERIES, rows("Serie"))
        snap.put(Kind.SERIES, emptyList())
        assertEquals("Serie", snap.rows(Kind.SERIES)?.firstOrNull()?.cards?.firstOrNull()?.title)
    }

    @Test
    fun aNewRefreshReplacesTheOldState() {
        val snap = snapshot()
        snap.put(Kind.ANIME, rows("Alt"))
        clock += 5000
        snap.put(Kind.ANIME, rows("Neu"))
        assertEquals("Neu", snap.rows(Kind.ANIME)?.firstOrNull()?.cards?.firstOrNull()?.title)
        assertEquals(clock, snap.savedAt(Kind.ANIME))
    }

    @Test
    fun brokenFileGivesAnEmptyState() {
        file = "{ kaputt"
        val snap = snapshot()
        assertNull(snap.rows(Kind.MOVIE))
        assertTrue(snap.kinds().isEmpty())
        snap.put(Kind.MOVIE, rows("Film"))
        assertEquals("Film", snap.rows(Kind.MOVIE)?.firstOrNull()?.cards?.firstOrNull()?.title)
    }

    @Test
    fun clearRemovesAllCategories() {
        val snap = snapshot()
        snap.put(Kind.MOVIE, rows("Film"))
        snap.put(Kind.SERIES, rows("Serie"))
        snap.clear()
        assertNull(snap.rows(Kind.MOVIE))
        assertNull(snap.rows(Kind.SERIES))
        assertTrue(snapshot().kinds().isEmpty())
    }
}
