package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ExternalSimilar
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.ExternalTitle
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class ExternalSimilarTest {
    @Before fun setUp() { Net.apiTransport = null; TmdbClient.clearCache() }
    @After fun tearDown() { Net.apiTransport = null; TmdbClient.clearCache() }

    private fun movieDetails(tmdbId: Int? = 949) = Details(
        title = "Heat", url = "https://filmo.to/movies/heat", source = SourceId.FILMO,
        kind = Kind.MOVIE, tmdbId = tmdbId
    )

    private fun card(title: String, kind: Kind = Kind.MOVIE, source: SourceId = SourceId.FILMO) =
        Card(title, "https://example.test/$title", null, source, kind)

    private val noIds: suspend () -> ExternalIds? = { null }

    @Test fun movieUsesTmdbRecommendationsAndKeepsOnlyPlayableTitles() = runBlocking {
        var url = ""
        Net.apiTransport = { u, _, _ ->
            url = u
            """{"results":[{"id":1,"title":"Der Pate","release_date":"1972-03-15"},{"id":2,"title":"Fremder Film","release_date":"2001-01-01"}]}"""
        }
        val similar = ExternalSimilar(
            search = { id, query ->
                if (id == SourceId.FILMO && query == "Der Pate") listOf(card("Der Pate"))
                else emptyList()
            }
        )
        val result = similar.load(Kind.MOVIE, movieDetails(), null, noIds, TmdbClient("t"), true)
        assertTrue(url.contains("https://api.themoviedb.org/3/movie/949/recommendations?language=de-DE"))
        assertEquals(listOf("Der Pate"), result.map { it.title })
        similar.clearCache()
    }

    @Test fun movieResolvesTmdbIdOnlyWhenMissing() = runBlocking {
        var resolved = 0
        Net.apiTransport = { _, _, _ -> """{"results":[]}""" }
        val similar = ExternalSimilar(search = { _, _ -> emptyList() })
        val result = similar.load(
            Kind.MOVIE, movieDetails(tmdbId = null), null,
            resolveIds = { resolved += 1; ExternalIds(tmdb = 949) },
            tmdb = TmdbClient("t"), extraMovieSource = false
        )
        assertTrue(result.isEmpty())
        assertEquals(1, resolved)
        similar.clearCache()
    }

    @Test fun seriesFallsBackToTmdbWhenImdbFails() = runBlocking {
        var tmdbUrl = ""
        Net.apiTransport = { u, _, _ ->
            tmdbUrl = u
            """{"results":[{"id":1,"name":"Barbaren","first_air_date":"2020-10-23"}]}"""
        }
        var imdbCalled = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ -> imdbCalled += 1; throw IOException("imdb down") },
            search = { id, query ->
                if (id == SourceId.SERIENSTREAM && query == "Barbaren")
                    listOf(card("Barbaren", Kind.SERIES, SourceId.SERIENSTREAM))
                else emptyList()
            }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        val result = similar.load(
            Kind.SERIES, details, ExternalIds(imdb = "tt5753856", tmdb = 70523),
            noIds, TmdbClient("t"), false
        )
        assertEquals(1, imdbCalled)
        assertTrue(tmdbUrl.contains("/tv/70523/recommendations?language=de-DE"))
        assertEquals(listOf("Barbaren"), result.map { it.title })
        similar.clearCache()
    }

    @Test fun animeUsesAniListWithMalIdAndNeedsMalId() = runBlocking {
        var anilistCalls = 0
        var searchCalls = 0
        val similar = ExternalSimilar(
            anilistRecommendations = { id, _ ->
                anilistCalls += 1
                assertEquals(16498, id)
                listOf(ExternalTitle("One Piece", 1999))
            },
            search = { id, query ->
                searchCalls += 1
                if (id == SourceId.ANIWORLD && query == "One Piece")
                    listOf(card("One Piece", Kind.ANIME, SourceId.ANIWORLD))
                else emptyList()
            }
        )
        val details = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/attack-on-titan",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        val empty = similar.load(Kind.ANIME, details, null, noIds, null, false)
        assertTrue(empty.isEmpty())
        assertEquals(0, anilistCalls)
        assertEquals(0, searchCalls)
        val found = similar.load(Kind.ANIME, details, ExternalIds(mal = 16498), noIds, null, false)
        assertEquals(listOf("One Piece"), found.map { it.title })
        assertEquals(1, anilistCalls)
        similar.clearCache()
    }

    @Test fun providerCancellationIsRethrownAndOwnTitleIsDropped() = runBlocking {
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ -> throw CancellationException("stop") },
            search = { _, _ -> emptyList() }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        try {
            similar.load(Kind.SERIES, details, null, noIds, null, false)
            throw AssertionError("Abbruch erwartet")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
        val own = ExternalSimilar(
            anilistRecommendations = { _, _ ->
                listOf(ExternalTitle("Attack on Titan"), ExternalTitle("Attack on Titan"), ExternalTitle("One Piece"))
            },
            search = { _, query ->
                listOf(card(query, Kind.ANIME, SourceId.ANIWORLD))
            }
        )
        val anime = Details(
            title = "Attack on Titan", url = "https://aniworld.to/anime/aot",
            source = SourceId.ANIWORLD, kind = Kind.ANIME
        )
        val result = own.load(Kind.ANIME, anime, ExternalIds(mal = 16498), noIds, null, false)
        assertEquals(listOf("One Piece"), result.map { it.title })
        own.clearCache()
    }

    @Test fun resultIsCachedUntilTtl() = runBlocking {
        var clock = 1_000L
        var providerCalls = 0
        var searches = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ ->
                providerCalls += 1
                listOf(ExternalTitle("Barbaren"))
            },
            search = { _, _ ->
                searches += 1
                listOf(card("Barbaren", Kind.SERIES, SourceId.SERIENSTREAM))
            },
            now = { clock }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        val first = similar.load(Kind.SERIES, details, null, noIds, null, false)
        val second = similar.load(Kind.SERIES, details, null, noIds, null, false)
        assertEquals(first, second)
        assertEquals(1, providerCalls)
        assertEquals(1, searches)
        clock += ExternalSimilar.TTL_MS + 1
        similar.load(Kind.SERIES, details, null, noIds, null, false)
        assertEquals(2, providerCalls)
        similar.clearCache()
    }

    @Test fun emptyResultIsCachedBriefly() = runBlocking {
        var clock = 1_000L
        var providerCalls = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ ->
                providerCalls += 1
                listOf(ExternalTitle("Nicht im Bestand"))
            },
            search = { _, _ -> emptyList() },
            now = { clock }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        assertTrue(similar.load(Kind.SERIES, details, null, noIds, null, false).isEmpty())
        assertTrue(similar.load(Kind.SERIES, details, null, noIds, null, false).isEmpty())
        assertEquals(1, providerCalls)
        clock += ExternalSimilar.MISS_TTL_MS + 1
        similar.load(Kind.SERIES, details, null, noIds, null, false)
        assertEquals(2, providerCalls)
        similar.clearCache()
    }

    @Test fun providerFailureIsNotCachedAsEmpty() = runBlocking {
        var calls = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ ->
                calls += 1
                throw IOException("offline")
            },
            search = { _, _ -> emptyList() }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        assertTrue(similar.load(Kind.SERIES, details, null, noIds, null, false).isEmpty())
        assertTrue(similar.load(Kind.SERIES, details, null, noIds, null, false).isEmpty())
        assertEquals(2, calls)
        similar.clearCache()
    }

    @Test fun catalogFailureIsNotCachedAsEmpty() = runBlocking {
        var providerCalls = 0
        var searchCalls = 0
        val similar = ExternalSimilar(
            imdbMoreLikeThis = { _, _ ->
                providerCalls += 1
                listOf(ExternalTitle("Barbaren"))
            },
            search = { id, query ->
                searchCalls += 1
                if (searchCalls == 1) throw IOException("Bestand offline")
                if (id == SourceId.SERIENSTREAM && query == "Barbaren")
                    listOf(card("Barbaren", Kind.SERIES, SourceId.SERIENSTREAM))
                else emptyList()
            }
        )
        val details = Details(
            title = "Dark", url = "https://serienstream.to/serie/dark",
            source = SourceId.SERIENSTREAM, kind = Kind.SERIES, imdbId = "tt5753856"
        )
        assertTrue(similar.load(Kind.SERIES, details, null, noIds, null, false).isEmpty())
        val retry = similar.load(Kind.SERIES, details, null, noIds, null, false)
        assertEquals(listOf("Barbaren"), retry.map { it.title })
        assertEquals(2, providerCalls)
        assertEquals(2, searchCalls)
        similar.clearCache()
    }
}
