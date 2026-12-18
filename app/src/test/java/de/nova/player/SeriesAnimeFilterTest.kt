package de.nova.player

import de.nova.player.core.Net
import de.nova.player.data.ProgressEntry
import de.nova.player.source.SerienstreamSource
import de.nova.player.source.SeriesAnimeFilter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SeriesAnimeFilterTest {
    private var animeRequests = 0

    @Before
    fun setUp() {
        SeriesAnimeFilter.clear()
        animeRequests = 0
        Net.transport = { url -> page(url) }
    }

    @After
    fun tearDown() {
        Net.transport = null
        SeriesAnimeFilter.clear()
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
              <li class="series-item" data-search="demon slayer, kimetsu no yaiba">
                <a href="/anime/demon-slayer">Demon Slayer: Kimetsu no Yaiba</a>
              </li>
              <li class="series-item" data-search="ayaka">
                <a href="/anime/ayaka">AYAKA (2023)</a>
              </li>
            </ul>
            """.trimIndent()
        }
        url.contains("serienstream.to/suche") -> """
            <a href="/serie/attack-on-titan"><img alt="Attack on Titan" src="https://x/a.jpg"></a>
            <a href="/serie/dark"><img alt="Dark" src="https://x/d.jpg"></a>
            <a href="/serie/one-piece"><img alt="One-Piece!" src="https://x/o.jpg"></a>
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
            </ul>
        """.trimIndent()
        else -> ""
    }

    @Test
    fun searchHidesAnimeTitles() = runBlocking {
        val hits = SerienstreamSource().search("x")
        assertEquals(listOf("Dark"), hits.map { it.title })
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
        assertTrue(hits.none { it.title.contains("One", ignoreCase = true) })
        assertTrue(hits.none { it.title == "AYAKA" })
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
            ProgressEntry("k1", "Folge 1", "Attack on Titan", "u1", "SERIENSTREAM", "SERIES"),
            ProgressEntry("k2", "Folge 1", "Dark", "u2", "SERIENSTREAM", "SERIES")
        )
        val keys = SeriesAnimeFilter.animeTitleKeys()
        assertEquals(
            listOf("Dark"),
            SeriesAnimeFilter.filterProgress(entries, keys).map { it.showTitle }
        )
    }
}
