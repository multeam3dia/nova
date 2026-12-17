package de.nova.player

import de.nova.player.core.Genre
import de.nova.player.data.GenreUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class GenreUsageTest {

    private val genres = listOf(
        Genre("Action", "action"),
        Genre("Drama", "drama"),
        Genre("Western", "western"),
        Genre("Krimi", "krimi")
    )

    @Test
    fun noCountsKeepsOriginalOrder() {
        val ordered = GenreUsage.ordered(genres, emptyMap())
        assertEquals(genres, ordered)
    }

    @Test
    fun mostUsedGenreMovesFirstAndTiesKeepOrder() {
        val counts = mapOf("western" to 3, "krimi" to 1)
        val ordered = GenreUsage.ordered(genres, counts)
        assertEquals(listOf("western", "krimi", "action", "drama"), ordered.map { it.slug })
    }

    @Test
    fun usageIsSeparatePerProfileAndCategory() {
        var data = GenreUsage.decode(null)
        data = GenreUsage.increment(data, "standard", "SERIES", "western")
        data = GenreUsage.increment(data, "standard", "SERIES", "western")
        data = GenreUsage.increment(data, "standard", "MOVIE", "drama")
        data = GenreUsage.increment(data, "anna", "SERIES", "krimi")

        assertEquals(mapOf("western" to 2), GenreUsage.counts(data, "standard", "SERIES"))
        assertEquals(mapOf("drama" to 1), GenreUsage.counts(data, "standard", "MOVIE"))
        assertEquals(mapOf("krimi" to 1), GenreUsage.counts(data, "anna", "SERIES"))
        assertEquals(emptyMap<String, Int>(), GenreUsage.counts(data, "anna", "MOVIE"))
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val data = GenreUsage.increment(
            GenreUsage.decode(null),
            "standard",
            "SERIES",
            "western"
        )
        val restored = GenreUsage.decode(GenreUsage.encode(data))
        assertEquals(data, restored)
        assertEquals(emptyMap<String, Int>(), GenreUsage.decode("kaputt").let {
            GenreUsage.counts(it, "standard", "SERIES")
        })
    }

    @Test
    fun incrementStopsAtMaximum() {
        var data = GenreUsage.decode(null)
        repeat(3) { data = GenreUsage.increment(data, "standard", "SERIES", "western", max = 2) }
        assertEquals(2, GenreUsage.counts(data, "standard", "SERIES")["western"])
    }
}
