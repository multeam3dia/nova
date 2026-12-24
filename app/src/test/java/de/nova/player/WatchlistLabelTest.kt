package de.nova.player

import de.nova.player.data.WatchlistLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchlistLabelTest {

    @Test
    fun merklisteIsTheDefault() {
        assertEquals(WatchlistLabel.MERKLISTE, WatchlistLabel.parse(null))
        assertEquals("Merkliste", WatchlistLabel.DEFAULT.label)
        assertEquals("Merken", WatchlistLabel.DEFAULT.button)
        assertEquals("In Merkliste", WatchlistLabel.DEFAULT.savedButton)
    }

    @Test
    fun favoritenCanBeChosen() {
        assertEquals(WatchlistLabel.FAVORITEN, WatchlistLabel.parse(" FAVORITEN "))
        assertEquals("Favoritenliste", WatchlistLabel.FAVORITEN.label)
        assertEquals("Favoriten", WatchlistLabel.FAVORITEN.button)
        assertEquals("In Favoriten", WatchlistLabel.FAVORITEN.savedButton)
    }

    @Test
    fun unknownValueFallsBackToMerklisteAndIsNotAcceptedInBackups() {
        assertEquals(WatchlistLabel.MERKLISTE, WatchlistLabel.parse("UNKNOWN"))
        assertNull(WatchlistLabel.valid("UNKNOWN"))
        assertEquals(WatchlistLabel.MERKLISTE, WatchlistLabel.valid("MERKLISTE"))
    }
}
