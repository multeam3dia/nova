package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.metadata.RatingValue
import de.nova.player.metadata.RatingsLogic
import de.nova.player.metadata.TitleRatings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RatingsLogicTest {

    @Test
    fun parseSourceAcceptsNumbersAndRejectsText() {
        assertEquals(7.5, RatingsLogic.parseSource("7.5") ?: 0.0, 0.0001)
        assertEquals(8.2, RatingsLogic.parseSource("8,2") ?: 0.0, 0.0001)
        assertEquals(7.5, RatingsLogic.parseSource("7.5/10") ?: 0.0, 0.0001)
        assertEquals(6.0, RatingsLogic.parseSource("6") ?: 0.0, 0.0001)
        assertNull(RatingsLogic.parseSource("FSK 12"))
        assertNull(RatingsLogic.parseSource("0"))
        assertNull(RatingsLogic.parseSource("11.5"))
        assertNull(RatingsLogic.parseSource(null))
    }

    @Test
    fun metadataOffUsesOnlyTheSourceRating() {
        val ratings = TitleRatings(
            key = "k",
            imdb = RatingValue(8.7, 2123456),
            tmdb = RatingValue(8.2, 20000),
            source = 7.5
        )
        assertEquals("★ 7,5", RatingsLogic.coverBadge(ratings, metadataEnabled = false, kind = Kind.MOVIE))
        assertEquals("★ 7,5", RatingsLogic.detailLine(ratings, metadataEnabled = false, kind = Kind.MOVIE))
    }

    @Test
    fun metadataOnUsesExternalOnlyWithoutSourceRating() {
        val filmWithSource = TitleRatings(
            key = "k",
            imdb = RatingValue(8.7, 2123456),
            tmdb = RatingValue(8.2, 20000),
            source = 7.5
        )
        assertEquals(
            "★ 7,5",
            RatingsLogic.coverBadge(filmWithSource, metadataEnabled = true, kind = Kind.MOVIE)
        )
        assertEquals(
            "★ 7,5",
            RatingsLogic.detailLine(filmWithSource, metadataEnabled = true, kind = Kind.MOVIE)
        )
        val imdbOnly = TitleRatings(key = "i", imdb = RatingValue(8.7, 2123456))
        assertEquals("★ 8,7", RatingsLogic.coverBadge(imdbOnly, metadataEnabled = true, kind = Kind.MOVIE))
        assertEquals("★ 8,7", RatingsLogic.detailLine(imdbOnly, metadataEnabled = true, kind = Kind.MOVIE))
        val tmdbOnly = TitleRatings(key = "t", tmdb = RatingValue(8.2, 20000))
        assertEquals("★ 8,2", RatingsLogic.coverBadge(tmdbOnly, metadataEnabled = true, kind = Kind.MOVIE))
        assertEquals("★ 8,2", RatingsLogic.detailLine(tmdbOnly, metadataEnabled = true, kind = Kind.MOVIE))
        val anime = TitleRatings(
            key = "a",
            imdb = RatingValue(8.7, 100),
            tmdb = RatingValue(8.2, 500),
            anilist = 84,
            source = 7.5
        )
        assertEquals("★ 7,5", RatingsLogic.coverBadge(anime, metadataEnabled = true, kind = Kind.ANIME))
        assertEquals("★ 7,5", RatingsLogic.detailLine(anime, metadataEnabled = true, kind = Kind.ANIME))
        val animeNoSource = anime.copy(source = null)
        assertEquals("★ 8,4", RatingsLogic.coverBadge(animeNoSource, metadataEnabled = true, kind = Kind.ANIME))
        assertEquals("★ 8,4", RatingsLogic.detailLine(animeNoSource, metadataEnabled = true, kind = Kind.ANIME))
        val animeNoAnilist = TitleRatings(
            key = "a2",
            imdb = RatingValue(8.7, 100),
            tmdb = RatingValue(8.2, 500)
        )
        assertEquals(
            "★ 8,7",
            RatingsLogic.detailLine(animeNoAnilist, metadataEnabled = true, kind = Kind.ANIME)
        )
    }

    @Test
    fun missingExternalValueFallsBackToSource() {
        val ratings = TitleRatings(key = "k", source = 7.5)
        assertEquals("★ 7,5", RatingsLogic.coverBadge(ratings, metadataEnabled = true, kind = Kind.SERIES))
        assertEquals("★ 7,5", RatingsLogic.detailLine(ratings, metadataEnabled = true, kind = Kind.SERIES))
        assertNull(RatingsLogic.coverBadge(null, metadataEnabled = true, kind = Kind.MOVIE))
    }
}
