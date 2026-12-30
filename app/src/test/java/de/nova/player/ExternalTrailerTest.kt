package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalTrailer
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExternalTrailerTest {
    @Before fun setUp() { Net.apiTransport = null; TmdbClient.clearCache() }
    @After fun tearDown() { Net.apiTransport = null; TmdbClient.clearCache() }

    private fun movie(tmdbId: Int? = 949) = Details(
        title = "Heat", url = "https://filmo.to/movies/heat", source = SourceId.FILMO,
        kind = Kind.MOVIE, tmdbId = tmdbId
    )

    @Test fun shouldFetchExternalOnlyWithoutLocalLinkWhenEnabledAndOnline() {
        assertTrue(ExternalTrailer.shouldFetchExternal(null, true, false))
        assertTrue(ExternalTrailer.shouldFetchExternal("", true, false))
        assertFalse(ExternalTrailer.shouldFetchExternal("https://www.youtube.com/watch?v=abc123", true, false))
        assertFalse(ExternalTrailer.shouldFetchExternal(null, false, false))
        assertFalse(ExternalTrailer.shouldFetchExternal(null, true, true))
    }

    @Test fun movieTrailerUsesTmdbAndIsCached() = runBlocking {
        var requests = 0
        Net.apiTransport = { url, _, _ ->
            requests += 1
            assertTrue(url.contains("/movie/949/videos"))
            """{"results":[{"key":"officialDE","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        val trailer = ExternalTrailer()
        val local: suspend () -> ExternalIds? = { throw AssertionError("keine Kennungsauflösung nötig") }
        val first = trailer.load(Kind.MOVIE, movie(), null, local, TmdbClient("t"))
        val second = trailer.load(Kind.MOVIE, movie(), null, local, TmdbClient("t"))
        assertEquals("https://www.youtube.com/watch?v=officialDE", first)
        assertEquals(first, second)
        assertEquals(1, requests)
        trailer.clearCache()
    }

    @Test fun seriesWithoutTmdbIdReturnsNullWithoutRequest() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw AssertionError("kein Aufruf ohne Kennung") }
        var resolved = 0
        val trailer = ExternalTrailer()
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES
        )
        assertNull(
            trailer.load(Kind.SERIES, details, null, { resolved += 1; null }, TmdbClient("t"))
        )
        assertEquals(1, resolved)
        trailer.clearCache()
    }

    @Test fun animePrefersAniListAndFallsBackToTmdb() = runBlocking {
        var tmdbRequests = 0
        Net.apiTransport = { _, _, _ ->
            tmdbRequests += 1
            """{"results":[{"key":"tmdbTrailer","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        var anilistCalls = 0
        val trailer = ExternalTrailer(anilistTrailer = { id ->
            anilistCalls += 1
            assertEquals(16498, id)
            "https://www.youtube.com/watch?v=anilist123"
        })
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        assertEquals(
            "https://www.youtube.com/watch?v=anilist123",
            trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498, tmdb = 1429), { null }, TmdbClient("t"))
        )
        assertEquals(0, tmdbRequests)
        trailer.clearCache()
        val fallback = ExternalTrailer(anilistTrailer = { null })
        assertEquals(
            "https://www.youtube.com/watch?v=tmdbTrailer",
            fallback.load(Kind.ANIME, details, ExternalIds(mal = 16498, tmdb = 1429), { null }, TmdbClient("t"))
        )
        assertTrue(tmdbRequests >= 1)
        fallback.clearCache()
        trailer.clearCache()
    }

    @Test fun cancellationFromAniListIsRethrown() = runBlocking {
        val trailer = ExternalTrailer(anilistTrailer = { throw CancellationException("stop") })
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        try {
            trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null)
            throw AssertionError("Abbruch erwartet")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
        trailer.clearCache()
    }

    @Test fun cachedTrailerExpiresAfterTtl() = runBlocking {
        var clock = 10L
        var calls = 0
        Net.apiTransport = { _, _, _ ->
            calls += 1
            """{"results":[{"key":"officialDE","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        val trailer = ExternalTrailer(now = { clock })
        trailer.load(Kind.MOVIE, movie(), null, { null }, TmdbClient("t"))
        trailer.load(Kind.MOVIE, movie(), null, { null }, TmdbClient("t"))
        assertEquals(1, calls)
        clock += ExternalTrailer.TTL_MS + 1
        TmdbClient.clearCache()
        trailer.load(Kind.MOVIE, movie(), null, { null }, TmdbClient("t"))
        assertEquals(2, calls)
        trailer.clearCache()
    }
}
