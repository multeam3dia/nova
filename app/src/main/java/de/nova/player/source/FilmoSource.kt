package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Genre
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.core.PopularRow
import de.nova.player.core.Stream
import de.nova.player.stream.Extractors
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Movies. */
class FilmoSource : ContentSource {
    override val id = SourceId.FILMO
    override val kind = Kind.MOVIE
    override val base = "https://filmo.to"

    private fun trim(url: String): String {
        val slug = url.substringAfter("/movies/").trim('/').substringBefore("/").substringBefore("?")
        return "$base/movies/$slug"
    }

    private fun cards(doc: Element) = Cards.parse(doc, base, "/movies/", id, kind, ::trim)

    override suspend fun popular(): List<Card> = cards(Net.doc("$base/popular"))

    // The popular page groups its covers under headings like "Top Kinofilme".
    // Each heading links to its own page, which holds the whole list.
    override suspend fun popularRows(): List<PopularRow> =
        Cards.rows(Net.doc("$base/popular"), "div.video-row", "h3", ::cards) { block ->
            block.selectFirst("a[href*=/collections/]")?.attr("href")
                ?.let { Net.absolute(base, it) }
        }.map { it.copy(name = neutral(it.name)) }

    override suspend fun popularPage(row: PopularRow, page: Int): List<Card> {
        val url = row.moreUrl ?: return emptyList()
        return cards(Net.doc(Cards.withPage(url, page)))
    }

    // One heading of the site names its own brands. The app shows no site name.
    private fun neutral(name: String): String = when {
        name.contains("Filmo", true) || name.contains("Netflix", true) -> "Neu bei uns"
        else -> name
    }

    override suspend fun catalog(page: Int): List<Card> =
        cards(Net.doc("$base/movies?page=${page.coerceAtLeast(1)}"))

    override suspend fun byLetter(letter: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        val slug = letter.lowercase()
        val url = if (p == 1) "$base/letters/$slug" else "$base/letters/$slug?page=$p"
        return cards(Net.doc(url))
    }

    override suspend fun genres(): List<Genre> {
        val doc = Net.doc("$base/genres")
        val list = Cards.genres(doc, base, "/genres/")
        return list.ifEmpty { fallbackGenres }
    }

    override suspend fun byGenre(slug: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        val url = if (p == 1) "$base/genres/$slug" else "$base/genres/$slug?page=$p"
        return cards(Net.doc(url))
    }

    override suspend fun search(query: String): List<Card> {
        if (query.isBlank()) return emptyList()
        val url = "$base/search?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return cards(Net.doc(url))
    }

    override suspend fun details(url: String): Details {
        val doc = Net.doc(url)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val synopsis = doc.selectFirst("p.movie-detail-synopsis")?.text()
            ?: doc.selectFirst("meta[name=description]")?.attr("content")
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content")
        val year = field(doc, "Erscheinungsdatum")?.let { Regex("""(19|20)\d{2}""").find(it)?.value }
        val runtime = field(doc, "Laufzeit")?.trim()
        val genres = fieldLinks(doc, "Genres")

        return Details(
            title = title.ifBlank { trim(url).substringAfterLast("/") },
            url = trim(url),
            source = id,
            kind = kind,
            poster = poster?.let { Net.absolute(base, it) },
            description = synopsis,
            year = year,
            genres = genres,
            extra = runtime,
            seasons = listOf(Season("Film", trim(url), 1)),
            single = true
        )
    }

    override suspend fun episodes(seasonUrl: String): List<Episode> {
        val details = details(seasonUrl)
        return listOf(Episode(details.title, details.url, 1, 0, true))
    }

    override suspend fun hosters(pageUrl: String): List<Hoster> {
        val doc = Net.doc(pageUrl)
        val csrf = doc.selectFirst("meta[name=csrf-token]")?.attr("content").orEmpty()
        val out = ArrayList<Hoster>()
        for (row in doc.select("div.provider-row")) {
            val lang = row.selectFirst(".provider-row__lang")?.text()?.trim().orEmpty()
            val label = when {
                lang.contains("Deutsch", true) -> "Deutsch"
                lang.contains("English", true) -> "Englisch"
                lang.isBlank() -> "Deutsch"
                else -> lang
            }
            for (chip in row.select("[data-provider-chip]")) {
                val name = chip.attr("aria-label").trim().ifBlank {
                    chip.text().trim()
                }
                val token = chip.attr("data-p").trim()
                if (name.isBlank() || token.isBlank()) continue
                out.add(Hoster(name, label, "$token|$csrf"))
            }
        }
        return out.distinctBy { it.trackLabel + "|" + it.name }
    }

    override suspend fun resolve(hoster: Hoster, pageUrl: String): Stream {
        val token = hoster.url.substringBefore("|")
        val csrf = hoster.url.substringAfter("|", "")
        val json = Net.postJson("$base/n", """{"p":"$token"}""", pageUrl, csrf)
        val x = Regex(""""x"\s*:\s*"([^"]+)"""").find(json)?.groupValues?.get(1)
            ?: throw IllegalStateException("Kein Abspiel-Token für ${hoster.name}")
        val (target, _) = Net.follow("$base/n/$x", pageUrl)
        if (target.contains("filmo.to")) {
            throw IllegalStateException("Der Anbieter hat nicht weitergeleitet")
        }
        return Extractors.resolve(hoster.name, target, pageUrl)
    }

    private fun field(doc: Document, label: String): String? {
        for (dt in doc.select("dt")) {
            if (!dt.text().contains(label, ignoreCase = true)) continue
            val dd = dt.nextElementSibling() ?: continue
            return dd.text().trim().ifBlank { null }
        }
        return null
    }

    private fun fieldLinks(doc: Document, label: String): List<String> {
        for (dt in doc.select("dt")) {
            if (!dt.text().contains(label, ignoreCase = true)) continue
            val dd = dt.nextElementSibling() ?: continue
            val links = dd.select("a").map { it.text().trim() }.filter { it.isNotEmpty() }
            if (links.isNotEmpty()) return links
            return dd.text().split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
        return emptyList()
    }

    private val fallbackGenres = listOf(
        Genre("Action", "action"), Genre("Abenteuer", "adventure"),
        Genre("Animation", "animation"), Genre("Komödie", "comedy"),
        Genre("Krimi", "crime"), Genre("Drama", "drama"),
        Genre("Fantasy", "fantasy"), Genre("Horror", "horror"),
        Genre("Mystery", "mystery"), Genre("Science Fiction", "science-fiction"),
        Genre("Thriller", "thriller")
    )
}
