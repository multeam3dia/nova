package de.nova.player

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
            assertTrue(url.contains("episodeLength=1400"))
            """{"found":true,"results":[{"interval":{"startTime":10.0,"endTime":100.0},"skipType":"op","skipId":"1","episodeLength":1400.0}]}"""
        }
        val stamps = AniSkipProvider().fetch(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1_400_000, null, null, 52299))
        assertEquals(listOf(SkipStamp(SkipType.OPENING, 10_000, 100_000)), stamps)
    }

    @Test
    fun theIntroDbUsesTmdbIdAndMapsAllSegments() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.startsWith("https://api.theintrodb.org/v4/media?tmdb_id=5&season=1&episode=2"))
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
