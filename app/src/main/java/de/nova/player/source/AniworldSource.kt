package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Genre
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.PopularRow
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.core.Stream
import de.nova.player.data.SeasonOrder
import de.nova.player.stream.Extractors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** One anime title with its link and search aliases. */
internal data class AnimeCatalogEntry(
    val url: String,
    val title: String,
    val aliases: List<String>
)

/** Raw titles and search aliases of the anime catalog. */
internal data class AnimeCatalogTitles(val entries: List<AnimeCatalogEntry>)

/** Anime and anime movies. */
class AniworldSource : ContentSource {
    override val id = SourceId.ANIWORLD
    override val kind = Kind.ANIME
    override val base = "https://aniworld.to"

    private fun trim(url: String): String {
        val path = url.substringAfter(base)
        val slug = path.substringAfter("/anime/").trim('/').substringBefore("/")
        return "$base/anime/$slug"
    }

    override fun titleUrl(pageUrl: String): String = trim(pageUrl)

    private fun cards(doc: Element) =
        Cards.parse(doc, base, "/anime/", id, kind, ::trim)

    override suspend fun popular(): List<Card> = cards(Net.doc("$base/beliebte-animes"))

    // The popular page groups its covers under headings like
    // "Neue Staffeln diese Woche", "Meistgesehen gerade" and one block per
    // genre. The genre blocks link to their own page, which holds the whole
    // list page by page.
    override suspend fun popularRows(): List<PopularRow> = Cards.rows(
        Net.doc("$base/beliebte-animes"),
        "div.mb-5, section.popular-genre-block",
        "h2, h3",
        ::cards
    ) { block ->
        block.selectFirst("a[href*=/genre/]")?.attr("href")
            ?.let { Net.absolute(base, it) }
    }

    override suspend fun popularPage(row: PopularRow, page: Int): List<Card> {
        val url = row.moreUrl ?: return emptyList()
        return cards(Net.doc(Cards.withPage(url, page)))
    }

    override suspend fun catalog(page: Int): List<Card> {
        if (page > 1) return emptyList()
        val doc = Net.doc("$base/animes")
        val withPoster = cards(doc)
        // "Alle Anime" is a plain index: title and link, no poster.
        if (withPoster.isNotEmpty()) return withPoster
        return Cards.textList(doc, base, "/anime/", "li.series-item", id, kind)
    }

    override suspend fun byLetter(letter: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        val url = if (p == 1) "$base/katalog/$letter" else "$base/katalog/$letter?page=$p"
        return cards(Net.doc(url))
    }

    /**
     * Raw titles and search aliases of all anime. The series filter normalizes
     * them, so this source does not depend on search or metadata code.
     */
    internal suspend fun catalogTitles(): AnimeCatalogTitles = withContext(Dispatchers.Default) {
        val doc = Net.doc("$base/animes")
        val entries = ArrayList<AnimeCatalogEntry>()
        for (item in doc.select("li.series-item")) {
            val link = item.selectFirst("a[href*=/anime/]") ?: continue
            val url = Net.absolute(base, link.attr("href"))?.let(::trim) ?: continue
            val title = link.text().trim()
            val aliases = ArrayList<String>()
            val raw = item.attr("data-search")
            if (raw.isNotBlank()) {
                for (alias in raw.split(',')) {
                    val clean = alias.trim()
                    if (clean.isNotEmpty()) aliases.add(clean)
                }
                // The first comma segment often holds "main title + primary
                // alias" without a comma, e.g. "demon slayer: kimetsu no
                // yaiba kimetsu no yaiba". Strip the title to keep the alias.
                val first = raw.substringBefore(',').trim()
                if (title.isNotEmpty() && first.startsWith(title, ignoreCase = true)) {
                    val rest = first.substring(title.length).trim()
                    if (rest.isNotEmpty() && !rest.equals(title, ignoreCase = true)) {
                        aliases.add(rest)
                    }
                }
            }
            entries.add(AnimeCatalogEntry(url, title, aliases))
        }
        if (entries.isEmpty()) {
            for (card in Cards.textList(doc, base, "/anime/", "li.series-item", id, kind)) {
                entries.add(AnimeCatalogEntry(card.url, card.title, emptyList()))
            }
        }
        AnimeCatalogTitles(entries)
    }

