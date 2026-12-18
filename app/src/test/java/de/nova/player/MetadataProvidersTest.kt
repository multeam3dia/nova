package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.metadata.ImdbSuggestionClient
import de.nova.player.metadata.MdbListAuth
import de.nova.player.metadata.MdbListClient
import de.nova.player.metadata.MediaType
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MetadataProvidersTest {

    @Before
    fun setUp() {
        Net.transport = null
        Net.apiTransport = null
    }

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
    }

    @Test
    fun imdbSuggestionMapsTitlesAndSkipsPeople() = runBlocking {
        var seen = ""
        Net.transport = { url ->
            seen = url
            """{"d":[{"id":"tt5753856","l":"Dark","y":2017,"qid":"tvSeries"},{"id":"nm123","l":"Dark","qid":"name"},{"id":"tt0000002","l":"Dark","y":2020,"qid":"movie"}]}"""
        }
        val list = ImdbSuggestionClient().search("Dark")
        assertTrue(seen.contains("/suggestion/titles/x/dark.json"))
        assertEquals(listOf("tt5753856", "tt0000002"), list.map { it.ids.imdb })
        assertEquals(listOf(MediaType.SHOW, MediaType.MOVIE), list.map { it.type })
    }

    @Test
    fun mdbListSearchParsesIdsAndSendsKey() = runBlocking {
        var seen = ""
        Net.apiTransport = { url, _, _ ->
            seen = url
            """{"search":[{"title":"Solo Leveling","year":2024,"type":"show","ids":{"imdbid":"tt21209876","tmdbid":127532,"traktid":1,"malid":52299,"tvdbid":null}}],"total":1}"""
        }
        val list = MdbListClient(MdbListAuth.ApiKey("test-key")).search("Solo Leveling")
        assertTrue(seen.contains("/search/any?"))
        assertTrue(seen.contains("query=Solo%20Leveling"))
        assertTrue(seen.contains("limit=10"))
        assertTrue(seen.contains("apikey=test-key"))
        assertEquals(52299, list.single().ids.mal)
        assertEquals(127532, list.single().ids.tmdb)
    }

    @Test
    fun mdbListOAuthUsesBearerHeader() = runBlocking {
        var seenUrl = ""
        var seenHeaders: Map<String, String> = emptyMap()
        Net.apiTransport = { url, headers, _ ->
            seenUrl = url
            seenHeaders = headers
            """{"search":[{"title":"Dark","year":2017,"type":"show","ids":{"imdbid":"tt5753856","malid":null}}],"total":1}"""
        }
        val list = MdbListClient(MdbListAuth.Bearer("oauth-token")).search("Dark")
        assertEquals("tt5753856", list.single().ids.imdb)
        assertEquals("Bearer oauth-token", seenHeaders["Authorization"])
        assertFalse(seenUrl.contains("apikey"))
        assertFalse(seenUrl.contains("oauth-token"))
    }

    @Test
    fun mdbListByImdbFallsBackToMovieForAnime() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (url.contains("/imdb/show/")) throw HttpError(404, url)
            """{"title":"Solo Leveling","year":2024,"type":"movie","ids":{"imdb":"tt21209876","mal":52299}}"""
        }
        val hit = MdbListClient(MdbListAuth.ApiKey("k")).byImdb("tt21209876", Kind.ANIME)
        assertEquals("tt21209876", hit?.ids?.imdb)
        assertEquals(52299, hit?.ids?.mal)
        assertTrue(urls[0].contains("/imdb/show/tt21209876"))
        assertTrue(urls[1].contains("/imdb/movie/tt21209876"))
    }

    @Test
    fun mdbListErrorDoesNotExposeKey() = runBlocking {
        Net.apiTransport = { url, _, _ -> throw HttpError(401, url) }
        val error = runCatching { MdbListClient(MdbListAuth.ApiKey("geheim-key")).search("Dark") }.exceptionOrNull()
        assertTrue(error is HttpError)
        assertFalse(error?.message.orEmpty().contains("geheim-key"))
        assertFalse((error as? HttpError)?.url.orEmpty().contains("geheim-key"))
    }

    @Test
    fun tmdbSearchMapsTvMovieAndFetchesIdsAndEpisodes() = runBlocking {
        val seen = mutableListOf<Pair<String, Map<String, String>>>()
        Net.apiTransport = { url, headers, _ ->
            seen += url to headers
            when {
                url.contains("/search/tv?") -> """{"results":[{"id":1,"name":"Solo Leveling","first_air_date":"2024-01-07"}]}"""
                url.contains("/search/movie?") -> """{"results":[]}"""
                url.contains("/tv/1/external_ids") -> """{"imdb_id":"tt21209876","tvdb_id":12345}"""
                url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":12}"""
                else -> error("unerwartet: $url")
            }
        }
        val list = TmdbClient("tmdb-token").search("Solo Leveling", 2024, Kind.ANIME)
        val c = list.single()
        assertEquals("tt21209876", c.ids.imdb)
        assertEquals(1, c.ids.tmdb)
        assertEquals(12345, c.ids.tvdb)
        assertEquals(12, c.episodeCount)
        assertTrue(seen.all { it.second["Authorization"] == "Bearer tmdb-token" })
        assertFalse(seen.any { it.first.contains("tmdb-token") })
    }

    @Test
    fun tmdbSearchRetriesEnglishWhenGermanHasNoHit() = runBlocking {
        val langs = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/search/tv?") -> {
                    langs += if (url.contains("language=de-DE")) "de" else "en"
                    if (url.contains("language=de-DE")) """{"results":[]}"""
                    else """{"results":[{"id":2,"name":"Dark","first_air_date":"2017-12-01"}]}"""
                }
                url.contains("/tv/2/external_ids") -> """{"imdb_id":"tt5753856"}"""
                url.contains("/tv/2?") -> """{"id":2,"number_of_episodes":26}"""
                else -> error("unerwartet: $url")
            }
        }
        val list = TmdbClient("t").search("Dark", 2017, Kind.SERIES)
        assertEquals(listOf("de", "en"), langs)
        assertEquals("tt5753856", list.single().ids.imdb)
    }

    @Test
    fun tmdbFindVerifiesImdbId() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/find/tt21209876?") -> """{"tv_results":[{"id":1,"name":"Solo Leveling","first_air_date":"2024-01-07"}],"movie_results":[]}"""
                url.contains("/tv/1/external_ids") -> """{"imdb_id":"tt21209876","tvdb_id":12345}"""
                url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":12}"""
                else -> error("unerwartet: $url")
            }
        }
        val hit = TmdbClient("t").byImdb("tt21209876", Kind.ANIME)
        assertEquals("tt21209876", hit?.ids?.imdb)
        assertEquals(12345, hit?.ids?.tvdb)
        assertEquals(12, hit?.episodeCount)
    }

    @Test
    fun tmdbErrorDoesNotExposeToken() = runBlocking {
        Net.apiTransport = { url, _, _ -> throw HttpError(401, url) }
        val error = runCatching { TmdbClient("geheim-token").search("Dark", null, Kind.SERIES) }.exceptionOrNull()
        assertTrue(error is HttpError)
        assertFalse(error?.message.orEmpty().contains("geheim-token"))
        assertFalse((error as? HttpError)?.url.orEmpty().contains("geheim-token"))
    }
}
