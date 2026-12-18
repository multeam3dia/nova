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
