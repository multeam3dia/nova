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
    fun formatScoreUsesOneDecimalWithComma() {
        assertEquals("7,5", RatingsLogic.formatScore(7.5))
        assertEquals("8,4", RatingsLogic.formatScore(8.4))
        assertEquals("0,1", RatingsLogic.formatScore(0.1))
        assertEquals("10,0", RatingsLogic.formatScore(10.0))
        assertEquals("0,0", RatingsLogic.formatScore(Double.NaN))
    }

    @Test
    fun withSourceFillsNumericRatingAndIgnoresText() {
        val stored = TitleRatings(key = "k", imdb = RatingValue(8.7))
        assertEquals(7.5, RatingsLogic.withSource(stored, "k", "7,5")?.source ?: 0.0, 0.0001)
        assertEquals(8.7, RatingsLogic.withSource(stored, "k", "FSK 12")?.imdb?.value ?: 0.0, 0.0001)
        assertNull(RatingsLogic.withSource(stored, "k", "FSK 12")?.source)
        assertEquals("FSK 12", RatingsLogic.withSource(stored, "k", "FSK 12")?.sourceAge)
        val oldSource = stored.copy(source = 6.0)
        assertEquals(7.5, RatingsLogic.withSource(oldSource, "k", "7,5")?.source ?: 0.0, 0.0001)
        assertEquals(7.5, RatingsLogic.withSource(null, "k", "7.5")?.source ?: 0.0, 0.0001)
        assertNull(RatingsLogic.withSource(null, "k", null))
    }

    @Test
    fun providerOrderFollowsDisplayPriority() {
        assertEquals(
            listOf(
                RatingsLogic.Provider.ANILIST,
                RatingsLogic.Provider.IMDB,
                RatingsLogic.Provider.TMDB
            ),
            RatingsLogic.providerOrder(Kind.ANIME, hasImdbId = true, hasMalId = true, hasTmdbId = true)
        )
        assertEquals(
            listOf(RatingsLogic.Provider.IMDB, RatingsLogic.Provider.TMDB),
            RatingsLogic.providerOrder(Kind.MOVIE, hasImdbId = true, hasMalId = true, hasTmdbId = true)
        )
        assertEquals(
            listOf(RatingsLogic.Provider.IMDB),
            RatingsLogic.providerOrder(Kind.ANIME, hasImdbId = true, hasMalId = false, hasTmdbId = false)
        )
        assertEquals(
            emptyList<RatingsLogic.Provider>(),
            RatingsLogic.providerOrder(Kind.SERIES, hasImdbId = false, hasMalId = true, hasTmdbId = false)
        )
    }

    @Test
    fun invalidStoredValuesAreIgnored() {
        val badSource = TitleRatings(key = "k", imdb = RatingValue(8.7), source = 0.0)
        assertEquals("★ 8,7", RatingsLogic.coverBadge(badSource, metadataEnabled = true, kind = Kind.MOVIE))
        val badAniList = TitleRatings(key = "a", imdb = RatingValue(8.7), anilist = 140)
        assertEquals("★ 8,7", RatingsLogic.coverBadge(badAniList, metadataEnabled = true, kind = Kind.ANIME))
        assertEquals(false, RatingsLogic.hasExternal(TitleRatings(key = "z", imdb = RatingValue(0.0))))
    }

    @Test
    fun missingExternalValueFallsBackToSource() {
        val ratings = TitleRatings(key = "k", source = 7.5)
        assertEquals("★ 7,5", RatingsLogic.coverBadge(ratings, metadataEnabled = true, kind = Kind.SERIES))
        assertEquals("★ 7,5", RatingsLogic.detailLine(ratings, metadataEnabled = true, kind = Kind.SERIES))
        assertNull(RatingsLogic.coverBadge(null, metadataEnabled = true, kind = Kind.MOVIE))
    }

    @Test
    fun sourceValueShowsWithoutExternalMetadata() {
        val both = TitleRatings(key = "k", source = 7.5, imdb = RatingValue(8.7))
        assertEquals("★ 7,5", RatingsLogic.coverBadge(both, metadataEnabled = false, kind = Kind.MOVIE))
        val externalOnly = TitleRatings(key = "k", imdb = RatingValue(8.7), anilist = 90)
        assertNull(RatingsLogic.coverBadge(externalOnly, metadataEnabled = false, kind = Kind.ANIME))
        assertEquals("★ 8,7", RatingsLogic.coverBadge(externalOnly, metadataEnabled = true, kind = Kind.MOVIE))
    }
}
