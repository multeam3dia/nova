package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.skip.AniSkipProvider
import de.nova.player.skip.AnimeSkipProvider
import de.nova.player.skip.IntroDbProvider
import de.nova.player.skip.SkipQuery
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipType
import de.nova.player.skip.TheIntroDbProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SkipProvidersTest {

    @Before
    fun setUp() {
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    @After
    fun tearDown() {
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    @Test
    fun aniSkipNeedsMalIdAndAnime() = runBlocking {
        var calls = 0
        Net.apiTransport = { _, _, _ -> calls++; """{"found":false,"results":[]}""" }
        val provider = AniSkipProvider()
        val base = SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null)
        assertTrue(provider.fetch(base).isEmpty())
        assertEquals(0, calls)
        assertTrue(provider.fetch(base.copy(kind = Kind.SERIES, malId = 52299)).isEmpty())
        assertEquals(0, calls)
        provider.fetch(base.copy(malId = 52299))
        assertEquals(1, calls)
    }

    @Test
    fun aniSkipUsesMappedMalEpisode() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.aniskip.com/v2/skip-times/25777/3?"))
            """{"found":false,"results":[]}"""
        }
        val stamps = AniSkipProvider().fetch(
            SkipQuery("key", "X", null, Kind.ANIME, 2, 1, 26, 1_400_000, null, null, 25777, 3)
        )
        assertTrue(stamps.isEmpty())
    }

    @Test
    fun aniSkipMapsIntervals() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.aniskip.com/v2/skip-times/52299/1?"))
            assertTrue(url.contains("types[]=op"))
            assertTrue(url.contains("episodeLength=0"))
            """{"found":true,"results":[{"interval":{"startTime":10.0,"endTime":100.0},"skipType":"op","skipId":"1","episodeLength":1400.0}]}"""
        }
        val stamps = AniSkipProvider().fetch(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, 52299))
        assertEquals(listOf(SkipStamp(SkipType.OPENING, 10_000, 100_000)), stamps)
    }

    @Test
    fun aniSkipSelectsClosestReleaseWithoutLengthFilter() = runBlocking {
        var calls = 0
        Net.apiTransport = { url, _, _ ->
            calls++
            assertTrue(url.contains("episodeLength=0"))
            """{"found":true,"results":[
                {"interval":{"startTime":32.0,"endTime":110.0},"skipType":"op","episodeLength":1416.0},
                {"interval":{"startTime":2.0,"endTime":92.0},"skipType":"recap","episodeLength":1389.1}
            ]}"""
        }
        val stamps = AniSkipProvider().fetch(
            SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, 52299)
        )
        assertEquals(
            listOf(
                SkipStamp(SkipType.RECAP, 2_000, 92_000),
                SkipStamp(SkipType.OPENING, 32_000, 110_000)
            ),
            stamps
        )
        assertEquals(1, calls)
    }

    @Test
    fun aniSkipFallsBackWhenOneReleaseDoesNotFitAndMergesByType() = runBlocking {
        val urls = ArrayList<String>()
        Net.apiTransport = { url, _, _ ->
            urls.add(url)
            if (url.contains("episodeLength=0")) {
                """{"found":true,"results":[
                    {"interval":{"startTime":32.0,"endTime":110.0},"skipType":"op","episodeLength":1416.0},
                    {"interval":{"startTime":1290.0,"endTime":1375.0},"skipType":"ed","episodeLength":1389.0}
                ]}"""
            } else {
                """{"found":true,"results":[
                    {"interval":{"startTime":1292.0,"endTime":1375.0},"skipType":"ed","episodeLength":1416.0},
                    {"interval":{"startTime":32.0,"endTime":110.0},"skipType":"op","episodeLength":1416.0}
                ]}"""
            }
        }
        val stamps = AniSkipProvider().fetch(
            SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1_422_000, null, null, 52299)
        )
        assertEquals(
            listOf(
                SkipStamp(SkipType.OPENING, 32_000, 110_000),
                SkipStamp(SkipType.ENDING, 1_292_000, 1_375_000)
            ),
            stamps
        )
        assertEquals(2, urls.size)
        assertTrue(urls[0].contains("episodeLength=0"))
        assertTrue(urls[1].contains("episodeLength=1422"))
    }

    @Test
    fun aniSkipFallsBackToActualLengthWhenNoReleaseFits() = runBlocking {
        val urls = ArrayList<String>()
        Net.apiTransport = { url, _, _ ->
            urls.add(url)
            if (url.contains("episodeLength=0")) {
                """{"found":true,"results":[
                    {"interval":{"startTime":32.0,"endTime":110.0},"skipType":"op","episodeLength":1416.0}
                ]}"""
            } else {
                """{"found":true,"results":[
                    {"interval":{"startTime":13.9,"endTime":115.9},"skipType":"op","episodeLength":1455.2}
                ]}"""
            }
        }
        val stamps = AniSkipProvider().fetch(
            SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1_440_000, null, null, 52299)
        )
        assertEquals(listOf(SkipStamp(SkipType.OPENING, 13_900, 115_900)), stamps)
        assertEquals(2, urls.size)
        assertTrue(urls[0].contains("episodeLength=0"))
        assertTrue(urls[1].contains("episodeLength=1440"))
    }

    @Test
    fun aniSkipTreats404AsNoTimes() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw HttpError(404, "https://api.aniskip.com") }
        val stamps = AniSkipProvider().fetch(
            SkipQuery("key", "X", null, Kind.ANIME, 2, 17, 46, 1_440_000, null, null, 235, 46)
        )
        assertTrue(stamps.isEmpty())
    }

    @Test
    fun theIntroDbUsesTmdbIdAndMapsAllSegments() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.theintrodb.org/v4/media?tmdb_id=5&season=1&episode=2"))
            assertTrue(url.contains("duration_ms=1400000"))
            """{"intro":{"start_ms":1000,"end_ms":5000},"credits":{"start_sec":100.0,"end_sec":110.0},"recap":{"start_ms":6000,"end_ms":9000},"preview":{"start_ms":120000,"end_ms":125000}}"""
        }
        val stamps = TheIntroDbProvider().fetch(SkipQuery("key", "X", null, Kind.SERIES, 1, 2, 2, 1_400_000, "tt1", 5, null))
        assertEquals(
            listOf(
                SkipStamp(SkipType.INTRO, 1_000, 5_000),
                SkipStamp(SkipType.RECAP, 6_000, 9_000),
                SkipStamp(SkipType.CREDITS, 100_000, 110_000),
                SkipStamp(SkipType.PREVIEW, 120_000, 125_000)
            ),
            stamps
        )
    }

    @Test
    fun theIntroDbUsesMappedTmdbSeasonAndEpisode() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.theintrodb.org/v4/media?tmdb_id=30983&season=1&episode=46"))
            """{"intro":{"start_ms":1000,"end_ms":5000}}"""
        }
        val stamps = TheIntroDbProvider().fetch(
            SkipQuery(
                "key", "Detektiv Conan", 1996, Kind.ANIME, 2, 17, 46, 1_400_000,
                "tt0131179", 30983, 235, tmdbSeason = 1, tmdbEpisode = 46
            )
        )
        assertEquals(listOf(SkipStamp(SkipType.INTRO, 1_000, 5_000)), stamps)
    }

    @Test
    fun theIntroDbKeepsNoSubmissions404AsNoTimes() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw HttpError(404, "https://api.theintrodb.org/v4/media") }
        val stamps = TheIntroDbProvider().fetch(
            SkipQuery("key", "X", null, Kind.SERIES, 1, 2, 2, 1_400_000, "tt1", 5, null)
        )
        assertTrue(stamps.isEmpty())
    }

    @Test
    fun theIntroDbOmitsMissingDuration() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.theintrodb.org/v4/media?imdb_id=tt1"))
            assertTrue(!url.contains("duration_ms"))
            """{"intro":{"start_ms":1000,"end_ms":5000}}"""
        }
        val stamps = TheIntroDbProvider().fetch(
            SkipQuery("key", "X", null, Kind.MOVIE, 0, 0, 0, 0, "tt1", null, null)
        )
        assertEquals(listOf(SkipStamp(SkipType.INTRO, 1_000, 5_000)), stamps)
    }

    @Test
    fun introDbUsesMappedTvdbSeasonAndEpisode() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.introdb.app/segments?imdb_id=tt1&season=2&episode=18"))
            """{"outro":{"start_ms":90000,"end_ms":95000,"confidence":0.9}}"""
        }
        val stamps = IntroDbProvider().fetch(
            SkipQuery(
                "key", "X", null, Kind.ANIME, 2, 17, 46, 1_400_000,
                "tt1", 30983, 235, tvdbSeason = 2, tvdbEpisode = 18
            )
        )
        assertEquals(listOf(SkipStamp(SkipType.ENDING, 90_000, 95_000)), stamps)
    }

    @Test
    fun introDbSkipsLowConfidenceAndUsesFallbackIds() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.introdb.app/segments?imdb_id=tt1&season=1&episode=2"))
            """{"intro":{"start_ms":1000,"end_ms":5000,"confidence":0.4},"recap":{"start_sec":10.0,"end_sec":20.0},"outro":{"start_ms":90000,"end_ms":95000,"confidence":0.9}}"""
        }
        val stamps = IntroDbProvider().fetch(SkipQuery("key", "X", null, Kind.SERIES, 1, 2, 2, 1_400_000, "tt1", 5, null))
        assertEquals(listOf(SkipStamp(SkipType.RECAP, 10_000, 20_000), SkipStamp(SkipType.ENDING, 90_000, 95_000)), stamps)
    }

    @Test
    fun animeSkipDisabledWithoutClientId() = runBlocking {
        var calls = 0
        Net.jsonTransport = { _, _, _ -> calls++; "{}" }
        val query = SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null)
        assertTrue(AnimeSkipProvider { "" }.fetch(query).isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun animeSkipDoesNotCacheErrorResponses() = runBlocking {
        var calls = 0
        Net.jsonTransport = { _, _, _ ->
            calls++
            """{"errors":[{"message":"boom"}]}"""
        }
        val provider = AnimeSkipProvider { "client-123" }
        val query = SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null)
        assertTrue(runCatching { provider.fetch(query) }.isFailure)
        assertTrue(runCatching { provider.fetch(query) }.isFailure)
        assertEquals(2, calls)
    }

    @Test
    fun animeSkipUsesClientIdAndMapsTimestamps() = runBlocking {
        Net.jsonTransport = { url, headers, json ->
            assertEquals("https://api.anime-skip.com/graphql", url)
            assertEquals("client-123", headers["X-Client-ID"])
            assertTrue(json.contains("searchShows"))
            """{"data":{"searchShows":[{"name":"Solo Leveling","originalName":null,"seasonCount":1,"episodeCount":1,"baseDuration":24.0,"episodes":[{"number":"1","absoluteNumber":"1","season":"1","timestamps":[{"at":10.0,"type":{"name":"Intro"}},{"at":40.0,"type":{"name":"Recap"}},{"at":1300.0,"type":{"name":"Credits"}}]}]}]}}"""
        }
        val stamps = AnimeSkipProvider { "client-123" }.fetch(SkipQuery("key", "Solo Leveling", 2024, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, null))
        assertEquals(
            listOf(
                SkipStamp(SkipType.INTRO, 10_000, 40_000),
                SkipStamp(SkipType.RECAP, 40_000, 1_300_000),
                SkipStamp(SkipType.CREDITS, 1_300_000, 1_400_000)
            ),
            stamps
        )
    }
}
