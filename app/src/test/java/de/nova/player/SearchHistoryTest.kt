package de.nova.player

import de.nova.player.data.SearchHistory
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryTest {

    @Test
    fun newestComesFirst() {
        val list = SearchHistory.add(listOf("One Piece"), "Naruto")
        assertEquals(listOf("Naruto", "One Piece"), list)
    }

    @Test
    fun sameTermMovesToTop() {
        val list = SearchHistory.add(listOf("Naruto", "One Piece"), "naruto")
        assertEquals(listOf("naruto", "One Piece"), list)
    }

    @Test
    fun keepsOnlyFive() {
        var list = emptyList<String>()
        (1..8).forEach { list = SearchHistory.add(list, "Suche $it") }
        assertEquals(SearchHistory.MAX, list.size)
        assertEquals("Suche 8", list.first())
        assertEquals("Suche 4", list.last())
    }

    @Test
    fun ignoresBlankInput() {
        val list = listOf("Naruto")
        assertEquals(list, SearchHistory.add(list, "   "))
        assertEquals(listOf("Naruto"), SearchHistory.add(list, "  Naruto  "))
    }

    @Test
    fun encodeAndDecodeRoundTrip() {
        val list = listOf("Attack on Titan", "Solo Leveling")
        assertEquals(list, SearchHistory.decode(SearchHistory.encode(list)))
        assertEquals(emptyList<String>(), SearchHistory.decode(null))
        assertEquals(emptyList<String>(), SearchHistory.decode("kein json"))
    }
}
