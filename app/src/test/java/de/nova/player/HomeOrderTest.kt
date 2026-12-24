package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.HomeOrder
import de.nova.player.ui.AlphabetFeed
import de.nova.player.ui.GenreFeed
import de.nova.player.ui.HomeFeedState
import de.nova.player.ui.PopularFeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeOrderTest {

    private fun card(url: String) = Card(
        title = url,
        url = url,
        source = SourceId.ANIWORLD,
        kind = Kind.ANIME
    )

    @Test
    fun defaultOrderAndLabels() {
        assertEquals(listOf("MOVIE", "SERIES", "ANIME"), HomeOrder.kindNames)
        assertEquals(listOf("POPULAR", "ALPHABET", "GENRE", "SEARCH"), HomeOrder.sectionKeys)
        assertEquals("Filme", HomeOrder.kindLabel("MOVIE"))
        assertEquals("A–Z", HomeOrder.sectionLabel("ALPHABET"))
    }

    @Test
    fun decodeKeepsStoredOrderAndDropsUnknownKeys() {
        assertEquals(
            listOf("ANIME", "MOVIE", "SERIES"),
            HomeOrder.decode("ANIME, FALSCH, MOVIE, ANIME", HomeOrder.kindNames)
        )
        assertEquals(
            HomeOrder.sectionKeys,
            HomeOrder.decode(null, HomeOrder.sectionKeys)
        )
        assertEquals(
            listOf("SEARCH", "POPULAR", "ALPHABET", "GENRE"),
            HomeOrder.decode("SEARCH", HomeOrder.sectionKeys)
        )
    }

    @Test
    fun orderedKindsFollowsStoredOrderAndKeepsMissingOnes() {
        assertEquals(
            listOf(Kind.ANIME, Kind.SERIES, Kind.MOVIE),
            HomeOrder.orderedKinds(listOf("ANIME", "SERIES", "MOVIE"))
        )
        assertEquals(
            listOf(Kind.SERIES, Kind.MOVIE, Kind.ANIME),
            HomeOrder.orderedKinds(listOf("FALSCH", "SERIES"))
        )
    }

    @Test
    fun moveSwapsNeighboursAndIgnoresEdges() {
        val start = listOf("MOVIE", "SERIES", "ANIME")
        assertEquals(listOf("SERIES", "MOVIE", "ANIME"), HomeOrder.move(start, 0, 1))
        assertEquals(listOf("MOVIE", "ANIME", "SERIES"), HomeOrder.move(start, 1, 1))
        assertEquals(start, HomeOrder.move(start, 0, -1))
        assertEquals(start, HomeOrder.move(start, 2, 1))
        assertEquals(start, HomeOrder.move(start, 5, 1))
    }

    @Test
    fun feedKeepsPagesPerGroupLetterAndGenre() {
        val feed = HomeFeedState()
        val a1 = card("a1")
        val b1 = card("b1")
        feed.putPopular("A", PopularFeed(listOf(a1), 2, false))
        feed.putPopular("B", PopularFeed(listOf(b1), 1, true))
        feed.putAlphabet("A", AlphabetFeed(listOf(a1), 3, false))
        feed.putAlphabet("B", AlphabetFeed(listOf(b1), 1, true))
        feed.putGenre("action", GenreFeed(listOf(a1), 2, false))
        feed.putGenre("drama", GenreFeed(listOf(b1), 1, true))

        // Switching back to an old choice still finds its pages.
        assertEquals(listOf(a1), feed.popular("A").extra)
        assertEquals(2, feed.popular("A").page)
        assertFalse(feed.popular("A").done)
        assertTrue(feed.popular("B").done)
        assertEquals(listOf(a1), feed.alphabet("A").items)
        assertEquals(3, feed.alphabet("A").page)
        assertEquals(listOf(a1), feed.genre("action").extra)
        assertEquals(2, feed.genre("action").page)

        // A section or category change closes every entry.
        feed.clear()
        assertTrue(feed.popular("A").extra.isEmpty())
        assertEquals(0, feed.popular("A").page)
        assertTrue(feed.alphabet("A").items.isEmpty())
        assertEquals(1, feed.alphabet("A").page)
        assertTrue(feed.genre("action").extra.isEmpty())
        assertEquals(1, feed.genre("action").page)
    }
}
