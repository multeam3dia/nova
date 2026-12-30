package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.SearchSuggestLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestLogicTest {

    private fun card(title: String, url: String = "https://example.test/$title") =
        Card(title, url, null, SourceId.SERIENSTREAM, Kind.SERIES)

    @Test
    fun suggestionsNeedAtLeastTwoCharacters() {
        assertFalse(SearchSuggestLogic.enabled(""))
        assertFalse(SearchSuggestLogic.enabled(" a "))
        assertTrue(SearchSuggestLogic.enabled("ab"))
        assertTrue(SearchSuggestLogic.enabled("  dark "))
    }

    @Test
    fun suggestionsHideWhileResultsForTheTextShow() {
        assertFalse(SearchSuggestLogic.show("Dark", "dark"))
        assertFalse(SearchSuggestLogic.show(" Dark ", "Dark"))
        assertTrue(SearchSuggestLogic.show("Dark", "da"))
        assertTrue(SearchSuggestLogic.show("Dark", null))
        assertFalse(SearchSuggestLogic.show("a", null))
    }

    @Test
    fun titlesPutClosestMatchesFirstAndDropOthers() {
        val cards = listOf(
            card("The Dark Knight"),
            card("Dark"),
            card("Dark Matter"),
            card("Aladin"),
            card("DARK"),
            card("Darkwing Duck")
        )
        val titles = SearchSuggestLogic.titles(cards, "dark").map { it.title }
        assertEquals(
            listOf("Dark", "Dark Matter", "Darkwing Duck", "The Dark Knight"),
            titles
        )
        assertEquals(2, SearchSuggestLogic.titles(cards, "dark", limit = 2).size)
    }

    @Test
    fun titlesIgnoreOtherTitlesAndEmptyQuery() {
        val cards = listOf(card("Dark"), card("Aladin"))
        assertEquals(listOf("Dark"), SearchSuggestLogic.titles(cards, "dark").map { it.title })
        assertTrue(SearchSuggestLogic.titles(cards, "   ").isEmpty())
        assertTrue(SearchSuggestLogic.titles(emptyList(), "dark").isEmpty())
    }
}
