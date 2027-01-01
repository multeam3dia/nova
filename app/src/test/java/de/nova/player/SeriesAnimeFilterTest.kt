package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ProgressEntry
import de.nova.player.data.SearchLogic
import de.nova.player.source.SerienstreamSource
import de.nova.player.source.SeriesAnimeFilter
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SeriesAnimeFilterTest {
    private var stGenreRequests = 0

    @Before
    fun setUp() {
        SeriesAnimeFilter.clear()
        SeriesAnimeFilter.cachedImdb = null
        SeriesAnimeFilter.saveDetails = null
        SeriesAnimeFilter.onTrace = null
        SeriesAnimeFilter.indexRead = null
        SeriesAnimeFilter.indexWrite = null
        stGenreRequests = 0
        Net.transport = { url -> page(url) }
        Net.apiTransport = { url, _, _ ->
            if (url.contains("kitsu.io")) """{"data":[]}""" else ""
        }
    }

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
        SeriesAnimeFilter.cachedImdb = null
        SeriesAnimeFilter.saveDetails = null
        SeriesAnimeFilter.onTrace = null
        SeriesAnimeFilter.indexRead = null
        SeriesAnimeFilter.indexWrite = null
        SeriesAnimeFilter.clear()
    }

    private fun detail(imdb: String?, poster: String? = null, year: String? = null): String = buildString {
        append("<html><head>")
        append("<link rel=\"canonical\" href=\"/anime/title\">")
        append("<link rel=\"canonical\" href=\"/serie/title\">")
        append("</head><body><h1>Title</h1>")
        if (poster != null) {
            append("<img data-src=\"$poster\">")
        }
        if (imdb != null) {
            append("<a href=\"https://www.imdb.com/title/$imdb/\">IMDb</a>")
        }
        if (year != null) {
            append("<a href=\"/jahr/$year\">$year</a>")
        }
        append("</body></html>")
    }

    private fun kitsuTitle(
        id: String,
        title: String,
        year: Int? = null,
        aliases: List<String> = emptyList(),
        subtype: String = "TV"
    ): String {
        val titles = (listOf(title) + aliases).distinct()
            .mapIndexed { index, value -> "\"t$index\":\"$value\"" }
            .joinToString(",")
        val date = if (year == null) "null" else "\"$year-04-01\""
        return """{"id":"$id","attributes":{"canonicalTitle":"$title","titles":{$titles},"abbreviatedTitles":[],"startDate":$date,"subtype":"$subtype"}}"""
    }

    private fun kitsuResponse(vararg titles: String): String =
        """{"data":[${titles.joinToString(",")}]}"""

    private fun stGenrePage(): String {
        stGenreRequests += 1
        return """
            <div class="background-1"><h3>Action</h3></div>
            <ul class="series-list">
              <li class="series-item" data-search="dark dark"><a href="/serie/dark">Dark</a></li>
            </ul>
            <div class="background-1"><h3>Anime</h3></div>
            <ul class="series-list">
              <li class="series-item" data-search="attack on titan attack on titan"><a href="/serie/attack-on-titan">Attack on Titan</a></li>
              <li class="series-item" data-search="kimetsu no yaiba kimetsu no yaiba"><a href="/serie/kimetsu-no-yaiba">Kimetsu no Yaiba</a></li>
              <li class="series-item" data-search="one-piece! one piece"><a href="/serie/one-piece">One-Piece!</a></li>
              <li class="series-item" data-search="ayaka ayaka"><a href="/serie/ayaka">AYAKA</a></li>
              <li class="series-item" data-search="30-sai no hoken taiiku 30 sai no hoken taiiku"><a href="/serie/30-sai-no-hoken-taiiku">30-sai no Hoken Taiiku</a></li>
              <li class="series-item" data-search="30-sai made doutei dato mahoutsukai ni nareru rashii cherry magic"><a href="/serie/30-sai-made-doutei">30-sai made Doutei dato Mahoutsukai ni Nareru Rashii</a></li>
              <li class="series-item" data-search="sorcery fight sorcery fight"><a href="/serie/sorcery-fight">Sorcery Fight</a></li>
              <li class="series-item" data-search="shangri-la frontier: kusogee hunter, kamige ni idoman to su shangri-la frontier, shangri la frontier kusogee hunter kamige ni idoman to su"><a href="/serie/shangri-la-frontier-kusogee-hunter-kamige-ni-idoman-to-su">Shangri-La Frontier: Kusogee Hunter, Kamige ni Idoman to Su</a></li>
              <li class="series-item" data-search="aishang ta de liyou the girl downstairs, aishang ta de liyou"><a href="/serie/aishang-ta-de-liyou">Aishang Ta De Liyou</a></li>
              <li class="series-item" data-search="attack on titan junior high attack on titan junior high"><a href="/serie/attack-on-titan-junior-high">Attack on Titan: Junior High</a></li>
              <li class="series-item" data-search="flint hammerhead jikuu tantei genshi-kun, flint hammerhead"><a href="/serie/flint-hammerhead">Flint Hammerhead</a></li>
              <li class="series-item" data-search="garouden: the way of the lone wolf garouden the way of the lone wolf | garouden: wie hungrige wölfe"><a href="/serie/garouden-the-way-of-the-lone-wolf">Garouden: The Way of the Lone Wolf</a></li>
              <li class="series-item" data-search="cat's eye - ein supertrio cat's eye ein supertrio | kyattsu ai"><a href="/serie/cats-eye-ein-supertrio">Cat's Eye - Ein Supertrio</a></li>
              <li class="series-item" data-search="ein supertrio cat's eye, ein supertrio"><a href="/serie/ein-supertrio">Ein Supertrio</a></li>
              <li class="series-item" data-search=".hack//legend of the twilight .hack//tasogare no udewa densetsu, hack legend of the twilight"><a href="/serie/hack-legend-of-the-twilight">.hack//Legend of the Twilight</a></li>
              <li class="series-item" data-search="owarimonogatari monogatari"><a href="/serie/owarimonogatari">Owarimonogatari</a></li>
              <li class="series-item" data-search="beyblade: shogun steel beyblade shogun steel"><a href="/serie/beyblade-shogun-steel">Beyblade: Shogun Steel</a></li>
              <li class="series-item" data-search="some title some title"><a href="/serie/some-title">Some Title</a></li>
              <li class="series-item" data-search="some other some other"><a href="/serie/some-other">Some Other</a></li>
              <li class="series-item" data-search="card captor sakura cardcaptors, card captor sakura"><a href="/serie/card-captor-sakura">Card Captor Sakura</a></li>
            </ul>
            <div class="background-1"><h3>Drama</h3></div>
            <ul class="series-list">
              <li class="series-item" data-search="one piece (2023) one piece 2023"><a href="/serie/one-piece-2023">One Piece (2023)</a></li>
            </ul>
        """.trimIndent()
    }

    private fun awCatalog(): String = """
        <ul class="series-list">
          <li class="series-item" data-search="a 30 old's health and physical education 30-sai no hoken taiiku, a 30 old s health and physical education">
            <a href="/anime/a-30-olds-health-and-physical-education">A 30 Old's Health and Physical Education</a>
          </li>
          <li class="series-item" data-search="jujutsu kaisen jujutsu kaisen">
            <a href="/anime/jujutsu-kaisen">Jujutsu Kaisen</a>
          </li>
          <li class="series-item" data-search="different name different name">
            <a href="/anime/different-name">Different Name</a>
          </li>
          <li class="series-item" data-search="attack on titan shingeki no kyojin">
            <a href="/anime/attack-on-titan">Attack on Titan</a>
          </li>
          <li class="series-item" data-search="shangri-la frontier shangri la frontier, shangri la frontier">
            <a href="/anime/shangri-la-frontier">Shangri-La Frontier</a>
          </li>
          <li class="series-item" data-search="the girl downstairs aishang ta de liyou, the girl downstairs">
            <a href="/anime/the-girl-downstairs">The Girl Downstairs</a>
          </li>
          <li class="series-item" data-search="cat's eye (2025) kyattsu ai, cat's eye remake, cat s eye 2025">
            <a href="/anime/cats-eye-2025">Cat's Eye (2025)</a>
          </li>
          <li class="series-item" data-search=".hack//sign dot hack, .hack//tasogare no udewa densetsu, .hack//legend of the twilight">
            <a href="/anime/hacksign">.hack//SIGN</a>
          </li>
          <li class="series-item" data-search="monogatari owarimonogatari">
            <a href="/anime/monogatari">Monogatari</a>
          </li>
          <li class="series-item" data-search="beyblade: metal fusion beyblade: shogun steel">
            <a href="/anime/beyblade-metal-fusion">Beyblade: Metal Fusion</a>
          </li>
          <li class="series-item" data-search="ayaka ayaka">
            <a href="/anime/ayaka">AYAKA</a>
          </li>
          <li class="series-item" data-search="cardcaptors card captor sakura, cardcaptors">
            <a href="/anime/cardcaptors">Cardcaptors</a>
          </li>
        </ul>
    """.trimIndent()

    private fun page(url: String): String = when {
        url.contains("serienstream.to/serien?by=genre") -> stGenrePage()
        url.contains("serienstream.to/suche") -> """
            <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
            <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
            <a href="/serie/one-piece"><img alt="One-Piece!" src="https://x/o.jpg"></a>
            <a href="/serie/one-piece-2023"><img alt="One Piece (2023)" src="https://x/o2.jpg"></a>
            <a href="/serie/kimetsu-no-yaiba"><img alt="Kimetsu no Yaiba" src="https://x/k.jpg"></a>
            <a href="/serie/ayaka"><img alt="AYAKA" src="https://x/y.jpg"></a>
            <a href="/serie/30-sai-no-hoken-taiiku"><img alt="30-sai no Hoken Taiiku" src="https://x/30.jpg"></a>
        """.trimIndent()
        url.contains("serienstream.to/genre/action") -> """
            <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
            <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
            <a href="/serie/30-sai-no-hoken-taiiku"><img alt="30-sai no Hoken Taiiku" src="https://x/30.jpg"></a>
        """.trimIndent()
        url.contains("serienstream.to/katalog/A") -> """
            <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
            <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
        """.trimIndent()
        url.contains("serienstream.to/beliebte-serien") -> """
            <div class="mb-5">
              <h2>Action</h2>
              <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
              <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
              <a href="/genre/action">Mehr</a>
            </div>
        """.trimIndent()
        url.contains("serienstream.to/serien") -> """
            <ul class="series-list">
              <li class="series-item"><a href="/serie/attack-on-titan">Attack on Titan</a></li>
              <li class="series-item"><a href="/serie/dark">Dark</a></li>
              <li class="series-item"><a href="/serie/one-piece-2023">One Piece (2023)</a></li>
            </ul>
        """.trimIndent()
        url.contains("aniworld.to/animes") -> awCatalog()
        url.contains("aniworld.to/suche") -> """
            <a href="/anime/a-30-olds-health-and-physical-education">
              <img alt="A 30 Old's Health and Physical Education" src="https://x/30aw.jpg">
            </a>
        """.trimIndent()
        url.contains("aniworld.to/anime/a-30-olds-health-and-physical-education") ->
            detail("tt3692292")
        url.contains("aniworld.to/anime/different-name") -> detail("tt7777777")
        url.contains("aniworld.to/anime/jujutsu-kaisen") -> detail(null)
        url.contains("aniworld.to/anime/shangri-la-frontier") ->
            detail("tt28776190", "https://x/media/images/channel/aw-cover.jpg")
        url.contains("aniworld.to/anime/the-girl-downstairs") -> detail("tt9999999")
        url.contains("aniworld.to/anime/attack-on-titan") -> detail("tt1111111")
        url.contains("aniworld.to/anime/cats-eye-2025") ->
            detail("tt34710525", "https://x/media/images/channel/aw-cats.jpg")
        url.contains("serienstream.to/serie/shangri-la-frontier") -> detail("tt28776190")
        url.contains("serienstream.to/serie/aishang-ta-de-liyou") -> detail("tt9999999")
        url.contains("serienstream.to/serie/attack-on-titan-junior-high") -> detail("tt5555555")
        url.contains("serienstream.to/serie/flint-hammerhead") -> detail("tt4444444")
        url.contains("serienstream.to/serie/garouden-the-way-of-the-lone-wolf") -> detail("tt3333333")
        url.contains("serienstream.to/serie/cats-eye-ein-supertrio") -> detail("tt34710525")
        url.contains("serienstream.to/serie/ein-supertrio") -> detail("tt0131160")
        url.contains("serienstream.to/serie/hack-legend-of-the-twilight") -> detail("tt0419299")
        url.contains("serienstream.to/serie/owarimonogatari") -> detail("tt5274556")
        url.contains("serienstream.to/serie/beyblade-shogun-steel") -> detail("tt3021606")
        url.contains("aniworld.to/anime/hacksign") -> detail("tt0361140")
        url.contains("aniworld.to/anime/monogatari") -> detail("tt1480925")
        url.contains("aniworld.to/anime/beyblade-metal-fusion") -> detail("tt1674928")
        url.contains("aniworld.to/anime/cardcaptors") -> detail(null, year = "1998")
        url.contains("serienstream.to/serie/card-captor-sakura") -> detail("tt0221735", year = "1998")
        url.contains("aniworld.to/anime/ayaka") ->
            """<html><head><link rel="canonical" href="/anime/ayaka"></head><body><h1>AYAKA</h1></body></html>"""
        url.contains("serienstream.to/serie/30-sai-made-doutei") ->
            """<html><head><link rel="canonical" href="/serie/30-sai-made-doutei"></head>
               <body><h1>30-sai made Doutei</h1>
               <img data-src="https://x/media/images/channel/st-cover.jpg"></body></html>"""
        url.contains("serienstream.to/serie/30-sai-no-hoken-taiiku") -> detail("tt3692292")
        url.contains("serienstream.to/serie/some-title") -> detail("tt7777777")
        url.contains("serienstream.to/serie/some-other") -> detail("tt8888888")
        url.contains("serienstream.to/serie/sorcery-fight") -> detail(null)
        else -> ""
    }

    @Test
    fun seriesViewsHideAllSerienstreamAnimeTitles() = runBlocking {
        val source = SerienstreamSource()
        val search = source.search("x").map { it.title }
        assertEquals(listOf("Dark", "One Piece (2023)"), search)
        assertEquals(listOf("Dark"), source.byGenre("action", 1).map { it.title })
        assertEquals(listOf("Dark"), source.byLetter("A", 1).map { it.title })
        assertEquals(listOf("Dark", "One Piece (2023)"), source.catalog(1).map { it.title })
        val rows = source.popularRows()
        assertEquals(listOf("Dark"), rows.single().cards.map { it.title })
        assertEquals(listOf("Dark"), source.popularPage(rows.single(), 2).map { it.title })
    }

    @Test
    fun seriesSearchHidesAnimeButKeepsOtherResults() = runBlocking {
        val titles = SerienstreamSource().search("30-sai").map { it.title }
        assertFalse(titles.contains("30-sai no Hoken Taiiku"))
    }

    @Test
    fun genreListLoadsOnceForManyViews() = runBlocking {
        val source = SerienstreamSource()
        source.search("x")
        source.byGenre("action", 1)
        source.byLetter("A", 1)
        assertEquals(1, stGenreRequests)
    }

    @Test
    fun failedGenreListLeavesSeriesVisibleAndIsNotRetriedAtOnce() = runBlocking {
        Net.transport = { url ->
            if (url.contains("serienstream.to/serien?by=genre")) {
                stGenreRequests += 1
                throw RuntimeException("offline")
            }
            page(url)
        }
        val source = SerienstreamSource()
        val first = source.search("x").map { it.title }
        val second = source.search("x").map { it.title }
        assertTrue(first.contains("Attack on Titan"))
        assertTrue(first.contains("Dark"))
        assertTrue(second.contains("Attack on Titan"))
        assertEquals(1, stGenreRequests)
    }

    @Test
    fun continueRowHidesAnimeTitles() = runBlocking {
        val entries = listOf(
            ProgressEntry(
                "k1", "Folge 1", "Attack on Titan",
                "https://serienstream.to/serie/attack-on-titan/staffel-1/episode-1", "SERIENSTREAM", "SERIES"
            ),
            ProgressEntry(
                "k2", "Folge 1", "One Piece (2023)",
                "https://serienstream.to/serie/one-piece-2023/staffel-1/episode-1", "SERIENSTREAM", "SERIES"
            ),
            ProgressEntry(
                "k3", "Folge 1", "Dark",
                "https://serienstream.to/serie/dark", "SERIENSTREAM", "SERIES"
            )
        )
        assertEquals(
            listOf("One Piece (2023)", "Dark"),
            SeriesAnimeFilter.filterProgress(entries).map { it.showTitle }
        )
    }

    @Test
    fun animeSearchAddsSerienstreamOnlyAnime() = runBlocking {
        val hits = SearchLogic.one(Kind.ANIME, "30-sai").cards
        assertEquals(
            listOf(
                "A 30 Old's Health and Physical Education",
                "30-sai made Doutei dato Mahoutsukai ni Nareru Rashii"
            ),
            hits.map { it.title }
        )
        val first = hits[0]
        assertEquals(SourceId.ANIWORLD, first.source)
        assertTrue(first.aliases.any { it.contains("30-sai", ignoreCase = true) })
        val second = hits[1]
        assertEquals(SourceId.SERIENSTREAM, second.source)
        assertEquals(Kind.ANIME, second.kind)
        assertEquals("https://serienstream.to/serie/30-sai-made-doutei", second.url)
        assertEquals("https://x/media/images/channel/st-cover.jpg", second.poster)
    }

    @Test
    fun imdbIdMatchHidesSerienstreamAnimeAndDifferentIdStays() = runBlocking {
        val aw = listOf(
            Card(
                title = "Different Name",
                url = "https://aniworld.to/anime/different-name",
                source = SourceId.ANIWORLD,
                kind = Kind.ANIME
            )
        )
        val hits = SeriesAnimeFilter.mergeAnimeSearch("some", aw)
        assertEquals(2, hits.size)
        val st = hits.single { it.source == SourceId.SERIENSTREAM }
        assertEquals("Some Other", st.title)
        assertEquals(Kind.ANIME, st.kind)
    }

    @Test
    fun traceShowsWhySerienstreamTitleWasRemoved() = runBlocking {
        val messages = ArrayList<String>()
        SeriesAnimeFilter.onTrace = { messages.add(it) }
        val aw = listOf(
            Card(
                title = "Different Name",
                url = "https://aniworld.to/anime/different-name",
                source = SourceId.ANIWORLD,
                kind = Kind.ANIME
            )
        )
        val hits = SeriesAnimeFilter.mergeAnimeSearch("some", aw)
        assertEquals(listOf("Different Name", "Some Other"), hits.map { it.title })
        assertTrue(
            messages.any {
                it.contains("zu AniWorld entfernt") && it.contains("IMDb-ID tt7777777")
            }
        )
    }

    @Test
    fun doubtfulSerienstreamTitleStaysAndIsLogged() = runBlocking {
        val aw = listOf(
            Card(
                title = "Jujutsu Kaisen",
                url = "https://aniworld.to/anime/jujutsu-kaisen",
                source = SourceId.ANIWORLD,
                kind = Kind.ANIME
            )
        )
        val messages = ArrayList<String>()
        SeriesAnimeFilter.onTrace = { messages.add(it) }
        val hits = SeriesAnimeFilter.mergeAnimeSearch("sorcery", aw)
        assertEquals(listOf("Jujutsu Kaisen", "Sorcery Fight"), hits.map { it.title })
        assertEquals(SourceId.SERIENSTREAM, hits[1].source)
        assertEquals(Kind.ANIME, hits[1].kind)
        assertTrue(messages.any { it.contains("keine Serienstream-IMDb") })
        assertTrue(
            messages.any {
                it.contains("als zweifelhaft gewertet") && it.contains("Sorcery Fight")
            }
        )
        assertEquals(null, SeriesAnimeFilter.resolveDoubtfulOnOpen(hits[1].url, messages::add))
        assertTrue(
            messages.any {
                it.contains("Prüfung \"Sorcery Fight\": Kitsu beim Öffnen starten")
            }
        )
    }

    @Test
    fun catalogMatchReplacesSerienstreamTitleWithAniWorldTitle() = runBlocking {
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "ige", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "ige")
        val card = ranked.single { it.title == "Shangri-La Frontier" && it.source == SourceId.ANIWORLD }
        assertTrue(ranked.none { it.source == SourceId.SERIENSTREAM && it.title.startsWith("Shangri-La") })
        assertEquals(SourceId.ANIWORLD, card.source)
        assertEquals("https://aniworld.to/anime/shangri-la-frontier", card.url)
        assertEquals("https://x/media/images/channel/aw-cover.jpg", card.poster)
        assertTrue(card.aliases.any { it.contains("Kamige", ignoreCase = true) })
        assertTrue(
            messages.any {
                it.contains("durch AniWorld-Titel") && it.contains("Shangri-La Frontier") &&
                    it.contains("Haupttitel") && it.contains("IMDb-ID tt28776190")
            }
        )
        assertTrue(messages.any { it.contains("durch AniWorld ersetzt=1") })
    }

    @Test
    fun indexReplacementRunsBeforeBroadImdbBudget() = runBlocking {
        Net.transport = { url ->
            if (url.contains("aniworld.to/suche") && url.contains("term=ige")) {
                (1..7).joinToString("\n") { i ->
                    "<a href=\"/anime/ige-treffer-$i\"><img alt=\"Anderer Treffer $i\" src=\"https://x/ige$i.jpg\"></a>"
                }
            } else {
                page(url)
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "ige", messages::add).cards
        val shangri = hits.single { it.title == "Shangri-La Frontier" }
        assertEquals(SourceId.ANIWORLD, shangri.source)
        assertTrue(
            messages.any {
                it.contains("durch AniWorld-Titel") && it.contains("Shangri-La Frontier") &&
                    it.contains("IMDb-ID tt28776190")
            }
        )
        assertTrue(messages.any { it.contains("durch AniWorld ersetzt=1") })
    }

    @Test
    fun yearMismatchAliasNeedsSameImdbBeforeReplacement() = runBlocking {
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "supertrio", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "supertrio")
        assertEquals(setOf("Cat's Eye (2025)", "Ein Supertrio"), ranked.map { it.title }.toSet())
        assertEquals(SourceId.ANIWORLD, ranked.single { it.title == "Cat's Eye (2025)" }.source)
        assertEquals(SourceId.SERIENSTREAM, ranked.single { it.title == "Ein Supertrio" }.source)
        assertTrue(
            messages.any {
                it.contains("durch AniWorld-Titel") && it.contains("Cat's Eye (2025)") &&
                    it.contains("tt34710525")
            }
        )
        assertTrue(
            messages.any {
                it.contains("Ein Supertrio") && it.contains("andere IMDb")
            }
        )
    }

    @Test
    fun searchCardYearMismatchNeedsSameImdbBeforeRemoval() = runBlocking {
        Net.transport = { url ->
            if (url.contains("aniworld.to/suche") && url.contains("term=cat")) {
                "<a href=\"/anime/cats-eye-2025\"><img alt=\"Cat's Eye (2025)\" src=\"https://x/cats.jpg\"></a>"
            } else {
                page(url)
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "cat's eye", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "cat's eye")
        assertEquals(setOf("Cat's Eye (2025)", "Ein Supertrio"), ranked.map { it.title }.toSet())
        assertEquals(
            1,
            ranked.count { it.title == "Cat's Eye (2025)" && it.source == SourceId.ANIWORLD }
        )
        assertEquals(SourceId.SERIENSTREAM, ranked.single { it.title == "Ein Supertrio" }.source)
        assertTrue(
            messages.any {
                it.contains("zu AniWorld entfernt") && it.contains("Cat's Eye (2025)") &&
                    it.contains("tt34710525")
            }
        )
        assertTrue(
            messages.any {
                it.contains("Ein Supertrio") && it.contains("andere IMDb")
            }
        )
    }

    @Test
    fun aliasIndexMatchWithSameImdbReplacesSerienstreamTitle() = runBlocking {
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "aishang", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "aishang")
        assertEquals(listOf("The Girl Downstairs"), ranked.map { it.title })
        assertEquals(SourceId.ANIWORLD, ranked.single().source)
        assertTrue(
            messages.any {
                it.contains("durch AniWorld-Titel") && it.contains("The Girl Downstairs") &&
                    it.contains("Haupttitel unterschiedlich") && it.contains("IMDb-ID tt9999999")
            }
        )
    }

    @Test
    fun sameMainTitleReplacesWithoutImdbFetch() = runBlocking {
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "ayaka", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "ayaka")
        val card = ranked.single { it.title == "AYAKA" }
        assertEquals(SourceId.ANIWORLD, card.source)
        assertTrue(
            messages.any {
                it.contains("durch AniWorld-Titel") && it.contains("AYAKA") &&
                    it.contains("gleicher Name wie AniWorld-Index")
            }
        )
        assertTrue(messages.none { it.contains("IMDb laden") })
    }

    @Test
    fun franchiseAliasFromAnotherWorkKeepsSerienstreamTitle() = runBlocking {
        Net.transport = { url ->
            if (url.contains("aniworld.to/suche") && url.contains("term=hack")) {
                "<a href=\"/anime/hacksign\"><img alt=\".hack//SIGN\" src=\"https://x/hack.jpg\"></a>"
            } else {
                page(url)
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "hack legend", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "hack legend")
        assertTrue(
            ranked.any {
                it.title == ".hack//Legend of the Twilight" && it.source == SourceId.SERIENSTREAM
            }
        )
        assertTrue(
            messages.any {
                it.contains("Prüfung \".hack//Legend of the Twilight\"") &&
                    it.contains("andere IMDb") && it.contains("tt0361140")
            }
        )
        assertTrue(
            messages.none {
                it.contains(".hack//Legend of the Twilight") && it.contains("zu AniWorld entfernt")
            }
        )
    }

    @Test
    fun sequelAliasesDoNotReplaceSerienstreamTitle() = runBlocking {
        val monoMessages = ArrayList<String>()
        val mono = SearchLogic.one(Kind.ANIME, "owari", monoMessages::add).cards
        assertTrue(
            mono.any { it.title == "Owarimonogatari" && it.source == SourceId.SERIENSTREAM }
        )
        assertFalse(mono.any { it.title == "Monogatari" })
        assertTrue(
            monoMessages.any {
                it.contains("Prüfung \"Owarimonogatari\"") && it.contains("andere IMDb")
            }
        )
        val beyMessages = ArrayList<String>()
        val bey = SearchLogic.one(Kind.ANIME, "shogun", beyMessages::add).cards
        assertTrue(
            bey.any {
                it.title == "Beyblade: Shogun Steel" && it.source == SourceId.SERIENSTREAM
            }
        )
        assertFalse(bey.any { it.title == "Beyblade: Metal Fusion" })
        assertTrue(
            beyMessages.any {
                it.contains("Prüfung \"Beyblade: Shogun Steel\"") && it.contains("andere IMDb")
            }
        )
    }

    @Test
    fun subtitleMatchWithDifferentImdbKeepsSerienstreamTitle() = runBlocking {
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "junior", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "junior")
        assertEquals(listOf("Attack on Titan: Junior High"), ranked.map { it.title })
        assertEquals(SourceId.SERIENSTREAM, ranked.single().source)
        assertTrue(
            messages.any {
                it.contains("Haupttitel") && it.contains("andere IMDb") &&
                    it.contains("Attack on Titan: Junior High")
            }
        )
        assertTrue(
            messages.none {
                it.contains("Attack on Titan: Junior High") && it.contains("zweifelhaft")
            }
        )
    }

    @Test
    fun kitsuRunsOnlyWhenDoubtfulTitleIsOpened() = runBlocking {
        var kitsuCalls = 0
        Net.apiTransport = { url, _, _ ->
            if (url.contains("kitsu.io")) kitsuCalls += 1
            val decoded = java.net.URLDecoder.decode(url, "UTF-8")
            when {
                decoded.contains("filter[text]=Card Captor Sakura") ->
                    kitsuResponse(kitsuTitle("207", "Cardcaptor Sakura", 1998, listOf("Cardcaptors")))
                decoded.contains("filter[text]=Cardcaptors") ->
                    kitsuResponse(kitsuTitle("207", "Cardcaptor Sakura", 1998, listOf("Cardcaptors")))
                else -> """{"data":[]}"""
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "cardcaptor", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "cardcaptor")
        val card = ranked.single { it.source == SourceId.SERIENSTREAM }
        assertEquals("Card Captor Sakura", card.title)
        assertEquals(0, kitsuCalls)
        assertTrue(messages.any { it.contains("Kitsu wird erst beim Öffnen") })
        val opened = SeriesAnimeFilter.resolveDoubtfulOnOpen(card.url, messages::add)
        assertEquals("https://aniworld.to/anime/cardcaptors", opened)
        assertTrue(kitsuCalls > 0)
        assertTrue(
            messages.any {
                it.contains("Card Captor Sakura") && it.contains("gleiche Kitsu-ID 207") &&
                    it.contains("AniWorld")
            }
        )
        val callsAfterOpen = kitsuCalls
        assertEquals("https://aniworld.to/anime/cardcaptors",
            SeriesAnimeFilter.resolveDoubtfulOnOpen(card.url, messages::add))
        assertEquals(callsAfterOpen, kitsuCalls)
    }

    @Test
    fun kitsuFailureOnOpenIsNotRetriedInTheSameRun() = runBlocking {
        var failKitsu = true
        var kitsuCalls = 0
        Net.apiTransport = { url, _, _ ->
            if (url.contains("kitsu.io")) {
                kitsuCalls += 1
                if (failKitsu) throw java.io.IOException("offline")
                val decoded = java.net.URLDecoder.decode(url, "UTF-8")
                if (decoded.contains("Card Captor Sakura") || decoded.contains("Cardcaptors")) {
                    kitsuResponse(kitsuTitle("207", "Cardcaptor Sakura", 1998, listOf("Cardcaptors")))
                } else {
                    """{"data":[]}"""
                }
            } else {
                """{"data":[]}"""
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "cardcaptor", messages::add).cards
        val card = hits.single { it.source == SourceId.SERIENSTREAM }
        assertEquals(null, SeriesAnimeFilter.resolveDoubtfulOnOpen(card.url, messages::add))
        assertTrue(messages.any { it.contains("vorübergehend nicht verfügbar") })
        val callsAfterFirstOpen = kitsuCalls
        assertTrue(callsAfterFirstOpen > 0)
        failKitsu = false
        assertEquals(null, SeriesAnimeFilter.resolveDoubtfulOnOpen(card.url, messages::add))
        assertEquals(callsAfterFirstOpen, kitsuCalls)
    }

    @Test
    fun kitsuYearMismatchKeepsSerienstreamTitle() = runBlocking {
        Net.transport = { url ->
            if (url.contains("aniworld.to/anime/cardcaptors")) {
                detail(null, year = "2020")
            } else page(url)
        }
        Net.apiTransport = { url, _, _ ->
            val decoded = java.net.URLDecoder.decode(url, "UTF-8")
            when {
                decoded.contains("filter[text]=Card Captor Sakura") ||
                    decoded.contains("filter[text]=Cardcaptors") ->
                    kitsuResponse(kitsuTitle("207", "Cardcaptor Sakura", 1998, listOf("Cardcaptors")))
                else -> """{"data":[]}"""
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "cardcaptor", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "cardcaptor")
        val card = ranked.single { it.source == SourceId.SERIENSTREAM }
        assertEquals("Card Captor Sakura", card.title)
        assertTrue(ranked.none { it.title == "Cardcaptors" })
        assertEquals(null, SeriesAnimeFilter.resolveDoubtfulOnOpen(card.url, messages::add))
        assertTrue(messages.any { it.contains("keine eindeutige Zuordnung") })
    }

    @Test
    fun kitsuFranchiseAliasWithoutImdbKeepsSerienstreamTitle() = runBlocking {
        Net.transport = { url ->
            when {
                url.contains("aniworld.to/suche") && url.contains("term=hack") ->
                    "<a href=\"/anime/hacksign\"><img alt=\".hack//SIGN\" src=\"https://x/hack.jpg\"></a>"
                url.contains("aniworld.to/anime/hacksign") -> detail(null, year = "2002")
                url.contains("serienstream.to/serie/hack-legend-of-the-twilight") ->
                    detail("tt0419299", year = "2003")
                else -> page(url)
            }
        }
        Net.apiTransport = { url, _, _ ->
            val decoded = java.net.URLDecoder.decode(url, "UTF-8")
            when {
                decoded.contains("filter[text]=.hack//SIGN") ->
                    kitsuResponse(kitsuTitle("30", ".hack//SIGN", 2002))
                decoded.contains("filter[text]=.hack//Legend of the Twilight") ->
                    kitsuResponse(kitsuTitle("273", ".hack//Legend of the Twilight", 2003))
                else -> """{"data":[]}"""
            }
        }
        val messages = ArrayList<String>()
        val hits = SearchLogic.one(Kind.ANIME, "hack legend", messages::add).cards
        val ranked = SearchLogic.relevance(hits, "hack legend")
        val card = ranked.single { it.source == SourceId.SERIENSTREAM }
        assertEquals(".hack//Legend of the Twilight", card.title)
        assertEquals(null, SeriesAnimeFilter.resolveDoubtfulOnOpen(card.url, messages::add))
        assertTrue(
            messages.any {
                it.contains("Prüfung \".hack//Legend of the Twilight\"") &&
                    it.contains("andere Kitsu-ID") && it.contains("273")
            }
        )
        assertTrue(
            messages.none {
                it.contains(".hack//Legend of the Twilight") && it.contains("zu AniWorld entfernt")
            }
        )
    }

    @Test
    fun hangingImdbDetailFetchDoesNotBlockTheSearch() = runBlocking {
        SeriesAnimeFilter.posterTimeoutMs = 80L
        SeriesAnimeFilter.imdbTotalTimeoutMs = 120L
        Net.transport = { url ->
            if (url.contains("serienstream.to/serie/sorcery-fight")) {
                delay(5_000)
                detail(null)
            } else page(url)
        }
        val messages = ArrayList<String>()
        SeriesAnimeFilter.onTrace = { messages.add(it) }
        val aw = listOf(
            Card(
                title = "Jujutsu Kaisen",
                url = "https://aniworld.to/anime/jujutsu-kaisen",
                source = SourceId.ANIWORLD,
                kind = Kind.ANIME
            )
        )
        val started = System.currentTimeMillis()
        val hits = withTimeout(2_000) {
            SeriesAnimeFilter.mergeAnimeSearch("sorcery", aw)
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals(listOf("Jujutsu Kaisen", "Sorcery Fight"), hits.map { it.title })
        assertTrue("Suche wartete ${elapsed} ms", elapsed < 1_000)
        assertTrue(
            messages.any {
                it.contains("IMDb laden Serienstream \"Sorcery Fight\": Start") &&
                    it.contains("Zeitlimit=")
            }
        )
        assertTrue(messages.any { it.contains("IMDb laden Serienstream") && it.contains("abgebrochen (Zeitlimit") })
        assertTrue(messages.any { it.contains("Zeitbudget erreicht") })
        assertTrue(messages.any { it.contains("als zweifelhaft gewertet") })
    }

    @Test
    fun preloadLoadsIndexOnceAndKeepsItInMemory() = runBlocking {
        SeriesAnimeFilter.prepare()
        assertEquals(1, stGenreRequests)
        val urls = SeriesAnimeFilter.animeUrls()
        assertTrue("https://serienstream.to/serie/attack-on-titan" in urls)
        assertFalse("https://serienstream.to/serie/dark" in urls)
        val cards = listOf(
            Card(
                title = "Attack on Titan",
                url = "https://serienstream.to/serie/attack-on-titan",
                source = SourceId.SERIENSTREAM,
                kind = Kind.SERIES
            ),
            Card(
                title = "Dark",
                url = "https://serienstream.to/serie/dark",
                source = SourceId.SERIENSTREAM,
                kind = Kind.SERIES
            )
        )
        assertEquals(listOf("Dark"), SeriesAnimeFilter.filterCards(cards).map { it.title })
        SeriesAnimeFilter.prepare()
        assertEquals(1, stGenreRequests)
    }

    @Test
    fun freshStoredIndexIsUsedWithoutNetwork() = runBlocking {
        val stored = """{"savedAt":${System.currentTimeMillis()},"entries":[
            {"url":"https://serienstream.to/serie/attack-on-titan","title":"Attack on Titan","aliases":[]}
        ]}"""
        var written: String? = null
        SeriesAnimeFilter.indexRead = { stored }
        SeriesAnimeFilter.indexWrite = { written = it }
        val source = SerienstreamSource()
        val titles = source.search("x").map { it.title }
        assertTrue("Dark" in titles)
        assertFalse("Attack on Titan" in titles)
        assertEquals(0, stGenreRequests)
        assertTrue("https://serienstream.to/serie/attack-on-titan" in SeriesAnimeFilter.animeUrls())
        assertEquals(null, written)
    }

    @Test
    fun staleStoredIndexLoadsFreshAndWritesCache() = runBlocking {
        val old = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L
        val stored = """{"savedAt":$old,"entries":[
            {"url":"https://serienstream.to/serie/old-anime","title":"Old Anime","aliases":[]}
        ]}"""
        var written: String? = null
        SeriesAnimeFilter.indexRead = { stored }
        SeriesAnimeFilter.indexWrite = { written = it }
        val urls = SeriesAnimeFilter.animeUrls()
        assertEquals(1, stGenreRequests)
        assertTrue("https://serienstream.to/serie/attack-on-titan" in urls)
        assertFalse("https://serienstream.to/serie/old-anime" in urls)
        val saved = written.orEmpty()
        assertTrue(saved.contains("attack-on-titan"))
    }

    @Test
    fun failedNetworkFallsBackToStoredIndex() = runBlocking {
        val old = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L
        val stored = """{"savedAt":$old,"entries":[
            {"url":"https://serienstream.to/serie/attack-on-titan","title":"Attack on Titan","aliases":[]}
        ]}"""
        Net.transport = { url ->
            if (url.contains("serienstream.to/serien?by=genre")) {
                stGenreRequests += 1
                throw RuntimeException("offline")
            }
            page(url)
        }
        SeriesAnimeFilter.indexRead = { stored }
        val urls = SeriesAnimeFilter.animeUrls()
        assertEquals(1, stGenreRequests)
        assertTrue("https://serienstream.to/serie/attack-on-titan" in urls)
    }
}
