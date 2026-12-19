package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.ProgressEntry
import de.nova.player.data.SearchLogic
import de.nova.player.metadata.ExternalIds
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
        SeriesAnimeFilter.resolveIds = null
        SeriesAnimeFilter.onTrace = null
        stGenreRequests = 0
        Net.transport = { url -> page(url) }
    }

    @After
    fun tearDown() {
        Net.transport = null
        SeriesAnimeFilter.cachedImdb = null
        SeriesAnimeFilter.saveDetails = null
        SeriesAnimeFilter.resolveIds = null
        SeriesAnimeFilter.onTrace = null
        SeriesAnimeFilter.clear()
    }

    private fun detail(imdb: String?): String = buildString {
        append("<html><body><h1>Title</h1>")
        if (imdb != null) {
            append("<a href=\"https://www.imdb.com/title/$imdb/\">IMDb</a>")
        }
        append("</body></html>")
    }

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
              <li class="series-item" data-search="some title some title"><a href="/serie/some-title">Some Title</a></li>
              <li class="series-item" data-search="some other some other"><a href="/serie/some-other">Some Other</a></li>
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
        url.contains("serienstream.to/serie/30-sai-made-doutei") ->
            """<html><body><h1>30-sai made Doutei</h1>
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
        val hits = SearchLogic.one(Kind.ANIME, "30-sai")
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
                title = "Jujutsu Kaisen",
                url = "https://aniworld.to/anime/jujutsu-kaisen",
                source = SourceId.ANIWORLD,
                kind = Kind.ANIME
            )
        )
        SeriesAnimeFilter.resolveIds = { _, _, url, _ ->
            when {
                url.contains("/serie/sorcery-fight") || url.contains("/anime/jujutsu-kaisen") ->
                    ExternalIds(tvdb = 12345)
                else -> null
            }
        }
        val hits = SeriesAnimeFilter.mergeAnimeSearch("sorcery", aw)
        assertEquals(listOf("Jujutsu Kaisen"), hits.map { it.title })
        assertTrue(
            messages.any {
                it.contains("zu AniWorld entfernt") && it.contains("TVDB=12345")
            }
        )
    }

    @Test
    fun resolverDecidesWhenNameAndImdbDoNotMatch() = runBlocking {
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
        var resolverCalls = 0
        SeriesAnimeFilter.resolveIds = { _, _, url, _ ->
            resolverCalls += 1
            when {
                url.contains("/serie/sorcery-fight") || url.contains("/anime/jujutsu-kaisen") ->
                    ExternalIds(tvdb = 12345)
                else -> null
            }
        }
        val same = SeriesAnimeFilter.mergeAnimeSearch("sorcery", aw)
        assertEquals(listOf("Jujutsu Kaisen"), same.map { it.title })
        assertTrue(resolverCalls >= 2)
        assertTrue(
            messages.any {
                it.contains("Serienstream \"Sorcery Fight\" -> Metadaten-IDs Start")
            }
        )
        assertTrue(messages.any { it.contains("AniWorld \"Jujutsu Kaisen\" -> IDs TVDB=12345") })

        SeriesAnimeFilter.clear()
        SeriesAnimeFilter.resolveIds = { _, _, url, _ ->
            when {
                url.contains("/serie/sorcery-fight") -> ExternalIds(tvdb = 12345)
                url.contains("/anime/jujutsu-kaisen") -> ExternalIds(tvdb = 99999)
                else -> null
            }
        }
        val different = SeriesAnimeFilter.mergeAnimeSearch("sorcery", aw)
        assertEquals(
            listOf("Jujutsu Kaisen", "Sorcery Fight"),
            different.map { it.title }
        )
        assertEquals(SourceId.SERIENSTREAM, different[1].source)
        assertEquals(Kind.ANIME, different[1].kind)
    }

    @Test
    fun hangingMetadataLookupDoesNotBlockTheSearch() = runBlocking {
        SeriesAnimeFilter.resolverCallTimeoutMs = 1_000L
        SeriesAnimeFilter.resolverTotalTimeoutMs = 120L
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
        var calls = 0
        SeriesAnimeFilter.resolveIds = { _, _, _, _ ->
            calls += 1
            delay(5_000)
            null
        }
        val started = System.currentTimeMillis()
        val hits = withTimeout(2_000) {
            SeriesAnimeFilter.mergeAnimeSearch("sorcery", aw)
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals(listOf("Jujutsu Kaisen", "Sorcery Fight"), hits.map { it.title })
        assertEquals(1, calls)
        assertTrue("Suche wartete ${elapsed} ms", elapsed < 1_000)
        assertTrue(
            messages.any {
                it.contains("Metadaten-IDs Start") && it.contains("Zeitlimit=") &&
                    !it.contains("Zeitlimit=1000 ms")
            }
        )
        assertTrue(messages.any { it.contains("abgebrochen (Zeitlimit") })
        assertTrue(messages.any { it.contains("Zeitbudget erreicht") })
    }

    @Test
    fun hangingImdbDetailFetchDoesNotBlockTheSearch() = runBlocking {
        SeriesAnimeFilter.posterTimeoutMs = 80L
        SeriesAnimeFilter.resolverCallTimeoutMs = 1_000L
        SeriesAnimeFilter.resolverTotalTimeoutMs = 120L
        SeriesAnimeFilter.resolveIds = { _, _, _, _ -> null }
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
    }
}
