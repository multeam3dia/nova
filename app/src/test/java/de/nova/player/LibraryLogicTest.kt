package de.nova.player

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.data.LibraryLogic
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLogicTest {

    private fun progress(key: String, position: Long, duration: Long, updatedAt: Long) =
        ProgressEntry(
            key = key,
            title = key,
            showTitle = key,
            url = key,
            source = "ANIWORLD",
            kind = "ANIME",
            positionMs = position,
            durationMs = duration,
            updatedAt = updatedAt
        )

    @Test
    fun skipsShortAndFinishedEntries() {
        val map = mapOf(
            "a" to progress("a", 60_000, 1_440_000, 300),
            "b" to progress("b", 5_000, 1_440_000, 200),
            "c" to progress("c", 1_400_000, 1_440_000, 100)
        )
        assertEquals(listOf("a"), LibraryLogic.started(map).map { it.key })
    }

    @Test
    fun progressThresholdIsTenSeconds() {
        val map = mapOf(
            "a" to progress("a", LibraryLogic.MIN_PROGRESS_MS, 1_440_000, 1),
            "b" to progress("b", LibraryLogic.MIN_PROGRESS_MS - 1, 1_440_000, 2)
        )
        assertEquals(10_000L, LibraryLogic.MIN_PROGRESS_MS)
        assertEquals(listOf("a"), LibraryLogic.started(map).map { it.key })
    }

    @Test
    fun newestComesFirst() {
        val map = mapOf(
            "old" to progress("old", 60_000, 1_440_000, 100),
            "new" to progress("new", 60_000, 1_440_000, 300)
        )
        assertEquals(listOf("new", "old"), LibraryLogic.started(map).map { it.key })
    }

    @Test
    fun hidesRowsAfterTheLimit() {
        val map = (1..14).associate { n ->
            "e$n" to progress("e$n", 60_000, 1_440_000, n.toLong())
        }
        assertEquals(LibraryLogic.CONTINUE_LIMIT, LibraryLogic.visible(map, false).size)
        assertEquals(14, LibraryLogic.visible(map, true).size)
        assertEquals("e14", LibraryLogic.visible(map, false).first().key)
        assertTrue(LibraryLogic.visible(map, false).none { it.key == "e1" })
    }

    @Test
    fun watchlistSearchAndSort() {
        fun watch(url: String, title: String, kind: Kind, addedAt: Long) = WatchEntry(
            url = url,
            title = title,
            source = "FILMO",
            kind = kind.name,
            addedAt = addedAt
        )
        // Newest order (1, 3, 2) and A–Z order (2, 3, 1) differ on purpose.
        val map = mapOf(
            "1" to watch("1", "Zebra", Kind.MOVIE, 300),
            "2" to watch("2", "alpha", Kind.MOVIE, 100),
            "3" to watch("3", "Beta", Kind.MOVIE, 200),
            "4" to watch("4", "Alphateam", Kind.SERIES, 400)
        )
        assertEquals(
            listOf("2", "3", "1"),
            LibraryLogic.watchlist(map, Kind.MOVIE, byTitle = true).map { it.url }
        )
        assertEquals(
            listOf("1", "3", "2"),
            LibraryLogic.watchlist(map, Kind.MOVIE).map { it.url }
        )
        assertEquals(
            listOf("4", "2"),
            LibraryLogic.watchlist(map, null, query = "al").map { it.url }
        )
        assertEquals(
            listOf("4"),
            LibraryLogic.watchlist(map, Kind.SERIES, query = "  alpha ").map { it.url }
        )
        assertTrue(LibraryLogic.watchlist(map, null, query = "xyz").isEmpty())
    }

    @Test
    fun watchlistSearchIgnoresCaseAndUmlauts() {
        fun watch(url: String, title: String) = WatchEntry(
            url = url,
            title = title,
            source = "FILMO",
            kind = Kind.MOVIE.name,
            addedAt = 100
        )
        val map = mapOf(
            "u" to watch("u", "Über"),
            "s" to watch("s", "Straße"),
            "a" to watch("a", "Ärger"),
            "z" to watch("z", "Zebra")
        )
        assertEquals(
            listOf("u"),
            LibraryLogic.watchlist(map, null, query = "uber").map { it.url }
        )
        assertEquals(
            listOf("u"),
            LibraryLogic.watchlist(map, null, query = " ÜBER ").map { it.url }
        )
        assertEquals(
            listOf("a"),
            LibraryLogic.watchlist(map, null, query = "arger").map { it.url }
        )
        assertEquals(
            listOf("s"),
            LibraryLogic.watchlist(map, null, query = "STRASSE").map { it.url }
        )
        assertEquals(
            listOf("z"),
            LibraryLogic.watchlist(map, null, query = "ZEBRA").map { it.url }
        )
    }

    @Test
    fun watchlistCountsFollowSearch() {
        fun watch(url: String, title: String, kind: Kind) = WatchEntry(
            url = url,
            title = title,
            source = "FILMO",
            kind = kind.name,
            addedAt = 100
        )
        val map = mapOf(
            "1" to watch("1", "Zebra", Kind.MOVIE),
            "2" to watch("2", "alpha", Kind.MOVIE),
            "3" to watch("3", "Beta", Kind.MOVIE),
            "4" to watch("4", "Alphateam", Kind.SERIES),
            "5" to watch("5", "Über", Kind.ANIME)
        )
        assertEquals(
            mapOf(Kind.MOVIE to 3, Kind.SERIES to 1, Kind.ANIME to 1),
            LibraryLogic.watchCounts(map)
        )
        assertEquals(
            mapOf(Kind.MOVIE to 1, Kind.SERIES to 1),
            LibraryLogic.watchCounts(map, "al")
        )
        assertEquals(
            mapOf(Kind.ANIME to 1),
            LibraryLogic.watchCounts(map, " UBER ")
        )
        assertTrue(LibraryLogic.watchCounts(map, "xyz").isEmpty())
    }

    @Test
    fun watchlistSortsUmlautsLikeGerman() {
        fun watch(url: String, title: String) = WatchEntry(
            url = url,
            title = title,
            source = "FILMO",
            kind = Kind.MOVIE.name,
            addedAt = 100
        )
        val map = mapOf(
            "z" to watch("z", "Zebra"),
            "u" to watch("u", "Über"),
            "a" to watch("a", "Ärger"),
            "o" to watch("o", "Öl")
        )
        assertEquals(
            listOf("a", "o", "u", "z"),
            LibraryLogic.watchlist(map, null, byTitle = true).map { it.url }
        )
    }

    @Test
    fun homeRowStaysShort() {
        val map = (1..9).associate { n ->
            "e$n" to progress("e$n", 60_000, 1_440_000, n.toLong())
        }
        val row = LibraryLogic.homeRow(map)
        assertEquals(LibraryLogic.HOME_CONTINUE_LIMIT, row.size)
        assertEquals("e9", row.first().key)
        assertTrue(row.none { it.key == "e1" })
        assertTrue(LibraryLogic.homeRow(emptyMap()).isEmpty())
    }

    private fun episode(n: Int) = Episode(
        title = "Folge $n",
        url = "ep$n",
        number = n,
        season = 1
    )

    @Test
    fun watchedEpisodesAndNextUnwatched() {
        val episodes = listOf(episode(1), episode(2), episode(3), episode(4))
        val map = mapOf(
            "ep1" to progress("ep1", 1_400_000, 1_440_000, 100),
            "ep2" to progress("ep2", 60_000, 1_440_000, 200)
        )
        assertEquals(1, LibraryLogic.watchedCount(episodes, map))
        assertEquals("Folge 2", LibraryLogic.nextUnwatched(episodes, map)?.title)
        assertEquals(
            listOf("ep2", "ep3", "ep4"),
            LibraryLogic.unwatched(episodes, map).map { it.url }
        )
    }

    @Test
    fun nextUnwatchedStartsAtFirstEpisodeAndEndsWhenAllAreDone() {
        val episodes = listOf(episode(1), episode(2))
        assertEquals(0, LibraryLogic.watchedCount(episodes, emptyMap()))
        assertEquals("ep1", LibraryLogic.nextUnwatched(episodes, emptyMap())?.url)
        val done = mapOf(
            "ep1" to progress("ep1", 1_400_000, 1_440_000, 100),
            "ep2" to progress("ep2", 1_400_000, 1_440_000, 200)
        )
        assertEquals(2, LibraryLogic.watchedCount(episodes, done))
        assertTrue(LibraryLogic.unwatched(episodes, done).isEmpty())
        assertEquals(null, LibraryLogic.nextUnwatched(episodes, done))
        assertEquals(null, LibraryLogic.nextUnwatched(emptyList(), done))
    }

    @Test
    fun watchlistSplitsByCategory() {
        fun watch(url: String, kind: Kind, addedAt: Long) = WatchEntry(
            url = url,
            title = url,
            source = "FILMO",
            kind = kind.name,
            addedAt = addedAt
        )
        val map = mapOf(
            "m" to watch("m", Kind.MOVIE, 100),
            "s" to watch("s", Kind.SERIES, 200),
            "a" to watch("a", Kind.ANIME, 300)
        )
        assertEquals(listOf("a", "s", "m"), LibraryLogic.watchlist(map, null).map { it.url })
        assertEquals(listOf("s"), LibraryLogic.watchlist(map, Kind.SERIES).map { it.url })
        assertEquals(listOf("a"), LibraryLogic.watchlist(map, Kind.ANIME).map { it.url })
    }
}
