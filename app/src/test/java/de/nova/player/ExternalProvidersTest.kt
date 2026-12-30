package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.ImdbGraphqlClient
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.Trailers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class ExternalProvidersTest {
    @Before fun setUp() {
        Net.apiTransport = null; Net.jsonTransport = null; TmdbClient.clearCache()
    }
    @After fun tearDown() {
        Net.apiTransport = null; Net.jsonTransport = null; TmdbClient.clearCache()
    }

    @Test fun youtubeWatchTrimsAndRejectsBadIds() {
        assertEquals("https://www.youtube.com/watch?v=LHtdKWJdif4", Trailers.youtubeWatch(" LHtdKWJdif4\t"))
        assertNull(Trailers.youtubeWatch(" kurz "))
        assertNull(Trailers.youtubeWatch("abc/def"))
    }

    @Test fun tmdbRecommendationsUseGermanTitlesAndOriginalAsAlternative() = runBlocking {
        var seen = ""
        Net.apiTransport = { url, _, _ ->
            seen = url
            """{"results":[
              {"id":1,"title":"Der Pate","original_title":"The Godfather","release_date":"1972-03-15"},
              {"id":2,"title":"","original_title":"Heat","release_date":"1995-12-15"}
            ]}"""
        }
        val list = TmdbClient("test-token").recommendations(238, Kind.MOVIE)
        assertTrue(seen.contains("/movie/238/recommendations?language=de-DE"))
        assertEquals(listOf("Der Pate", "Heat"), list.map { it.title })
        assertEquals(listOf("The Godfather"), list[0].alternativeTitles)
        assertEquals(1972, list[0].year)
    }

    @Test fun tmdbTrailerPrefersOfficialTrailerAndRetriesEnglish() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("language=de-DE") -> """{"results":[
                  {"key":"teaserDE123","site":"YouTube","type":"Teaser","official":true},
                  {"key":"trailerDE12","site":"YouTube","type":"Trailer","official":false}
                ]}"""
                else -> """{"results":[]}"""
            }
        }
        assertEquals(
            "https://www.youtube.com/watch?v=trailerDE12",
            TmdbClient("test-token").trailer(949, Kind.MOVIE)
        )
        val urls = mutableListOf<String>()
        TmdbClient.clearCache()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (url.contains("language=de-DE")) """{"results":[]}"""
            else """{"results":[{"key":"officialEN1","site":"YouTube","type":"Trailer","official":true}]}"""
        }
        assertEquals(
            "https://www.youtube.com/watch?v=officialEN1",
            TmdbClient("test-token").trailer(949, Kind.MOVIE)
        )
        assertEquals(2, urls.size)
        assertTrue(urls[1].contains("language=en-US"))
    }

    @Test fun tmdbTrailerReturnsNullWithoutYouTubeVideo() = runBlocking {
        Net.apiTransport = { _, _, _ ->
            """{"results":[{"key":"abc12345","site":"Vimeo","type":"Trailer","official":true}]}"""
        }
        assertNull(TmdbClient("test-token").trailer(949, Kind.MOVIE))
    }

    @Test fun imdbMoreLikeThisSendsClientHeadersAndReadsGermanTitles() = runBlocking {
        var headers = emptyMap<String, String>()
        var body = ""
        Net.jsonTransport = { url, h, json ->
            assertTrue(url == "https://api.graphql.imdb.com/")
            headers = h; body = json
            """{"data":{"title":{"moreLikeThisTitles":{"edges":[
              {"node":{"id":"tt11198330","titleText":{"text":"House of the Dragon"},"releaseYear":{"year":2022},"titleType":{"id":"tvSeries"}}},
              {"node":{"id":"tt0000001","titleText":{"text":"Ein Film"},"releaseYear":{"year":2000},"titleType":{"id":"movie"}}},
              {"node":{"id":"tt4574334","titleText":{"text":"Stranger Things"},"releaseYear":{"year":2016},"titleType":{"id":"tvSeries"}}}
            ]}}}}"""
        }
        val list = ImdbGraphqlClient().moreLikeThis("tt0944947", 20)
        assertEquals("imdb-web-next", headers["x-imdb-client-name"])
        assertEquals("DE", headers["x-imdb-user-country"])
        assertEquals("de-DE", headers["x-imdb-user-language"])
        assertTrue(body.contains("moreLikeThisTitles(first: 20)"))
        assertTrue(body.contains("tt0944947"))
        assertEquals(listOf("House of the Dragon", "Stranger Things"), list.map { it.title })
        assertEquals(2022, list[0].year)
    }

    @Test fun imdbInvalidIdMakesNoRequestAndErrorsThrow() = runBlocking {
        Net.jsonTransport = { _, _, _ -> throw AssertionError("kein Aufruf bei ungültiger ID") }
        assertTrue(ImdbGraphqlClient().moreLikeThis("bad").isEmpty())
        Net.jsonTransport = { _, _, _ -> """{"errors":[{"message":"blocked"}]}""" }
        try {
            ImdbGraphqlClient().moreLikeThis("tt0944947")
            throw AssertionError("Fehler erwartet")
        } catch (expected: IOException) {
            // erwartet
        }
    }

    @Test fun anilistRecommendationsReadEnglishPrimaryAndRomajiAlternative() = runBlocking {
        var body = ""
        Net.jsonTransport = { url, _, json ->
            assertTrue(url == "https://graphql.anilist.co")
            body = json
            """{"data":{"Media":{"recommendations":{"nodes":[
              {"rating":2948,"mediaRecommendation":{"idMal":37521,"title":{"romaji":"VINLAND SAGA","english":"Vinland Saga","native":"ヴィンランド・サガ"},"format":"TV","startDate":{"year":2019}}},
              {"rating":100,"mediaRecommendation":{"idMal":1,"title":{"romaji":"Lied","english":null,"native":null},"format":"MUSIC","startDate":{"year":2020}}}
            ]}}}}"""
        }
        val list = AniListClient().recommendations(16498)
        assertTrue(body.contains("\"idMal\":16498"))
        assertEquals(1, list.size)
        assertEquals("Vinland Saga", list[0].title)
        assertTrue(list[0].alternativeTitles.contains("VINLAND SAGA"))
        assertEquals(2019, list[0].year)
    }

    @Test fun anilistTrailerTrimsIdAndRejectsNonYouTube() = runBlocking {
        Net.jsonTransport = { _, _, _ ->
            """{"data":{"Media":{"trailer":{"id":"LHtdKWJdif4\t","site":"youtube"}}}}"""
        }
        assertEquals(
            "https://www.youtube.com/watch?v=LHtdKWJdif4",
            AniListClient().trailer(16498)
        )
        Net.jsonTransport = { _, _, _ ->
            """{"data":{"Media":{"trailer":{"id":"x123456","site":"dailymotion"}}}}"""
        }
        assertNull(AniListClient().trailer(16498))
        Net.jsonTransport = { _, _, _ -> """{"errors":[{"message":"rate limited"}]}""" }
        try {
            AniListClient().trailer(16498)
            throw AssertionError("Fehler erwartet")
        } catch (expected: IOException) {
            // erwartet
        }
    }
}
