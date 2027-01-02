package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Genre
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.PersonHit
import de.nova.player.core.PopularRow
import de.nova.player.core.SearchHits
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.core.Stream
import de.nova.player.data.SeasonOrder
import de.nova.player.stream.Extractors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Series. */
class SerienstreamSource : ContentSource {
    override val id = SourceId.SERIENSTREAM
    override val kind = Kind.SERIES
    override val base: String get() = SourceDomains.base(id)

    private val YEAR = Regex("""(?:19|20)\d{2}""")
    private val YEAR_URL = Regex("""/jahr/(\d{4})""")
    private val FSK = Regex("""FSK\s+(\d+|NA)""")
    private val SEASON = Regex("""/staffel-(\d+)""")
    private val EPISODE = Regex("""/staffel-(\d+)/episode-(\d+)""")

    private fun trim(url: String): String {
        val slug = SourceDomains.path(url).substringAfter("/serie/")
            .trim('/').substringBefore("/")
        return "$base/serie/$slug"
    }

    override fun titleUrl(pageUrl: String): String = trim(pageUrl)

    private fun cards(doc: Element) = Cards.parse(doc, base, "/serie/", id, kind, ::trim)

    // The anime genre list loads in parallel with the series page, so the first
    // series view waits for the slower of the two requests, not for both.
    private suspend fun loadFiltered(url: String): Pair<Document, List<Card>> = coroutineScope {
        val doc = async { SourceDomains.doc(id, url) }
        val ready = async { SeriesAnimeFilter.prepare() }
        val d = doc.await()
        ready.await()
        val list = withContext(Dispatchers.Default) { cards(d) }
        d to SeriesAnimeFilter.filterCards(list)
    }

    private suspend fun filteredCards(url: String): List<Card> = loadFiltered(url).second

    override suspend fun popular(): List<Card> = filteredCards("$base/beliebte-serien")

    // The popular page groups its covers under headings like
    // "Neue Staffeln diese Woche", "Meistgesehen gerade" and one block per
    // genre. The genre blocks link to their own page, which holds the whole
    // list page by page.
    override suspend fun popularRows(): List<PopularRow> = coroutineScope {
        val rows = async {
            val doc = SourceDomains.doc(id, "$base/beliebte-serien")
            withContext(Dispatchers.Default) {
                Cards.rows(doc, "div.mb-5", "h2, h3", ::cards) { block ->
                    block.selectFirst("a[href*=/genre/]")?.attr("href")
                        ?.let { Net.absolute(base, it) }
                }
            }
        }
        val ready = async { SeriesAnimeFilter.prepare() }
        val loaded = rows.await()
        ready.await()
        val all = loaded.flatMap { it.cards }
        val kept = SeriesAnimeFilter.filterCards(all).mapTo(HashSet()) { it.url }
        loaded.map { row -> row.copy(cards = row.cards.filter { it.url in kept }) }
    }

    override suspend fun popularPage(row: PopularRow, page: Int): List<Card> {
        val url = row.moreUrl ?: return emptyList()
        return filteredCards(Cards.withPage(url, page))
    }

    override suspend fun catalog(page: Int): List<Card> {
        if (page > 1) return emptyList()
        return coroutineScope {
            val doc = async { SourceDomains.doc(id, "$base/serien") }
            val ready = async { SeriesAnimeFilter.prepare() }
            val d = doc.await()
            ready.await()
            val list = withContext(Dispatchers.Default) {
                val withPoster = cards(d)
                if (withPoster.isNotEmpty()) withPoster
                else Cards.textList(d, base, "/serie/", "li.series-item", id, kind)
            }
            SeriesAnimeFilter.filterCards(list)
        }
    }

