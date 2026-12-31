package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ConfidenceBand
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MediaType
import de.nova.player.metadata.MetadataCandidate
import de.nova.player.metadata.MetadataMatcher
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataPolicy
import de.nova.player.metadata.MetadataQuery
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.TitleMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataMatcherTest {

    @Test
    fun coverageFollowsGsxPolicyAndReviewBand() {
        val high = MetadataMatcher.coverage(score = 0.95, margin = 0.09, titleScore = 1.0, nearYear = true)
        assertEquals(ConfidenceBand.HIGH, high.band)
        assertTrue(high.assign)
        val medium = MetadataMatcher.coverage(score = 0.86, margin = 0.05, titleScore = 0.90, nearYear = true)
        assertEquals(ConfidenceBand.MEDIUM, medium.band)
        assertTrue(medium.assign)
        val low = MetadataMatcher.coverage(score = 0.75, margin = 0.03, titleScore = 0.82, nearYear = true)
        assertEquals(ConfidenceBand.LOW, low.band)
        assertTrue(low.assign)
        val noYear = MetadataMatcher.coverage(score = 0.78, margin = 0.05, titleScore = 0.99, nearYear = false)
        assertEquals(ConfidenceBand.LOW, noYear.band)
        assertFalse(noYear.assign)
        val noGap = MetadataMatcher.coverage(score = 0.96, margin = 0.01, titleScore = 1.0, nearYear = true)
        assertEquals(ConfidenceBand.MEDIUM, noGap.band)
        assertFalse(noGap.assign)
    }

    @Test
    fun mediumBandDoesNotReplaceExistingSourceId() {
        val r = MetadataMatcher.decide(
            q(title = "Solo Leveling", imdb = "tt0000001"),
            listOf(c(title = "Solo Leveling: Arise", year = 2021))
        )
        assertEquals(MetadataStatus.KEPT, r.status)
        assertEquals("tt0000001", r.ids.imdb)
        assertEquals(ConfidenceBand.MEDIUM, r.band)
    }

    @Test
    fun shortTitleCollisionWithoutYearStaysUnresolved() {
        val r = MetadataMatcher.decide(
            q(title = "Dune", year = null, kind = Kind.MOVIE, imdb = null),
            listOf(
                c(title = "Dune", year = 1984, type = MediaType.MOVIE, imdb = "tt0087182"),
                c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")
            )
        )
        assertEquals(MetadataStatus.UNRESOLVED, r.status)
        assertNull(r.ids.imdb)
        assertEquals("short_title_collision", r.note)
    }

    @Test
    fun seriesWithManyEpisodesRejectsMovieCandidate() {
        val r = MetadataMatcher.decide(
            q(title = "Dune", year = 2021, kind = Kind.ANIME, imdb = null),
            listOf(c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")),
            episodeCount = 12
        )
        assertEquals(MetadataStatus.UNRESOLVED, r.status)
        assertNull(r.ids.imdb)
        assertEquals("movie_for_multi_episode", r.note)
    }

    @Test
    fun structureMismatchSubtractsAfterCappingBaseScore() {
        val r = MetadataMatcher.decide(
            q(title = "Solo Leveling", year = 2024, kind = Kind.ANIME, imdb = null),
            listOf(c(title = "Solo Levelng", year = 2024, type = MediaType.SHOW, imdb = "tt21209876", episodeCount = 6)),
            episodeCount = 24
        )
        assertEquals(ConfidenceBand.MEDIUM, r.band)
        assertTrue(r.evidence.contains("structure_mismatch"))
    }

    @Test
    fun strongStructureMismatchIsRecordedAsEvidence() {
        val r = MetadataMatcher.decide(
            q(title = "Dune", year = 2021, kind = Kind.ANIME, imdb = null),
            listOf(c(title = "Dune", year = 2021, type = MediaType.SHOW, imdb = "tt1160419", episodeCount = 6)),
            episodeCount = 24
        )
        assertEquals(ConfidenceBand.HIGH, r.band)
        assertTrue(r.evidence.contains("structure_mismatch"))
    }

    @Test
    fun structureMismatchLowersTheRankOfASecondCandidate() {
        val r = MetadataMatcher.decide(
            q(title = "Dune", year = 2021, kind = Kind.ANIME, imdb = null),
            listOf(
                c(title = "Dune", year = 2021, type = MediaType.SHOW, imdb = "tt1160419", episodeCount = 6),
                c(title = "Dune", year = 2018, type = MediaType.SHOW, imdb = "tt0000009", episodeCount = null)
            ),
            episodeCount = 24
        )
        assertEquals("tt1160419", r.ids.imdb)
        assertEquals(ConfidenceBand.HIGH, r.band)
    }

    @Test
    fun bigramSimilarityMatchesNearTitles() {
        assertEquals(1.0, MetadataMatcher.similarity("Solo Leveling", "Solo Leveling"), 0.0001)
        assertTrue(MetadataMatcher.similarity("Solo Leveling", "Solo Leveling: Arise") >= 0.78)
        assertTrue(MetadataMatcher.similarity("Solo Leveling", "Ganz Anderer Titel") < 0.5)
    }

    @Test
    fun shakespeareQuestionKeepsPrefixAndExtensionApart() {
        assertEquals(1.0, MetadataMatcher.similarity("Shakespeare & Hathaway", "Shakespeare und Hathaway"), 0.0001)
        assertTrue(MetadataMatcher.similarity("Shakespeare", "Shakespeare & Hathaway") < 0.78)
    }

    @Test
    fun sourceIdWinsOnlyWhenTitleAndYearMatch() {
        val r = MetadataMatcher.decide(q(), listOf(c(year = 2020, imdb = "tt0000002", mal = null), c()))
        assertEquals(MetadataStatus.CONFIRMED, r.status)
        assertEquals("tt21209876", r.ids.imdb)
        assertEquals(52299, r.ids.mal)
    }

    @Test
    fun localizedTitleKeepsSourceUnconfirmed() {
        val r = MetadataMatcher.decide(
            q(title = "Haus des Geldes", imdb = "tt6468322"),
            listOf(c(title = "Money Heist", imdb = "tt6468322"))
        )
        assertEquals(MetadataStatus.KEPT, r.status)
        assertEquals("tt6468322", r.ids.imdb)
        assertEquals(52299, r.ids.mal)
    }

    @Test
    fun yearPicksTheRightRemake() {
        val r = MetadataMatcher.decide(
            q(title = "Dune", year = 2021, kind = Kind.MOVIE, imdb = null),
            listOf(
                c(title = "Dune", year = 1984, type = MediaType.MOVIE, imdb = "tt0087182"),
                c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419")
            )
        )
        assertEquals(MetadataStatus.FILLED, r.status)
        assertEquals("tt1160419", r.ids.imdb)
    }

    @Test
    fun wrongSourceIsCorrectedOnlyWithExactYear() {
        val wrong = MetadataMatcher.decide(q(imdb = "tt0000001"), listOf(c(year = 2024, imdb = "tt0000002", mal = null)))
        assertEquals(MetadataStatus.CORRECTED, wrong.status)
        assertEquals("tt0000002", wrong.ids.imdb)
        val noYear = MetadataMatcher.decide(q(year = null, imdb = "tt0000001"), listOf(c(year = 2024, imdb = "tt0000002", mal = null)))
        assertEquals(MetadataStatus.KEPT, noYear.status)
        assertEquals("tt0000001", noYear.ids.imdb)
        val wrongYear = MetadataMatcher.decide(q(imdb = "tt0000001"), listOf(c(year = 2020, imdb = "tt0000002", mal = null)))
        assertEquals(MetadataStatus.KEPT, wrongYear.status)
        assertEquals("tt0000001", wrongYear.ids.imdb)
    }

    @Test
    fun punctuationUmlautsAndConnectorsMatch() {
        val r = MetadataMatcher.decide(
            q(title = "Pokémon: Reise & Abenteuer", year = 2020, imdb = null),
            listOf(c(title = "Pokemon Reise und Abenteuer", year = 2020))
        )
        assertEquals(MetadataStatus.FILLED, r.status)
    }

    @Test
    fun ambiguousWithoutYearStaysUnresolved() {
        val r = MetadataMatcher.decide(
            q(title = "Dark", year = null, kind = Kind.SERIES, imdb = null),
            listOf(
                c(title = "Dark", year = 2017, imdb = "tt5753856", mal = null),
                c(title = "Dark", year = 2020, imdb = "tt0000003", mal = null)
            )
        )
        assertEquals(MetadataStatus.UNRESOLVED, r.status)
        assertNull(r.ids.imdb)
    }

    @Test
    fun kindFiltersCandidateType() {
        val series = MetadataMatcher.decide(
            q(title = "Dune", year = 2021, kind = Kind.SERIES, imdb = null),
            listOf(c(title = "Dune", year = 2021, type = MediaType.MOVIE, imdb = "tt1160419"))
        )
        assertEquals(MetadataStatus.UNRESOLVED, series.status)
        val anime = MetadataMatcher.decide(q(), listOf(c(type = MediaType.SHOW)))
        assertEquals(MetadataStatus.CONFIRMED, anime.status)
    }

    @Test
    fun yearRangeUsesTheStartYear() {
        assertEquals(1990, MetadataMatcher.parseYear("1990 - 1998"))
        assertEquals(1990, MetadataMatcher.parseYear("1990 bis 1998"))
        assertEquals(1990, MetadataMatcher.parseYear("1990–1998"))
        assertEquals(2023, MetadataMatcher.parseYear("Frieren (2023 – 2026)"))
    }

    @Test
    fun parenthesizedYearIsIgnoredForMatchingAndSearchVariants() {
        assertEquals(1.0, MetadataMatcher.similarity("Kanon (2006)", "Kanon"), 0.0001)
        assertEquals(1.0, MetadataMatcher.similarity("Berserk (1997)", "Berserk"), 0.0001)
        assertTrue(MetadataMatcher.searchQueries("Kanon (2006)").contains("Kanon"))
        assertTrue(MetadataMatcher.searchQueries("Loveless: SD Theatre").contains("Loveless"))
        assertTrue(MetadataMatcher.searchQueries("Frieren: Beyond Journey's End").contains("Frieren"))
    }

    @Test
    fun noisyDerivedSearchVariantsAreDropped() {
        val rezero = MetadataMatcher.searchQueries("Re:ZERO - Starting Break Time From Zero")
        assertFalse(rezero.contains("Re"))
        assertTrue(rezero.contains("Re:ZERO"))

        val persona = MetadataMatcher.searchQueries("Persona 3: The Movie")
        assertFalse(persona.contains("Persona 3: The"))
        assertTrue(persona.contains("Persona 3"))
        assertTrue(persona.contains("Persona 3: The Movie"))

        val trailing = MetadataMatcher.searchQueries("Persona 3: The - Movie")
        assertFalse(trailing.contains("Persona 3: The"))
        assertTrue(trailing.contains("Persona 3"))
    }

    @Test
    fun languageLabelsAreIgnoredAsGenres() {
        val query = q(title = "Kokuho - Meister des Kabuki", year = 2025, kind = Kind.MOVIE, imdb = null)
            .copy(genres = listOf(
                "Ger", "GerSub", "EngSub", "Ger Dub",
                "DUB Deutsche Synchronisation", "SUB Deutsche Untertitel", "SUB Englische Untertitel"
            ))
        val candidate = MetadataCandidate(
            "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
            genres = listOf("Ger", "GerSub", "Drama")
        )
        val r = MetadataMatcher.decide(query, listOf(candidate))
        assertEquals(MetadataStatus.UNRESOLVED, r.status)
        assertFalse(r.evidence.contains("metadata_genres"))
    }

    @Test
    fun tmdbCombinedGenresMapToSignals() {
        val query = q(title = "Kokuho", year = 2025, kind = Kind.MOVIE, imdb = null)
            .copy(genres = listOf("Action & Abenteuer", "Sci-Fi & Fantasy"))
        val candidate = MetadataCandidate(
            "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
            genres = listOf("Action", "Science Fiction", "Fantasy")
        )
        val r = MetadataMatcher.decide(query, listOf(candidate))
        assertEquals(MetadataStatus.FILLED, r.status)
        assertTrue(r.evidence.contains("metadata_genres"))
    }

    @Test
    fun actorsDirectorsAndCountryAllowLargerYearGap() {
        val query = MetadataQuery(
            "https://filmo.to/movies/kokuho-meister-des-kabuki",
            "Kokuho - Meister des Kabuki", 2022, Kind.MOVIE, SourceId.FILMO, null,
            directors = listOf("Takashi Yamazaki"),
            actors = listOf("Ryusei YOKOHAMA"),
            countries = listOf("Japan")
        )
        val candidate = MetadataCandidate(
            "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
            directors = listOf("Takashi Yamazaki"),
            actors = listOf("Ryusei Yokohama"),
            countries = listOf("Japan", "JP")
        )
        val rescued = MetadataMatcher.decide(query, listOf(candidate))
        assertEquals(MetadataStatus.FILLED, rescued.status)
        assertTrue(rescued.evidence.contains("title_base_match"))
        assertTrue(rescued.evidence.contains("metadata_actors"))
        assertTrue(rescued.evidence.contains("metadata_directors"))
        assertTrue(rescued.evidence.contains("metadata_country"))
        assertTrue(rescued.evidence.contains("year_tolerance"))

        val tooFar = MetadataMatcher.decide(query.copy(year = 2021), listOf(candidate))
        assertEquals(MetadataStatus.UNRESOLVED, tooFar.status)
        assertTrue(tooFar.evidence.contains("year_out_of_tolerance"))
    }

    @Test
    fun samePersonInBothRolesCountsOnce() {
        val query = MetadataQuery(
            "https://filmo.to/movies/test",
            "Kokuho - Meister des Kabuki", 2025, Kind.MOVIE, SourceId.FILMO, null,
            directors = listOf("Takashi Yamazaki"),
            actors = listOf("Takashi Yamazaki")
        )
        val candidate = MetadataCandidate(
            "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
            directors = listOf("Takashi Yamazaki"),
            actors = listOf("Takashi Yamazaki")
        )
        val r = MetadataMatcher.decide(query, listOf(candidate))
        assertEquals(MetadataStatus.UNRESOLVED, r.status)
        assertTrue(r.evidence.contains("metadata_actors"))
        assertFalse(r.evidence.contains("metadata_directors"))
    }

    @Test
    fun candidateTitleBeforeSubtitleRescuesLaytonWithExactYearAndEpisodes() {
        val query = MetadataQuery(
            "https://aniworld.to/anime/detektei-layton",
            "Detektei Layton", 2018, Kind.ANIME, SourceId.ANIWORLD, null
        )
        val candidate = MetadataCandidate(
            "Detektei Layton: Katrielles rätselhafte Fälle", 2018, MediaType.SHOW,
            ExternalIds(imdb = "tt8437406", tmdb = 78479), episodeCount = 50
        )
        val r = MetadataMatcher.decide(query, listOf(candidate), episodeCount = 50)
        assertEquals(MetadataStatus.FILLED, r.status)
        assertEquals("tt8437406", r.ids.imdb)
        assertTrue(r.evidence.contains("title_candidate_base_match"))

        val wrongYear = MetadataMatcher.decide(query, listOf(candidate.copy(year = 2019)), episodeCount = 50)
        assertEquals(MetadataStatus.UNRESOLVED, wrongYear.status)
        assertFalse(wrongYear.evidence.contains("title_candidate_base_match"))

        val wrongEpisodes = MetadataMatcher.decide(query, listOf(candidate.copy(episodeCount = 49)), episodeCount = 50)
        assertEquals(MetadataStatus.UNRESOLVED, wrongEpisodes.status)
        assertFalse(wrongEpisodes.evidence.contains("title_candidate_base_match"))

        val noEpisodes = MetadataMatcher.decide(query, listOf(candidate.copy(episodeCount = null)), episodeCount = 50)
        assertEquals(MetadataStatus.UNRESOLVED, noEpisodes.status)
        assertFalse(noEpisodes.evidence.contains("title_candidate_base_match"))

        val oneWord = MetadataMatcher.decide(query.copy(title = "Layton"), listOf(candidate), episodeCount = 50)
        assertEquals(MetadataStatus.UNRESOLVED, oneWord.status)
        assertFalse(oneWord.evidence.contains("title_candidate_base_match"))
    }

    @Test
    fun tmdbOnlyCandidateIsFilledWithoutImdb() {
        val r = MetadataMatcher.decide(
            q(title = "Tenchi Muyo!", year = 1992, kind = Kind.SERIES, imdb = null),
            listOf(MetadataCandidate("Tenchi Muyo!", 1992, MediaType.SHOW, ExternalIds(tmdb = 43004)))
        )
        assertEquals(MetadataStatus.FILLED, r.status)
        assertEquals(43004, r.ids.tmdb)
        assertNull(r.ids.imdb)
        assertEquals("identified_without_imdb", r.note)
    }

    @Test
    fun normalizationFoldsLigaturesAndKeepsNonLatinMarks() {
        assertEquals(1.0, MetadataMatcher.similarity("Æon Flux", "Aeon Flux"), 0.0001)
        assertEquals(1.0, MetadataMatcher.similarity("Œuvre", "Oeuvre"), 0.0001)
        assertEquals(1.0, MetadataMatcher.similarity("がくえん", "がくえん"), 0.0001)
        assertTrue(MetadataMatcher.similarity("がくえん", "かくえん") < 0.999)
    }

    @Test
    fun releaseTagIsIgnoredForMatchingAndSearch() {
        assertEquals(1.0, MetadataMatcher.similarity("Avengers: Doomsday *TS*", "Avengers: Doomsday"), 0.0001)
        assertEquals(1.0, MetadataMatcher.similarity("Avengers: Doomsday *TS* (2026)", "Avengers: Doomsday"), 0.0001)
        assertTrue(MetadataMatcher.searchQueries("Avengers: Doomsday *TS*").contains("Avengers: Doomsday"))
        val r = MetadataMatcher.decide(
            q(title = "Avengers: Doomsday *TS*", year = 2026, kind = Kind.MOVIE, imdb = null),
            listOf(c(title = "Avengers: Doomsday", year = 2026, type = MediaType.MOVIE, imdb = "tt21357150", mal = null))
        )
        assertEquals(MetadataStatus.FILLED, r.status)
        assertEquals("tt21357150", r.ids.imdb)
    }

    @Test
    fun duplicateTitleAndYearNeedsClearMetadataLeadForTieBreak() {
        val query = MetadataQuery(
            "https://filmo.to/movies/bad-day", "Bad Day", 2026, Kind.MOVIE, SourceId.FILMO, null,
            genres = listOf("Action", "Komödie"), runtimeMinutes = 100,
            directors = listOf("Jake Szymanski"),
            actors = listOf("Cameron Diaz", "Danielle Brooks", "Ed O'Neill")
        )
        val right = MetadataCandidate(
            "Bad Day", 2026, MediaType.MOVIE, ExternalIds(imdb = "tt37593192"),
            genres = listOf("Komödie"), runtimeMinutes = 100,
            directors = listOf("Jake Szymanski"),
            actors = listOf("Cameron Diaz", "Danielle Brooks", "Ed O'Neill")
        )
        val other = MetadataCandidate(
            "Bad Day", 2026, MediaType.MOVIE, ExternalIds(imdb = "tt0000000"),
            genres = listOf("Komödie")
        )
        val r = MetadataMatcher.decide(query, listOf(right, other))
        assertEquals(MetadataStatus.FILLED, r.status)
        assertEquals("tt37593192", r.ids.imdb)
        assertTrue(r.evidence.contains("metadata_tie_break"))

        val bare = MetadataMatcher.decide(
            MetadataQuery("https://filmo.to/movies/bad-day", "Bad Day", 2026, Kind.MOVIE, SourceId.FILMO, null),
            listOf(
                MetadataCandidate("Bad Day", 2026, MediaType.MOVIE, ExternalIds(imdb = "tt37593192")),
                MetadataCandidate("Bad Day", 2026, MediaType.MOVIE, ExternalIds(imdb = "tt0000000"))
            )
        )
        assertEquals(MetadataStatus.UNRESOLVED, bare.status)
    }

    @Test
    fun formatSuffixDifferenceIsNotAutoMatched() {
        val r = MetadataMatcher.decide(
            q(title = "Animal Crossing", year = 2006, kind = Kind.SERIES, imdb = null),
            listOf(c(title = "Animal Crossing Shorts", year = 2006, type = MediaType.SHOW, imdb = "tt1234567", mal = null, episodeCount = 10)),
            episodeCount = 10
        )
        assertEquals(MetadataStatus.UNRESOLVED, r.status)
        assertTrue(r.evidence.contains("format_suffix_mismatch"))
    }

    @Test
    fun sourceIdStaysKeptWhenNoCandidateMatches() {
        val r = MetadataMatcher.decide(q(imdb = "tt21209876"), emptyList())
        assertEquals(MetadataStatus.KEPT, r.status)
        assertEquals("tt21209876", r.ids.imdb)
    }

    @Test
    fun sourceIdStaysKeptOnShortTitleCollision() {
        val r = MetadataMatcher.decide(
            q(title = "Dark", year = null, kind = Kind.SERIES, imdb = "tt5753856"),
            listOf(
                c(title = "Dark", year = 2017, imdb = "tt5753856", mal = 52299),
                c(title = "Dark", year = 2020, imdb = "tt0000003", mal = null)
            )
        )
        assertEquals(MetadataStatus.KEPT, r.status)
        assertEquals("tt5753856", r.ids.imdb)
        assertEquals(52299, r.ids.mal)
        assertEquals("short_title_collision", r.note)
    }

    @Test
    fun duePolicyRetriesFailuresAndMissingMal() {
        val rec = TitleMetadata(
            "k", "T", 2024, Kind.ANIME, SourceId.ANIWORLD, "tt21209876",
            ExternalIds(imdb = "tt21209876"), MetadataStatus.CONFIRMED, MetadataOrigin.MDBLIST, 1000, null
        )
        assertFalse(MetadataPolicy.isDue(rec, 2000, true))
        assertTrue(MetadataPolicy.isDue(rec.copy(ids = ExternalIds(imdb = "tt21209876")), 1000 + MetadataPolicy.RETRY_UNRESOLVED_MS, true))
        assertFalse(MetadataPolicy.isDue(rec.copy(ids = ExternalIds(imdb = "tt21209876")), 1000 + MetadataPolicy.RETRY_UNRESOLVED_MS, false))
        assertTrue(MetadataPolicy.isDue(rec.copy(status = MetadataStatus.FAILED), 1000 + MetadataPolicy.RETRY_FAILED_MS, true))
        assertTrue(MetadataPolicy.isDue(rec.copy(status = MetadataStatus.CURATED), Long.MAX_VALUE / 2, true))
        assertTrue(MetadataPolicy.isDue(null, 0, false))
    }

    @Test
    fun sourceTmdbConfirmsCandidateEvenWithDifferentTitle() {
        val query = MetadataQuery(
            "https://hdfilme.to/filme1/949-heat-stream", "Heat", 1995, Kind.MOVIE,
            SourceId.HD_FILME, null, sourceTmdb = 949
        )
        val candidate = MetadataCandidate(
            "Heat – Jagd auf den Tod", 1996, MediaType.MOVIE, ExternalIds(tmdb = 949)
        )
        val r = MetadataMatcher.decide(query, listOf(candidate))
        assertEquals(MetadataStatus.CONFIRMED, r.status)
        assertEquals(949, r.ids.tmdb)
    }

    @Test
    fun sourceTmdbIsKeptWhenNoCandidateMatches() {
        val query = MetadataQuery(
            "https://hdfilme.to/filme1/949-heat-stream", "Heat", 1995, Kind.MOVIE,
            SourceId.HD_FILME, null, sourceTmdb = 949
        )
        val other = MetadataCandidate(
            "Heat", 1995, MediaType.MOVIE, ExternalIds(imdb = "tt0097351", tmdb = 9604)
        )
        val r = MetadataMatcher.decide(query, listOf(other))
        assertEquals(MetadataStatus.KEPT, r.status)
        assertEquals(949, r.ids.tmdb)
        assertNull(r.ids.imdb)
    }

    @Test
    fun sourceTmdbWithImdbKeepsSourceIdsWhenNoCandidateMatches() {
        val query = MetadataQuery(
            "https://hdfilme.to/filme1/949-heat-stream", "Heat", 1995, Kind.MOVIE,
            SourceId.HD_FILME, "tt0113277", sourceTmdb = 949
        )
        val other = MetadataCandidate(
            "Heat", 1995, MediaType.MOVIE, ExternalIds(imdb = "tt0097351", tmdb = 9604)
        )
        val r = MetadataMatcher.decide(query, listOf(other))
        assertEquals(MetadataStatus.KEPT, r.status)
        assertEquals(949, r.ids.tmdb)
        assertEquals("tt0113277", r.ids.imdb)
    }

    private fun q(
        title: String = "Solo Leveling",
        year: Int? = 2024,
        kind: Kind = Kind.ANIME,
        imdb: String? = "tt21209876"
    ) = MetadataQuery("https://aniworld.to/anime/solo-leveling", title, year, kind, SourceId.ANIWORLD, imdb)

    private fun c(
        title: String = "Solo Leveling",
        year: Int? = 2024,
        type: MediaType = MediaType.SHOW,
        imdb: String = "tt21209876",
        mal: Int? = 52299,
        episodeCount: Int? = null
    ) = MetadataCandidate(title, year, type, ExternalIds(imdb = imdb, mal = mal), episodeCount)
}
