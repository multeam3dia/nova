package de.nova.player

import de.nova.player.metadata.AgeRatings
import de.nova.player.metadata.RatingValue
import de.nova.player.metadata.RatingsLogic
import de.nova.player.metadata.TitleRatings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgeRatingsTest {

    @Test
    fun sourceAgeReadsOnlyFskText() {
        assertEquals("FSK 12", AgeRatings.fromSource("FSK 12"))
        assertEquals("FSK 0", AgeRatings.fromSource("FSK 0"))
        assertNull(AgeRatings.fromSource("FSK NA"))
        assertNull(AgeRatings.fromSource("7.5"))
        assertNull(AgeRatings.fromSource(null))
    }

    @Test
    fun normalizeMakesOneForm() {
        assertEquals("FSK 12", AgeRatings.normalize("12"))
        assertEquals("FSK 12", AgeRatings.normalize("FSK 12"))
        assertEquals("FSK 6", AgeRatings.normalize("ab 6"))
        assertEquals("FSK 12", AgeRatings.normalize("PG-13"))
        assertEquals("FSK 16", AgeRatings.normalize("15"))
        assertEquals("FSK 16", AgeRatings.normalize("ab 15"))
        assertNull(AgeRatings.normalize("NR"))
        assertNull(AgeRatings.normalize("Not Rated"))
        assertNull(AgeRatings.normalize("Unrated"))
        assertNull(AgeRatings.normalize("Approved"))
        assertNull(AgeRatings.normalize("Passed"))
        assertNull(AgeRatings.normalize("7.5"))
        assertNull(AgeRatings.normalize(null))
    }

    @Test
    fun usLabelsBecomeNearestFskLevel() {
        assertEquals("FSK 0", AgeRatings.normalize("G"))
        assertEquals("FSK 0", AgeRatings.normalize("U"))
        assertEquals("FSK 0", AgeRatings.normalize("TV-G"))
        assertEquals("FSK 0", AgeRatings.normalize("TV-Y7-FV"))
        assertEquals("FSK 0", AgeRatings.normalize("TV-Y"))
        assertEquals("FSK 0", AgeRatings.normalize("TV-Y7"))
        assertEquals("FSK 6", AgeRatings.normalize("PG"))
        assertEquals("FSK 6", AgeRatings.normalize("TV-PG"))
        assertEquals("FSK 12", AgeRatings.normalize("PG-13"))
        assertEquals("FSK 12", AgeRatings.normalize("TV-14"))
        assertEquals("FSK 16", AgeRatings.normalize("R"))
        assertEquals("FSK 16", AgeRatings.normalize("TV-MA"))
        assertEquals("FSK 18", AgeRatings.normalize("NC-17"))
        assertEquals("FSK 18", AgeRatings.normalize("X"))
        assertEquals("FSK 16", AgeRatings.normalize("tv-ma"))
        assertEquals("FSK 12", AgeRatings.normalize("TV 14"))
        assertEquals("FSK 12", AgeRatings.normalize("12A"))
        assertEquals("FSK 18", AgeRatings.normalize("R18"))
    }

    @Test
    fun storedUsLabelShowsAsFskLevel() {
        val stored = TitleRatings(key = "k", imdbAge = "TV-MA")
        assertEquals("FSK 16", AgeRatings.display(stored, metadataEnabled = true))
        assertEquals("FSK 16", AgeRatings.coverBadge(stored, metadataEnabled = true))
        assertEquals("FSK 16", AgeRatings.detailLine(stored, metadataEnabled = true))
        assertNull(AgeRatings.display(stored, metadataEnabled = false))
    }

    @Test
    fun sourceAgeWinsAndExternalFillsOnlyWithMetadata() {
        val both = TitleRatings(
            key = "k",
            sourceAge = "FSK 12",
            imdbAge = "FSK 16",
            tmdbAge = "FSK 18"
        )
        assertEquals("FSK 12", AgeRatings.display(both, metadataEnabled = true))
        assertEquals("FSK 12", AgeRatings.display(both, metadataEnabled = false))
        val external = TitleRatings(key = "k", imdbAge = "FSK 16", tmdbAge = "FSK 18")
        assertEquals("FSK 16", AgeRatings.display(external, metadataEnabled = true))
        assertNull(AgeRatings.display(external, metadataEnabled = false))
        val tmdbOnly = TitleRatings(key = "k", tmdbAge = "FSK 18")
        assertEquals("FSK 18", AgeRatings.display(tmdbOnly, metadataEnabled = true))
        assertNull(AgeRatings.display(null, metadataEnabled = true))
        assertEquals("FSK 12", AgeRatings.detailLine(both, metadataEnabled = true))
        assertEquals("FSK 16", AgeRatings.coverBadge(external, metadataEnabled = true))
        assertTrue(AgeRatings.hasExternal(external))
        assertFalse(AgeRatings.hasExternal(TitleRatings(key = "k", sourceAge = "FSK 12")))
    }

    @Test
    fun withSourceFillsAgeAndKeepsNumericRating() {
        val stored = TitleRatings(key = "k", imdb = RatingValue(8.7))
        val merged = RatingsLogic.withSource(stored, "k", "FSK 12")
        assertEquals("FSK 12", merged?.sourceAge)
        assertNull(merged?.source)
        assertEquals(8.7, merged?.imdb?.value ?: 0.0, 0.0001)
        val fresh = RatingsLogic.withSource(null, "k", "FSK 16")
        assertEquals("FSK 16", fresh?.sourceAge)
        assertNull(fresh?.source)
    }

    @Test
    fun withSourceReadsSeparateAgeRating() {
        val stored = TitleRatings(key = "k", imdb = RatingValue(8.7))
        val merged = RatingsLogic.withSource(stored, "k", "8.1", "FSK 16")
        assertEquals(8.1, merged?.source ?: 0.0, 0.0001)
        assertEquals("FSK 16", merged?.sourceAge)
    }
}
