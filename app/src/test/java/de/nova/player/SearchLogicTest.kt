package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.SearchLogic
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchLogicTest {

    private fun card(title: String, url: String, kind: Kind) = Card(
        title = title,
        url = url,
        source = SourceId.ANIWORLD,
        kind = kind
    )

    @Test
    fun mergeKeepsOrderAndDropsDoubles() {
        val movies = listOf(card("A", "m1", Kind.MOVIE), card("B", "m2", Kind.MOVIE))
        val series = listOf(card("C", "s1", Kind.SERIES), card("B neu", "m2", Kind.SERIES))
        val anime = listOf(card("D", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, series, anime))
        assertEquals(listOf("m1", "m2", "s1", "a1"), merged.map { it.url })
        assertEquals("A", merged.first().title)
    }

    @Test
    fun mergeSkipsEmptyLinks() {
        val merged = SearchLogic.merge(
            listOf(listOf(card("A", "", Kind.MOVIE), card("B", "m2", Kind.MOVIE)))
        )
        assertEquals(listOf("m2"), merged.map { it.url })
    }

    @Test
    fun animeWinsOverSeriesWithSameTitle() {
        val movies = listOf(card("One Piece Film", "m1", Kind.MOVIE))
        val series = listOf(card("Naruto", "s1", Kind.SERIES))
        val anime = listOf(card("naruto", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, series, anime))
        assertEquals(listOf("m1", "a1"), merged.map { it.url })
        assertEquals(Kind.ANIME, merged[1].kind)
    }

    @Test
    fun animeTitleMatchIgnoresCaseAndPunctuation() {
        val series = listOf(card("One-Piece!", "s1", Kind.SERIES))
        val anime = listOf(card("one piece", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(series, anime))
        assertEquals(listOf("a1"), merged.map { it.url })
    }

    @Test
    fun filmAndAnimeWithSameTitleBothStay() {
        val movies = listOf(card("Attack on Titan", "m1", Kind.MOVIE))
        val anime = listOf(card("Attack on Titan", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, anime))
        assertEquals(listOf("m1", "a1"), merged.map { it.url })
    }

    @Test
    fun filmAndSeriesWithSameTitleBothStay() {
        val movies = listOf(card("Dune", "m1", Kind.MOVIE))
        val series = listOf(card("dune", "s1", Kind.SERIES))
        val merged = SearchLogic.merge(listOf(movies, series))
        assertEquals(listOf("m1", "s1"), merged.map { it.url })
    }

    @Test
    fun filmStaysWhenAnimeReplacesSeries() {
        val movies = listOf(card("Attack on Titan", "m1", Kind.MOVIE))
        val series = listOf(card("Attack on Titan", "s1", Kind.SERIES))
        val anime = listOf(card("attack on titan!", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, series, anime))
        assertEquals(listOf("m1", "a1"), merged.map { it.url })
    }

    @Test
    fun sameTitleInOneKindStaysOnce() {
        val anime = listOf(card("Naruto", "a1", Kind.ANIME), card("naruto", "a2", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(anime))
        assertEquals(listOf("a1"), merged.map { it.url })
    }

    @Test
    fun titleKeyKeepsLettersAndDigits() {
        assertEquals("onepiece", SearchLogic.titleKey("One Piece"))
        assertEquals("zimmer1303", SearchLogic.titleKey("Zimmer 1303"))
        assertEquals("", SearchLogic.titleKey(" - "))
    }

    @Test
    fun relevancePutsExactAndPrefixFirst() {
        val cards = listOf(
            card("Der Naruto Film", "1", Kind.MOVIE),
            card("Naruto", "2", Kind.ANIME),
            card("Naruto Shippuden", "3", Kind.ANIME),
            card("Boruto", "4", Kind.ANIME)
        )
        val sorted = SearchLogic.relevance(cards, "naruto")
        assertEquals(listOf("2", "3", "1"), sorted.map { it.url })
    }

    @Test
    fun relevanceDropsOtherTitlesWhenOneMatches() {
        val cards = listOf(
            card("One Piece", "1", Kind.ANIME),
            card("One Punch Man", "2", Kind.ANIME)
        )
        assertEquals(listOf("1"), SearchLogic.relevance(cards, "one piece").map { it.url })
        // No title matches the request: the source list stays as it is.
        assertEquals(listOf("1", "2"), SearchLogic.relevance(cards, "xyz").map { it.url })
        // An empty request changes nothing.
        assertEquals(listOf("1", "2"), SearchLogic.relevance(cards, "  ").map { it.url })
    }

    @Test
    fun emptyTitlesAreNotMergedByTitle() {
        val movies = listOf(card("", "m1", Kind.MOVIE), card("...", "m2", Kind.MOVIE))
        val merged = SearchLogic.merge(listOf(movies))
        assertEquals(listOf("m1", "m2"), merged.map { it.url })
    }
}