    /**
     * Titles of the site's "Anime" genre. The full list is one page, grouped
     * by genre, so one request returns all names and search aliases.
     */
    internal suspend fun animeCatalogTitles(): AnimeCatalogTitles = withContext(Dispatchers.Default) {
        val doc = SourceDomains.doc(id, "$base/serien?by=genre")
        val entries = ArrayList<AnimeCatalogEntry>()
        val heading = doc.select("h3").firstOrNull {
            it.text().trim().equals("Anime", ignoreCase = true)
        }
        if (heading != null) {
            var block = heading.parent()?.nextElementSibling()
            if (block == null || block.select("li.series-item").isEmpty()) {
                block = heading.nextElementSibling()
            }
            while (block != null && block.select("li.series-item").isEmpty()) {
                block = block.nextElementSibling()
            }
            val items = block?.select("li.series-item") ?: emptyList()
            for (item in items) {
                val link = item.selectFirst("a[href*=/serie/]") ?: continue
                val url = Net.absolute(base, link.attr("href"))?.let(::trim) ?: continue
                val title = link.text().trim()
                if (title.isEmpty()) continue
                entries.add(
                    AnimeCatalogEntry(
                        url = url,
                        title = title,
                        aliases = Cards.searchAliases(item.attr("data-search"), title)
                    )
                )
            }
        }
        AnimeCatalogTitles(entries)
    }

    override suspend fun byLetter(letter: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        val url = if (p == 1) "$base/katalog/$letter" else "$base/katalog/$letter?page=$p"
        return filteredCards(url)
    }

    override suspend fun genres(): List<Genre> {
        val list = SourceDomains.html(id, base) { doc ->
            Cards.genres(doc, base, "/genre/")
        }
        return list.ifEmpty { fallbackGenres }
    }

    override suspend fun byGenre(slug: String, page: Int): List<Card> {
        val url = if (page <= 1) "$base/genre/$slug" else "$base/genre/$slug?page=$page"
        return filteredCards(url)
    }

    override suspend fun searchWithPeople(query: String): SearchHits {
        if (query.isBlank()) return SearchHits()
        val url = "$base/suche?term=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val (doc, cards) = loadFiltered(url)
        return withContext(Dispatchers.Default) { SearchHits(cards, people(doc)) }
    }

    override suspend fun personWorks(url: String): List<Card> = filteredCards(url)

    private fun people(doc: Document): List<PersonHit> {
        val out = LinkedHashMap<String, PersonHit>()
        for (section in doc.select(".search-section--people")) {
            for (a in section.select("a[href]")) {
                val name = a.clone().also { it.select("small").remove() }.text()
                val role = a.selectFirst("small")?.text()
                People.add(out, base, a.attr("href"), name, role, id, kind)
            }
        }
        return out.values.toList()
    }

    override suspend fun details(url: String): Details =
        SourceDomains.html(id, url) { doc ->
            val title = doc.selectFirst("h1.h2, h1")?.text()?.trim().orEmpty()
            val description = doc.selectFirst("span.description-text")?.text()
                ?: doc.selectFirst("meta[name=description]")?.attr("content")
            val posterRaw = doc.selectFirst("img[data-src*=/media/images/channel/]")?.attr("data-src")
                ?: doc.selectFirst("meta[property=og:image]")?.attr("content")
            // Year ranges like "2017 – 2020" use the first (start) year.
            val year = doc.selectFirst("a[href*=/jahr/]")?.text()?.trim()
                ?.let { YEAR.find(it)?.value }
                ?: YEAR_URL.find(doc.html())?.groupValues?.get(1)
            val fsk = FSK.find(doc.text())?.groupValues?.get(1)
            val genres = Cards.seriesGroup(doc, setOf("genre", "genres")).ifEmpty {
                doc.select("a[href*=/genre/]").map { it.text().trim() }
                    .filter { it.isNotEmpty() }.distinct()
            }
            val directors = Cards.seriesGroup(doc, setOf("regie", "regisseur", "regisseure"))
            val actors = Cards.seriesGroup(doc, setOf("besetzung", "darsteller", "schauspieler"))
            val countries = Cards.seriesGroup(doc, setOf("land", "länder"))

            val slug = trim(url).substringAfter("/serie/")
            val seasons = LinkedHashMap<String, Season>()
            for (a in doc.select("a[href*=/staffel-]")) {
                val abs = Net.absolute(base, a.attr("href")) ?: continue
                if (!abs.contains("/serie/$slug/")) continue
                val num = SEASON.find(abs)?.groupValues?.get(1)?.toIntOrNull()
                    ?: continue
                val key = "$base/serie/$slug/staffel-$num"
                // Season 0 holds the films of a series, so it gets that name.
                val label = if (num == 0) "Filme" else "Staffel $num"
                val number = if (num == 0) null else num
                seasons.putIfAbsent(key, Season(label, key, number))
            }

            Details(
                title = title.ifBlank { slug },
                url = "$base/serie/$slug",
                source = id,
                kind = kind,
                poster = posterRaw?.let { Net.absolute(base, it) },
                description = description,
                year = year,
                genres = genres,
                rating = fsk?.let { if (it == "NA") null else "FSK $it" },
                imdbId = Cards.imdbId(doc),
                seasons = SeasonOrder.sort(seasons.values),
                directors = directors,
                actors = actors,
                countries = countries,
                trailerUrl = Trailers.fromDocument(doc)
            )
        }

