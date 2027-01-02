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
import kotlinx.coroutines.CancellationException
import java.util.Locale
import org.jsoup.nodes.Element

/** Anime and anime movies. */
class AniworldSource : ContentSource {
    override val id = SourceId.ANIWORLD
    override val kind = Kind.ANIME
    override val base: String get() = SourceDomains.base(id)

    private val YEAR = Regex("""(?:19|20)\d{2}""")
    private val YEAR_URL = Regex("""/jahr/(\d{4})""")
    private val SEASON = Regex("""/staffel-(\d+)""")
    private val EPISODE = Regex("""/staffel-(\d+)/episode-(\d+)""")
    private val FILM = Regex("""/filme/film-(\d+)""")
    private val FSK = Regex("""FSK\s+(\d+|NA)""")

    private fun trim(url: String): String {
        val path = SourceDomains.path(url)
        val slug = path.substringAfter("/anime/").trim('/').substringBefore("/")
        return "$base/anime/$slug"
    }

    override fun titleUrl(pageUrl: String): String = trim(pageUrl)

    private fun cards(doc: Element) =
        Cards.parse(doc, base, "/anime/", id, kind, ::trim)

    override suspend fun popular(): List<Card> =
        SourceDomains.html(id, "$base/beliebte-animes") { doc -> cards(doc) }

    // The popular page groups its covers under headings like
    // "Neue Staffeln diese Woche", "Meistgesehen gerade" and one block per
    // genre. The genre blocks link to their own page, which holds the whole
    // list page by page.
    override suspend fun popularRows(): List<PopularRow> =
        SourceDomains.html(id, "$base/beliebte-animes") { doc ->
            Cards.rows(
                doc,
                "div.mb-5, section.popular-genre-block",
                "h2, h3",
                ::cards
            ) { block ->
                block.selectFirst("a[href*=/genre/]")?.attr("href")
                    ?.let { Net.absolute(base, it) }
            }
        }

    override suspend fun popularPage(row: PopularRow, page: Int): List<Card> {
        val url = row.moreUrl ?: return emptyList()
        return SourceDomains.html(id, Cards.withPage(url, page)) { doc -> cards(doc) }
    }

    override suspend fun catalog(page: Int): List<Card> {
        if (page > 1) return emptyList()
        return SourceDomains.html(id, "$base/animes") { doc ->
            val withPoster = cards(doc)
            // "Alle Anime" is a plain index: title and link, no poster.
            if (withPoster.isNotEmpty()) withPoster
            else Cards.textList(doc, base, "/anime/", "li.series-item", id, kind)
        }
    }

    override suspend fun byLetter(letter: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        val url = if (p == 1) "$base/katalog/$letter" else "$base/katalog/$letter?page=$p"
        return SourceDomains.html(id, url) { doc -> cards(doc) }
    }

    /**
     * Raw titles and search aliases of all anime. The anime search uses them
     * for the duplicate check and the relevance, so this source does not
     * depend on search or metadata code.
     */
    internal suspend fun catalogTitles(): AnimeCatalogTitles =
        SourceDomains.html(id, "$base/animes") { doc ->
            val entries = ArrayList<AnimeCatalogEntry>()
            for (item in doc.select("li.series-item")) {
                val link = item.selectFirst("a[href*=/anime/]") ?: continue
                val url = Net.absolute(base, link.attr("href"))?.let(::trim) ?: continue
                val title = link.text().trim()
                val aliases = Cards.searchAliases(item.attr("data-search"), title)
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
        SourceDomains.html(id, url) { doc ->
            Cards.genres(doc, base, "/genre/")
                .filter { it.slug.lowercase(Locale.ROOT) !in LANGUAGE_GENRE_SLUGS }
        }
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        emptyList()
    }

    override suspend fun byGenre(slug: String, page: Int): List<Card> {
        val url = if (page <= 1) "$base/genre/$slug" else "$base/genre/$slug?page=$page"
        return SourceDomains.html(id, url) { doc -> cards(doc) }
    }

    override suspend fun searchWithPeople(query: String): SearchHits {
        if (query.isBlank()) return SearchHits()
        val url = "$base/suche?term=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return SourceDomains.html(id, url) { doc ->
            SearchHits(cards(doc), people(doc))
        }
    }

    override suspend fun personWorks(url: String): List<Card> =
        SourceDomains.html(id, url) { doc -> cards(doc) }

    private fun people(doc: Element): List<PersonHit> {
        val out = LinkedHashMap<String, PersonHit>()
        for (section in doc.select("section.search-block")) {
            val heading = section.selectFirst("h2") ?: continue
            if (heading.id() != "search-block-people" &&
                !heading.text().trim().startsWith("Personen", ignoreCase = true)
            ) continue
            for (a in section.select("a.search-row[href]")) {
                val name = a.selectFirst(".search-row__title")?.text() ?: a.text()
                val role = a.selectFirst(".search-row__meta")?.text()?.substringBefore("·")?.trim()
                People.add(out, base, a.attr("href"), name, role, id, kind)
            }
        }
        return out.values.toList()
    }

