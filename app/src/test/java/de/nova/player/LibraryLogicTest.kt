package de.nova.player

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.data.LibraryLogic
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchEntry
import de.nova.player.data.runLibraryLoad
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
    fun skipsShortEntriesWithoutEarlierProgress() {
        val map = mapOf(
            "a" to progress("a", 60_000, 1_440_000, 300),
            "b" to progress("b", 5_000, 1_440_000, 200)
        )
        assertEquals(listOf("a"), LibraryLogic.started(map).map { it.key })
    }

    @Test
    fun finishedSeriesStaysInContinue() {
        val map = mapOf(
            "a" to progress("a", 1_400_000, 1_440_000, 300),
            "b" to progress("b", 5_000, 1_440_000, 200)
        )
        assertEquals(listOf("a"), LibraryLogic.started(map).map { it.key })
    }

    @Test
    fun finishedMovieLeavesContinue() {
        val movie = progress("m", 1_400_000, 1_440_000, 300).copy(kind = Kind.MOVIE.name)
        assertTrue(LibraryLogic.started(mapOf("m" to movie)).isEmpty())
    }

    @Test
    fun freshNextEpisodeAfterFinishedKeepsTheShow() {
        fun episode(key: String, updatedAt: Long, positionMs: Long) = ProgressEntry(
            key = key,
            title = key,
            showTitle = "Solo Leveling",
            url = key,
            source = "ANIWORLD",
            kind = "ANIME",
            positionMs = positionMs,
            durationMs = 1_440_000,
            updatedAt = updatedAt
        )
        val map = mapOf(
            "e1" to episode("e1", 100, 1_400_000),
            "e2" to episode("e2", 200, 3_000)
        )
        assertEquals(listOf("e2"), LibraryLogic.started(map).map { it.key })
    }

    @Test
    fun manualAndHiddenEntriesDoNotShow() {
        val manual = progress("manual", 1, 1, 300)
        val hidden = progress("hidden", 600_000, 1_440_000, 200).copy(hidden = true)
        assertTrue(LibraryLogic.started(mapOf("manual" to manual)).isEmpty())
        assertTrue(LibraryLogic.started(mapOf("hidden" to hidden)).isEmpty())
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
    fun sameShowKeepsOnlyNewestEntry() {
        fun episode(key: String, show: String, updatedAt: Long) = ProgressEntry(
            key = key,
            title = key,
            showTitle = show,
            url = key,
            source = "ANIWORLD",
            kind = "ANIME",
            positionMs = 60_000,
            durationMs = 1_440_000,
            updatedAt = updatedAt
        )
        val map = mapOf(
            "s1e1" to episode("s1e1", "Solo Leveling", 100),
            "s1e2" to episode("s1e2", "Solo Leveling", 300),
            "other" to episode("other", "Dark", 200),
            "s1e3" to episode("s1e3", " solo  leveling ", 250),
            "s1e0" to episode("s1e0", "Solo Leveling", 50).copy(
                positionMs = 1_400_000,
                durationMs = 1_440_000
            )
        )
        assertEquals(
            listOf("s1e2", "other"),
            LibraryLogic.started(map).map { it.key }
        )
        assertEquals(
            listOf("s1e2", "other"),
            LibraryLogic.visible(map).map { it.key }
        )
        assertEquals(
            listOf("s1e2", "other"),
            LibraryLogic.homeRow(map).map { it.key }
        )
        assertEquals(
            mapOf(Kind.ANIME to 2),
            LibraryLogic.continueCounts(map)
        )
        assertEquals(
            setOf("s1e1", "s1e2", "s1e3"),
            LibraryLogic.sameShowKeys(map, map.getValue("s1e2")).toSet()
        )
    }

    @Test
    fun finishedNewestEntryKeepsSeriesWithLastEpisode() {
        fun episode(key: String, updatedAt: Long, finished: Boolean) = ProgressEntry(
            key = key,
            title = key,
            showTitle = "Solo Leveling",
            url = key,
            source = "ANIWORLD",
            kind = "ANIME",
            positionMs = if (finished) 1_400_000 else 60_000,
            durationMs = 1_440_000,
            updatedAt = updatedAt
        )
        val map = mapOf(
            "e1" to episode("e1", 100, false),
            "e2" to episode("e2", 200, true)
        )
        assertEquals(listOf("e2"), LibraryLogic.started(map).map { it.key })
        assertEquals(
            listOf("e2"),
            LibraryLogic.sameShowFinishedKeys(map, map.getValue("e2"))
        )
        assertEquals(listOf("e1"), LibraryLogic.sameShowKeys(map, map.getValue("e2")))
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
    fun visibleShowsAllStartedEntries() {
        val map = (1..34).associate { n ->
            "e$n" to progress("e$n", 60_000, 1_440_000, n.toLong())
        }
        val all = LibraryLogic.visible(map)
        assertEquals(34, all.size)
        assertEquals("e34", all.first().key)
        assertTrue(all.any { it.key == "e4" })
    }

    @Test
    fun watchlistSortByTitleAndDate() {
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
    }

    @Test
    fun watchlistCountsByKind() {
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
    fun homeRowShowsUpToTwentyFiveByDefault() {
        val map = (1..35).associate { n ->
            "e$n" to progress("e$n", 60_000, 1_440_000, n.toLong())
        }
        val row = LibraryLogic.homeRow(map)
        assertEquals(25, LibraryLogic.HOME_CONTINUE_LIMIT)
        assertEquals(25, row.size)
        assertEquals("e35", row.first().key)
        assertTrue(row.none { it.key == "e1" })
        assertTrue(LibraryLogic.homeRow(emptyMap()).isEmpty())
    }

    @Test
    fun homeRowUsesChosenLimit() {
        val map = (1..35).associate { n ->
            "e$n" to progress("e$n", 60_000, 1_440_000, n.toLong())
        }
        assertEquals(10, LibraryLogic.homeRow(map, limit = 10).size)
        assertTrue(LibraryLogic.homeRow(map, limit = 0).isEmpty())
    }

    @Test
    fun letterOfTitles() {
        assertEquals("A", LibraryLogic.letterOf("Alpha"))
        assertEquals("A", LibraryLogic.letterOf("Ärger"))
        assertEquals("U", LibraryLogic.letterOf("Über"))
        assertEquals("O", LibraryLogic.letterOf("Öl"))
        assertEquals("Z", LibraryLogic.letterOf("  zebra"))
        assertEquals("0-9", LibraryLogic.letterOf("3 Body Problem"))
        assertEquals("0-9", LibraryLogic.letterOf(""))
    }

    @Test
    fun watchlistLetterFilter() {
        fun watch(url: String, title: String) = WatchEntry(
            url = url,
            title = title,
            source = "FILMO",
            kind = Kind.MOVIE.name,
            addedAt = 100
        )
        val map = mapOf(
            "a" to watch("a", "Alpha"),
            "u" to watch("u", "Über"),
            "z" to watch("z", "Zebra"),
            "n" to watch("n", "3 Body Problem")
        )
        assertEquals(
            listOf("a"),
            LibraryLogic.watchlist(map, null, letter = "A").map { it.url }
        )
        assertEquals(
            listOf("u"),
            LibraryLogic.watchlist(map, null, letter = "U").map { it.url }
        )
        assertEquals(
            listOf("n"),
            LibraryLogic.watchlist(map, null, letter = "0-9").map { it.url }
        )
        assertTrue(LibraryLogic.watchlist(map, null, letter = "B").isEmpty())
    }

    @Test
    fun continueFilterSortAndLetters() {
        fun entry(key: String, kind: Kind, show: String, updatedAt: Long) = ProgressEntry(
            key = key,
            title = "Folge 1",
            showTitle = show,
            url = key,
            source = "ANIWORLD",
            kind = kind.name,
            positionMs = 60_000,
            durationMs = 1_440_000,
            updatedAt = updatedAt
        )
        val map = mapOf(
            "m" to entry("m", Kind.MOVIE, "Zebra", 100),
            "s" to entry("s", Kind.SERIES, "Alpha", 300),
            "a" to entry("a", Kind.ANIME, "Ärger", 200)
        )
        assertEquals(
            listOf("s", "a", "m"),
            LibraryLogic.visible(map).map { it.key }
        )
        assertEquals(
            listOf("s", "a", "m"),
            LibraryLogic.visible(map, byTitle = true).map { it.key }
        )
        assertEquals(
            listOf("s"),
            LibraryLogic.visible(map, kind = Kind.SERIES).map { it.key }
        )
        assertEquals(
            listOf("s", "a"),
            LibraryLogic.visible(map, letter = "A").map { it.key }
        )
        assertEquals(
            mapOf(Kind.MOVIE to 1, Kind.SERIES to 1, Kind.ANIME to 1),
            LibraryLogic.continueCounts(map)
        )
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
    fun libraryLoadErrorIsReportedAndCancellationPasses() = runBlocking {
        var reported: Throwable? = null
        runLibraryLoad({ error("Datenbank kaputt") }) { reported = it }
        assertEquals("Datenbank kaputt", reported?.message)

        var cancelled = false
        try {
            runLibraryLoad({ throw CancellationException("Abbruch") }) { cancelled = true }
            fail("Abbruch muss weitergehen")
        } catch (_: CancellationException) {
        }
        assertTrue(!cancelled)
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
