package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.SearchLogic
import de.nova.player.source.HdFilmePeople
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

class HdFilmeSearchTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); HdFilmePeople.clear(); Net.transport = null; SearchLogic.clearCache()
    }

    @After fun tearDown() {
        SourceDomains.resetForTests(); HdFilmePeople.clear(); Net.transport = null; SearchLogic.clearCache()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private fun filmoHtml(vararg titles: String): String =
        """<html><body><h1>Filmo Suche</h1>""" +
            titles.joinToString("") { t ->
                """<a href="/movies/${t.lowercase().replace(' ', '-')}"><img alt="$t" src="https://img.test/$t.jpg"></a>"""
            } + "</body></html>"

    private fun hdHtml(vararg rows: Pair<String, String>): String =
        """<html><head><title>HDfilme</title></head><body>""" +
            rows.joinToString("") { (slug, title) ->
                """<a class="cv" href="/filme1/$slug" title="$title">""" +
                    """<div class="cv-art"><img src="https://img.test/$slug.jpg"/></div>""" +
                    """<div class="cv-t">$title</div><div class="cv-m">2024</div></a>"""
            } + "</body></html>"

    private val down: suspend (String) -> String = { throw UnknownHostException("down") }

    @Test fun movieSearchAddsHdFilmeAfterFilmoWithoutDuplicateTitle() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("949-heat-stream" to "Heat", "777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertEquals(
            listOf("https://filmo.to/movies/heat", "https://hdfilme.to/filme1/777-hd-nur-film-stream"),
            hits.cards.map { it.url }
        )
        assertEquals(listOf(SourceId.FILMO, SourceId.HD_FILME), hits.cards.map { it.source })
        assertEquals(listOf(null, 777), hits.cards.map { it.tmdbId })
    }

    @Test fun hdFilmeFailureLeavesFilmoResults() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertEquals(listOf("https://filmo.to/movies/heat"), hits.cards.map { it.url })
        assertEquals(listOf(SourceId.FILMO), hits.cards.map { it.source })
    }

    @Test fun filmoFailureStillShowsHdFilme() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Nur Film")
        assertEquals(listOf("https://hdfilme.to/filme1/777-hd-nur-film-stream"), hits.cards.map { it.url })
        assertEquals(listOf(SourceId.HD_FILME), hits.cards.map { it.source })
        assertEquals(777, hits.cards.single().tmdbId)
    }

    @Test fun movieVariantsDoNotDuplicateHdFilme() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml()
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Dick und Doof")
        assertEquals(listOf("https://hdfilme.to/filme1/777-hd-nur-film-stream"), hits.cards.map { it.url })
        assertTrue(SearchLogic.queries("Dick und Doof").size >= 2)
    }

    @Test fun mergeDropsSameTmdbIdEvenWithDifferentTitle() {
        val first = Card(
            title = "Heat", url = "https://hdfilme.to/filme1/949-heat-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949
        )
        val second = Card(
            title = "Heat (1995)", url = "https://hdfilme.to/filme1/949-heat-1995-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949
        )
        assertEquals(listOf(first), SearchLogic.merge(listOf(listOf(first), listOf(second))))
    }

    @Test fun mergeKeepsRemakeWithDifferentTmdbId() {
        val original = Card(
            title = "Heat", url = "https://hdfilme.to/filme1/949-heat-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949
        )
        val remake = Card(
            title = "Heat", url = "https://hdfilme.to/filme1/9604-red-heat-stream",
            source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 9604
        )
        assertEquals(listOf(original, remake), SearchLogic.merge(listOf(listOf(original), listOf(remake))))
    }

    @Test fun extraMovieSourceOffOnlyUsesFirstMovieSource() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                url.contains("hdfilme") || url.contains("hd-filme") ->
                    throw AssertionError("Extra film source must not be asked when off: $url")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.MOVIE, "Heat", extraMovieSource = false)
        assertEquals(listOf("https://filmo.to/movies/heat"), hits.cards.map { it.url })
        assertEquals(listOf(SourceId.FILMO), hits.cards.map { it.source })
    }

    @Test fun slowHdFilmeDoesNotBlockFilmoResults() = runBlocking {
        SearchLogic.extraSourceTimeoutMs = 150
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                url.startsWith("https://hdfilme.to/suche") -> {
                    delay(5_000)
                    hdHtml("777-hd-nur-film-stream" to "Hd Nur Film")
                }
                else -> down(url)
            }
        }
        val started = System.currentTimeMillis()
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertTrue(System.currentTimeMillis() - started < 2_000)
        assertEquals(listOf("https://filmo.to/movies/heat"), hits.cards.map { it.url })
    }

    @Test fun slowHdFilmeApiFallbackDoesNotBlockFilmoResults() = runBlocking {
        SearchLogic.extraSourceTimeoutMs = 300
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                url.contains("/api/suche") -> {
                    delay(5_000)
                    """{"results":[]}"""
                }
                else -> down(url)
            }
        }
        val started = System.currentTimeMillis()
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertTrue(System.currentTimeMillis() - started < 2_000)
        assertEquals(listOf("https://filmo.to/movies/heat"), hits.cards.map { it.url })
    }

    @Test fun slowPeopleLookupDoesNotBlockMovieResults() = runBlocking {
        SearchLogic.peopleTimeoutMs = 150
        HdFilmePeople.lookup = { delay(5_000); emptyList() }
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml("Heat")
                url.startsWith("https://hdfilme.to/suche") ->
                    hdHtml("777-hd-nur-film-stream" to "Hd Nur Film")
                else -> down(url)
            }
        }
        val started = System.currentTimeMillis()
        val hits = SearchLogic.one(Kind.MOVIE, "Heat")
        assertTrue(System.currentTimeMillis() - started < 2_000)
        assertEquals(2, hits.cards.size)
        assertTrue(hits.people.isEmpty())
    }

    @Test fun seriesSearchDoesNotAskHdFilme() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://serienstream.to/suche") -> fixture("st_search.html")
                url.contains("hdfilme") || url.contains("hd-filme") ->
                    throw AssertionError("HD-Filme must not be asked for series: $url")
                else -> down(url)
            }
        }
        val hits = SearchLogic.one(Kind.SERIES, "dark")
        assertTrue(hits.cards.isNotEmpty())
        assertTrue(hits.cards.none { it.source == SourceId.HD_FILME })
    }
}