    override suspend fun genres(): List<Genre> {
        // The home page only links its top genres. The search page has the
        // complete "Genres entdecken" list.
        val list = genreList("$base/suche")
        val baseList = if (list.isNotEmpty()) list else genreList(base).ifEmpty { fallbackGenres }
        // The site's "Ger" list holds the titles with German dubbing. Show it
        // as its own genre at the front, so it is easy to find.
        return listOf(Genre(GERMAN_AUDIO_NAME, GERMAN_AUDIO_SLUG)) + baseList
    }

    private suspend fun genreList(url: String): List<Genre> = try {
        Cards.genres(Net.doc(url), base, "/genre/")
            .filter { it.slug.lowercase(Locale.ROOT) !in LANGUAGE_GENRE_SLUGS }
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        emptyList()
    }

    override suspend fun byGenre(slug: String, page: Int): List<Card> {
        val url = if (page <= 1) "$base/genre/$slug" else "$base/genre/$slug?page=$page"
        return cards(Net.doc(url))
    }

    override suspend fun search(query: String): List<Card> {
        if (query.isBlank()) return emptyList()
        val url = "$base/suche?term=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return cards(Net.doc(url))
    }

    override suspend fun details(url: String): Details {
        val doc = Net.doc(url)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val description = doc.selectFirst("meta[name=description]")?.attr("content")
            ?: doc.selectFirst("meta[property=og:description]")?.attr("content")
        // The real cover is the channel image at the top of the page. og:image is
        // only a wide backdrop, or the site logo on pages without a picture, so
        // it comes second.
        val poster = doc.selectFirst("img[data-src*=/media/images/channel/], img[src*=/media/images/channel/]")
            ?.let { Cards.poster(it) }
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")
                ?.takeUnless { it.isBlank() || it.contains("og-default") || it.contains("/assets/logos/") }
            ?: doc.selectFirst("meta[itemprop=image]")?.attr("content")
        // Year ranges like "2023 – 2026" use the first (start) year.
        val year = doc.selectFirst("a[href*=/jahr/]")?.text()?.trim()
            ?.let { Regex("""(?:19|20)\d{2}""").find(it)?.value }
            ?: Regex("""/jahr/(\d{4})""").find(doc.html())?.groupValues?.get(1)
        val genres = doc.select("a[href*=/genre/]").mapNotNull { link ->
            val slug = link.attr("href").substringAfterLast("/genre/")
                .substringBefore("/").substringBefore("?").lowercase(java.util.Locale.ROOT)
            val text = link.text().trim()
            if (text.isEmpty() || slug in LANGUAGE_GENRE_SLUGS || link.hasClass("lang-chip")) {
                null
            } else if (text.uppercase(java.util.Locale.ROOT).let { it.startsWith("DUB ") || it.startsWith("SUB ") }) {
                null
            } else text
        }.distinct()
        val directors = Cards.seriesGroup(doc, setOf("regie", "regisseur", "regisseure"))
        val actors = Cards.seriesGroup(doc, setOf("besetzung", "darsteller", "schauspieler"))
        val countries = Cards.seriesGroup(doc, setOf("land", "länder"))

        val seasons = LinkedHashMap<String, Season>()
        for (a in doc.select("a[href*=/staffel-]")) {
            val abs = Net.absolute(base, a.attr("href")) ?: continue
            val num = Regex("""/staffel-(\d+)""").find(abs)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (!abs.contains(trim(url))) continue
            val key = "$base/anime/${trim(url).substringAfter("/anime/")}/staffel-$num"
            // Season 0 holds the films of a series, so it gets that name.
            val label = if (num == 0) "Filme" else "Staffel $num"
            val number = if (num == 0) null else num
            seasons.putIfAbsent(key, Season(label, key, number))
        }
        val moviePage = "$base/anime/${trim(url).substringAfter("/anime/")}/filme"
        if (doc.selectFirst("a[href*=/filme]") != null) {
            seasons.putIfAbsent(moviePage, Season("Filme", moviePage, null))
        }

        return Details(
            title = title.ifBlank { trim(url).substringAfterLast("/") },
            url = trim(url),
            source = id,
            kind = kind,
            poster = poster?.let { Net.absolute(base, it) },
            description = description?.let { Net.unescapeHtml(it) },
            year = year,
            genres = genres,
            rating = doc.selectFirst("meta[itemprop=ratingValue]")?.attr("content"),
            imdbId = Cards.imdbId(doc),
            // Numbered seasons first, then named seasons, films last.
            seasons = SeasonOrder.sort(seasons.values),
            directors = directors,
            actors = actors,
            countries = countries
        )
    }

