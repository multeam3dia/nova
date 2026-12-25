package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.CheckInterval
import de.nova.player.data.CheckMode
import de.nova.player.data.ContentCache
import de.nova.player.data.LayoutMode
import de.nova.player.data.NewEpisodesCheckResult
import de.nova.player.data.NewEpisodesChecker
import de.nova.player.data.NewEpisodesLogic
import de.nova.player.data.NewEpisodesStore
import de.nova.player.data.WatchEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewEpisodesTest {

    private fun episode(n: Int, season: Int = 1) =
        Episode("Folge $n", "s${season}ep$n", n, season)

    private fun season(n: Int) = Season("Staffel $n", "https://example.test/s$n", n)

    private fun details(seasons: List<Season>, single: Boolean = false) = Details(
        title = "Titel",
        url = "https://example.test/title",
        source = SourceId.SERIENSTREAM,
        kind = Kind.SERIES,
        seasons = seasons,
        single = single
    )

    private fun watch(kind: Kind = Kind.SERIES, url: String = "https://example.test/title") =
        WatchEntry(
            url = url,
            title = "Titel",
            source = if (kind == Kind.MOVIE) "FILMO" else "SERIENSTREAM",
            kind = kind.name,
            addedAt = 100
        )

    // --- NewEpisodesLogic ---

    @Test
    fun firstSightCountsNothingUntilTheSeasonIsNew() {
        val fresh = listOf(episode(1), episode(2))
        assertTrue(NewEpisodesLogic.added(null, fresh, newSeason = false).isEmpty())
        assertEquals(fresh, NewEpisodesLogic.added(null, fresh, newSeason = true))
    }

    @Test
    fun addedReturnsOnlyUnknownEpisodes() {
        val saved = listOf(episode(1), episode(2))
        val fresh = listOf(episode(1), episode(2), episode(3), episode(3))
        assertEquals(listOf(episode(3)), NewEpisodesLogic.added(saved, fresh, newSeason = false))
        assertTrue(NewEpisodesLogic.added(saved, saved, newSeason = false).isEmpty())
    }

    @Test
    fun seasonOfUsesTheHighestEpisodeSeason() {
        assertEquals(3, NewEpisodesLogic.seasonOf(listOf(episode(1, 3), episode(2, 2)), 1))
        assertEquals(2, NewEpisodesLogic.seasonOf(listOf(Episode("x", "x", 1, 0)), 2))
        assertNull(NewEpisodesLogic.seasonOf(listOf(Episode("x", "x", 1, 0)), null))
    }

    @Test
    fun aCheckIsSkippedWhenTheWatchlistIsNotLoaded() = runBlocking {
        var calls = 0
        val notLoaded = MutableStateFlow(false)
        val skipped = NewEpisodesLogic.afterLoaded(notLoaded, 50L) {
            calls += 1
            1
        }
        assertNull(skipped)
        assertEquals(0, calls)

        val loaded = MutableStateFlow(true)
        val ran = NewEpisodesLogic.afterLoaded(loaded, 50L) {
            calls += 1
            7
        }
        assertEquals(7, ran)
        assertEquals(1, calls)
    }

    @Test
    fun labelShowsCountAndSeason() {
        assertEquals("1 neue Folge", NewEpisodesLogic.label(1, null))
        assertEquals("2 neue Folgen", NewEpisodesLogic.label(2, 0))
        assertEquals("1 neue Folge (Staffel 3)", NewEpisodesLogic.label(1, 3))
        assertEquals("12 neue Folgen (Staffel 4)", NewEpisodesLogic.label(12, 4))
    }

    // --- CheckInterval ---

    @Test
    fun intervalStaysBetweenOneAndFortyEightHours() {
        assertEquals(1, CheckInterval.clamp(0))
        assertEquals(1, CheckInterval.clamp(-5))
        assertEquals(48, CheckInterval.clamp(99))
        assertEquals(12, CheckInterval.clamp(12))
        assertEquals(CheckInterval.DEFAULT_HOURS, CheckInterval.DEFAULT_HOURS)
        assertEquals(12 * CheckInterval.HOUR_MS, CheckInterval.intervalMs(12))
    }

    @Test
    fun checkIsDueAfterTheInterval() {
        val now = 10 * CheckInterval.HOUR_MS
        assertTrue(CheckInterval.isDue(null, now, 12))
        assertFalse(CheckInterval.isDue(now - 11 * CheckInterval.HOUR_MS, now, 12))
        assertTrue(CheckInterval.isDue(now - 12 * CheckInterval.HOUR_MS, now, 12))
        assertTrue(CheckInterval.isDue(now - 12 * CheckInterval.HOUR_MS, now, 48) == false)
    }

    // --- Modes ---

    @Test
    fun checkModeAndLayoutModeParse() {
        assertEquals(CheckMode.BACKGROUND, CheckMode.parse(null))
        assertEquals(CheckMode.BACKGROUND, CheckMode.parse("BACKGROUND"))
        assertEquals(CheckMode.FOREGROUND, CheckMode.parse("FOREGROUND"))
        assertEquals(CheckMode.OFF, CheckMode.parse("OFF"))
        assertEquals(CheckMode.BACKGROUND, CheckMode.parse("kaputt"))
        assertEquals("An", CheckMode.BACKGROUND.label)
        assertEquals("Nur im Vordergrund", CheckMode.FOREGROUND.label)
        assertEquals("Aus", CheckMode.OFF.label)

        assertEquals(LayoutMode.AUTO, LayoutMode.parse(null))
        assertEquals(LayoutMode.TV, LayoutMode.parse("TV"))
        assertEquals(LayoutMode.PHONE, LayoutMode.parse("PHONE"))
        assertEquals(LayoutMode.AUTO, LayoutMode.parse("kaputt"))
        assertTrue(LayoutMode.usesTv("AUTO", detectedTv = true))
        assertFalse(LayoutMode.usesTv("AUTO", detectedTv = false))
        assertTrue(LayoutMode.usesTv("TV", detectedTv = false))
        assertFalse(LayoutMode.usesTv("PHONE", detectedTv = true))
    }

    // --- NewEpisodesStore ---

    @Test
    fun storeKeepsUnseenEntriesAndAddsNewOnes() {
        var file: String? = null
        var clock = 1000L
        fun store() = NewEpisodesStore(read = { file }, write = { file = it }, now = { clock })
        val s = store()
        s.add("p", "u", 1, 2)
        clock = 2000L
        s.add("p", "u", 2, 3)
        val info = s.forProfile("p")["u"]!!
        assertEquals(3, info.count)
        assertEquals(3, info.season)
        assertEquals(2000L, info.updatedAt)

        // A fresh store reads the same file.
        val again = store()
        assertEquals(3, again.forProfile("p")["u"]?.count)
        again.setLastCheckAt("p", 5000L)
        assertEquals(5000L, store().lastCheckAt("p"))

        again.prune("p", setOf("other"))
        assertTrue(store().forProfile("p").isEmpty())

        again.add("p", "u", 1, null)
        again.remove("p", "u")
        assertTrue(store().forProfile("p").isEmpty())
    }

    // --- NewEpisodesChecker ---

    private inner class FakeCheck(
        val watchlist: List<WatchEntry>
    ) {
        var cacheFile: String? = null
        var storeFile: String? = null
        var clock = 0L
        val cache = ContentCache(read = { cacheFile }, write = { cacheFile = it }, now = { clock })
        val store = NewEpisodesStore(
            read = { storeFile },
            write = { storeFile = it },
            now = { clock }
        )
        val fetched = mutableListOf<String>()
        var seasons = listOf(season(1), season(2))
        val episodes = mutableMapOf(
            "https://example.test/s1" to listOf(episode(1), episode(2)),
            "https://example.test/s2" to listOf(episode(1, 2))
        )
        var fail = false
        var single = false

        suspend fun result(): NewEpisodesCheckResult = NewEpisodesChecker.check(
            profile = "p",
            watchlist = watchlist,
            cache = cache,
            store = store,
            fetchDetails = { _, _, _ ->
                if (fail) error("Netz weg")
                details(seasons, single)
            },
            fetchEpisodes = { _, _, url ->
                fetched += url
                if (fail) error("Netz weg")
                episodes[url].orEmpty()
            }
        )

        suspend fun check(): Int = result().changed
    }

    @Test
    fun firstCheckSavesBaseAndSecondCheckFindsNewEpisodes() = runBlocking {
        val fake = FakeCheck(listOf(watch()))
        assertEquals(0, fake.check())
        assertEquals(0, fake.check())
        assertTrue(fake.store.forProfile("p").isEmpty())

        // One new episode in season 2.
        fake.episodes["https://example.test/s2"] =
            listOf(episode(1, 2), episode(2, 2))
        assertEquals(1, fake.check())
        val info = fake.store.forProfile("p")["https://example.test/title"]!!
        assertEquals(1, info.count)
        assertEquals(2, info.season)

        // Nothing new: the unseen entry stays.
        assertEquals(0, fake.check())
        assertEquals(1, fake.store.forProfile("p")["https://example.test/title"]?.count)

        // Two more in season 2: the count grows.
        fake.episodes["https://example.test/s2"] =
            listOf(episode(1, 2), episode(2, 2), episode(3, 2), episode(4, 2))
        assertEquals(1, fake.check())
        assertEquals(3, fake.store.forProfile("p")["https://example.test/title"]?.count)
    }

    @Test
    fun aWholeNewSeasonCountsAsNewEpisodes() = runBlocking {
        val fake = FakeCheck(listOf(watch()))
        assertEquals(0, fake.check())
        fake.seasons = listOf(season(1), season(2), season(3))
        fake.episodes["https://example.test/s3"] = listOf(episode(1, 3), episode(2, 3))
        assertEquals(1, fake.check())
        val info = fake.store.forProfile("p")["https://example.test/title"]!!
        assertEquals(2, info.count)
        assertEquals(3, info.season)
    }

    @Test
    fun networkErrorKeepsTheBaseAndTheEntries() = runBlocking {
        val fake = FakeCheck(listOf(watch()))
        fake.check()
        fake.episodes["https://example.test/s2"] =
            listOf(episode(1, 2), episode(2, 2), episode(3, 2))
        fake.fail = true
        val failure = fake.result()
        assertEquals(0, failure.changed)
        assertEquals(1, failure.failed)
        assertFalse(failure.ok)
        assertTrue(fake.store.forProfile("p").isEmpty())

        // After the error the next check still finds the new episode.
        fake.fail = false
        val success = fake.result()
        assertEquals(1, success.changed)
        assertEquals(0, success.failed)
        assertTrue(success.ok)
        assertEquals(2, fake.store.forProfile("p")["https://example.test/title"]?.count)
    }

    @Test
    fun failureOnFirstSightIsNotASuccess() = runBlocking {
        val fake = FakeCheck(listOf(watch()))
        fake.fail = true
        val result = fake.result()
        assertEquals(0, result.changed)
        assertEquals(1, result.failed)
        assertFalse(result.ok)
        assertTrue(fake.store.forProfile("p").isEmpty())
    }

    @Test
    fun onlyCompleteChecksCountAsSuccess() {
        assertTrue(NewEpisodesCheckResult(changed = 2, failed = 0).ok)
        assertFalse(NewEpisodesCheckResult(changed = 0, failed = 1).ok)
        assertFalse(NewEpisodesCheckResult(skipped = true).ok)
    }

    @Test
    fun aCheckReadsOnlyTheNewestSeasonWhileOlderListsAreFresh() = runBlocking {
        val fake = FakeCheck(listOf(watch()))
        fake.check()
        fake.fetched.clear()
        fake.check()
        assertEquals(listOf("https://example.test/s2"), fake.fetched)
    }

    @Test
    fun anOlderSeasonIsReadAgainAfterADay() = runBlocking {
        val fake = FakeCheck(listOf(watch()))
        fake.check()
        fake.fetched.clear()
        fake.clock = NewEpisodesChecker.OLD_SEASON_RECHECK_MS
        fake.episodes["https://example.test/s1"] =
            listOf(episode(1), episode(2), episode(3))
        assertEquals(1, fake.check())
        assertTrue(fake.fetched.contains("https://example.test/s1"))
        assertEquals(1, fake.store.forProfile("p")["https://example.test/title"]?.count)
    }

    @Test
    fun twoTitlesAreCheckedAtTheSameTime() = runBlocking {
        val started = AtomicInteger(0)
        val bothStarted = CompletableDeferred<Unit>()
        val watchlist = listOf(
            watch(url = "https://example.test/a"),
            watch(url = "https://example.test/b")
        )
        val result = NewEpisodesChecker.check(
            profile = "p",
            watchlist = watchlist,
            cache = ContentCache(read = { null }, write = {}),
            store = NewEpisodesStore(read = { null }, write = {}, now = { 0L }),
            fetchDetails = { _, _, _ ->
                if (started.incrementAndGet() == 2) bothStarted.complete(Unit)
                // A sequential check would wait here until the timeout.
                withTimeout(2_000L) { bothStarted.await() }
                error("Netz weg")
            },
            fetchEpisodes = { _, _, _ -> emptyList() }
        )
        assertEquals(0, result.changed)
        assertEquals(2, result.failed)
        assertFalse(result.ok)
    }

    @Test
    fun moviesAreSkippedAndRemovedTitlesArePruned() = runBlocking {
        val fake = FakeCheck(listOf(watch(kind = Kind.MOVIE, url = "https://example.test/film")))
        assertEquals(0, fake.check())
        assertTrue(fake.store.forProfile("p").isEmpty())

        val withSeries = FakeCheck(listOf(watch()))
        withSeries.check()
        withSeries.episodes["https://example.test/s2"] =
            listOf(episode(1, 2), episode(2, 2))
        assertEquals(1, withSeries.check())
        assertEquals(1, withSeries.store.forProfile("p").size)

        // The title leaves the watchlist: the entry goes away.
        val next = NewEpisodesChecker.check(
            profile = "p",
            watchlist = emptyList(),
            cache = withSeries.cache,
            store = withSeries.store,
            fetchDetails = { _, _, _ -> error("nicht nötig") },
            fetchEpisodes = { _, _, _ -> error("nicht nötig") }
        )
        assertEquals(0, next.changed)
        assertEquals(0, next.failed)
        assertTrue(next.ok)
        assertTrue(withSeries.store.forProfile("p").isEmpty())
    }
}
