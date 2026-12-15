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
}
