package de.nova.player

import de.nova.player.core.Season
import de.nova.player.data.SeasonOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class SeasonOrderTest {

    @Test
    fun numberedFirstThenNamedThenSpecials() {
        val seasons = listOf(
            Season("Filme", "https://example.test/anime/x/filme", null),
            Season("Staffel 10", "https://example.test/anime/x/staffel-10", 10),
            Season("Specials", "https://example.test/anime/x/specials", null),
            Season("Staffel 2", "https://example.test/anime/x/staffel-2", 2),
            Season("Arc 1", "https://example.test/anime/x/arc-1", null),
            Season("Staffel 1", "https://example.test/anime/x/staffel-1", 1)
        )
        assertEquals(
            listOf("Staffel 1", "Staffel 2", "Staffel 10", "Arc 1", "Filme", "Specials"),
            SeasonOrder.sort(seasons).map { it.label }
        )
    }

    @Test
    fun readsNumberFromLabelWhenMissing() {
        val seasons = listOf(
            Season("Staffel 2", "u2", null),
            Season("Staffel 1", "u1", null),
            Season("Teil 3", "u3", null),
            Season("Teil 1", "u1b", null)
        )
        assertEquals(
            listOf("Staffel 1", "Staffel 2", "Teil 1", "Teil 3"),
            SeasonOrder.sort(seasons).map { it.label }
        )
    }

    @Test
    fun specialIsDetectedByUrlAndNumber() {
        val seasons = listOf(
            Season("Bonus", "https://example.test/anime/x/filme", null),
            Season("Staffel 1", "https://example.test/anime/x/staffel-1", 1),
            Season("Extra", "https://example.test/anime/x/staffel-0", 0)
        )
        assertEquals(
            listOf("Staffel 1", "Bonus", "Extra"),
            SeasonOrder.sort(seasons).map { it.label }
        )
    }
}
