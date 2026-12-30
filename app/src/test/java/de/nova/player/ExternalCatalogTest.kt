package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalCatalog
import de.nova.player.metadata.ExternalTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalCatalogTest {
    private fun card(title: String, source: SourceId = SourceId.FILMO, note: String? = null) =
        Card(title, "https://example.test/${source.name}/${title.lowercase().replace(' ', '-')}", null, source, Kind.MOVIE, note)

    @Test fun bestUsesAliasesAndRejectsWrongYear() {
        val wrong = card("Dune", note = "1984")
        val right = card("Dune", note = "2021")
        val candidate = ExternalTitle("Dune", 2021, listOf("Dune: Part One"))
        assertEquals(right, ExternalCatalog.best(listOf(wrong, right), candidate))
        assertEquals(right, ExternalCatalog.best(listOf(right), ExternalTitle("Dune: Part One", 2021)))
        assertNull(ExternalCatalog.best(listOf(wrong), candidate))
    }

    @Test fun bestDoesNotMatchShortTitleInsideLongTitle() {
        val cards = listOf(card("Superman"), card("Up"), card("Die Reise ins Ich"))
        assertEquals(cards[1], ExternalCatalog.best(cards, ExternalTitle("Up")))
        assertNull(ExternalCatalog.best(cards, ExternalTitle("Reise")))
        assertEquals(cards[2], ExternalCatalog.best(cards, ExternalTitle("Die Reise ins Ich")))
    }

    @Test fun verifySkipsUnplayableAndUsesExtraFilmSourceOnlyOnMiss() = runBlocking {
        val seen = mutableListOf<Pair<SourceId, String>>()
        val candidates = listOf(ExternalTitle("Heat"), ExternalTitle("Nur Film 2"), ExternalTitle("Nicht da"))
        val found = ExternalCatalog.verify(
            kind = Kind.MOVIE,
            candidates = candidates,
            extraMovieSource = true,
            search = { id, query ->
                seen += id to query
                when {
                    id == SourceId.FILMO && query == "Heat" -> listOf(card("Heat", SourceId.FILMO))
                    id == SourceId.HD_FILME && query == "Nur Film 2" -> listOf(card("Nur Film 2", SourceId.HD_FILME))
                    id == SourceId.FILMO && query == "Nur Film 2" -> listOf(card("Anderer Titel", SourceId.FILMO))
                    else -> emptyList()
                }
            }
        )
        assertEquals(listOf("Heat", "Nur Film 2"), found.map { it.title })
        assertEquals(SourceId.HD_FILME, found[1].source)
        assertEquals(2, seen.count { it.first == SourceId.HD_FILME })
        // "Heat" wird auf der zweiten Quelle nicht mehr gesucht.
        assertTrue(seen.none { it.first == SourceId.HD_FILME && it.second == "Heat" })
    }

    @Test fun verifyAnimeSearchesOnlyAnimeSource() = runBlocking {
        val seen = mutableListOf<SourceId>()
        val found = ExternalCatalog.verify(
            kind = Kind.ANIME,
            candidates = listOf(ExternalTitle("Attack on Titan")),
            extraMovieSource = true,
            search = { id, _ ->
                seen += id
                listOf(Card("Attack on Titan", "https://example.test/a", null, SourceId.ANIWORLD, Kind.ANIME))
            }
        )
        assertEquals(listOf(SourceId.ANIWORLD), seen)
        assertEquals(1, found.size)
    }

    @Test fun verifyStopsAtLimitAndMaxChecks() = runBlocking {
        val searches = mutableListOf<String>()
        val candidates = (1..20).map { ExternalTitle("Titel $it") }
        val found = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = candidates,
            extraMovieSource = false,
            limit = 10,
            maxChecks = 16,
            search = { _, query ->
                searches += query
                listOf(Card(query, "https://example.test/$query", null, SourceId.SERIENSTREAM, Kind.SERIES))
            }
        )
        assertEquals(10, found.size)
        assertTrue(searches.size <= 12) // 4er-Wellen: nach 12 Suchen sind 10 Treffer erreicht
        val limited = mutableListOf<String>()
        val few = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = candidates,
            extraMovieSource = false,
            maxChecks = 2,
            search = { _, query -> limited += query; emptyList() }
        )
        assertEquals(2, limited.size)
        assertTrue(few.isEmpty())
    }

    @Test fun verifyHangingSearchTimesOutForThatCandidateOnly() = runBlocking {
        val found = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = listOf(ExternalTitle("Langsam"), ExternalTitle("Schnell")),
            extraMovieSource = false,
            searchTimeoutMs = 60,
            totalTimeoutMs = 2_000,
            search = { _, query ->
                if (query == "Langsam") delay(500)
                listOf(Card(query, "https://example.test/$query", null, SourceId.SERIENSTREAM, Kind.SERIES))
            }
        )
        assertEquals(listOf("Schnell"), found.map { it.title })
    }

    @Test fun verifyStopsAtTotalBudget() = runBlocking {
        var calls = 0
        val found = ExternalCatalog.verify(
            kind = Kind.SERIES,
            candidates = (1..12).map { ExternalTitle("T $it") },
            extraMovieSource = false,
            searchTimeoutMs = 50,
            totalTimeoutMs = 50,
            search = { _, _ ->
                calls += 1
                delay(200)
                emptyList()
            }
        )
        assertTrue(found.isEmpty())
        assertEquals(4, calls)
    }

    @Test fun verifyCancellationIsRethrown() = runBlocking {
        try {
            ExternalCatalog.verify(
                kind = Kind.SERIES,
                candidates = listOf(ExternalTitle("Dark")),
                extraMovieSource = false,
                search = { _, _ -> throw CancellationException("stop") }
            )
            throw AssertionError("Abbruch erwartet")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
    }
}
