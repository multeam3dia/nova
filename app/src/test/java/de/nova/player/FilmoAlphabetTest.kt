package de.nova.player

import de.nova.player.core.Net
import de.nova.player.source.FilmoSource
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Filmo A–Z against synthetic sorted pages, so the search and filter logic is checked. */
class FilmoAlphabetTest {

    private val pages = listOf(
        listOf("3 Body Problem", "Alien", "Avatar", "Braveheart", "Cars"),
        listOf("Cars 2", "Dune", "Der Diktator", "Equalizer", "Zebra"),
        listOf("Zorro", "Zwei wie Pech und Schwefel", "Überläufer")
    )

    private fun html(titles: List<String>, total: Int): String = buildString {
        append("<html><body>")
        for (title in titles) {
            val slug = title.lowercase().replace(" ", "-")
            append(
                """<a href="https://filmo.to/movies/$slug">""" +
                    """<img alt="${title.replace("\"", "&quot;")}" src="https://filmo.to/p.jpg">""" +
                    "</a>"
            )
        }
        for (n in 1..total) {
            append("""<a href="/movies?sort=title_asc&amp;page=$n">$n</a>""")
        }
        append("</body></html>")
    }

    @Before
    fun setUp() {
        Net.transport = { url ->
            val match = Regex("""[?&]page=(\d+)""").find(url)
            val page = match?.groupValues?.get(1)?.toIntOrNull() ?: 1
            html(pages.getOrElse(page - 1) { emptyList() }, pages.size)
        }
    }

    @After
    fun tearDown() {
        Net.transport = null
    }

    @Test
    fun letterPagesCutTheSortedCatalog() = runBlocking {
        val source = FilmoSource()
        val b = source.byLetter("B", 1)
        assertEquals(listOf("Braveheart"), b.map { it.title })
        val c = source.byLetter("C", 1)
        assertEquals(listOf("Cars"), c.map { it.title })
        val c2 = source.byLetter("C", 2)
        assertEquals(listOf("Cars 2"), c2.map { it.title })
        val d = source.byLetter("D", 1)
        assertEquals(listOf("Dune", "Der Diktator"), d.map { it.title })
        val z = source.byLetter("Z", 1)
        assertEquals(listOf("Zebra"), z.map { it.title })
        val z2 = source.byLetter("Z", 2)
        assertEquals(listOf("Zorro", "Zwei wie Pech und Schwefel"), z2.map { it.title })
        val digits = source.byLetter("0-9", 1)
        assertEquals(listOf("3 Body Problem"), digits.map { it.title })
        assertTrue(source.byLetter("Q", 1).isEmpty())
    }

    @Test
    fun changedCatalogIsSeenWithoutRestart() = runBlocking {
        val source = FilmoSource()
        assertTrue(source.byLetter("Q", 1).isEmpty())
        // Same source instance again, now with a Q title on page 2.
        Net.transport = { url ->
            val match = Regex("""[?&]page=(\d+)""").find(url)
            val page = match?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val titles = if (page == 2) {
                pages[1] + listOf("Queen")
            } else pages.getOrElse(page - 1) { emptyList() }
            html(titles, pages.size)
        }
        assertEquals(listOf("Queen"), source.byLetter("Q", 1).map { it.title })
    }

    @Test
    fun pageCountAndLetterStartAreCached() = runBlocking {
        val urls = mutableListOf<String>()
        Net.transport = { url ->
            urls += url
            val match = Regex("""[?&]page=(\d+)""").find(url)
            val page = match?.groupValues?.get(1)?.toIntOrNull() ?: 1
            html(pages.getOrElse(page - 1) { emptyList() }, pages.size)
        }
        val source = FilmoSource()
        assertEquals(listOf("Braveheart"), source.byLetter("B", 1).map { it.title })
        assertTrue(urls.size > 1)
        urls.clear()
        assertEquals(listOf("Braveheart"), source.byLetter("B", 1).map { it.title })
        assertEquals(1, urls.size)
        assertTrue(urls.single().contains("sort=title_asc"))
        assertTrue(urls.single().contains("page=1"))
        urls.clear()
        assertEquals(listOf("Cars"), source.byLetter("C", 1).map { it.title })
        assertTrue(urls.none { it.endsWith("movies?sort=title_asc") })
    }

    @Test
    fun grownCatalogReloadsTotalAndLetterStarts() = runBlocking {
        val oldPages = listOf(
            listOf("Alien", "Avatar", "Braveheart", "Cars", "Dune"),
            listOf("Matrix", "Memento", "Zebra", "Zorro", "Zwei wie Pech und Schwefel")
        )
        val shiftedPages = listOf(
            listOf("Alien", "Avatar", "Braveheart", "Cars", "Dune"),
            listOf("Mad Max", "Matrix", "Memento", "Mulan", "München"),
            listOf("Zebra", "Zorro", "Zwei wie Pech und Schwefel")
        )
        val grownPages = listOf(
            oldPages[0],
            shiftedPages[1],
            listOf("Zebra", "Zorro", "Zwei wie Pech und Schwefel", "Zulu", "Zweite Chance"),
            listOf("Zzz", "Zzz 2")
        )
        var catalog = oldPages
        Net.transport = { url ->
            val match = Regex("""[?&]page=(\d+)""").find(url)
            val page = match?.groupValues?.get(1)?.toIntOrNull() ?: 1
            html(catalog.getOrElse(page - 1) { emptyList() }, catalog.size)
        }
        val source = FilmoSource()
        val oldZ = listOf("Zebra", "Zorro", "Zwei wie Pech und Schwefel")
        assertEquals(oldZ, source.byLetter("Z", 1).map { it.title })

        // More titles before Z push its start page to page 3.
        catalog = shiftedPages
        assertEquals(oldZ, source.byLetter("Z", 1).map { it.title })

        // A new last page must be reachable after the cached page count.
        catalog = grownPages
        assertEquals(listOf("Zzz", "Zzz 2"), source.byLetter("Z", 2).map { it.title })
    }

    @Test
    fun filmoResolveReportsAMissingTokenAndBadRedirect() = runBlocking {
        val source = FilmoSource()
        val hoster = de.nova.player.core.Hoster("VOE", "Deutsch", "token|csrf")
        Net.transport = { url -> if (url.contains("/n")) "{}" else "" }
        val missing = runCatching { source.resolve(hoster, "https://filmo.to/movies/x") }
        assertEquals("Kein Abspiel-Link auf dieser Seite.", missing.exceptionOrNull()?.message)

        Net.transport = { url -> if (url.contains("/n")) """{"x":"abc"}""" else "" }
        val badRedirect = runCatching { source.resolve(hoster, "https://filmo.to/movies/x") }
        assertEquals("Die Weiterleitung hat nicht geklappt.", badRedirect.exceptionOrNull()?.message)
    }
}
