package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.ui.SearchSessionLogic
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSessionLogicTest {

    @Test
    fun tappingTheActiveCategoryIsNoChange() {
        assertFalse(SearchSessionLogic.changesCategory(Kind.SERIES, Kind.SERIES))
        assertTrue(SearchSessionLogic.changesCategory(Kind.SERIES, Kind.ANIME))
        assertTrue(SearchSessionLogic.changesCategory(Kind.MOVIE, Kind.SERIES))
    }

    @Test
    fun resultsBelongToTheTextAndScope() {
        assertTrue(SearchSessionLogic.showsResults(2, "Naruto", 2, "Naruto"))
        assertTrue(SearchSessionLogic.showsResults(2, "Naruto", 2, "  Naruto  "))
        assertFalse(SearchSessionLogic.showsResults(2, "Naruto", 2, "One Piece"))
        assertFalse(SearchSessionLogic.showsResults(2, "Naruto", 2, ""))
        assertFalse(SearchSessionLogic.showsResults(2, "Naruto", 1, "Naruto"))
        assertFalse(SearchSessionLogic.showsResults(null, null, 2, "Naruto"))
    }

    @Test
    fun otherTextOrAnotherScopeNeedsASearch() {
        assertFalse(SearchSessionLogic.needsSearch(2, "Naruto", 2, "Naruto"))
        assertTrue(SearchSessionLogic.needsSearch(2, "Naruto", 2, "One Piece"))
        assertTrue(SearchSessionLogic.needsSearch(2, "Naruto", 0, "Naruto"))
        assertTrue(SearchSessionLogic.needsSearch(null, null, 2, "Naruto"))
        // An empty field needs no search and shows no results.
        assertFalse(SearchSessionLogic.needsSearch(2, "Naruto", 2, "  "))
    }
}
