package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalTrailer
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun shouldFetchExternalOnlyWithoutDirectSourceTrailerWhenEnabledAndOnline() {
        assertTrue(ExternalTrailer.shouldFetchExternal(null, true, false))
        assertTrue(ExternalTrailer.shouldFetchExternal("", true, false))
        assertTrue(ExternalTrailer.shouldFetchExternal("https://anime-seite.test/titel", true, false))
        assertFalse(ExternalTrailer.shouldFetchExternal("https://www.youtube.com/watch?v=abc123", true, false))
        assertFalse(ExternalTrailer.shouldFetchExternal(null, false, false))
        assertFalse(ExternalTrailer.shouldFetchExternal("https://anime-seite.test/titel", false, false))
        assertFalse(ExternalTrailer.shouldFetchExternal(null, true, true))
    }

    @Test fun sourcePageVideoWinsOverExternalTrailer() = runBlocking {
        var extracted = 0
        var external = 0
        val link = ExternalTrailer().pickTrailer(
            local = "https://anime-seite.test/trailer",
            externalEnabled = true,
            offline = false,
            extractLocal = { page ->
                extracted += 1
                assertEquals("https://anime-seite.test/trailer", page)
                "https://www.youtube.com/watch?v=fromPage1"
            },
            loadExternal = {
                external += 1
                "https://www.youtube.com/watch?v=external"
            }
        )
        assertEquals("https://www.youtube.com/watch?v=fromPage1", link)
        assertEquals(1, extracted)
        assertEquals(0, external)
    }

    @Test fun externalTrailerReplacesAnimePageWithoutEmbeddedVideo() = runBlocking {
        val link = ExternalTrailer().pickTrailer(
            local = "https://anime-seite.test/trailer",
            externalEnabled = true,
            offline = false,
            extractLocal = { null },
            loadExternal = { "https://www.youtube.com/watch?v=anilist123" }
        )
        assertEquals("https://www.youtube.com/watch?v=anilist123", link)
    }

    @Test fun sourcePageStaysFallbackWithoutExternalTrailer() = runBlocking {
        val page = ExternalTrailer().pickTrailer(
            local = "https://anime-seite.test/trailer",
            externalEnabled = true,
            offline = false,
            extractLocal = { null },
            loadExternal = { null }
        )
        assertEquals("https://anime-seite.test/trailer", page)
        val off = ExternalTrailer().pickTrailer(
            local = "https://anime-seite.test/trailer",
            externalEnabled = false,
            offline = false,
            extractLocal = { null },
            loadExternal = { throw AssertionError("kein externer Aufruf bei aus") }
        )
        assertEquals("https://anime-seite.test/trailer", off)
        val offline = ExternalTrailer().pickTrailer(
            local = "https://anime-seite.test/trailer",
            externalEnabled = true,
            offline = true,
            extractLocal = { throw AssertionError("keine Seitensuche offline") },
            loadExternal = { throw AssertionError("kein externer Aufruf offline") }
        )
        assertEquals("https://anime-seite.test/trailer", offline)
    }

    @Test fun directSourceVideoMakesNoExternalRequest() = runBlocking {
        val link = ExternalTrailer().pickTrailer(
            local = "https://www.youtube.com/watch?v=source123",
            externalEnabled = true,
            offline = false,
            extractLocal = { throw AssertionError("keine Seitensuche bei Video") },
            loadExternal = { throw AssertionError("kein externer Aufruf bei Quellvideo") }
        )
        assertEquals("https://www.youtube.com/watch?v=source123", link)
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

    @Test fun pageVideoIsCachedForRepeatedClicks() = runBlocking {
        var clock = 10L
        var extracted = 0
        val trailer = ExternalTrailer(now = { clock })
        val local = "https://anime-seite.test/trailer"
        val extract: suspend (String) -> String? = {
            extracted += 1
            "https://www.youtube.com/watch?v=fromPage1"
        }
        val external: suspend () -> String? = { throw AssertionError("kein externer Aufruf") }
        assertEquals(
            "https://www.youtube.com/watch?v=fromPage1",
            trailer.pickTrailer(local, true, false, extract, external)
        )
        assertEquals(
            "https://www.youtube.com/watch?v=fromPage1",
            trailer.pickTrailer(local, true, false, extract, external)
        )
        assertEquals(1, extracted)
        clock += ExternalTrailer.PAGE_TTL_MS + 1
        trailer.pickTrailer(local, true, false, extract, external)
        assertEquals(2, extracted)
        trailer.clearCache()
    }

    @Test fun emptyPageVideoIsCachedOnlyBriefly() = runBlocking {
        var clock = 10L
        var extracted = 0
        var external = 0
        val trailer = ExternalTrailer(now = { clock })
        val local = "https://anime-seite.test/trailer"
        val extract: suspend (String) -> String? = {
            extracted += 1
            null
        }
        val externalLink: suspend () -> String? = {
            external += 1
            "https://www.youtube.com/watch?v=external"
        }
        assertEquals(
            "https://www.youtube.com/watch?v=external",
            trailer.pickTrailer(local, true, false, extract, externalLink)
        )
        // Within the short miss time the page is not read again.
        assertEquals(local, trailer.pickTrailer(local, false, false, extract, externalLink))
        assertEquals(1, extracted)
        assertEquals(1, external)
        assertEquals(
            "https://www.youtube.com/watch?v=external",
            trailer.pickTrailer(local, true, false, extract, externalLink)
        )
        assertEquals(1, extracted)
        assertEquals(2, external)
        // After that short time the page is tried again.
        clock += ExternalTrailer.PAGE_MISS_TTL_MS + 1
        trailer.pickTrailer(local, true, false, extract, externalLink)
        assertEquals(2, extracted)
        trailer.clearCache()
    }

    @Test fun failedPageFetchIsNotCachedAndTriedAgainOnNextClick() = runBlocking {
        var clock = 10L
        var extracted = 0
        var fail = true
        val trailer = ExternalTrailer(now = { clock })
        val local = "https://anime-seite.test/trailer"
        val extract: suspend (String) -> String? = {
            extracted += 1
            if (fail) throw IllegalStateException("HTTP 403")
            "https://www.youtube.com/watch?v=afterRetry"
        }
        val noExternal: suspend () -> String? = { null }
        // A failed page fetch is an error, not an empty page. No page fallback.
        assertNull(trailer.pickTrailer(local, false, false, extract, noExternal))
        assertEquals(1, extracted)
        // The next click within the empty-page time tries the page again.
        clock += 1_000L
        assertEquals(
            "https://www.youtube.com/watch?v=external",
            trailer.pickTrailer(
                local, true, false, extract,
                { "https://www.youtube.com/watch?v=external" }
            )
        )
        assertEquals(2, extracted)
        // When the page works again, its video is found and cached.
        fail = false
        assertEquals(
            "https://www.youtube.com/watch?v=afterRetry",
            trailer.pickTrailer(local, false, false, extract, noExternal)
        )
        assertEquals(3, extracted)
        trailer.pickTrailer(local, false, false, extract, noExternal)
        assertEquals(3, extracted)
        trailer.clearCache()
    }

    @Test fun slowPageStartsExternalLookupInParallel() = runBlocking {
        // The page waits for the external lookup. Only a parallel start
        // completes both without a deadlock.
        val gate = CompletableDeferred<Unit>()
        val trailer = ExternalTrailer(externalGraceMs = 20L)
        val link = withTimeout(5_000) {
            trailer.pickTrailer(
                local = "https://anime-seite.test/trailer",
                externalEnabled = true,
                offline = false,
                extractLocal = { gate.await(); null },
                loadExternal = { gate.complete(Unit); "https://www.youtube.com/watch?v=external" }
            )
        }
        assertEquals("https://www.youtube.com/watch?v=external", link)
        trailer.clearCache()
    }

    @Test fun slowPageVideoWinsAndStopsEarlyExternalLookup() = runBlocking {
        val externalStarted = CompletableDeferred<Unit>()
        var externalStopped = false
        val trailer = ExternalTrailer(externalGraceMs = 20L)
        val link = withTimeout(5_000) {
            trailer.pickTrailer(
                local = "https://anime-seite.test/trailer",
                externalEnabled = true,
                offline = false,
                extractLocal = {
                    externalStarted.await()
                    "https://www.youtube.com/watch?v=pageVideo"
                },
                loadExternal = {
                    externalStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        externalStopped = true
                    }
                }
            )
        }
        assertEquals("https://www.youtube.com/watch?v=pageVideo", link)
        assertTrue(externalStopped)
        trailer.clearCache()
    }

    @Test fun anilistErrorIsNotCachedAndRetriedOnNextClick() = runBlocking {
        var clock = 10L
        var calls = 0
        var fail = true
        val trailer = ExternalTrailer(
            anilistTrailer = {
                calls += 1
                if (fail) throw IllegalStateException("HTTP 503")
                "https://www.youtube.com/watch?v=afterRetry"
            },
            now = { clock }
        )
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        val error = runCatching {
            trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null)
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals(1, calls)
        clock += 1_000L
        fail = false
        assertEquals(
            "https://www.youtube.com/watch?v=afterRetry",
            trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null)
        )
        assertEquals(2, calls)
        trailer.clearCache()
    }

    @Test fun externalMissIsCachedBriefly() = runBlocking {
        var clock = 10L
        var anilistCalls = 0
        val trailer = ExternalTrailer(
            anilistTrailer = { anilistCalls += 1; null },
            now = { clock }
        )
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        assertNull(trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null))
        assertNull(trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null))
        assertEquals(1, anilistCalls)
        clock += ExternalTrailer.MISS_TTL_MS + 1
        assertNull(trailer.load(Kind.ANIME, details, ExternalIds(mal = 16498), { null }, null))
        assertEquals(2, anilistCalls)
        trailer.clearCache()
    }
}