    override suspend fun details(url: String): Details =
        SourceDomains.html(id, url) { doc ->
            val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
            // The page clamps its description with a "more" button. The full
            // text is in the body span; the meta tag only holds a short excerpt.
            val description = doc.selectFirst("[data-desc-body]")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: doc.selectFirst("span.description-text")?.text()?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: doc.selectFirst("meta[name=description]")?.attr("content")
                ?: doc.selectFirst("meta[property=og:description]")?.attr("content")
            // The real cover is the channel image at the top of the page. og:image is
            // only a wide backdrop, or the site logo on pages without a picture, so
            // it comes second.
            val poster = doc.selectFirst("img[data-src*=/media/images/channel/], img[src*=/media/images/channel/]")
                ?.let { Cards.poster(it) }
                ?: doc.selectFirst("meta[property=og:image]")?.attr("content")
                    ?.takeUnless {
                        it.isBlank() || it.contains("og-default") || it.contains("/assets/logos/")
                    }
                ?: doc.selectFirst("meta[itemprop=image]")?.attr("content")
            // Year ranges like "2023 – 2026" use the first (start) year.
            val year = doc.selectFirst("a[href*=/jahr/]")?.text()?.trim()
                ?.let { YEAR.find(it)?.value }
                ?: YEAR_URL.find(doc.html())?.groupValues?.get(1)
            val genres = doc.select("a[href*=/genre/]").mapNotNull { link ->
                val slug = link.attr("href").substringAfterLast("/genre/")
                    .substringBefore("/").substringBefore("?").lowercase(java.util.Locale.ROOT)
                val text = link.text().trim()
                if (text.isEmpty() || slug in LANGUAGE_GENRE_SLUGS || link.hasClass("lang-chip")) {
                    null
                } else if (text.uppercase(java.util.Locale.ROOT)
                        .let { it.startsWith("DUB ") || it.startsWith("SUB ") }
                ) {
                    null
                } else text
            }.distinct()
            val directors = Cards.seriesGroup(doc, setOf("regie", "regisseur", "regisseure"))
            val actors = Cards.seriesGroup(doc, setOf("besetzung", "darsteller", "schauspieler"))
            val countries = Cards.seriesGroup(doc, setOf("land", "länder"))

            val seasons = LinkedHashMap<String, Season>()
            for (a in doc.select("a[href*=/staffel-]")) {
                val abs = Net.absolute(base, a.attr("href")) ?: continue
                val num = SEASON.find(abs)?.groupValues?.get(1)?.toIntOrNull()
                    ?: continue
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

            val fsk = FSK.find(doc.selectFirst("p.series-hero__meta")?.text().orEmpty())
                ?.groupValues?.get(1)
            Details(
                title = title.ifBlank { trim(url).substringAfterLast("/") },
                url = trim(url),
                source = id,
                kind = kind,
                poster = poster?.let { Net.absolute(base, it) },
                description = description?.let { Net.unescapeHtml(it) },
                year = year,
                genres = genres,
                rating = doc.selectFirst("meta[itemprop=ratingValue]")?.attr("content"),
                ageRating = fsk?.let { if (it == "NA") null else "FSK $it" },
                imdbId = Cards.imdbId(doc),
                // Numbered seasons first, then named seasons, films last.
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
            val movieSeason = seasonUrl.endsWith("/filme")
            if (!movieSeason) {
                // The episode table holds the real title of each episode.
                for (row in doc.select("tr.episode-row")) {
                    val abs = Cards.episodeHref(row)?.let { Net.absolute(base, it) } ?: continue
                    val m = EPISODE.find(abs) ?: continue
                    val s = m.groupValues[1].toIntOrNull() ?: continue
                    val n = m.groupValues[2].toIntOrNull() ?: continue
                    val title = Cards.episodeTitle(row) ?: "Episode $n"
                    out.putIfAbsent(abs, Episode(title, abs, n, s))
                }
            }
            for (a in doc.select("a[href]")) {
                val abs = Net.absolute(base, a.attr("href")) ?: continue
                if (movieSeason) {
                    val m = FILM.find(abs) ?: continue
                    val n = m.groupValues[1].toIntOrNull() ?: continue
                    val title = a.text().trim().takeIf { it.isNotEmpty() } ?: "Film $n"
                    out.putIfAbsent(abs, Episode(title, abs, n, 0, true))
                } else {
                    val m = EPISODE.find(abs) ?: continue
                    val s = m.groupValues[1].toIntOrNull() ?: continue
                    val n = m.groupValues[2].toIntOrNull() ?: continue
                    // Old pages have no table, so a plain link is the fallback.
                    out.putIfAbsent(abs, Episode("Episode $n", abs, n, s))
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
                val raw = btn.attr("data-play-url").trim()
                val abs = Net.absolute(base, raw) ?: continue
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
