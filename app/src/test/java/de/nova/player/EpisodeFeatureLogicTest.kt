package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.ContentCache
import de.nova.player.data.LibraryLogic
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchLogic
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeFeatureLogicTest {

    private fun episodes(count: Int) =
        (1..count).map { Episode("Folge $it", "ep$it", it, 1) }

    private fun details() = Details(
        title = "Titel",
        url = "https://example.test/serie/x",
        source = SourceId.SERIENSTREAM,
        kind = Kind.SERIES,
        poster = "https://example.test/p.jpg"
    )

    private fun progress(
        key: String,
        updatedAt: Long,
        season: Int = 1,
        positionMs: Long = 60_000,
        durationMs: Long = 1_440_000
    ) = ProgressEntry(
        key = key,
        title = key,
        showTitle = "Titel",
        url = key,
        source = "SERIENSTREAM",
        kind = "SERIES",
        season = season,
        number = 1,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAt = updatedAt
    )

    @Test
    fun shortSeasonStaysOneBlock() {
        val blocks = LibraryLogic.episodeBlocks(episodes(30))
        assertEquals(1, blocks.size)
        assertEquals(0, blocks.first().start)
        assertEquals(30, blocks.first().end)
        assertEquals("1–30", blocks.first().label)
        assertTrue(LibraryLogic.episodeBlocks(emptyList()).isEmpty())
    }

    @Test
    fun longSeasonSplitsIntoBlocksOfTwenty() {
        val blocks = LibraryLogic.episodeBlocks(episodes(45))
        assertEquals(3, blocks.size)
        assertEquals(listOf("1–20", "21–40", "41–45"), blocks.map { it.label })
        assertEquals(20, blocks[1].start)
        assertEquals(40, blocks[1].end)
        assertEquals(45, blocks[2].end)
    }

    @Test
    fun blockWithNewestProgressIsTheDefault() {
        val list = episodes(45)
        val map = mapOf(
            "ep3" to progress("ep3", 10),
            "ep25" to progress("ep25", 50)
        )
        assertEquals(1, LibraryLogic.blockIndexFor(list, map))
        assertEquals(0, LibraryLogic.blockIndexFor(list, emptyMap()))
        assertEquals(0, LibraryLogic.blockIndexFor(emptyList(), map))
    }

    @Test
    fun shortSeasonUsesTheOnlyBlock() {
        val list = episodes(25)
        val map = mapOf("ep25" to progress("ep25", 50))
        assertEquals(0, LibraryLogic.blockIndexFor(list, map))
    }

    @Test
    fun episodeLineHidesSeasonNumbersForFilms() {
        val film = ProgressEntry(
            key = "film",
            title = "Film",
            showTitle = "Film",
            url = "film",
            source = "FILMO",
            kind = Kind.MOVIE.name,
            season = 1,
            number = 4
        )
        assertEquals("Film", LibraryLogic.episodeLine(film))
        val special = film.copy(
            title = "Special 1",
            kind = Kind.ANIME.name,
            season = 0,
            number = 1
        )
        assertEquals("Special 1", LibraryLogic.episodeLine(special))
        val episode = film.copy(
            title = "Folge 2",
            kind = Kind.SERIES.name,
            season = 1,
            number = 2
        )
        assertEquals("S1 · E2 · Folge 2", LibraryLogic.episodeLine(episode))
    }

    @Test
    fun episodesUpToIncludesTheChosenOne() {
        val list = episodes(5)
        val upTo = LibraryLogic.episodesUpTo(list, list[2])
        assertEquals(listOf("ep1", "ep2", "ep3"), upTo.map { it.url })
        val other = Episode("Andere", "other", 2, 1)
        assertEquals(listOf("ep1", "ep2"), LibraryLogic.episodesUpTo(list, other).map { it.url })
    }

    @Test
    fun watchedEntryMarksEpisodeAsManualWatch() {
        val entry = WatchLogic.watchedEntry(
            details(),
            Episode("Folge 3", "ep3", 3, 1),
            null,
            500
        )
        assertTrue(entry.finished)
        assertTrue(WatchLogic.isManualWatch(entry))
        assertEquals("ep3", entry.key)
        assertEquals("Folge 3", entry.title)
        assertEquals("Titel", entry.showTitle)
        assertEquals(Kind.SERIES.name, entry.kind)
        assertEquals("https://example.test/p.jpg", entry.poster)
        assertEquals(3, entry.number)
        assertEquals(1, entry.season)
        assertEquals(500L, entry.updatedAt)
        assertEquals(1L, entry.durationMs)
        assertEquals(1L, entry.positionMs)
    }

    @Test
    fun watchedEntryReplacesPlayedProgressWithManualMarker() {
        val old = progress("ep3", 10, positionMs = 60_000)
        val entry = WatchLogic.watchedEntry(
            details(),
            Episode("Folge 3", "ep3", 3, 1),
            old,
            500
        )
        assertTrue(entry.finished)
        assertTrue(WatchLogic.isManualWatch(entry))
        assertEquals(1L, entry.durationMs)
        assertEquals(1L, entry.positionMs)
    }

    @Test
    fun watchedEntriesSkipsFinishedEpisodes() {
        val done = progress("ep1", 10, positionMs = 1_440_000)
        val partial = progress("ep2", 20)
        val changes = WatchLogic.watchedEntries(
            details(),
            episodes(2),
            mapOf("ep1" to done, "ep2" to partial),
            500
        )
        assertEquals(listOf("ep2"), changes.map { it.key })
        assertTrue(changes.single().finished)
        assertTrue(WatchLogic.isManualWatch(changes.single()))
    }

    @Test
    fun freshNextEpisodeAfterFinishedIsResumed() {
        val d = details()
        val finished = progress("ep1", 100, positionMs = 1_440_000)
        val fresh = progress("ep2", 200, positionMs = 3_000).copy(number = 2)
        val map = mapOf("ep1" to finished, "ep2" to fresh)
        assertEquals("ep2", WatchLogic.resumeEntry(d, map)?.key)
    }

    @Test
    fun manualWatchedOldEpisodeDoesNotHideResume() {
        val d = details()
        val watching = progress("ep25", 100, season = 2)
        val manual = WatchLogic.watchedEntry(d, Episode("Folge 1", "ep1", 1, 1), null, 500)
        val map = mapOf("ep25" to watching, "ep1" to manual)
        assertEquals("ep25", WatchLogic.resumeEntry(d, map)?.key)
        assertEquals(2, WatchLogic.lastPlayedSeason(d, map))
    }

    @Test
    fun resumePicksNewestUnfinishedAndIgnoresFinishedAndManual() {
        val d = details()
        val older = progress("ep1", 100)
        val newer = progress("ep2", 300)
        val finished = progress("ep3", 500, positionMs = 1_440_000)
        val manual = WatchLogic.watchedEntry(d, Episode("Folge 4", "ep4", 4, 1), null, 900)
        val map = mapOf(
            "ep1" to older,
            "ep2" to newer,
            "ep3" to finished,
            "ep4" to manual
        )
        assertEquals("ep2", WatchLogic.resumeEntry(d, map)?.key)
        assertEquals(1, WatchLogic.lastPlayedSeason(d, map))
    }

    @Test
    fun manualOnlyEntryGivesItsSeasonButNoResume() {
        val d = details()
        val manual = WatchLogic.watchedEntry(d, Episode("Folge 3", "ep3", 3, 2), null, 500)
        val map = mapOf("ep3" to manual)
        assertEquals(2, WatchLogic.lastPlayedSeason(d, map))
        assertNull(WatchLogic.resumeEntry(d, map))
    }

    @Test
    fun allWatchedNeedsAtLeastOneEpisode() {
        assertFalse(LibraryLogic.allWatched(emptyList(), emptyMap()))
        val list = episodes(2)
        assertFalse(LibraryLogic.allWatched(list, emptyMap()))
        val done = mapOf(
            "ep1" to progress("ep1", 1, positionMs = 1_440_000),
            "ep2" to progress("ep2", 2, positionMs = 1_440_000)
        )
        assertTrue(LibraryLogic.allWatched(list, done))
    }

    @Test
    fun startSeasonUsesLastWatchedSeason() {
        val d = details().copy(
            seasons = listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2),
                Season("Staffel 3", "s3", 3)
            )
        )
        val map = mapOf("ep25" to progress("ep25", 100, season = 2))
        assertEquals(1, WatchLogic.startSeasonIndex(d, map))
    }

    @Test
    fun startSeasonPrefersResumeEpisodeOverLaterFinishedEpisode() {
        val d = details().copy(
            seasons = listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2),
                Season("Staffel 3", "s3", 3)
            )
        )
        val map = mapOf(
            "ep31" to progress("ep31", 100, season = 3),
            "ep210" to progress("ep210", 500, season = 2, positionMs = 1_440_000)
        )
        assertEquals(2, WatchLogic.startSeasonIndex(d, map))
    }

    @Test
    fun startSeasonFallsBackToSeasonOneWithoutProgress() {
        val d = details().copy(
            seasons = listOf(
                Season("Filme", "f", null),
                Season("Staffel 2", "s2", 2),
                Season("Staffel 1", "s1", 1)
            )
        )
        assertEquals(2, WatchLogic.startSeasonIndex(d, emptyMap()))
        assertEquals(0, WatchLogic.startSeasonIndex(details(), emptyMap()))
    }

    @Test
    fun startSeasonSkipsFilmsWhenNoSeasonOneExists() {
        val onlyNamed = details().copy(seasons = listOf(Season("Filme", "f", null)))
        assertEquals(0, WatchLogic.startSeasonIndex(onlyNamed, emptyMap()))
        val numbered = details().copy(
            seasons = listOf(
                Season("Filme", "f", null),
                Season("Staffel 5", "s5", 5),
                Season("Staffel 4", "s4", 4)
            )
        )
        assertEquals(1, WatchLogic.startSeasonIndex(numbered, emptyMap()))
    }

    @Test
    fun startSeasonUsesManualWatchWhenNothingWasPlayed() {
        val d = details().copy(
            seasons = listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2)
            )
        )
        val manual = WatchLogic.watchedEntry(d, Episode("Folge 3", "ep3", 3, 2), null, 500)
        assertEquals(1, WatchLogic.startSeasonIndex(d, mapOf("ep3" to manual)))
    }

    @Test
    fun startSeasonWithoutResumeUsesLargestFinishedSeason() {
        val d = details().copy(
            seasons = listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2),
                Season("Staffel 3", "s3", 3)
            )
        )
        val newer = progress("ep11", 900, season = 1, positionMs = 1_440_000)
        val older = progress("ep31", 500, season = 3, positionMs = 1_440_000)
        val map = mapOf("ep11" to newer, "ep31" to older)
        assertNull(WatchLogic.resumeEntry(d, map))
        assertEquals(2, WatchLogic.startSeasonIndex(d, map))
    }

    @Test
    fun startSeasonSkipsSpecialsAndUnknownFinishedSeasons() {
        val d = details().copy(
            seasons = listOf(
                Season("Specials", "s0", 0),
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2)
            )
        )
        val special = WatchLogic.watchedEntry(d, Episode("Special", "sp", 1, 0), null, 900)
        val unknown = progress("ep7", 800, season = 7, positionMs = 1_440_000)
        val manual = WatchLogic.watchedEntry(d, Episode("Folge 3", "ep3", 3, 2), null, 500)
        val map = mapOf("sp" to special, "ep7" to unknown, "ep3" to manual)
        assertEquals(2, WatchLogic.startSeasonIndex(d, map))
    }

    @Test
    fun startSeasonIgnoresEntriesOfOtherTitles() {
        val d = details().copy(
            seasons = listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2)
            )
        )
        val other = progress("x", 500, season = 2)
            .copy(showTitle = "Andere", url = "other")
        assertEquals(0, WatchLogic.startSeasonIndex(d, mapOf("x" to other)))
    }

    @Test
    fun earlierEpisodesUsesCacheAndFetchesMissingSeason() = runBlocking {
        val store = arrayOfNulls<String>(1)
        val cache = ContentCache(
            read = { store[0] },
            write = { store[0] = it }
        )
        val seasons = listOf(
            Season("Staffel 1", "https://example.test/s1", 1),
            Season("Staffel 2", "https://example.test/s2", 2)
        )
        val fetched = ArrayList<String>()
        val result = WatchLogic.earlierEpisodes(seasons, seasonIndex = 1, cache = cache) { url ->
            fetched += url
            listOf(Episode("A", "a", 1, 1))
        }
        assertEquals(listOf("a"), result?.map { it.url })
        assertEquals(listOf("https://example.test/s1"), fetched)

        val again = WatchLogic.earlierEpisodes(seasons, seasonIndex = 1, cache = cache) {
            error("cache should be used")
        }
        assertEquals(listOf("a"), again?.map { it.url })
        assertTrue(WatchLogic.earlierEpisodes(seasons, seasonIndex = 0, cache = cache) {
            error("no earlier season")
        }!!.isEmpty())
    }

    @Test
    fun earlierEpisodesReturnsNullWhenASeasonFails() = runBlocking {
        val cache = ContentCache(read = { null }, write = {})
        val seasons = listOf(Season("Staffel 1", "https://example.test/s1", 1))
        val result = WatchLogic.earlierEpisodes(seasons, seasonIndex = 1, cache = cache) {
            throw IllegalStateException("kaputt")
        }
        assertNull(result)
    }

    @Test
    fun earlierEpisodesOnAFilmOrSpecialListLoadsNothing() = runBlocking {
        val cache = ContentCache(read = { null }, write = {})
        val seasons = listOf(
            Season("Staffel 1", "https://example.test/s1", 1),
            Season("Filme", "https://example.test/filme", 0)
        )
        val result = WatchLogic.earlierEpisodes(seasons, seasonIndex = 1, cache = cache) {
            throw IllegalStateException("must not fetch")
        }
        assertTrue(result!!.isEmpty())
        val named = listOf(
            Season("Staffel 1", "https://example.test/s1", 1),
            Season("OVAs", "https://example.test/ovas", null)
        )
        val none = WatchLogic.earlierEpisodes(named, seasonIndex = 1, cache = cache) {
            throw IllegalStateException("must not fetch")
        }
        assertTrue(none!!.isEmpty())
    }
}
