package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.data.ProgressEntry
import de.nova.player.source.SerienstreamSource
import de.nova.player.source.SeriesAnimeFilter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SeriesAnimeFilterTest {
    private var animeRequests = 0
    private var detailRequests = 0
    private var liveActionImdb: String? = "tt11737520"

    @Before
    fun setUp() {
        SeriesAnimeFilter.clear()
        SeriesAnimeFilter.cachedImdb = null
        SeriesAnimeFilter.knownAnimeImdb = null
        SeriesAnimeFilter.saveDetails = null
        animeRequests = 0
        detailRequests = 0
        liveActionImdb = "tt11737520"
        Net.transport = { url -> page(url) }
    }

    @After
    fun tearDown() {
        Net.transport = null
        SeriesAnimeFilter.cachedImdb = null
        SeriesAnimeFilter.knownAnimeImdb = null
        SeriesAnimeFilter.saveDetails = null
        SeriesAnimeFilter.clear()
    }

    private fun detail(imdb: String?): String = buildString {
        append("<html><body><h1>Title</h1>")
        if (imdb != null) {
            append("<a href=\"https://www.imdb.com/title/$imdb/\">IMDb</a>")
        }
        append("</body></html>")
    }

    private fun page(url: String): String = when {
        url.contains("aniworld.to/animes") -> {
            animeRequests += 1
            """
            <ul class="series-list">
              <li class="series-item" data-search="attack on titan, shingeki no kyojin">
                <a href="/anime/attack-on-titan">Attack on Titan</a>
              </li>
              <li class="series-item" data-search="one piece">
                <a href="/anime/one-piece">One Piece</a>
              </li>
              <li class="series-item" data-search="demon slayer: kimetsu no yaiba kimetsu no yaiba, 귀멸의칼날">
                <a href="/anime/demon-slayer">Demon Slayer: Kimetsu no Yaiba</a>
              </li>
              <li class="series-item" data-search="ayaka">
                <a href="/anime/ayaka">AYAKA (2023)</a>
              </li>
            </ul>
            """.trimIndent()
        }
        url.contains("aniworld.to/anime/one-piece") -> {
            detailRequests += 1
            detail("tt0388629")
        }
        url.contains("aniworld.to/anime/demon-slayer") -> {
            detailRequests += 1
            detail("tt9335498")
        }
        url.contains("aniworld.to/anime/attack-on-titan") -> {
            detailRequests += 1
            detail("tt2560140")
        }
        url.contains("serienstream.to/serie/one-piece-2023") -> {
            detailRequests += 1
            detail(liveActionImdb)
        }
        url.contains("serienstream.to/serie/kimetsu-no-yaiba") -> {
            detailRequests += 1
            detail("tt9335498")
        }
        url.contains("serienstream.to/suche") -> """
            <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
            <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
            <a href="/serie/one-piece"><img alt="One-Piece!" src="https://x/o.jpg"></a>
            <a href="/serie/one-piece-2023"><img alt="One Piece (2023)" src="https://x/o2.jpg"></a>
            <a href="/serie/kimetsu-no-yaiba"><img alt="Kimetsu no Yaiba" src="https://x/k.jpg"></a>
            <a href="/serie/ayaka"><img alt="AYAKA" src="https://x/y.jpg"></a>
        """.trimIndent()
        url.contains("serienstream.to/genre/action") -> """
            <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
            <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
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
        else -> ""
    }

    @Test
    fun searchHidesAnimeTitlesButKeepsLiveActionRemake() = runBlocking {
        val titles = SerienstreamSource().search("x").map { it.title }
        assertTrue(titles.contains("Dark"))
        assertTrue(titles.contains("One Piece (2023)"))
        assertFalse(titles.contains("Attack on Titan"))
        assertFalse(titles.contains("One-Piece!"))
        assertFalse(titles.contains("Kimetsu no Yaiba"))
        assertFalse(titles.contains("AYAKA"))
    }

    @Test
    fun genreLetterCatalogAndPopularHideAnimeTitles() = runBlocking {
        val source = SerienstreamSource()
        assertEquals(listOf("Dark"), source.byGenre("action", 1).map { it.title })
        assertEquals(listOf("Dark"), source.byLetter("A", 1).map { it.title })
        assertEquals(listOf("Dark"), source.catalog(1).map { it.title })
        val rows = source.popularRows()
        assertEquals(listOf("Dark"), rows.single().cards.map { it.title })
        val page = source.popularPage(rows.single(), 2)
        assertEquals(listOf("Dark"), page.map { it.title })
    }

    @Test
    fun aliasesAndYearSuffixMatch() = runBlocking {
        val hits = SerienstreamSource().search("x")
        assertTrue(hits.none { it.title.contains("Kimetsu", ignoreCase = true) })
        assertTrue(hits.none { it.title.contains("One", ignoreCase = true) && it.title != "One Piece (2023)" })
        assertTrue(hits.none { it.title == "AYAKA" })
    }

    @Test
    fun liveActionRemakeStaysWhenImdbDiffers() = runBlocking {
        val source = SerienstreamSource()
        val kept = source.search("x").map { it.title }
        assertTrue(kept.contains("One Piece (2023)"))
        assertTrue(detailRequests >= 2)
        // A second view uses the IMDb cache and makes no new requests.
        val before = detailRequests
        source.search("x")
        assertEquals(before, detailRequests)
    }

    @Test
    fun missingImdbFallsBackToTitleMatch() = runBlocking {
        liveActionImdb = null
        val source = SerienstreamSource()
        assertFalse(source.search("x").any { it.title == "One Piece (2023)" })
    }

    @Test
    fun cachedImdbIdsAvoidDetailRequests() = runBlocking {
        SeriesAnimeFilter.cachedImdb = { kind, url ->
            when {
                kind == Kind.SERIES && url.contains("/serie/one-piece-2023") -> "tt11737520"
                kind == Kind.ANIME && url.contains("/anime/one-piece") -> "tt0388629"
                kind == Kind.SERIES && url.contains("/serie/kimetsu-no-yaiba") -> "tt9335498"
                kind == Kind.ANIME && url.contains("/anime/demon-slayer") -> "tt9335498"
                else -> null
            }
        }
        val source = SerienstreamSource()
        val kept = source.search("x").map { it.title }
        assertTrue(kept.contains("One Piece (2023)"))
        assertEquals(0, detailRequests)
    }

    @Test
    fun knownAnimeImdbHidesDifferentName() = runBlocking {
        SeriesAnimeFilter.knownAnimeImdb = { setOf("tt9999999") }
        SeriesAnimeFilter.cachedImdb = { kind, url ->
            if (kind == Kind.SERIES && url.endsWith("/serie/dark")) "tt9999999" else null
        }
        val kept = SerienstreamSource().search("x").map { it.title }
        assertFalse(kept.contains("Dark"))
    }

    @Test
    fun realAnimeCatalogFindsDifferentNameByAlias() = runBlocking {
        // Real catalog markup: the primary alias shares the first comma segment
        // with the title ("... kimetsu no yaiba kimetsu no yaiba").
        Net.transport = { url ->
            when {
                url.contains("aniworld.to/animes") ->
                    javaClass.classLoader!!.getResource("fixtures/aniworld_catalog.html")!!.readText()
                url.contains("serienstream.to/suche") ->
                    """<a href="/serie/kimetsu-no-yaiba"><img alt="Kimetsu no Yaiba" src="https://x/k.jpg"></a>"""
                url.contains("serienstream.to/serie/kimetsu-no-yaiba") -> detail("tt9335498")
                url.contains("aniworld.to/anime/demon-slayer-kimetsu-no-yaiba") -> detail("tt9335498")
                else -> page(url)
            }
        }
        SeriesAnimeFilter.clear()
        val hits = SerienstreamSource().search("x")
        assertTrue(hits.isEmpty())
    }

    @Test
    fun animeCatalogLoadsOnceForManyViews() = runBlocking {
        val source = SerienstreamSource()
        source.search("x")
        source.byGenre("action", 1)
        source.byLetter("A", 1)
        assertEquals(1, animeRequests)
    }

    @Test
    fun failedAnimeCatalogLeavesSeriesVisibleAndIsNotRetriedAtOnce() = runBlocking {
        SeriesAnimeFilter.clear()
        Net.transport = { url ->
            if (url.contains("aniworld.to/animes")) {
                animeRequests += 1
                throw RuntimeException("offline")
            }
            page(url)
        }
        val source = SerienstreamSource()
        val first = source.search("x")
        val second = source.search("x")
        assertTrue(first.any { it.title == "Attack on Titan" })
        assertTrue(first.any { it.title == "Dark" })
        assertTrue(second.any { it.title == "Attack on Titan" })
        assertEquals(1, animeRequests)
    }

    @Test
    fun continueRowHidesAnimeTitles() = runBlocking {
        val entries = listOf(
            ProgressEntry(
                "k1", "Folge 1", "Attack on Titan",
                "https://serienstream.to/serie/attack-on-titan", "SERIENSTREAM", "SERIES"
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
}
