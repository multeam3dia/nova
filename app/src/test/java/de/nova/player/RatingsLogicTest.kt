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
    fun metadataOnShowsImdbOrTmdbForFilmsAndAnilistForAnime() {
        val film = TitleRatings(
            key = "k",
            imdb = RatingValue(8.7, 2123456),
            tmdb = RatingValue(8.2, 20000),
            source = 7.5
        )
        assertEquals("★ 8,7", RatingsLogic.coverBadge(film, metadataEnabled = true, kind = Kind.MOVIE))
        assertEquals(
            "IMDb 8,7 (2.123.456)",
            RatingsLogic.detailLine(film, metadataEnabled = true, kind = Kind.MOVIE)
        )
        val tmdbOnly = TitleRatings(key = "t", tmdb = RatingValue(8.2, 20000))
        assertEquals("★ 8,2", RatingsLogic.coverBadge(tmdbOnly, metadataEnabled = true, kind = Kind.MOVIE))
        assertEquals(
            "TMDB 8,2 (20.000)",
            RatingsLogic.detailLine(tmdbOnly, metadataEnabled = true, kind = Kind.MOVIE)
        )
        val sourceOverTmdb = TitleRatings(key = "s", tmdb = RatingValue(8.2, 20000), source = 7.5)
        assertEquals(
            "★ 7,5",
            RatingsLogic.coverBadge(sourceOverTmdb, metadataEnabled = true, kind = Kind.MOVIE)
        )
        assertEquals(
            "★ 7,5",
            RatingsLogic.detailLine(sourceOverTmdb, metadataEnabled = true, kind = Kind.MOVIE)
        )
        val anime = TitleRatings(
            key = "a",
            imdb = RatingValue(8.7, 100),
            tmdb = RatingValue(8.2, 500),
            anilist = 84,
            source = 7.5
        )
        assertEquals("★ 84 %", RatingsLogic.coverBadge(anime, metadataEnabled = true, kind = Kind.ANIME))
        assertEquals(
            "AniList 84 %",
            RatingsLogic.detailLine(anime, metadataEnabled = true, kind = Kind.ANIME)
        )
        val animeNoAnilist = TitleRatings(
            key = "a2",
            imdb = RatingValue(8.7, 100),
            tmdb = RatingValue(8.2, 500)
        )
        assertEquals(
            "IMDb 8,7 (100)",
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
