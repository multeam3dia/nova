package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.TitleInfoLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleInfoLogicTest {

    private fun card(title: String = "Listentitel", poster: String? = null) = Card(
        title = title,
        url = "title",
        poster = poster,
        source = SourceId.ANIWORLD,
        kind = Kind.ANIME
    )

    private fun details(
        title: String = "Voller Titel",
        year: String? = "2024",
        rating: String? = "8.1",
        extra: String? = "24 Folgen",
        genres: List<String> = listOf("Action", "Drama"),
        description: String? = "Beschreibung",
        actors: List<String> = listOf("Anna", "Bert", " Anna "),
        directors: List<String> = listOf("Clara"),
        poster: String? = "https://example.test/poster.jpg"
    ) = Details(
        title = title,
        url = "title",
        source = SourceId.ANIWORLD,
        kind = Kind.ANIME,
        poster = poster,
        description = description,
        year = year,
        genres = genres,
        rating = rating,
        extra = extra,
        directors = directors,
        actors = actors
    )

    @Test
    fun titlePrefersDetailsAndFallsBackToListTitle() {
        assertEquals("Voller Titel", TitleInfoLogic.title(card(), details()))
        assertEquals("Listentitel", TitleInfoLogic.title(card(), null))
        assertEquals("Listentitel", TitleInfoLogic.title(card(), details(title = "  ")))
    }

    @Test
    fun metaSkipsBlankParts() {
        assertEquals("2024 · 8.1 · 24 Folgen", TitleInfoLogic.meta(details()))
        assertEquals("2024", TitleInfoLogic.meta(details(rating = " ", extra = "")))
        assertEquals("", TitleInfoLogic.meta(null))
    }

    @Test
    fun metaHidesRatingAndFskWhenTheLineShowsThem() {
        assertEquals("2024 · 24 Folgen", TitleInfoLogic.meta(details(), hasRatingLine = true))
        assertEquals(
            "2024 · 24 Folgen",
            TitleInfoLogic.meta(details(rating = "FSK 12"), hasRatingLine = true)
        )
        assertEquals(
            "2024 · FSK 12 · 24 Folgen",
            TitleInfoLogic.meta(details(rating = "FSK 12"), hasRatingLine = false)
        )
    }

    @Test
    fun castAndDirectorsAreCleanOneLineLists() {
        assertEquals("Action, Drama", TitleInfoLogic.genres(details()))
        assertEquals("Anna, Bert", TitleInfoLogic.cast(details()))
        assertEquals("Clara", TitleInfoLogic.directors(details()))
        assertEquals("", TitleInfoLogic.cast(details(actors = listOf(" ", ""))))
        assertEquals("", TitleInfoLogic.directors(null))
    }

    @Test
    fun posterFallsBackToListCover() {
        assertEquals(
            "https://example.test/poster.jpg",
            TitleInfoLogic.poster(card(poster = "https://example.test/list.jpg"), details())
        )
        assertEquals(
            "https://example.test/list.jpg",
            TitleInfoLogic.poster(card(poster = "https://example.test/list.jpg"), details(poster = " "))
        )
        assertNull(TitleInfoLogic.poster(card(), details(poster = null)))
    }

    @Test
    fun timingsFitTheLongPressHandlingInMainActivity() {
        // A held select key must not count as a normal click on release.
        assertTrue(TitleInfoLogic.TV_HOLD_MS >= 700L)
        assertTrue(TitleInfoLogic.FOCUS_DELAY_MS in 2_000L..8_000L)
    }
}
