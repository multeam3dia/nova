package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.source.HdFilmeParser
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SourceDomains
import de.nova.player.source.Sources
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.jsoup.Jsoup
import java.net.UnknownHostException

class HdFilmeTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null; Net.apiTransport = null
    }
    @After fun tearDown() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null; Net.apiTransport = null
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private val moviePage = "https://hdfilme.to/filme1/949-heat-stream"

    private fun page(url: String): String = when {
        url.startsWith("https://hdfilme.to/suche") -> fixture("hf_search_heat.html")
        url.startsWith("https://hdfilme.to/actors/") -> fixture("hf_actor_al_pacino.html")
        url.startsWith("https://hdfilme.to/filme1/949-heat-stream") -> fixture("hf_movie_heat.html")
        else -> throw IllegalArgumentException("No fixture for $url")
    }

    @Test fun sourceRegistrationKeepsFilmoAsPrimary() {
        assertEquals(SourceId.HD_FILME, Sources.byId(SourceId.HD_FILME).id)
        assertEquals(Kind.MOVIE, Sources.byId(SourceId.HD_FILME).kind)
        assertEquals(SourceId.FILMO, Sources.of(Kind.MOVIE).id)
    }

    @Test fun searchReturnsOnlyMoviesFromHtml() = runBlocking {
        Net.transport = { page(it) }
        val hits = HdFilmeSource().searchWithPeople("Heat")
        assertTrue(hits.cards.size > 20)
        assertTrue(hits.cards.all { it.url.startsWith("https://hdfilme.to/filme1/") })
        assertTrue(hits.cards.all { it.kind == Kind.MOVIE && it.source == SourceId.HD_FILME })
        val heat = hits.cards.first { it.url == moviePage }
        assertEquals("Heat", heat.title)
        assertEquals("https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg", heat.poster)
        assertEquals(949, heat.tmdbId)
        assertTrue(hits.cards.none { it.url.contains("/serie/") })
    }

    @Test fun searchFallsBackToJsonWhenHtmlFails() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") -> throw HttpError(403, url)
                url.startsWith("https://hdfilme.to/api/suche") -> fixture("hf_search_api.json")
                url.startsWith("https://hd-filme.") -> throw UnknownHostException("down")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val hits = HdFilmeSource().searchWithPeople("Heat")
        assertEquals(listOf(moviePage), hits.cards.map { it.url })
        assertEquals("Heat", hits.cards.single().title)
        assertEquals("https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg", hits.cards.single().poster)
        assertEquals(949, hits.cards.single().tmdbId)
    }

    @Test fun jsonFallbackDropsSeriesRows() {
        val cards = de.nova.player.source.HdFilmeParser.searchCardsFromJson(
            fixture("hf_search_api.json"), "https://hdfilme.to"
        )
        assertEquals(listOf("https://hdfilme.to/filme1/949-heat-stream"), cards.map { it.url })
        assertEquals(949, cards.single().tmdbId)
    }

    @Test fun detailsReadHeatPage() = runBlocking {
        Net.transport = { page(it) }
        val d = HdFilmeSource().details("https://hd-filme.stream/filme1/949-heat-stream?x=1")
        assertEquals("Heat", d.title)
        assertEquals(moviePage, d.url)
        assertEquals(SourceId.HD_FILME, d.source)
        assertEquals(Kind.MOVIE, d.kind)
        assertEquals("1995", d.year)
        assertEquals("170 Min.", d.extra)
        assertEquals("8,3", d.rating)
        assertEquals(listOf("Action", "Drama", "Krimi"), d.genres)
        assertEquals(listOf("USA"), d.countries)
        assertEquals(listOf("Michael Mann"), d.directors)
        assertTrue(d.actors.contains("Al Pacino"))
        assertTrue(d.actors.size >= 10)
        assertTrue(d.description.orEmpty().startsWith("In Los Angeles"))
        assertEquals("https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg", d.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/huRbbX6oQjlMD35TWpmcCyrxOMY.jpg", d.backdrop)
        assertEquals(949, d.tmdbId)
        assertNull(d.imdbId)
        assertTrue(d.single)
        assertEquals(listOf("Film"), d.seasons.map { it.label })
        assertEquals(listOf(moviePage), d.seasons.map { it.url })
    }

    @Test fun personWorksKeepsOnlyMovies() = runBlocking {
        Net.transport = { page(it) }
        val cards = HdFilmeSource().personWorks("https://hdfilme.to/actors/al-pacino-1158")
        assertTrue(cards.size > 10)
        assertTrue(cards.all { it.url.startsWith("https://hdfilme.to/filme1/") })
        assertTrue(cards.all { it.kind == Kind.MOVIE && it.source == SourceId.HD_FILME })
        assertTrue(cards.any { it.url == moviePage && it.title == "Heat" })
        assertEquals(949, cards.first { it.url == moviePage }.tmdbId)
        assertTrue(cards.none { it.url.contains("/serie/") })
    }

    @Test fun tmdbImageMapsTheSourcesImageHost() {
        assertEquals(
            "https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg",
            HdFilmeSource.tmdbImage(
                "https://img.hdfilme.to/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg"
            )
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg",
            HdFilmeSource.tmdbImage(
                "https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg"
            )
        )
        assertEquals(
            "https://hdfilme.to/brand/logo.png",
            HdFilmeSource.tmdbImage("https://hdfilme.to/brand/logo.png")
        )
        assertNull(HdFilmeSource.tmdbImage(null))
    }

    @Test fun searchCardsUseTmdbForProxiedPosters() {
        val doc = Jsoup.parse(
            """<a class="cv" href="/filme1/949-heat-stream" title="Heat">""" +
                """<div class="cv-art"><img src="https://img.hdfilme.to/t/p/w342/""" +
                """9fMjOLFXGGRcrazhstY8VzpFPm5.jpg"/></div>""" +
                """<div class="cv-t">Heat</div></a>""",
            "https://hdfilme.to/suche?q=Heat"
        )
        val cards = HdFilmeParser.searchCards(doc, "https://hdfilme.to")
        assertEquals(
            "https://image.tmdb.org/t/p/w342/9fMjOLFXGGRcrazhstY8VzpFPm5.jpg",
            cards.single().poster
        )
    }

    @Test fun tmdbIdComesFromTitleUrl() {
        assertEquals(949, HdFilmeSource.tmdbId("https://hdfilme.to/filme1/949-heat-stream"))
        assertEquals(398978, HdFilmeSource.tmdbId("https://hd-filme.today/filme1/398978-the-irishman-stream?x=1"))
        assertNull(HdFilmeSource.tmdbId("https://hdfilme.to/filme1/kein-praefix-stream"))
        assertNull(HdFilmeSource.tmdbId("https://hdfilme.to/actors/al-pacino-1158"))
    }

    @Test fun canonicalUrlIgnoresDomainAndQuery() {
        assertEquals(moviePage, HdFilmeSource.canonicalUrl("https://hd-filme.stream/filme1/949-heat-stream?x=1#y"))
        assertEquals(moviePage, HdFilmeSource().titleUrl("https://hd-filme.today/filme1/949-heat-stream/"))
    }

    @Test fun episodesReturnTheSingleMovie() = runBlocking {
        Net.transport = { page(it) }
        val episodes = HdFilmeSource().episodes(moviePage)
        assertEquals(1, episodes.size)
        assertEquals("Heat", episodes.single().title)
        assertEquals(moviePage, episodes.single().url)
        assertTrue(episodes.single().isMovie)
    }
}
