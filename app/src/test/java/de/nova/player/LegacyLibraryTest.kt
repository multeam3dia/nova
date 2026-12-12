package de.nova.player

import de.nova.player.data.LegacyLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyLibraryTest {

    private val sample = """
        {
          "progress": {
            "https://aniworld.to/anime/x/staffel-1/episode-2": {
              "key": "https://aniworld.to/anime/x/staffel-1/episode-2",
              "title": "Folge 2",
              "showTitle": "X",
              "url": "https://aniworld.to/anime/x/staffel-1/episode-2",
              "source": "ANIWORLD",
              "kind": "ANIME",
              "poster": "https://img/x.jpg",
              "season": 1,
              "number": 2,
              "positionMs": 600000,
              "durationMs": 1440000,
              "updatedAt": 1765000000000
            }
          },
          "watchlist": {
            "https://filmo.to/movie/y": {
              "url": "https://filmo.to/movie/y",
              "title": "Y",
              "poster": null,
              "source": "FILMO",
              "kind": "MOVIE",
              "addedAt": 1765000000000
            }
          }
        }
    """.trimIndent()

    @Test
    fun readsProgressAndWatchlist() {
        val snapshot = LegacyLibrary.parse(sample)
        assertNotNull(snapshot)
        assertEquals(1, snapshot!!.progress.size)
        assertEquals(1, snapshot.watchlist.size)
    }

    @Test
    fun keepsTheFields() {
        val entry = LegacyLibrary.parse(sample)!!.progress.values.first()
        assertEquals(600000L, entry.positionMs)
        assertEquals(1440000L, entry.durationMs)
        assertEquals(2, entry.number)
        assertEquals(1, entry.season)
        assertEquals("x.jpg", entry.poster?.substringAfterLast('/'))
    }

    @Test
    fun percentComesFromPositionAndDuration() {
        val entry = LegacyLibrary.parse(sample)!!.progress.values.first()
        assertEquals(0.4166f, entry.percent, 0.001f)
    }

    @Test
    fun brokenJsonGivesNull() {
        assertNull(LegacyLibrary.parse("{ kaputt"))
    }

    @Test
    fun roundTripKeepsEntries() {
        val snapshot = LegacyLibrary.parse(sample)!!
        val again = LegacyLibrary.parse(LegacyLibrary.encode(snapshot))!!
        assertEquals(snapshot.progress.keys, again.progress.keys)
        assertEquals(snapshot.watchlist.keys, again.watchlist.keys)
    }
}
