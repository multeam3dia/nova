package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.metadata.ConfidenceBand
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MediaType
import de.nova.player.metadata.MetadataCandidate
import de.nova.player.metadata.MetadataMatcher
import de.nova.player.metadata.MetadataQuery
import de.nova.player.metadata.MetadataStatus
import de.nova.player.source.AniworldSource
import de.nova.player.source.FilmoSource
import de.nova.player.source.SerienstreamSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real titles, years and IMDb candidates from the three sources.
 * AniWorld titles like "Kanon (2006)" carry the year in the display title;
 * Serienstream supplies an IMDb link; Filmo has no IMDb and relies on year and type.
 */
class MetadataSourceDataTest {

    private fun anime(title: String, year: Int?, imdb: String? = null, episodes: Int? = null) =
        MetadataMatcher.decide(
            MetadataQuery("https://aniworld.to/anime/test", title, year, Kind.ANIME, SourceId.ANIWORLD, imdb),
            animeCandidates,
            episodes
        )

    private val animeCandidates = listOf(
        MetadataCandidate("Kanon", 2006, MediaType.SHOW, ExternalIds(imdb = "tt0928093")),
        MetadataCandidate("Kanon-TV", 2006, MediaType.SHOW, ExternalIds(imdb = "tt23867872")),
        MetadataCandidate("Kanon", 2002, MediaType.SHOW, ExternalIds(imdb = "tt1223625")),
        MetadataCandidate("Berserk", 1997, MediaType.SHOW, ExternalIds(imdb = "tt0318871")),
        MetadataCandidate("Berserk", 2016, MediaType.SHOW, ExternalIds(imdb = "tt5847454")),
        MetadataCandidate("Frieren: Beyond Journey's End", 2023, MediaType.SHOW, ExternalIds(imdb = "tt22248376")),
        MetadataCandidate("Frieren: Beyond Journey's End Original Mini-Anime", 2023, MediaType.SHOW, ExternalIds(imdb = "tt34754926")),
        MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))
    )

    @Test
    fun aniworldParenthesizedYearsPickTheRightKanon() {
        val r2006 = anime("Kanon (2006)", 2006, episodes = 24)
        assertEquals(MetadataStatus.FILLED, r2006.status)
        assertEquals("tt0928093", r2006.ids.imdb)

        val r2002 = anime("Kanon (2002)", 2002, episodes = 13)
        assertEquals(MetadataStatus.FILLED, r2002.status)
        assertEquals("tt1223625", r2002.ids.imdb)
    }

    @Test
    fun aniworldBerserkYearsPickTheRightSeries() {
        val r1997 = anime("Berserk (1997)", 1997, episodes = 25)
        assertEquals(MetadataStatus.FILLED, r1997.status)
        assertEquals("tt0318871", r1997.ids.imdb)

        val r2016 = anime("Berserk (2016)", 2016, episodes = 24)
        assertEquals(MetadataStatus.FILLED, r2016.status)
        assertEquals("tt5847454", r2016.ids.imdb)
    }

    @Test
    fun aniworldFrierenConfirmsSourceImdbAndKeepsMal() {
        val r = anime("Frieren: Beyond Journey's End", 2023, imdb = "tt22248376", episodes = 28)
        assertEquals(MetadataStatus.CONFIRMED, r.status)
        assertEquals("tt22248376", r.ids.imdb)
        assertEquals(ConfidenceBand.HIGH, r.band)
    }

    @Test
    fun serienstreamDarkConfirmsSourceImdb() {
        val candidates = listOf(
            MetadataCandidate("Dark", 2017, MediaType.SHOW, ExternalIds(imdb = "tt5753856"), 26),
            MetadataCandidate("Dark Matter", 2024, MediaType.SHOW, ExternalIds(imdb = "tt19231492"), 9),
            MetadataCandidate("Dark Winds", 2022, MediaType.SHOW, ExternalIds(imdb = "tt15017118"), 6)
        )
        val r = MetadataMatcher.decide(
            MetadataQuery("https://serienstream.to/serie/dark", "Dark", 2017, Kind.SERIES, SourceId.SERIENSTREAM, "tt5753856"),
            candidates,
            26
        )
        assertEquals(MetadataStatus.CONFIRMED, r.status)
        assertEquals("tt5753856", r.ids.imdb)
    }

    @Test
    fun serienstreamLocalizedTitlesKeepSourceImdbAndCopyCandidateIds() {
        val house = MetadataMatcher.decide(
            MetadataQuery("https://serienstream.to/serie/haus-des-geldes", "Haus des Geldes", 2017, Kind.SERIES, SourceId.SERIENSTREAM, "tt6468322"),
            listOf(MetadataCandidate("Money Heist", 2017, MediaType.SHOW, ExternalIds(imdb = "tt6468322", tmdb = 71446, tvdb = 337804)))
        )
        assertEquals(MetadataStatus.KEPT, house.status)
        assertEquals("tt6468322", house.ids.imdb)
        assertEquals(71446, house.ids.tmdb)
        assertEquals(337804, house.ids.tvdb)

        val anne = MetadataMatcher.decide(
            MetadataQuery("https://serienstream.to/serie/anne-mit-den-roten-haaren", "Anne mit den roten Haaren", 1979, Kind.SERIES, SourceId.SERIENSTREAM, "tt0078560"),
            listOf(MetadataCandidate("Anne of Green Gables", 1979, MediaType.SHOW, ExternalIds(imdb = "tt0078560", tmdb = 16047)))
        )
        assertEquals(MetadataStatus.KEPT, anne.status)
        assertEquals("tt0078560", anne.ids.imdb)
        assertEquals(16047, anne.ids.tmdb)
    }

    @Test
    fun filmoMoviesPickTheRightYearAndType() {
        val candidates = listOf(
            MetadataCandidate("Dune", 1984, MediaType.MOVIE, ExternalIds(imdb = "tt0087182")),
            MetadataCandidate("Dune", 2021, MediaType.MOVIE, ExternalIds(imdb = "tt1160419")),
            MetadataCandidate("Dune: Part Two", 2024, MediaType.MOVIE, ExternalIds(imdb = "tt15239678")),
            MetadataCandidate("Dune: Prophecy", 2024, MediaType.SHOW, ExternalIds(imdb = "tt10466872")),
            MetadataCandidate("Bad Day", 2026, MediaType.MOVIE, ExternalIds(imdb = "tt37593192")),
            MetadataCandidate("Bad Day", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt35624227")),
            MetadataCandidate("Bad Day", 2008, MediaType.MOVIE, ExternalIds(imdb = "tt0878649"))
        )
        fun movie(title: String, year: Int) = MetadataMatcher.decide(
            MetadataQuery("https://filmo.to/movies/test", title, year, Kind.MOVIE, SourceId.FILMO, null),
            candidates
        )
        val dune = movie("Dune", 2021)
        assertEquals(MetadataStatus.FILLED, dune.status)
        assertEquals("tt1160419", dune.ids.imdb)

        val dune2 = movie("Dune: Part Two", 2024)
        assertEquals(MetadataStatus.FILLED, dune2.status)
        assertEquals("tt15239678", dune2.ids.imdb)

        val badDay = movie("Bad Day", 2026)
        assertEquals(MetadataStatus.FILLED, badDay.status)
        assertEquals("tt37593192", badDay.ids.imdb)
    }

    @Test
    fun sourceFixturesFeedTheMatcherForAnimeSeriesAndMovies() = runBlocking {
        fun fixture(name: String): String =
            checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
                "missing fixture $name"
            }.bufferedReader().use { it.readText() }

        val previous = Net.transport
        Net.transport = { url ->
            when (url) {
                "https://aniworld.to/anime/solo-leveling" -> fixture("aniworld_series.html")
                "https://serienstream.to/serie/dark" -> fixture("st_series.html")
                "https://filmo.to/movies/bad-day" -> fixture("fi_movie.html")
                else -> error("unerwartet: $url")
            }
        }
        try {
            val anime = AniworldSource().details("https://aniworld.to/anime/solo-leveling")
            assertEquals("tt21209876", anime.imdbId)
            val animeResult = MetadataMatcher.decide(
                MetadataQuery(
                    anime.url, anime.title, MetadataMatcher.parseYear(anime.year), Kind.ANIME, SourceId.ANIWORLD, anime.imdbId,
                    genres = anime.genres, runtimeMinutes = de.nova.player.metadata.parseRuntimeMinutes(anime.extra),
                    description = anime.description, directors = anime.directors,
                    actors = anime.actors, countries = anime.countries
                ),
                listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299)))
            )
            assertEquals(MetadataStatus.CONFIRMED, animeResult.status)
            assertEquals(52299, animeResult.ids.mal)

            val series = SerienstreamSource().details("https://serienstream.to/serie/dark")
            assertEquals("tt5753856", series.imdbId)
            val seriesResult = MetadataMatcher.decide(
                MetadataQuery(
                    series.url, series.title, MetadataMatcher.parseYear(series.year), Kind.SERIES, SourceId.SERIENSTREAM, series.imdbId,
                    genres = series.genres, runtimeMinutes = de.nova.player.metadata.parseRuntimeMinutes(series.extra),
                    description = series.description, directors = series.directors,
                    actors = series.actors, countries = series.countries
                ),
                listOf(MetadataCandidate("Dark", 2017, MediaType.SHOW, ExternalIds(imdb = "tt5753856")))
            )
            assertEquals(MetadataStatus.CONFIRMED, seriesResult.status)

            val movie = FilmoSource().details("https://filmo.to/movies/bad-day")
            val movieYear = MetadataMatcher.parseYear(movie.year)
            assertNotNull(movieYear)
            val movieResult = MetadataMatcher.decide(
                MetadataQuery(
                    movie.url, movie.title, movieYear, Kind.MOVIE, SourceId.FILMO, movie.imdbId,
                    genres = movie.genres, runtimeMinutes = de.nova.player.metadata.parseRuntimeMinutes(movie.extra),
                    description = movie.description, directors = movie.directors,
                    actors = movie.actors, countries = movie.countries
                ),
                listOf(
                    MetadataCandidate("Bad Day", 2008, MediaType.MOVIE, ExternalIds(imdb = "tt0878649")),
                    MetadataCandidate("Bad Day", movieYear, MediaType.MOVIE, ExternalIds(imdb = "tt37593192"))
                )
            )
            assertEquals(MetadataStatus.FILLED, movieResult.status)
            assertEquals("tt37593192", movieResult.ids.imdb)
        } finally {
            Net.transport = previous
        }
    }

    @Test
    fun sourceDataTitlesKeepExpectedSimilarity() {
        assertTrue(MetadataMatcher.similarity("Frieren: Beyond Journey's End", "Frieren: Beyond Journey's End") == 1.0)
        assertTrue(MetadataMatcher.similarity("Dune: Part Two", "Dune: Part Two") == 1.0)
        assertTrue(MetadataMatcher.similarity("Kokuho - Meister des Kabuki", "Kokuho") < 0.78)
        assertTrue(MetadataMatcher.searchQueries("Kokuho - Meister des Kabuki").contains("Kokuho"))
    }

    @Test
    fun filmoKokuhoUsesBaseTitleWithGenreAndRuntimeCheck() {
        val candidate = MetadataCandidate(
            "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
            genres = listOf("Drama", "Musik"), runtimeMinutes = 174
        )
        fun query(
            year: Int? = 2025,
            genres: List<String> = listOf("Drama", "Musik"),
            runtime: Int? = 174
        ) = MetadataQuery(
            "https://filmo.to/movies/kokuho-meister-des-kabuki",
            "Kokuho - Meister des Kabuki", year, Kind.MOVIE, SourceId.FILMO, null,
            genres = genres, runtimeMinutes = runtime,
            description = "Nach dem Tod seines Vaters wird der 14-jährige Kikuo unter die Fittiche des berühmten Kabuki-Schauspielers Hanjiro genommen."
        )

        val r = MetadataMatcher.decide(query(), listOf(candidate))
        assertEquals(MetadataStatus.FILLED, r.status)
        assertEquals("tt1234567", r.ids.imdb)
        assertTrue(r.evidence.contains("title_base_match"))
        assertTrue(r.evidence.contains("metadata_genres"))
        assertTrue(r.evidence.contains("metadata_runtime"))

        val noMetadata = MetadataMatcher.decide(
            query(genres = emptyList(), runtime = null),
            listOf(MetadataCandidate("Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567")))
        )
        assertEquals(MetadataStatus.UNRESOLVED, noMetadata.status)

        val nearYear = MetadataMatcher.decide(query(year = 2024), listOf(candidate))
        assertEquals(MetadataStatus.FILLED, nearYear.status)
        assertTrue(nearYear.evidence.contains("year_near"))

        val wrongYear = MetadataMatcher.decide(query(year = 2023), listOf(candidate))
        assertEquals(MetadataStatus.UNRESOLVED, wrongYear.status)

        val wrongRuntime = MetadataMatcher.decide(
            query(),
            listOf(candidate.copy(runtimeMinutes = 100))
        )
        assertEquals(MetadataStatus.UNRESOLVED, wrongRuntime.status)

        val withDescription = candidate.copy(
            description = "Nach dem Tod seines Vaters wird der 14-jährige Kikuo unter die Fittiche des berühmten Kabuki-Schauspielers Hanjiro genommen."
        )
        val largerGap = MetadataMatcher.decide(query(year = 2022), listOf(withDescription))
        assertEquals(MetadataStatus.FILLED, largerGap.status)
        assertTrue(largerGap.evidence.contains("year_tolerance"))

        val tooLargeGap = MetadataMatcher.decide(query(year = 2021), listOf(withDescription))
        assertEquals(MetadataStatus.UNRESOLVED, tooLargeGap.status)
        assertTrue(tooLargeGap.evidence.contains("year_out_of_tolerance"))
    }
}
