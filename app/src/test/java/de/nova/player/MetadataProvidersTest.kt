package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.metadata.EmbeddedSecrets
import de.nova.player.metadata.ImdbSuggestionClient
import de.nova.player.metadata.MdbListAuth
import de.nova.player.metadata.MdbListClient
import de.nova.player.metadata.MediaType
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MetadataProvidersTest {

    @Before
    fun setUp() {
        Net.transport = null
        Net.apiTransport = null
        TmdbClient.clearCache()
    }

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
        TmdbClient.clearCache()
    }

    @Test
    fun imdbSuggestionMapsTitlesAndSkipsPeople() = runBlocking {
        var seen = ""
        Net.apiTransport = { url, _, _ ->
            seen = url
            """{"d":[{"id":"tt5753856","l":"Dark","y":2017,"qid":"tvSeries"},{"id":"nm123","l":"Dark","qid":"name"},{"id":"tt0000002","l":"Dark","y":2020,"qid":"movie"}]}"""
        }
        val list = ImdbSuggestionClient().search("Dark")
        assertTrue(seen.contains("/suggestion/titles/x/dark.json"))
        assertEquals(listOf("tt5753856", "tt0000002"), list.map { it.ids.imdb })
        assertEquals(listOf(MediaType.SHOW, MediaType.MOVIE), list.map { it.type })
    }

    @Test
    fun imdbSuggestionRetriesWithoutParenthesizedYear() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            if (url.contains("kanon_%282006%29")) """{"d":[]}"""
            else """{"d":[{"id":"tt0928093","l":"Kanon","y":2006,"qid":"tvSeries"}]}"""
        }
        val list = ImdbSuggestionClient().search("Kanon (2006)", 2006, Kind.ANIME)
        assertEquals("tt0928093", list.single().ids.imdb)
        assertTrue(urls.any { it.contains("/kanon.json") })
    }

    @Test
    fun imdbSuggestionErrorIsNotTreatedAsEmpty() = runBlocking {
        Net.apiTransport = { url, _, _ -> throw HttpError(500, url) }
        val error = runCatching { ImdbSuggestionClient().search("Dark", 2017, Kind.SERIES) }.exceptionOrNull()
        assertTrue(error is HttpError)
    }

    @Test
    fun tmdbUsesOriginalTitleWhenGermanIsLocalized() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":1,"name":"Frieren – Nach dem Ende der Reise","original_name":"Frieren: Beyond Journey's End","first_air_date":"2023-09-29"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/1/external_ids") -> """{"imdb_id":"tt22248376","tvdb_id":12345}"""
                url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":28}"""
                else -> error("unerwartet: $url")
            }
        }
        val list = TmdbClient("t").search("Frieren: Beyond Journey's End", 2023, Kind.ANIME)
        val c = list.single()
        assertEquals("Frieren: Beyond Journey's End", c.title)
        assertEquals("tt22248376", c.ids.imdb)
        assertFalse(urls.any { it.contains("language=en-US") && it.contains("/search/tv?") })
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
    fun mdbListReadsKitsuIdFromNumericString() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.contains("/imdb/show/tt2560140"))
            """{"title":"Attack on Titan","type":"show","ids":{"imdb":"tt2560140","tmdb":1429,"tvdb":267440,"mal":16498,"kitsu":"7442"}}"""
        }
        val candidate = MdbListClient(MdbListAuth.ApiKey("k")).byImdb("tt2560140", Kind.ANIME)!!
        assertEquals(7442, candidate.ids.kitsu)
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
                url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":12,"created_by":[{"name":"Chugong"}],"production_countries":[{"name":"Japan","iso_3166_1":"JP"}],"credits":{"cast":[{"name":"Taito Ban"}],"crew":[{"name":"Shunsuke Nakashige","job":"Director"}]}}"""
                else -> error("unerwartet: $url")
            }
        }
        val list = TmdbClient("tmdb-token").search("Solo Leveling", 2024, Kind.ANIME)
        val c = list.single()
        assertEquals("tt21209876", c.ids.imdb)
        assertEquals(1, c.ids.tmdb)
        assertEquals(12345, c.ids.tvdb)
        assertEquals(12, c.episodeCount)
        assertEquals(listOf("Shunsuke Nakashige", "Chugong"), c.directors)
        assertEquals(listOf("Taito Ban"), c.actors)
        assertTrue(c.countries.contains("Japan"))
        assertTrue(seen.all { it.second["Authorization"] == "Bearer tmdb-token" })
        assertFalse(seen.any { it.first.contains("tmdb-token") })
        assertTrue(seen.any { it.first.contains("/tv/1?") && it.first.contains("append_to_response=credits") })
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
    fun tmdbMovieEnrichesGenresRuntimeAndAlternativeTitle() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/search/movie?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":9,"title":"Kokuho - Meister des Kabuki","original_title":"Kokuho","release_date":"2025-06-06"}]}"""
                url.contains("/search/movie?") -> """{"results":[]}"""
                url.contains("/movie/9/external_ids") -> """{"imdb_id":"tt1234567"}"""
                url.contains("/movie/9?") ->
                    """{"id":9,"runtime":174,"genres":[{"name":"Drama"},{"name":"Musik"}],"overview":"Kikuo wird Kabuki-Schauspieler.","production_countries":[{"name":"Japan","iso_3166_1":"JP"}],"credits":{"cast":[{"name":"Ryusei Yokohama"}],"crew":[{"name":"Takashi Yamazaki","job":"Director"}]}}"""
                else -> error("unerwartet: $url")
            }
        }
        val list = TmdbClient("t").search("Kokuho - Meister des Kabuki", 2025, Kind.MOVIE)
        val c = list.single()
        assertEquals("Kokuho - Meister des Kabuki", c.title)
        assertTrue(c.alternativeTitles.contains("Kokuho"))
        assertEquals(listOf("Drama", "Musik"), c.genres)
        assertEquals(174, c.runtimeMinutes)
        assertTrue(c.description.orEmpty().contains("Kabuki"))
        assertEquals(listOf("Takashi Yamazaki"), c.directors)
        assertEquals(listOf("Ryusei Yokohama"), c.actors)
        assertTrue(c.countries.contains("Japan"))
        assertTrue(urls.any { it.contains("/movie/9?language=de-DE") })
        assertTrue(urls.any { it.contains("append_to_response=credits") })
    }

    @Test
    fun tmdbLoadsAlternativeTitlesWhenTitleDiffers() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":78479,"name":"Detektei Layton: Katrielles rätselhafte Fälle","first_air_date":"2018-04-03"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/78479/external_ids") -> """{"imdb_id":"tt8437406","tvdb_id":34562}"""
                url.contains("/tv/78479/alternative_titles") ->
                    """{"results":[{"title":"Detektei Layton","iso_3166_1":"DE"},{"title":"Layton Mystery Tanteisha","iso_3166_1":"JP"}]}"""
                url.contains("/tv/78479?") -> """{"id":78479,"number_of_episodes":50}"""
                else -> error("unerwartet: $url")
            }
        }
        val c = TmdbClient("t").search("Detektei Layton", 2018, Kind.ANIME).single()
        assertTrue(c.alternativeTitles.contains("Detektei Layton"))
        assertTrue(c.alternativeTitles.contains("Layton Mystery Tanteisha"))
        assertEquals(50, c.episodeCount)
        assertTrue(urls.any { it.contains("/tv/78479/alternative_titles") })
    }

    @Test
    fun tmdbSkipsAlternativeTitlesWhenTitleMatchesExactly() = runBlocking {
        val urls = mutableListOf<String>()
        Net.apiTransport = { url, _, _ ->
            urls += url
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":2,"name":"Dark","first_air_date":"2017-12-01"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/2/external_ids") -> """{"imdb_id":"tt5753856"}"""
                url.contains("/tv/2?") -> """{"id":2,"number_of_episodes":26}"""
                else -> error("unerwartet: $url")
            }
        }
        val c = TmdbClient("t").search("Dark", 2017, Kind.SERIES).single()
        assertEquals("Dark", c.title)
        assertFalse(urls.any { it.contains("alternative_titles") })
    }

    @Test
    fun tmdbAlternativeTitlesFailureIsHarmless() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":5,"name":"Detektei Layton: Katrielles rätselhafte Fälle","first_air_date":"2018-04-03"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/5/external_ids") -> """{"imdb_id":"tt8437406","tvdb_id":34562}"""
                url.contains("/tv/5/alternative_titles") -> throw HttpError(500, url)
                url.contains("/tv/5?") -> """{"id":5,"number_of_episodes":50}"""
                else -> error("unerwartet: $url")
            }
        }
        val c = TmdbClient("t").search("Detektei Layton", 2018, Kind.ANIME).single()
        assertEquals("tt8437406", c.ids.imdb)
        assertEquals(34562, c.ids.tvdb)
        assertEquals(50, c.episodeCount)
    }

    @Test
    fun tmdbKeepsCandidateWithoutImdb() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":7,"name":"Tenchi Muyo!","first_air_date":"1992-09-25"}]}"""
                url.contains("/search/tv?") -> """{"results":[]}"""
                url.contains("/search/movie?") -> """{"results":[]}"""
                url.contains("/tv/7/external_ids") -> """{"tvdb_id":456}"""
                url.contains("/tv/7?") -> """{"id":7,"number_of_episodes":26}"""
                else -> error("unerwartet: $url")
            }
        }
        val c = TmdbClient("t").search("Tenchi Muyo!", 1992, Kind.ANIME).single()
        assertEquals(7, c.ids.tmdb)
        assertEquals(456, c.ids.tvdb)
        assertEquals(null, c.ids.imdb)
    }

    @Test
    fun tmdbTransientExternalIdsFailureKeepsCandidate() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":8,"name":"Dark","first_air_date":"2017-12-01"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/8/external_ids") -> throw HttpError(500, url)
                url.contains("/tv/8?") -> """{"id":8,"number_of_episodes":26}"""
                else -> error("unerwartet: $url")
            }
        }
        val c = TmdbClient("t").search("Dark", 2017, Kind.SERIES).single()
        assertEquals(8, c.ids.tmdb)
        assertNull(c.ids.imdb)
        assertEquals(26, c.episodeCount)
    }

    @Test
    fun tmdbDoesNotCacheMalformedJson() = runBlocking {
        var calls = 0
        Net.apiTransport = { url, _, _ ->
            calls++
            if (calls == 1) "{kaputt"
            else when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":2,"name":"Dark","first_air_date":"2017-12-01"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/2/external_ids") -> """{"imdb_id":"tt5753856"}"""
                url.contains("/tv/2?") -> """{"id":2,"number_of_episodes":26}"""
                else -> error("unerwartet: $url")
            }
        }
        assertTrue(runCatching { TmdbClient("t").search("Dark", 2017, Kind.SERIES) }.isFailure)
        val second = TmdbClient("t").search("Dark", 2017, Kind.SERIES)
        assertEquals("tt5753856", second.single().ids.imdb)
    }

    @Test
    fun tmdbCachesSuccessfulResponses() = runBlocking {
        var calls = 0
        Net.apiTransport = { url, _, _ ->
            calls++
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":2,"name":"Dark","first_air_date":"2017-12-01"}]}"""
                url.contains("/tv/2/external_ids") -> """{"imdb_id":"tt5753856"}"""
                url.contains("/tv/2?") -> """{"id":2,"number_of_episodes":26}"""
                else -> error("unerwartet: $url")
            }
        }
        val first = TmdbClient("same-token").search("Dark", 2017, Kind.SERIES)
        assertEquals("tt5753856", first.single().ids.imdb)
        val afterFirst = calls
        val second = TmdbClient("same-token").search("Dark", 2017, Kind.SERIES)
        assertEquals("tt5753856", second.single().ids.imdb)
        assertEquals(afterFirst, calls)
        TmdbClient("other-token").search("Dark", 2017, Kind.SERIES)
        assertTrue(calls > afterFirst)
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

    @Test
    fun tmdbV3KeyUsesQueryAndDoesNotLeak() = runBlocking {
        val key = "0123456789abcdef0123456789abcdef"
        val seen = mutableListOf<Pair<String, Map<String, String>>>()
        Net.apiTransport = { url, headers, _ ->
            seen += url to headers
            """{"results":[]}"""
        }
        TmdbClient(key).search("Dark", null, Kind.SERIES)
        assertTrue(seen.isNotEmpty())
        assertTrue(seen.all { it.first.contains("api_key=$key") })
        assertTrue(seen.all { it.second["Authorization"] == null })

        TmdbClient.clearCache()
        Net.apiTransport = { url, _, _ -> throw HttpError(401, url) }
        val error = runCatching { TmdbClient(key).search("Dark", null, Kind.SERIES) }.exceptionOrNull()
        assertTrue(error is HttpError)
        assertFalse(error?.message.orEmpty().contains(key))
        assertFalse((error as? HttpError)?.url.orEmpty().contains(key))

        TmdbClient.clearCache()
        Net.apiTransport = { url, _, _ ->
            throw java.io.IOException("failed $url")
        }
        val netError = runCatching { TmdbClient(key).search("Dark", null, Kind.SERIES) }.exceptionOrNull()
        assertTrue(netError is java.io.IOException)
        assertFalse(netError?.message.orEmpty().contains(key))
    }

    @Test
    fun tmdbEnrichesTopResultsInParallel() = runBlocking {
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/search/tv?") && url.contains("language=de-DE") ->
                    """{"results":[{"id":1,"name":"Dark","first_air_date":"2017-12-01"},{"id":2,"name":"Dark","first_air_date":"2017-12-01"}]}"""
                url.contains("/search/") -> """{"results":[]}"""
                url.contains("/tv/1/external_ids") -> {
                    firstStarted.complete(Unit)
                    if (withTimeoutOrNull(1_500L) { secondStarted.await() } == null) {
                        throw HttpError(500, url)
                    }
                    """{"imdb_id":"tt5753856"}"""
                }
                url.contains("/tv/2/external_ids") -> {
                    secondStarted.complete(Unit)
                    if (withTimeoutOrNull(1_500L) { firstStarted.await() } == null) {
                        throw HttpError(500, url)
                    }
                    """{"imdb_id":"tt5753857"}"""
                }
                url.contains("/tv/1?") -> """{"id":1,"number_of_episodes":26}"""
                url.contains("/tv/2?") -> """{"id":2,"number_of_episodes":26}"""
                else -> """{"results":[]}"""
            }
        }
        val list = TmdbClient("t").search("Dark", 2017, Kind.SERIES)
        assertEquals(2, list.size)
        assertEquals(listOf("tt5753856", "tt5753857"), list.map { it.ids.imdb })
    }

    @Test
    fun embeddedTmdbTokenDecrypts() {
        val token = EmbeddedSecrets.tmdbToken
        assertTrue(token.isNotBlank())
        assertTrue(token.matches(Regex("[0-9a-fA-F]{32}")))
    }

    @Test
    fun embeddedMdbListKeyDecrypts() {
        val key = EmbeddedSecrets.mdbListKey
        assertTrue(key.isNotBlank())
        assertTrue(key.length >= 16)
        assertTrue(key.none { it.isWhitespace() })
    }
}
