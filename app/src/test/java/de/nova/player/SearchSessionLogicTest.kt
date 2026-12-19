package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.SourceId
import de.nova.player.ui.SearchSessionLogic
import org.junit.Assert.assertEquals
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

    @Test
    fun personLabelShowsRoleAndKindOnlyWhenWanted() {
        val person = PersonHit(
            name = "Darko Peric",
            url = "https://serienstream.to/schauspieler/darko-peric",
            role = "Schauspieler",
            source = SourceId.SERIENSTREAM,
            kind = Kind.SERIES
        )
        assertEquals("Darko Peric · Schauspieler", SearchSessionLogic.personLabel(person, false))
        assertEquals("Darko Peric · Schauspieler · Serie", SearchSessionLogic.personLabel(person, true))
        val film = person.copy(name = "Heath Ledger", role = null, kind = Kind.MOVIE)
        assertEquals("Heath Ledger · Film", SearchSessionLogic.personLabel(film, true))
        assertEquals("Heath Ledger", SearchSessionLogic.personLabel(film, false))
    }

    @Test
    fun firstPersonTakesFocusOnlyWithoutTitlesOnTv() {
        assertTrue(SearchSessionLogic.showsPersonFocus(isTv = true, cards = 0, people = 2))
        assertFalse(SearchSessionLogic.showsPersonFocus(isTv = true, cards = 1, people = 2))
        assertFalse(SearchSessionLogic.showsPersonFocus(isTv = false, cards = 0, people = 2))
        assertFalse(SearchSessionLogic.showsPersonFocus(isTv = true, cards = 0, people = 0))
    }
}
