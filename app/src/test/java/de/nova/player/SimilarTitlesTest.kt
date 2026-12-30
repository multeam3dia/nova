package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Genre
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.SimilarTitles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarTitlesTest {

    private fun card(title: String, url: String = "https://example.test/$title") =
        Card(title, url, null, SourceId.FILMO, Kind.MOVIE)

    @Test
    fun matchingSlugsFindsNamedAndCombinedGenres() {
        val genres = listOf(
            Genre("Action", "action"),
            Genre("Abenteuer", "abenteuer"),
            Genre("Drama", "drama")
        )
        assertEquals(
            listOf("action", "abenteuer"),
            SimilarTitles.matchingSlugs(genres, listOf("Action", "Abenteuer"))
        )
        assertEquals(
            listOf("action", "abenteuer"),
            SimilarTitles.matchingSlugs(genres, listOf("Action & Abenteuer"))
        )
        assertEquals(listOf("action"), SimilarTitles.matchingSlugs(genres, listOf("Action"), max = 1))
        assertTrue(SimilarTitles.matchingSlugs(genres, listOf("Science-Fiction")).isEmpty())
        assertTrue(SimilarTitles.matchingSlugs(genres, listOf("Ab")).isEmpty())
    }

    @Test
    fun pickTakesTitlesInTurnsAndSkipsOwnTitle() {
        val first = listOf(card("A"), card("B"), card("C"))
        val second = listOf(card("D"), card("A", "https://example.test/other-a"), card("E"))
        val picked = SimilarTitles.pick(
            listOf(first, second),
            ownUrl = "https://example.test/A/",
            ownTitle = "A",
            limit = 4
        )
        // B and D come first, then C and E, so no genre fills the whole row.
        assertEquals(listOf("B", "D", "C", "E"), picked.map { it.title })
    }

    @Test
    fun pickKeepsEachTitleOnceAndRespectsLimit() {
        val first = listOf(card("B"), card("A"), card("C"))
        val second = listOf(card("B"), card("D"))
        val picked = SimilarTitles.pick(
            listOf(first, second),
            ownUrl = "https://example.test/own",
            ownTitle = "Own",
            limit = 2
        )
        assertEquals(listOf("B", "D"), picked.map { it.title })
    }
}
