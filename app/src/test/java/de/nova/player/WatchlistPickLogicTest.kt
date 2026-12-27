package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchEntry
import de.nova.player.data.WatchlistPickLogic
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistPickLogicTest {

    private fun watch(
        url: String,
        title: String,
        kind: Kind = Kind.SERIES
    ) = WatchEntry(
        url = url,
        title = title,
        source = "SERIENSTREAM",
        kind = kind.name,
        addedAt = 1
    )

    private fun progress(
        key: String,
        show: String,
        kind: Kind = Kind.SERIES,
        finished: Boolean = false,
        hidden: Boolean = false
    ) = ProgressEntry(
        key = key,
        title = key,
        showTitle = show,
        url = key,
        source = "SERIENSTREAM",
        kind = kind.name,
        positionMs = if (finished) 1_400_000 else 60_000,
        durationMs = if (finished) 1_440_000 else 1_440_000,
        updatedAt = 1,
        hidden = hidden
    )

    @Test
    fun finishedAndManualWatchedTitlesAreSkipped() {
        val list = listOf(
            watch("https://s/dark", "Dark"),
            watch("https://s/lost", "Lost"),
            watch("https://s/manual", "Manual"),
            watch("https://s/open", "Open")
        )
        val p = mapOf(
            "https://s/dark/episode-1" to progress("https://s/dark/episode-1", "Dark", finished = true),
            "https://s/lost/episode-1" to progress("https://s/lost/episode-1", "Lost", finished = true, hidden = true),
            "https://s/manual/episode-1" to progress("https://s/manual/episode-1", "Manual")
                .copy(positionMs = 1, durationMs = 1),
            "https://s/open/episode-1" to progress("https://s/open/episode-1", "Open", hidden = true)
        )
        val candidates = WatchlistPickLogic.candidates(list, p)
        assertEquals(listOf("https://s/open"), candidates.map { it.url })
    }

    @Test
    fun kindAndGenreFiltersNarrowTheCandidates() {
        val list = listOf(
            watch("https://f/a", "Film A", Kind.MOVIE),
            watch("https://s/b", "Serie B", Kind.SERIES),
            watch("https://a/c", "Anime C", Kind.ANIME)
        )
        val genres = mapOf(
            "https://f/a" to listOf("Action", "Drama"),
            "https://s/b" to listOf("Drama"),
            "https://a/c" to listOf("Anime", "Action")
        )
        val genresOf = { entry: WatchEntry -> genres[entry.url].orEmpty() }
        val byKind = WatchlistPickLogic.candidates(list, emptyMap(), kind = Kind.MOVIE)
        assertEquals(listOf("https://f/a"), byKind.map { it.url })
        val byGenre = WatchlistPickLogic.candidates(list, emptyMap(), genre = "action", genresOf = genresOf)
        assertEquals(setOf("https://f/a", "https://a/c"), byGenre.map { it.url }.toSet())
        val combined = WatchlistPickLogic.candidates(
            list,
            emptyMap(),
            kind = Kind.ANIME,
            genre = "Action",
            genresOf = genresOf
        )
        assertEquals(listOf("https://a/c"), combined.map { it.url })
    }

    @Test
    fun pickReturnsOnlyCandidatesAndNullWhenEmpty() {
        val list = listOf(watch("https://s/a", "A"), watch("https://s/b", "B"))
        val picked = WatchlistPickLogic.pick(list, Random(1))
        assertTrue(picked in list)
        assertNull(WatchlistPickLogic.pick(emptyList()))
    }

    @Test
    fun genresAreUniqueAndSorted() {
        val list = listOf(watch("https://s/a", "A"), watch("https://s/b", "B"))
        val genres = WatchlistPickLogic.genres(list) { entry ->
            if (entry.url.endsWith("/a")) listOf("Drama", "Action", " drama ")
            else listOf("Anime", "Action")
        }
        assertEquals(listOf("Action", "Anime", "Drama"), genres)
    }
}
