package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.ContinueLogic
import de.nova.player.data.ContinueTarget
import de.nova.player.data.ProgressEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ContinueLogicTest {

    private fun details(
        seasons: List<Season> = listOf(Season("Staffel 1", "s1", 1))
    ) = Details(
        title = "Titel",
        url = "https://example.test/serie/x",
        source = SourceId.SERIENSTREAM,
        kind = Kind.SERIES,
        seasons = seasons
    )

    private fun episode(number: Int, season: Int = 1) = Episode(
        title = "Folge $number",
        url = "ep-s$season-$number",
        number = number,
        season = season
    )

    private fun progress(
        url: String,
        updatedAt: Long,
        season: Int = 1,
        number: Int = 1,
        positionMs: Long = 60_000,
        durationMs: Long = 1_440_000
    ) = ProgressEntry(
        key = url,
        title = "Folge $number",
        showTitle = "Titel",
        url = url,
        source = "SERIENSTREAM",
        kind = "SERIES",
        season = season,
        number = number,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAt = updatedAt
    )

    @Test
    fun finishedEpisodePlaysNextEpisode() = runBlocking {
        val first = episode(1)
        val second = episode(2)
        val map = mapOf(first.url to progress(first.url, 100, positionMs = 1_440_000))
        var loads = 0
        val target = ContinueLogic.resolve(details(), map) {
            loads += 1
            listOf(first, second)
        }
        assertEquals(ContinueTarget.Play(second), target)
        assertEquals(1, loads)
    }

    @Test
    fun briefNextEpisodeResumesWithoutLoadingEpisodes() = runBlocking {
        val first = episode(1)
        val second = episode(2)
        val map = mapOf(
            first.url to progress(first.url, 100, positionMs = 1_440_000),
            second.url to progress(second.url, 200, number = 2).copy(positionMs = 3_000)
        )
        var loads = 0
        val target = ContinueLogic.resolve(details(), map) {
            loads += 1
            emptyList()
        }
        assertEquals(ContinueTarget.Play(second), target)
        assertEquals(0, loads)
    }

    @Test
    fun unfinishedEpisodeWinsOverNewerFinishedEpisode() = runBlocking {
        val first = episode(1)
        val second = episode(2)
        val map = mapOf(
            first.url to progress(first.url, 100),
            second.url to progress(second.url, 200, positionMs = 1_440_000)
        )
        var loads = 0
        val target = ContinueLogic.resolve(details(), map) {
            loads += 1
            emptyList()
        }
        assertEquals(ContinueTarget.Play(first), target)
        assertEquals(0, loads)
    }

    @Test
    fun finishedLastEpisodePlaysFirstEpisodeOfNextSeason() = runBlocking {
        val first = episode(1, season = 1)
        val next = episode(1, season = 2)
        val d = details(
            listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2)
            )
        )
        val map = mapOf(first.url to progress(first.url, 100, season = 1, positionMs = 1_440_000))
        val loads = ArrayList<String>()
        val target = ContinueLogic.resolve(d, map, startSeason = 1) { season ->
            loads.add(season.url)
            if (season.url == "s1") listOf(first) else listOf(next)
        }
        assertEquals(ContinueTarget.Play(next), target)
        assertEquals(listOf("s1", "s2"), loads)
    }

    @Test
    fun finishedEpisodeStartsWithClickedSeason() = runBlocking {
        fun seriesEpisode(number: Int, season: Int) = episode(number, season)
        val s1e1 = seriesEpisode(1, 1)
        val s1e2 = seriesEpisode(2, 1)
        val s1e3 = seriesEpisode(3, 1)
        val s1e4 = seriesEpisode(4, 1)
        val s2e1 = seriesEpisode(1, 2)
        val d = details(
            listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2)
            )
        )
        val map = mapOf(
            s2e1.url to progress(s2e1.url, 100, season = 2, positionMs = 1_440_000),
            s1e1.url to progress(s1e1.url, 110, season = 1, positionMs = 1_440_000),
            s1e2.url to progress(s1e2.url, 120, season = 1, positionMs = 1_440_000),
            s1e3.url to progress(s1e3.url, 200, season = 1, number = 3, positionMs = 1_440_000)
        )
        val loads = ArrayList<String>()
        val target = ContinueLogic.resolve(d, map, startSeason = 1) { season ->
            loads.add(season.url)
            if (season.url == "s1") listOf(s1e1, s1e2, s1e3, s1e4) else listOf(s2e1)
        }
        assertEquals(ContinueTarget.Play(s1e4), target)
        assertEquals(listOf("s1"), loads)
    }

    @Test
    fun finishedSeasonTwoStartsFirstEpisodeOfSeasonThree() = runBlocking {
        val s2e1 = episode(1, 2)
        val s3e1 = episode(1, 3)
        val d = details(
            listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2),
                Season("Staffel 3", "s3", 3)
            )
        )
        val map = mapOf(s2e1.url to progress(s2e1.url, 100, season = 2, positionMs = 1_440_000))
        val target = ContinueLogic.resolve(d, map, startSeason = 2) { season ->
            if (season.url == "s2") listOf(s2e1) else listOf(s3e1)
        }
        assertEquals(ContinueTarget.Play(s3e1), target)
    }

    @Test
    fun allFinishedOpensTitle() = runBlocking {
        val first = episode(1)
        val map = mapOf(first.url to progress(first.url, 100, positionMs = 1_440_000))
        val target = ContinueLogic.resolve(details(), map, startSeason = 1) { listOf(first) }
        assertEquals(ContinueTarget.OpenTitle, target)
    }

    @Test
    fun seasonsToTrySkipFilmSeason() {
        val d = details(
            listOf(
                Season("Staffel 1", "s1", 1),
                Season("Filme", "films", null)
            )
        )
        val first = episode(1)
        val map = mapOf(first.url to progress(first.url, 100, positionMs = 1_440_000))
        assertEquals(listOf("s1"), ContinueLogic.seasonsToTry(d, map).map { it.url })
    }
}