    override suspend fun episodes(seasonUrl: String): List<Episode> {
        val doc = Net.doc(seasonUrl)
        val out = LinkedHashMap<String, Episode>()
        val movieSeason = seasonUrl.endsWith("/filme")
        if (!movieSeason) {
            // The episode table holds the real title of each episode.
            for (row in doc.select("tr.episode-row")) {
                val abs = Cards.episodeHref(row)?.let { Net.absolute(base, it) } ?: continue
                val m = Regex("""/staffel-(\d+)/episode-(\d+)""").find(abs) ?: continue
                val s = m.groupValues[1].toIntOrNull() ?: continue
                val n = m.groupValues[2].toIntOrNull() ?: continue
                val title = Cards.episodeTitle(row) ?: "Episode $n"
                out.putIfAbsent(abs, Episode(title, abs, n, s))
            }
        }
        for (a in doc.select("a[href]")) {
            val abs = Net.absolute(base, a.attr("href")) ?: continue
            if (movieSeason) {
                val m = Regex("""/filme/film-(\d+)""").find(abs) ?: continue
                val n = m.groupValues[1].toIntOrNull() ?: continue
                out.putIfAbsent(abs, Episode("Film $n", abs, n, 0, true))
            } else {
                val m = Regex("""/staffel-(\d+)/episode-(\d+)""").find(abs) ?: continue
                val s = m.groupValues[1].toIntOrNull() ?: continue
                val n = m.groupValues[2].toIntOrNull() ?: continue
                // Old pages have no table, so a plain link is the fallback.
                out.putIfAbsent(abs, Episode("Episode $n", abs, n, s))
            }
        }
        return out.values.sortedBy { it.number }
    }

    override suspend fun hosters(pageUrl: String): List<Hoster> {
        val doc = Net.doc(pageUrl)
        val out = ArrayList<Hoster>()
        for (btn in doc.select("button[data-play-url]")) {
            val name = btn.attr("data-provider-name").trim()
            if (name.isBlank()) continue
            val raw = btn.attr("data-play-url").trim()
            val abs = Net.absolute(base, raw) ?: continue
            val label = btn.attr("data-language-label").trim().ifBlank { "Deutsch" }
            out.add(Hoster(name, label, abs))
        }
        return out.distinctBy { it.trackLabel + "|" + it.name }
    }

    override suspend fun resolve(hoster: Hoster, pageUrl: String): Stream =
        Extractors.resolve(hoster.name, hoster.url, pageUrl)

    // AniWorld lists audio and subtitle availability with /genre/ links too.
    private val LANGUAGE_GENRE_SLUGS = setOf("ger", "gerdub", "gersub", "eng", "engdub", "engsub")
    private val GERMAN_AUDIO_SLUG = "ger"
    private val GERMAN_AUDIO_NAME = "Deutscher Ton"

    private val fallbackGenres = listOf(
        Genre("Action", "action"), Genre("Abenteuer", "abenteuer"),
        Genre("Komödie", "komodie"), Genre("Drama", "drama"),
        Genre("Fantasy", "fantasy"), Genre("Romanze", "romanze"),
        Genre("Mystery", "mystery"), Genre("Sci-Fi", "scifi"),
        Genre("Horror", "horror"), Genre("Sport", "sport"),
        Genre("Thriller", "thriller")
    )
}
