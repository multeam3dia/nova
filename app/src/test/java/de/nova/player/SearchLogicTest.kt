package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.PersonHit
import de.nova.player.core.SearchHits
import de.nova.player.core.SourceId
import de.nova.player.data.SearchLogic
import de.nova.player.source.SeriesAnimeFilter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SearchLogicTest {

    @Before
    fun setUp() {
        SeriesAnimeFilter.clear()
        SearchLogic.clearCache()
    }

    @After
    fun tearDown() {
        SeriesAnimeFilter.clear()
        SearchLogic.clearCache()
    }

    private fun card(title: String, url: String, kind: Kind) = Card(
        title = title,
        url = url,
        source = SourceId.ANIWORLD,
        kind = kind
    )

    @Test
    fun mergeLogsWhyADuplicateWasRemoved() {
        val trace = ArrayList<String>()
        val series = listOf(card("Naruto", "https://aniworld.to/anime/serie-naruto", Kind.SERIES))
        val anime = listOf(card("naruto", "https://aniworld.to/anime/naruto", Kind.ANIME))
        SearchLogic.merge(listOf(series, anime), trace::add)
        assertTrue(
            trace.any {
                it.contains("Serie mit Anime-Titel") &&
                    it.contains("\"Naruto\"") &&
                    it.contains("serie-naruto")
            }
        )
    }

    @Test
    fun mergeKeepsOrderAndDropsDoubles() {
        val movies = listOf(card("A", "m1", Kind.MOVIE), card("B", "m2", Kind.MOVIE))
        val series = listOf(card("C", "s1", Kind.SERIES), card("B neu", "m2", Kind.SERIES))
        val anime = listOf(card("D", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, series, anime))
        assertEquals(listOf("m1", "m2", "s1", "a1"), merged.map { it.url })
        assertEquals("A", merged.first().title)
    }

    @Test
    fun mergeSkipsEmptyLinks() {
        val merged = SearchLogic.merge(
            listOf(listOf(card("A", "", Kind.MOVIE), card("B", "m2", Kind.MOVIE)))
        )
        assertEquals(listOf("m2"), merged.map { it.url })
    }

    @Test
    fun animeWinsOverSeriesWithSameTitle() {
        val movies = listOf(card("One Piece Film", "m1", Kind.MOVIE))
        val series = listOf(card("Naruto", "s1", Kind.SERIES))
        val anime = listOf(card("naruto", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, series, anime))
        assertEquals(listOf("m1", "a1"), merged.map { it.url })
        assertEquals(Kind.ANIME, merged[1].kind)
    }

    @Test
    fun animeTitleMatchIgnoresCaseAndPunctuation() {
        val series = listOf(card("One-Piece!", "s1", Kind.SERIES))
        val anime = listOf(card("one piece", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(series, anime))
        assertEquals(listOf("a1"), merged.map { it.url })
    }

    @Test
    fun filmAndAnimeWithSameTitleBothStay() {
        val movies = listOf(card("Attack on Titan", "m1", Kind.MOVIE))
        val anime = listOf(card("Attack on Titan", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, anime))
        assertEquals(listOf("m1", "a1"), merged.map { it.url })
    }

    @Test
    fun filmAndSeriesWithSameTitleBothStay() {
        val movies = listOf(card("Dune", "m1", Kind.MOVIE))
        val series = listOf(card("dune", "s1", Kind.SERIES))
        val merged = SearchLogic.merge(listOf(movies, series))
        assertEquals(listOf("m1", "s1"), merged.map { it.url })
    }

    @Test
    fun filmStaysWhenAnimeReplacesSeries() {
        val movies = listOf(card("Attack on Titan", "m1", Kind.MOVIE))
        val series = listOf(card("Attack on Titan", "s1", Kind.SERIES))
        val anime = listOf(card("attack on titan!", "a1", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(movies, series, anime))
        assertEquals(listOf("m1", "a1"), merged.map { it.url })
    }

    @Test
    fun sameTitleInOneKindStaysOnce() {
        val anime = listOf(card("Naruto", "a1", Kind.ANIME), card("naruto", "a2", Kind.ANIME))
        val merged = SearchLogic.merge(listOf(anime))
        assertEquals(listOf("a1"), merged.map { it.url })
    }

    @Test
    fun titleKeyKeepsLettersAndDigits() {
        assertEquals("onepiece", SearchLogic.titleKey("One Piece"))
        assertEquals("zimmer1303", SearchLogic.titleKey("Zimmer 1303"))
        assertEquals("", SearchLogic.titleKey(" - "))
    }

    @Test
    fun relevancePutsExactAndPrefixFirst() {
        val cards = listOf(
            card("Der Naruto Film", "1", Kind.MOVIE),
            card("Naruto", "2", Kind.ANIME),
            card("Naruto Shippuden", "3", Kind.ANIME),
            card("Boruto", "4", Kind.ANIME)
        )
        val sorted = SearchLogic.relevance(cards, "naruto")
        assertEquals(listOf("2", "3", "1"), sorted.map { it.url })
    }

    @Test
    fun relevanceDropsOtherTitlesWhenOneMatches() {
        val cards = listOf(
            card("One Piece", "1", Kind.ANIME),
            card("One Punch Man", "2", Kind.ANIME)
        )
        assertEquals(listOf("1"), SearchLogic.relevance(cards, "one piece").map { it.url })
        // No title matches the request: the source list stays as it is.
        assertEquals(listOf("1", "2"), SearchLogic.relevance(cards, "xyz").map { it.url })
        // An empty request changes nothing.
        assertEquals(listOf("1", "2"), SearchLogic.relevance(cards, "  ").map { it.url })
    }

    @Test
    fun emptyTitlesAreNotMergedByTitle() {
        val movies = listOf(card("", "m1", Kind.MOVIE), card("...", "m2", Kind.MOVIE))
        val merged = SearchLogic.merge(listOf(movies))
        assertEquals(listOf("m1", "m2"), merged.map { it.url })
    }

    @Test
    fun spellingRulesTreatAmpersandConnectorAndUmlautsAlike() {
        assertEquals(SearchLogic.titleKey("Dick und Doof"), SearchLogic.titleKey("Dick & Doof"))
        assertEquals(SearchLogic.titleKey("Dick und Doof"), SearchLogic.titleKey("Dick and Doof"))
        assertEquals(SearchLogic.titleKey("Ärger"), SearchLogic.titleKey("Aerger"))
        assertEquals("pokemon", SearchLogic.titleKey("Pokémon"))
        assertEquals("strasse", SearchLogic.titleKey("Straße"))
        assertEquals("spiderman", SearchLogic.titleKey("Spider-Man"))
    }

    @Test
    fun queriesAddTheOtherConnectorSpelling() {
        assertEquals(
            listOf("Dick und Doof", "Dick & Doof", "Dick and Doof"),
            SearchLogic.queries("Dick und Doof")
        )
        assertEquals(
            listOf("Dick & Doof", "Dick und Doof", "Dick and Doof"),
            SearchLogic.queries(" Dick & Doof ")
        )
        assertEquals(
            listOf("Beauty and the Beast", "Beauty & the Beast", "Beauty und the Beast"),
            SearchLogic.queries("Beauty and the Beast")
        )
        assertEquals(listOf("Naruto"), SearchLogic.queries("Naruto"))
        assertEquals(emptyList<String>(), SearchLogic.queries("  "))
        // A lone connector word must not turn into a pointless symbol search.
        assertEquals(listOf("und"), SearchLogic.queries("und"))
        assertEquals(listOf("&"), SearchLogic.queries("&"))
    }

    @Test
    fun spellingVariantsMatchAndRankTogether() {
        val cards = listOf(
            card("Dick & Doof", "1", Kind.SERIES),
            card("Dick und Doof", "2", Kind.MOVIE),
            card("Andere Serie", "3", Kind.SERIES)
        )
        val byUnd = SearchLogic.relevance(cards, "Dick und Doof")
        assertEquals(setOf("1", "2"), byUnd.map { it.url }.toSet())
        assertEquals(2, byUnd.size)
        val byAmp = SearchLogic.relevance(cards, "Dick & Doof")
        assertEquals(setOf("1", "2"), byAmp.map { it.url }.toSet())
        // Without the connector the words still match both spellings.
        val short = SearchLogic.relevance(cards, "Dick Doof")
        assertEquals(setOf("1", "2"), short.map { it.url }.toSet())
    }

    @Test
    fun mergeTreatsBothSpellingsAsTheSameTitle() {
        val series = listOf(
            card("Dick und Doof", "s1", Kind.SERIES),
            card("Dick & Doof", "s2", Kind.SERIES)
        )
        assertEquals(listOf("s1"), SearchLogic.merge(listOf(series)).map { it.url })
    }

    @Test
    fun matchesUsesTheSameRulesAsSearch() {
        assertTrue(SearchLogic.matches("Dick & Doof", "Dick und Doof"))
        assertTrue(SearchLogic.matches("Dick und Doof", "dick & doof"))
        assertTrue(SearchLogic.matches("Pokémon", "pokemon"))
        assertFalse(SearchLogic.matches("Dick & Doof", "Naruto"))
        assertTrue(SearchLogic.matches("Dick & Doof", " & "))
    }

    @Test
    fun relevanceKeepsAniWorldCardMatchedByAlias() {
        val aw = Card(
            title = "A 30 Old's Health and Physical Education",
            url = "https://aniworld.to/anime/a-30-olds-health-and-physical-education",
            source = SourceId.ANIWORLD,
            kind = Kind.ANIME,
            aliases = listOf("30-sai no hoken taiiku")
        )
        val st = Card(
            title = "30-sai made Doutei",
            url = "https://serienstream.to/serie/30-sai-made-doutei",
            source = SourceId.SERIENSTREAM,
            kind = Kind.ANIME
        )
        val sorted = SearchLogic.relevance(listOf(aw, st), "30-sai")
        assertEquals(setOf(aw.url, st.url), sorted.map { it.url }.toSet())
    }

    @Test
    fun searchCacheKeepsTheLastResultPerScopeUntilOtherText() {
        val naruto = SearchHits(cards = listOf(card("Naruto", "a1", Kind.ANIME)))
        SearchLogic.remember(2, "Naruto", naruto)
        // Same text with other spaces or case gives the kept result.
        assertEquals(naruto, SearchLogic.cached(2, " naruto "))
        assertEquals(naruto, SearchLogic.cached(2, "NARUTO"))
        // Another scope has its own result.
        assertNull(SearchLogic.cached(1, "Naruto"))
        assertNull(SearchLogic.cached(0, "Naruto"))
        // Another text has no result; the old result is not used for it.
        assertNull(SearchLogic.cached(2, "One Piece"))
        val onePiece = SearchHits(cards = listOf(card("One Piece", "a2", Kind.ANIME)))
        SearchLogic.remember(2, "One Piece", onePiece)
        assertNull(SearchLogic.cached(2, "Naruto"))
        assertEquals(onePiece, SearchLogic.cached(2, "one piece"))
        // The other scope keeps its result.
        SearchLogic.remember(1, "Naruto", naruto)
        assertEquals(naruto, SearchLogic.cached(1, "Naruto"))
        assertEquals(onePiece, SearchLogic.cached(2, "One Piece"))
        SearchLogic.clearCache()
        assertNull(SearchLogic.cached(1, "Naruto"))
        assertNull(SearchLogic.cached(2, "One Piece"))
        // Blank text is never kept.
        SearchLogic.remember(2, "   ", naruto)
        assertNull(SearchLogic.cached(2, "   "))
    }

    @Test
    fun searchCacheSeparatesExtraMovieSourceSetting() {
        val naruto = SearchHits(cards = listOf(card("Naruto", "a1", Kind.ANIME)))
        SearchLogic.remember(2, "Naruto", naruto, extraMovieSource = false)
        assertEquals(naruto, SearchLogic.cached(2, "Naruto", extraMovieSource = false))
        assertNull(SearchLogic.cached(2, "Naruto", extraMovieSource = true))
        assertNull(SearchLogic.cached(2, "Naruto"))
    }

    @Test
    fun oneSearchCombinesBothSpellingsFromTheSource() = runBlocking {
        Net.transport = { url ->
            when {
                url.contains("term=Dick+und+Doof") ->
                    """<a href="/anime/dick-und-doof"><img alt="Dick und Doof" src="https://x/1.jpg"></a>"""
                url.contains("term=Dick+%26+Doof") ->
                    """<a href="/anime/dick-und-doof-special"><img alt="Dick und Doof Special" src="https://x/2.jpg"></a>"""
                url.contains("term=Dick+and+Doof") ->
                    """<a href="/anime/dick-and-doof-folgen"><img alt="Dick and Doof Folgen" src="https://x/3.jpg"></a>"""
                else -> ""
            }
        }
        try {
            val found = SearchLogic.one(Kind.ANIME, "Dick und Doof")
            assertEquals(
                listOf(
                    "https://aniworld.to/anime/dick-und-doof",
                    "https://aniworld.to/anime/dick-und-doof-special",
                    "https://aniworld.to/anime/dick-and-doof-folgen"
                ),
                found.cards.map { it.url }
            )
        } finally {
            Net.transport = null
        }
    }

    @Test
    fun allCollectsPeopleFromAllCatalogsInOrder() = runBlocking {
        Net.transport = { url ->
            when {
                url.contains("filmo.to/search") ->
                    """<a class="search-link-results__link" href="/people/film-person">Film Person</a>"""
                url.contains("serienstream.to/suche") ->
                    """<div class="search-section search-section--people"><a href="/schauspieler/serie-person">Serie Person <small>(Schauspieler)</small></a></div>"""
                url.contains("aniworld.to/suche") -> """
                    <section class="search-block">
                      <h2 id="search-block-people">Personen</h2>
                      <a class="search-row" href="/schauspieler/anime-person">
                        <span class="search-row__title">Anime Person</span>
                        <span class="search-row__meta">Schauspieler · 1 Anime</span>
                      </a>
                    </section>
                """.trimIndent()
                else -> ""
            }
        }
        try {
            val hits = SearchLogic.all("person")
            assertEquals(
                listOf(Kind.MOVIE, Kind.SERIES, Kind.ANIME),
                hits.people.map { it.kind }
            )
            assertEquals(
                listOf("Film Person", "Serie Person", "Anime Person"),
                hits.people.map { it.name }
            )
            assertEquals("https://filmo.to/people/film-person", hits.people[0].url)
            assertNull(hits.people[0].role)
            assertEquals("Schauspieler", hits.people[1].role)
            assertEquals("Schauspieler", hits.people[2].role)
        } finally {
            Net.transport = null
        }
    }

    @Test
    fun variantsMergePeopleOnce() = runBlocking {
        Net.transport = { url ->
            if (url.contains("aniworld.to/suche")) {
                """
                    <section class="search-block">
                      <h2 id="search-block-people">Personen</h2>
                      <a class="search-row" href="/schauspieler/moeka-kishimoto">
                        <span class="search-row__title">Moeka Kishimoto</span>
                        <span class="search-row__meta">Schauspieler · 1 Anime</span>
                      </a>
                    </section>
                """.trimIndent()
            } else ""
        }
        try {
            val hits = SearchLogic.one(Kind.ANIME, "Moeka und Kishimoto")
            assertEquals(1, hits.people.count { it.name == "Moeka Kishimoto" })
        } finally {
            Net.transport = null
        }
    }

    @Test
    fun mergePeopleKeepsSamePersonInTwoRoles() {
        val director = PersonHit(
            "Masashi Kishimoto",
            "https://serienstream.to/regisseur/masashi-kishimoto",
            "Regisseur",
            SourceId.SERIENSTREAM,
            Kind.SERIES
        )
        val producer = director.copy(
            url = "https://serienstream.to/produzent/masashi-kishimoto",
            role = "Produzent"
        )
        val merged = SearchLogic.mergePeople(listOf(listOf(director, producer, director)))
        assertEquals(listOf(director, producer), merged)
    }

    @Test
    fun rankKeepsPeopleWhenTitlesAreFiltered() {
        val person = PersonHit(
            "Heath Ledger",
            "https://filmo.to/people/heath-ledger",
            null,
            SourceId.FILMO,
            Kind.MOVIE
        )
        val matching = card("Heath Ledger", "h1", Kind.MOVIE)
        val other = card("Ganz anderes", "x", Kind.MOVIE)
        val hits = SearchLogic.rank(
            SearchHits(cards = listOf(other, matching), people = listOf(person)),
            "Heath"
        )
        assertEquals(listOf("h1"), hits.cards.map { it.url })
        assertEquals(listOf(person), hits.people)
    }

    @Test
    fun allKeepsPeopleWhenNoTitlesMatch() = runBlocking {
        Net.transport = { url ->
            if (url.contains("filmo.to/search")) {
                """<a class="search-link-results__link" href="/people/heath-ledger">Heath Ledger</a>"""
            } else ""
        }
        try {
            val hits = SearchLogic.all("Heath Ledger")
            assertTrue(hits.cards.isEmpty())
            assertEquals("Heath Ledger", hits.people.single().name)
        } finally {
            Net.transport = null
        }
    }

    @Test
    fun searchCacheKeepsHitsPerScope() {
        val naruto = SearchHits(
            cards = listOf(card("Naruto", "a1", Kind.ANIME)),
            people = listOf(
                PersonHit(
                    "Naruto Person",
                    "https://aniworld.to/schauspieler/naruto",
                    null,
                    SourceId.ANIWORLD,
                    Kind.ANIME
                )
            )
        )
        SearchLogic.remember(2, "Naruto", naruto)
        assertEquals(naruto, SearchLogic.cached(2, " naruto "))
        assertNull(SearchLogic.cached(1, "Naruto"))
        assertNull(SearchLogic.cached(2, "One Piece"))
        SearchLogic.clearCache()
        assertNull(SearchLogic.cached(2, "Naruto"))
    }
}
