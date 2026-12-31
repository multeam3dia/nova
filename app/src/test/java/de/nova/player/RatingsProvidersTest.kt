package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.ImdbGraphqlClient
import de.nova.player.metadata.TmdbClient
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatingsProvidersTest {

    @Before
    fun setUp() {
        Net.apiTransport = null
        Net.jsonTransport = null
        TmdbClient.clearCache()
    }

    @After
    fun tearDown() {
        Net.apiTransport = null
        Net.jsonTransport = null
        TmdbClient.clearCache()
    }

    @Test
    fun tmdbRatingReadsVoteAverageAndCount() = runBlocking {
        var seen = ""
        Net.apiTransport = { url, _, _ ->
            seen = url
            """{"vote_average":8.2,"vote_count":20000}"""
        }
        val rating = TmdbClient("t").rating(1429, Kind.SERIES)
        assertEquals(8.2, rating?.value ?: 0.0, 0.0001)
        assertEquals(20000, rating?.count)
        assertTrue(seen.contains("/tv/1429?"))
        assertTrue(seen.contains("language=de-DE"))
    }

    @Test
    fun tmdbRatingWithoutVotesIsNull() = runBlocking {
        Net.apiTransport = { _, _, _ -> """{"vote_average":0.0,"vote_count":0}""" }
        assertNull(TmdbClient("t").rating(1429, Kind.MOVIE))
    }

    @Test
    fun imdbRatingReadsSummary() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url == "https://api.graphql.imdb.com/")
            body = json
            """{"data":{"title":{"ratingsSummary":{"aggregateRating":8.7,"voteCount":2123456}}}}"""
        }
        val rating = ImdbGraphqlClient().rating("tt0944947")
        assertEquals(8.7, rating?.value ?: 0.0, 0.0001)
        assertEquals(2123456, rating?.count)
        assertTrue(body.contains("ratingsSummary"))

        Net.jsonTransport = { _, _, _ -> """{"errors":[{"message":"x"}]}""" }
        try {
            ImdbGraphqlClient().rating("tt0944947")
            throw AssertionError("Fehler erwartet")
        } catch (expected: IOException) {
            // erwartet
        }
    }

    @Test
    fun anilistRatingReadsAverageScore() = runBlocking {
        var body = ""
        Net.jsonTransport = { _, _, json ->
            body = json
            """{"data":{"Media":{"averageScore":84}}}"""
        }
        assertEquals(84, AniListClient().rating(16498))
        assertTrue(body.contains("averageScore"))
        Net.jsonTransport = { _, _, _ -> """{"data":{"Media":{"averageScore":null}}}""" }
        assertNull(AniListClient().rating(16498))
    }
}