    override suspend fun episodes(seasonUrl: String): List<Episode> =
        SourceDomains.html(id, seasonUrl) { doc ->
            val out = LinkedHashMap<String, Episode>()
            // The episode table holds the real title of each episode.
            for (row in doc.select("tr.episode-row")) {
                val abs = Cards.episodeHref(row)?.let { Net.absolute(base, it) } ?: continue
                val m = EPISODE.find(abs) ?: continue
                val s = m.groupValues[1].toIntOrNull() ?: continue
                val n = m.groupValues[2].toIntOrNull() ?: continue
                val title = Cards.episodeTitle(row) ?: "Episode $n"
                out.putIfAbsent(abs, Episode(title, abs, n, s))
            }
            if (out.isEmpty()) {
                // Old pages have no table, only plain links.
                for (a in doc.select("a[href*=/episode-]")) {
                    val abs = Net.absolute(base, a.attr("href")) ?: continue
                    val m = EPISODE.find(abs) ?: continue
                    val s = m.groupValues[1].toIntOrNull() ?: continue
                    val n = m.groupValues[2].toIntOrNull() ?: continue
                    val title = a.text().trim()
                    out.putIfAbsent(abs, Episode(title.ifBlank { "Episode $n" }, abs, n, s))
                }
            }
            out.values.sortedBy { it.number }
        }

    override suspend fun hosters(pageUrl: String): List<Hoster> =
        SourceDomains.html(id, pageUrl) { doc ->
            val out = ArrayList<Hoster>()
            for (btn in doc.select("button[data-play-url]")) {
                val name = btn.attr("data-provider-name").trim()
                if (name.isBlank()) continue
                val abs = Net.absolute(base, btn.attr("data-play-url").trim()) ?: continue
                val label = btn.attr("data-language-label").trim().ifBlank { "Deutsch" }
                out.add(Hoster(name, label, abs))
            }
            out.distinctBy { it.trackLabel + "|" + it.name }
        }

    override suspend fun resolve(hoster: Hoster, pageUrl: String): Stream = Extractors.resolve(
        hoster.name,
        hoster.url,
        SourceDomains.rewrite(id, pageUrl),
        follow = { url, referer -> SourceDomains.followHoster(id, url, referer) },
        redirect = { url, referer, timeout ->
            SourceDomains.redirectHoster(id, url, referer, timeout)
        }
    )

    private val fallbackGenres = listOf(
        Genre("Action", "action"), Genre("Abenteuer", "abenteuer"),
        Genre("Comedy", "comedy"), Genre("Drama", "drama"),
        Genre("Fantasy", "fantasy"), Genre("Horror", "horror"),
        Genre("Krimi", "krimi"), Genre("Mystery", "mystery"),
        Genre("Science-Fiction", "science-fiction"), Genre("Thriller", "thriller")
    )
}
