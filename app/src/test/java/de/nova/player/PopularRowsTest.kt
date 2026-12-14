package de.nova.player

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.source.Cards
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PopularRowsTest {

    private fun cards(block: org.jsoup.nodes.Element) =
        Cards.parse(block, "https://example.org", "/movie/", SourceId.FILMO, Kind.MOVIE) { it }

    private val html = """
        <html><body>
        <div class="video-row">
            <div><h3 class="mb-0">Top Kinofilme
                <a href="/collections/top"><span>Mehr anzeigen</span></a></h3></div>
            <a href="/movie/eins"><img alt="Eins" src="/1.jpg"></a>
            <a href="/movie/zwei"><img alt="Zwei" src="/2.jpg"></a>
        </div>
        <div class="video-row">
            <div><h3>Kinder- und Familienfilme</h3></div>
            <a href="/movie/drei"><img alt="Drei" src="/3.jpg"></a>
        </div>
        <div class="video-row">
            <div><h3>Leer</h3></div>
        </div>
        </body></html>
    """.trimIndent()

    @Test
    fun `page numbers go onto the list link`() {
        assertEquals("https://a.org/x", Cards.withPage("https://a.org/x", 1))
        assertEquals("https://a.org/x?page=2", Cards.withPage("https://a.org/x", 2))
        assertEquals("https://a.org/x?y=1&page=3", Cards.withPage("https://a.org/x?y=1", 3))
    }

    @Test
    fun `more pages drop the cards that are already shown`() {
        fun card(n: Int) = Card("T$n", "https://a.org/movie/$n", null, SourceId.FILMO, Kind.MOVIE)
        val shown = listOf(card(1), card(2))
        val next = listOf(card(1), card(2), card(3), card(3))
        assertEquals(listOf("T3"), Cards.newOnly(shown, next).map { it.title })
        assertEquals(emptyList<String>(), Cards.newOnly(shown, shown).map { it.title })
    }

    @Test
    fun `splits a page into its named rows`() {
        val rows = Cards.rows(Jsoup.parse(html), "div.video-row", "h3", ::cards)
        assertEquals(listOf("Top Kinofilme", "Kinder- und Familienfilme"), rows.map { it.name })
        assertEquals(listOf("Eins", "Zwei"), rows[0].cards.map { it.title })
        assertEquals(listOf("Drei"), rows[1].cards.map { it.title })
    }

    @Test
    fun `a group keeps the link to its full list`() {
        val rows = Cards.rows(
            Jsoup.parse(html),
            "div.video-row",
            "h3",
            ::cards
        ) { block -> block.selectFirst("a[href*=/collections/]")?.attr("href") }
        assertEquals("/collections/top", rows[0].moreUrl)
        assertEquals(null, rows[1].moreUrl)
    }

    @Test
    fun `a heading with emoji keeps its words`() {
        val page = Jsoup.parse("<div class=\"mb-5\"><h2>🔥 Meistgesehen gerade</h2>" +
            "<a href=\"/movie/eins\"><img alt=\"Eins\" src=\"/1.jpg\"></a></div>")
        val rows = Cards.rows(page, "div.mb-5", "h2", ::cards)
        assertEquals(listOf("Meistgesehen gerade"), rows.map { it.name })
        assertTrue(rows[0].cards.isNotEmpty())
    }
}
