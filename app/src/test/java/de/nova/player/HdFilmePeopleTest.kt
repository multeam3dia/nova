package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.PersonHit
import de.nova.player.core.PersonLink
import de.nova.player.core.SourceId
import de.nova.player.data.PersonWorks
import de.nova.player.data.SearchLogic
import de.nova.player.data.Settings
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.DirectoryPerson
import de.nova.player.source.HdFilmePeople
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

class HdFilmePeopleTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); Net.transport = null; Net.apiTransport = null
        HdFilmePeople.clear(); TmdbClient.clearCache(); SearchLogic.clearCache()
    }
    @After fun tearDown() {
        SourceDomains.resetForTests(); Net.transport = null; Net.apiTransport = null
        HdFilmePeople.clear(); TmdbClient.clearCache(); SearchLogic.clearCache()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private val noHits = """<html><head><title>HDfilme</title></head><body><p>Keine Treffer</p></body></html>"""

    private fun filmoHtml(): String =
        """<html><body><h1>Filmo Suche</h1></body></html>"""

    private fun hdSearchHtml(slug: String, title: String): String =
        """<html><head><title>HDfilme</title></head><body>""" +
            """<a class="cv" href="/filme1/$slug" title="$title">""" +
            """<div class="cv-art"><img src="https://img.test/$slug.jpg"/></div>""" +
            """<div class="cv-t">$title</div><div class="cv-m">2024</div></a>""" +
            "</body></html>"

    private fun installPeople() {
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
    }

    private fun alPacinoSearch(url: String): String = when {
        url.startsWith("https://filmo.to/search") ->
            """<html><body><h1>Filmo Suche</h1><a class="search-link-results__link" href="/people/al-pacino">Al Pacino</a></body></html>"""
        url.startsWith("https://hdfilme.to/suche") -> noHits
        else -> throw IllegalArgumentException("No fixture for $url")
    }

    @Test fun tmdbSearchPeopleReadsNameAndDepartment() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.contains("https://api.themoviedb.org/3/search/person"))
            assertTrue(url.contains("query=Al+Pacino") || url.contains("query=Al%20Pacino"))
            """{"results":[
              {"id":1158,"name":"Al Pacino","known_for_department":"Acting"},
              {"id":638,"name":"Michael Mann","known_for_department":"Directing"},
              {"id":9,"name":"Nur Produktion","known_for_department":"Production"}
            ]}"""
        }
        val people = TmdbClient("token").searchPeople("Al Pacino")
        assertEquals(3, people.size)
        assertEquals(1158, people[0].id)
        assertEquals("Al Pacino", people[0].name)
        assertEquals("Acting", people[0].department)
    }

    @Test fun searchMapsOnlyMatchingActorsAndDirectors() = runBlocking {
        HdFilmePeople.lookup = {
            listOf(
                DirectoryPerson(1158, "Al Pacino", "Acting"),
                DirectoryPerson(9, "Ally Produktion", "Production"),
                DirectoryPerson(10, "Unpassend", "Acting")
            )
        }
        val hits = HdFilmePeople.search("Al Pacino")
        assertEquals(
            listOf("https://hdfilme.to/actors/al-pacino-1158"),
            hits.map { it.url }
        )
        assertEquals("Schauspieler", hits.single().role)
        assertEquals(SourceId.HD_FILME, hits.single().source)
        assertEquals(Kind.MOVIE, hits.single().kind)

        HdFilmePeople.lookup = { listOf(DirectoryPerson(638, "Michael Mann", "Directing")) }
        val director = HdFilmePeople.search("Michael Mann").single()
        assertEquals("https://hdfilme.to/director/michael-mann-638", director.url)
        assertEquals("Regisseur", director.role)
    }

    @Test fun slugUsesGermanTransliteration() {
        assertEquals("al-pacino", HdFilmePeople.slug("Al Pacino"))
        assertEquals("juergen-vogel", HdFilmePeople.slug("Jürgen Vogel"))
        assertEquals(
            "https://hdfilme.to/actors/juergen-vogel-123",
            HdFilmePeople.personUrl(DirectoryPerson(123, "Jürgen Vogel", "Acting"))
        )
        assertNull(HdFilmePeople.roleOf("Production"))
    }

    @Test fun searchStillHasCardsWhenPeopleLookupFails() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") -> fixture("hf_search_heat.html")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        HdFilmePeople.lookup = { throw IOException("offline") }
        val hits = HdFilmeSource().searchWithPeople("Heat")
        assertTrue(hits.cards.isNotEmpty())
        assertTrue(hits.people.isEmpty())
    }

    @Test fun personStillFoundWhenTitleSearchFails() = runBlocking {
        Net.transport = { url ->
            if (url.contains("hdfilme") || url.contains("hd-filme")) {
                throw java.net.UnknownHostException("down")
            } else throw IllegalArgumentException("No fixture for $url")
        }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = HdFilmeSource().searchWithPeople("Al Pacino")
        assertTrue(hits.cards.isEmpty())
        assertEquals(
            listOf("https://hdfilme.to/actors/al-pacino-1158"),
            hits.people.map { it.url }
        )
    }

    @Test fun peopleCancellationIsRethrown() = runBlocking {
        HdFilmePeople.lookup = { throw CancellationException("stop") }
        val error = runCatching { HdFilmePeople.search("Al Pacino") }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun movieVariantsAskTmdbPeopleOnce() = runBlocking {
        val tmdbCalls = java.util.concurrent.atomic.AtomicInteger()
        val tmdbUrls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Net.apiTransport = { url, _, _ ->
            tmdbCalls.incrementAndGet()
            tmdbUrls.add(url)
            """{"results":[{"id":1158,"name":"Dick und Doof","known_for_department":"Acting"}]}"""
        }
        val pageCalls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Net.transport = { url ->
            pageCalls.add(url)
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml()
                url.startsWith("https://hdfilme.to/suche") -> noHits
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        installPeople()
        val variants = SearchLogic.queries("Dick und Doof")
        assertEquals(3, variants.size)
        val hits = SearchLogic.one(Kind.MOVIE, "Dick und Doof")
        assertEquals(1, tmdbCalls.get())
        assertEquals(1, tmdbUrls.size)
        assertEquals(
            "https://api.themoviedb.org/3/search/person?query=Dick+und+Doof&language=de-DE&include_adult=false",
            tmdbUrls.single()
        )
        for (variant in variants) {
            val encoded = java.net.URLEncoder.encode(variant, "UTF-8")
            assertTrue(variant, pageCalls.any { it == "https://filmo.to/search?q=$encoded" })
            assertTrue(variant, pageCalls.any { it == "https://hdfilme.to/suche?q=$encoded" })
        }
        val person = hits.people.single()
        assertEquals("Dick und Doof", person.name)
        assertEquals("https://hdfilme.to/actors/dick-und-doof-1158", person.url)
        assertEquals(SourceId.HD_FILME, person.source)
        assertEquals(1158, person.tmdbId)
    }

    @Test fun extraMovieSourceOffSkipsExtraPeopleLookup() = runBlocking {
        val tmdbCalls = java.util.concurrent.atomic.AtomicInteger()
        Net.apiTransport = { _, _, _ ->
            tmdbCalls.incrementAndGet()
            """{"results":[]}"""
        }
        val pageCalls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Net.transport = { url ->
            pageCalls.add(url)
            when {
                url.startsWith("https://filmo.to/search") ->
                    """<html><body><h1>Filmo Suche</h1><a class="search-link-results__link" href="/people/al-pacino">Al Pacino</a></body></html>"""
                url.contains("hdfilme") || url.contains("hd-filme") ->
                    throw AssertionError("Extra film source must not be asked when off: $url")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        installPeople()
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino", extraMovieSource = false)
        assertEquals(0, tmdbCalls.get())
        assertEquals(listOf("https://filmo.to/people/al-pacino"), hits.people.map { it.url })
        assertEquals(listOf(SourceId.FILMO), hits.people.map { it.source })
        assertTrue(pageCalls.none { it.contains("hdfilme") || it.contains("hd-filme") })
    }

    @Test fun fourVariantsStillAskTmdbPeopleOnce() = runBlocking {
        val tmdbCalls = java.util.concurrent.atomic.AtomicInteger()
        Net.apiTransport = { _, _, _ ->
            tmdbCalls.incrementAndGet()
            """{"results":[]}"""
        }
        val pageCalls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Net.transport = { url ->
            pageCalls.add(url)
            ""
        }
        installPeople()
        val query = "Dick und Doof and Friends"
        val variants = SearchLogic.queries(query)
        assertEquals(4, variants.size)
        SearchLogic.one(Kind.MOVIE, query)
        assertEquals(1, tmdbCalls.get())
        for (variant in variants) {
            val encoded = java.net.URLEncoder.encode(variant, "UTF-8")
            assertTrue(variant, pageCalls.any { it == "https://filmo.to/search?q=$encoded" })
            assertTrue(variant, pageCalls.any { it == "https://hdfilme.to/suche?q=$encoded" })
        }
    }

    @Test fun movieSearchKeepsHdPersonWhenBothTitleSourcesFail() = runBlocking {
        Net.transport = { url -> throw UnknownHostException("down: $url") }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        assertTrue(hits.cards.isEmpty())
        val person = hits.people.single()
        assertEquals(SourceId.HD_FILME, person.source)
        assertEquals("https://hdfilme.to/actors/al-pacino-1158", person.url)
        assertEquals(1158, person.tmdbId)
    }

    @Test fun allKindsAskTmdbPeopleOnceForMovieVariants() = runBlocking {
        val tmdbCalls = java.util.concurrent.atomic.AtomicInteger()
        Net.apiTransport = { _, _, _ ->
            tmdbCalls.incrementAndGet()
            """{"results":[]}"""
        }
        Net.transport = { "" }
        installPeople()
        val hits = SearchLogic.all("Dick und Doof")
        assertEquals(1, tmdbCalls.get())
        assertTrue(hits.cards.isEmpty())
        assertTrue(hits.people.isEmpty())
    }

    @Test fun movieVariantsKeepTitlesWhenPeopleLookupFailsOnce() = runBlocking {
        val tmdbCalls = java.util.concurrent.atomic.AtomicInteger()
        Net.apiTransport = { _, _, _ ->
            tmdbCalls.incrementAndGet()
            throw IOException("offline")
        }
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/search") -> filmoHtml()
                url.startsWith("https://hdfilme.to/suche") ->
                    hdSearchHtml("949-heat-stream", "Heat")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        installPeople()
        val hits = SearchLogic.one(Kind.MOVIE, "Dick und Doof")
        assertEquals(1, tmdbCalls.get())
        assertTrue(hits.people.isEmpty())
        assertEquals(
            listOf("https://hdfilme.to/filme1/949-heat-stream"),
            hits.cards.map { it.url }
        )
    }

    @Test fun movieVariantsRethrowPeopleCancellation() = runBlocking {
        Net.transport = { "" }
        HdFilmePeople.lookup = { throw CancellationException("stop") }
        val error = runCatching { SearchLogic.one(Kind.MOVIE, "Dick und Doof") }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun movieSearchMergesPersonChipsAcrossSources() = runBlocking {
        Net.transport = { url -> alPacinoSearch(url) }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        assertEquals(1, hits.people.size)
        val person = hits.people.single()
        assertEquals("Al Pacino", person.name)
        assertEquals(SourceId.FILMO, person.source)
        assertEquals("https://filmo.to/people/al-pacino", person.url)
        assertEquals("Schauspieler", person.role)
        assertEquals(1158, person.tmdbId)
        assertEquals(
            listOf(PersonLink(SourceId.HD_FILME, "https://hdfilme.to/actors/al-pacino-1158")),
            person.extraLinks
        )
        assertTrue(hits.cards.isEmpty())
    }

    @Test fun personChipStaysFilmoOnlyWithoutTmdb() = runBlocking {
        Net.transport = { url -> alPacinoSearch(url) }
        HdFilmePeople.lookup = { throw IOException("offline") }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        val person = hits.people.single()
        assertEquals(SourceId.FILMO, person.source)
        assertEquals("https://filmo.to/people/al-pacino", person.url)
        assertNull(person.role)
        assertNull(person.tmdbId)
        assertTrue(person.extraLinks.isEmpty())
    }

    @Test fun personChipStaysHdFilmeOnlyWhenFilmoFails() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://hdfilme.to/suche") -> noHits
                else -> throw UnknownHostException("down")
            }
        }
        HdFilmePeople.lookup = { listOf(DirectoryPerson(1158, "Al Pacino", "Acting")) }
        val hits = SearchLogic.one(Kind.MOVIE, "Al Pacino")
        val person = hits.people.single()
        assertEquals(SourceId.HD_FILME, person.source)
        assertEquals("https://hdfilme.to/actors/al-pacino-1158", person.url)
        assertEquals("Schauspieler", person.role)
        assertEquals(1158, person.tmdbId)
        assertTrue(person.extraLinks.isEmpty())
    }

    private val alPacino = PersonHit(
        name = "Al Pacino",
        url = "https://filmo.to/people/al-pacino",
        role = "Schauspieler",
        source = SourceId.FILMO,
        kind = Kind.MOVIE,
        tmdbId = 1158,
        extraLinks = listOf(PersonLink(SourceId.HD_FILME, "https://hdfilme.to/actors/al-pacino-1158"))
    )

    private fun worksPage(url: String): String = when (url) {
        "https://filmo.to/people/al-pacino" -> """<html><body>
            <a href="/movies/heat"><img alt="Heat"></a>
            <a href="/movies/oceans-thirteen"><img alt="Ocean's Thirteen"></a>
            </body></html>"""
        "https://hdfilme.to/actors/al-pacino-1158" -> """<html><head><title>HDfilme</title></head><body>
            <a class="cv" href="/filme1/949-heat-stream" title="Heat"><div class="cv-art"><img src="https://img.test/heat.jpg"/></div><div class="cv-t">Heat</div></a>
            <a class="cv" href="/filme1/398978-the-irishman-stream" title="The Irishman"><div class="cv-art"><img src="https://img.test/irishman.jpg"/></div><div class="cv-t">The Irishman</div></a>
            </body></html>"""
        else -> throw IllegalArgumentException("No fixture for $url")
    }

    @Test fun personWorksCombinesBothSourcesFilmoFirst() = runBlocking {
        Net.transport = { url -> worksPage(url) }
        val cards = PersonWorks.load(alPacino)
        assertEquals(listOf("Heat", "Ocean's Thirteen", "The Irishman"), cards.map { it.title })
        assertEquals(
            listOf(SourceId.FILMO, SourceId.FILMO, SourceId.HD_FILME),
            cards.map { it.source }
        )
        assertEquals(listOf(null, null, 398978), cards.map { it.tmdbId })
    }

    @Test fun personWorksOffSkipsExtraSourceAndKeepsFirst() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://filmo.to/") -> worksPage(url)
                url.contains("hdfilme") || url.contains("hd-filme") ->
                    throw AssertionError("Extra film source must not be asked when off: $url")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val cards = PersonWorks.load(alPacino, extraMovieSource = false)
        assertEquals(listOf("Heat", "Ocean's Thirteen"), cards.map { it.title })
        assertTrue(cards.all { it.source == SourceId.FILMO })
    }

    @Test fun personWorksKeepsOtherSourceWhenOneFails() = runBlocking {
        Net.transport = { url ->
            if (url.startsWith("https://filmo.to/")) throw UnknownHostException("down")
            worksPage(url)
        }
        val cards = PersonWorks.load(alPacino)
        assertEquals(
            listOf(
                "https://hdfilme.to/filme1/949-heat-stream",
                "https://hdfilme.to/filme1/398978-the-irishman-stream"
            ),
            cards.map { it.url }
        )
    }

    @Test fun personWorksFailsWhenBothSourcesFail() = runBlocking {
        Net.transport = { throw UnknownHostException("down") }
        val error = runCatching { PersonWorks.load(alPacino) }.exceptionOrNull()
        assertTrue(error is UnknownHostException)
    }

    @Test fun personWorksCancellationIsRethrown() = runBlocking {
        Net.transport = { throw CancellationException("stop") }
        val error = runCatching { PersonWorks.load(alPacino) }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun extraLinksRoundTrip() {
        val links = alPacino.extraLinks
        assertEquals(links, PersonWorks.decodeExtra(PersonWorks.encodeExtra(links)))
        assertTrue(PersonWorks.decodeExtra("").isEmpty())
    }
}
