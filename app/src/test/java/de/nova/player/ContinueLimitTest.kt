package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.data.ContinueLimit
import de.nova.player.data.LibraryLogic
import de.nova.player.data.ProgressEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueLimitTest {

    private fun progress(
        key: String,
        show: String = key,
        kind: String = Kind.SERIES.name,
        updatedAt: Long = 0
    ) = ProgressEntry(
        key = key,
        title = key,
        showTitle = show,
        url = key,
        source = "SERIENSTREAM",
        kind = kind,
        poster = "https://example.test/$key.jpg",
        positionMs = 60_000,
        durationMs = 1_440_000,
        updatedAt = updatedAt
    )

    @Test
    fun defaultsAreFiftyAndTwentyFive() {
        assertEquals(50, ContinueLimit.DEFAULT_LIST)
        assertEquals(25, ContinueLimit.DEFAULT_POPULAR)
        assertTrue(ContinueLimit.DEFAULT_LIST in ContinueLimit.choices)
        assertTrue(ContinueLimit.DEFAULT_POPULAR in ContinueLimit.choices)
    }

    @Test
    fun invalidStoredValueFallsBackToDefault() {
        assertEquals(50, ContinueLimit.parse(null, ContinueLimit.DEFAULT_LIST))
        assertEquals(25, ContinueLimit.parse(999, ContinueLimit.DEFAULT_POPULAR))
        assertEquals(40, ContinueLimit.parse(40, ContinueLimit.DEFAULT_LIST))
    }

    @Test
    fun overflowKeepsNewestTitlesAndReturnsTheRest() {
        val map = (1..5).associate { n ->
            "e$n" to progress("e$n", updatedAt = n.toLong())
        }
        val overflow = LibraryLogic.continueOverflow(map, limit = 3)
        assertEquals(listOf("e2", "e1"), overflow.map { it.key })
        assertTrue(LibraryLogic.continueOverflow(map, limit = 5).isEmpty())
        assertTrue(LibraryLogic.continueOverflow(map, limit = 0).isEmpty())
    }

    @Test
    fun overflowBecomesWatchlistEntryWithTitleUrl() {
        val entry = progress("episode-1", show = "Dark")
        val watch = LibraryLogic.watchEntryFromContinue(
            entry,
            titleUrl = "https://serienstream.to/serie/stream/dark",
            now = 42L
        )
        assertEquals("https://serienstream.to/serie/stream/dark", watch.url)
        assertEquals("Dark", watch.title)
        assertEquals(entry.poster, watch.poster)
        assertEquals(entry.source, watch.source)
        assertEquals(entry.kind, watch.kind)
        assertEquals(42L, watch.addedAt)
    }

    @Test
    fun conversionHidesAllEpisodesAndSkipsTitlesAlreadyInWatchlist() {
        val map = mapOf(
            "old1" to progress("old1", show = "Old", updatedAt = 1),
            "old2" to progress("old2", show = "Old", updatedAt = 2),
            "known" to progress("known", show = "Known", updatedAt = 3),
            "new" to progress("new", show = "New", updatedAt = 9)
        )
        val plan = LibraryLogic.convertContinueOverflow(
            progress = map,
            limit = 1,
            inWatchlist = setOf("https://s/known"),
            titleUrlOf = { entry -> "https://s/" + entry.showTitle.lowercase() },
            now = 7L
        )
        assertEquals(setOf("old1", "old2", "known"), plan.hideKeys)
        assertEquals(listOf("https://s/old"), plan.add.map { it.url })
        assertEquals("Old", plan.add.single().title)
        assertEquals(7L, plan.add.single().addedAt)
    }

    @Test
    fun conversionKeepsHiddenKeysOutOfTheUpdate() {
        val map = mapOf(
            "old" to progress("old", updatedAt = 1).copy(hidden = true),
            "old2" to progress("old2", updatedAt = 2),
            "new" to progress("new", updatedAt = 3)
        )
        val plan = LibraryLogic.convertContinueOverflow(
            progress = map,
            limit = 1,
            inWatchlist = emptySet(),
            titleUrlOf = { entry -> "https://s/" + entry.key },
            now = 1L
        )
        assertEquals(setOf("old2"), plan.hideKeys)
    }

    @Test
    fun overflowIgnoresHiddenAndManualEntries() {
        val hidden = progress("hidden", updatedAt = 10).copy(hidden = true)
        val manual = progress("manual", updatedAt = 9).copy(positionMs = 1, durationMs = 1)
        val open = progress("open", updatedAt = 8)
        val overflow = LibraryLogic.continueOverflow(
            mapOf("hidden" to hidden, "manual" to manual, "open" to open),
            limit = 1
        )
        assertTrue(overflow.isEmpty())
    }
}
