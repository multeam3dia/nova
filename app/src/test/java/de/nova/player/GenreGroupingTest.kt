package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Genre
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.ui.GenreGrouping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenreGroupingTest {

    private fun card(url: String) = Card(
        title = url,
        url = url,
        source = SourceId.ANIWORLD,
        kind = Kind.ANIME
    )

    @Test
    fun smallGenresBecomeSonstige() {
        val genres = listOf(
            Genre("Action", "action"),
            Genre("Drama", "drama"),
            Genre("Horror", "horror"),
            Genre("Comedy", "comedy")
        )
        val counts = mapOf("action" to 25, "drama" to 10, "horror" to 9, "comedy" to 3)
        assertEquals(listOf("horror", "comedy"), GenreGrouping.smallSlugs(genres, counts))
        assertEquals(
            listOf("Action", "Drama", "Sonstige"),
            GenreGrouping.uiGenres(genres, counts).map { it.name }
        )
        assertEquals(
            listOf("horror", "comedy"),
            GenreGrouping.otherSlugs(genres, counts)
        )
    }

    @Test
    fun tenTitlesStayNormalAndUnknownCountsStayNormal() {
        val genres = listOf(Genre("Drama", "drama"), Genre("Action", "action"))
        val counts = mapOf("drama" to 10, "action" to null)
        assertEquals(genres, GenreGrouping.uiGenres(genres, counts))
        assertTrue(GenreGrouping.otherSlugs(genres, counts).isEmpty())
    }

    @Test
    fun combinedCardsRemoveDuplicates() {
        val cards = mapOf(
            "horror" to listOf(card("a"), card("b")),
            "comedy" to listOf(card("b"), card("c"))
        )
        assertEquals(
            listOf("a", "b", "c"),
            GenreGrouping.combinedCards(listOf("horror", "comedy"), cards).map { it.url }
        )
    }

    @Test
    fun existingSonstigeIsMerged() {
        val genres = listOf(
            Genre("Action", "action"),
            Genre("Sonstige", "sonstige"),
            Genre("Horror", "horror")
        )
        val counts = mapOf("action" to 20, "sonstige" to 15, "horror" to 4)
        assertEquals(
            listOf("Action", "Sonstige"),
            GenreGrouping.uiGenres(genres, counts).map { it.name }
        )
        assertEquals(
            listOf("horror", "sonstige"),
            GenreGrouping.otherSlugs(genres, counts)
        )
    }
}
