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
import de.nova.player.core.PersonHit
import de.nova.player.core.PopularRow
import de.nova.player.core.SearchHits
import de.nova.player.core.Stream
import de.nova.player.stream.Extractors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Movies. */
class FilmoSource : ContentSource {
    override val id = SourceId.FILMO
    override val kind = Kind.MOVIE
    override val base: String get() = SourceDomains.base(id)

    private val MARKS = Regex("\\p{Mn}+")
    private val PAGE = Regex("""[?&]page=(\d+)""")
    private val YEAR = Regex("""(19|20)\d{2}""")
    private val RATING = Regex("""IMDb\s+([\d.,]+)\s*/\s*10""")
    private val RATING_FALLBACK = Regex("""Bewertung\s+([\d.,]+)\s*/\s*10""")
    private val RESOLVE_LINK = Regex(""""x"\s*:\s*"([^"]+)"""")

    private fun trim(url: String): String {
        val slug = SourceDomains.path(url).substringAfter("/movies/")
            .trim('/').substringBefore("/").substringBefore("?")
        return "$base/movies/$slug"
    }

    override fun titleUrl(pageUrl: String): String = trim(pageUrl)

    private fun cards(doc: Element) = Cards.parse(doc, base, "/movies/", id, kind, ::trim)

    override suspend fun popular(): List<Card> =
        SourceDomains.html(id, "$base/popular") { doc -> cards(doc) }

    // The popular page groups its covers under headings like "Top Kinofilme".
    // Each heading links to its own page, which holds the whole list.
    override suspend fun popularRows(): List<PopularRow> =
        SourceDomains.html(id, "$base/popular") { doc ->
            Cards.rows(doc, "div.video-row", "h3", ::cards) { block ->
                block.selectFirst("a[href*=/collections/]")?.attr("href")
                    ?.let { Net.absolute(base, it) }
            }.map { it.copy(name = neutral(it.name)) }
        }

    override suspend fun popularPage(row: PopularRow, page: Int): List<Card> {
        val url = row.moreUrl ?: return emptyList()
        return SourceDomains.html(id, Cards.withPage(url, page)) { doc -> cards(doc) }
    }

    // One heading of the site names its own brands. The app shows no site name.
    private fun neutral(name: String): String = when {
        name.contains("Filmo", true) || name.contains("Netflix", true) -> "Neu bei uns"
        else -> name
    }

    override suspend fun catalog(page: Int): List<Card> =
        SourceDomains.html(id, "$base/movies?page=${page.coerceAtLeast(1)}") { doc -> cards(doc) }

    // The letter pages of the site mix titles of all letters. The catalog
    // sorted by title is clean, so the letter list is cut out of it here.
    // The page count and the start page of each letter stay cached in this
    // source instance. The titles of a page are still loaded fresh. When the
    // catalog grows, page count and start pages are loaded again.
    @Volatile
    private var cachedTotalPages: Int? = null
    private val cachedLetterStarts = ConcurrentHashMap<String, Int>()
    private val sortedLock = Mutex()

    private fun letterKey(title: String): Char {
        val clean = java.text.Normalizer.normalize(title.trim(), java.text.Normalizer.Form.NFD)
            .replace(MARKS, "")
        val first = clean.firstOrNull()?.lowercaseChar() ?: ' '
        return if (first in 'a'..'z') first else ' '
    }

    private fun matchesLetter(title: String, letter: String): Boolean =
        if (letter == "0-9") letterKey(title) == ' '
        else letterKey(title) == letter.lowercase().first()

    private data class SortedPage(val cards: List<Card>, val totalPages: Int)

    private fun pageCount(doc: Element): Int =
        doc.select("a[href*=page=]")
            .mapNotNull {
                PAGE.find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            }
            .maxOrNull() ?: 1

    private suspend fun sortedPage(page: Int): SortedPage =
        SourceDomains.html(id, "$base/movies?sort=title_asc&page=$page") { doc ->
            SortedPage(cards(doc), pageCount(doc))
        }

    private suspend fun totalSortedPages(): Int =
        SourceDomains.html(id, "$base/movies?sort=title_asc") { doc -> pageCount(doc) }

    private suspend fun letterStart(letter: String, total: Int): Int {
        if (letter == "0-9") return 1
        val target = letter.lowercase().first()
        var lo = 1
        var hi = total
        while (lo < hi) {
            val mid = (lo + hi) / 2
            val page = sortedPage(mid).cards
            val keys = page.map { letterKey(it.title) }
            // The list is sorted. A stray lowercase title at the very end of
            // the catalog would break the last key, so take the first then.
            val key = when {
                keys.isEmpty() -> ' '
                keys.first() > keys.last() -> keys.first()
                else -> keys.last()
            }
            if (key < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private suspend fun setTotalPages(total: Int) {
        sortedLock.withLock {
            if (cachedTotalPages != total) {
                cachedLetterStarts.clear()
                cachedTotalPages = total
            }
        }
    }

    private suspend fun sortedInfo(letter: String): Pair<Int, Int> {
        val key = letter.lowercase()
        val knownTotal = cachedTotalPages
        if (knownTotal != null) {
            if (letter == "0-9") return knownTotal to 1
            cachedLetterStarts[key]?.let { return knownTotal to it }
        }
        return sortedLock.withLock {
            val total = cachedTotalPages ?: totalSortedPages().also { cachedTotalPages = it }
            val start = if (letter == "0-9") {
                1
            } else {
                cachedLetterStarts[key]
                    ?: letterStart(letter, total).also { cachedLetterStarts[key] = it }
            }
            total to start
        }
    }

    override suspend fun byLetter(letter: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        var (total, start) = sortedInfo(letter)
        var actual = start + p - 1
        if (actual > total) {
            // The cached page count may be old and the catalog may have grown.
            setTotalPages(totalSortedPages())
            val fresh = sortedInfo(letter)
            total = fresh.first
            start = fresh.second
            actual = start + p - 1
            if (actual > total) return emptyList()
        }
        var sorted = sortedPage(actual)
        if (sorted.totalPages > total) {
            // The loaded page shows a grown catalog. Load the letter start
            // again for the new page count.
            val oldActual = actual
            setTotalPages(sorted.totalPages)
            val fresh = sortedInfo(letter)
            total = fresh.first
            start = fresh.second
            actual = start + p - 1
            if (actual > total) return emptyList()
            if (actual != oldActual) sorted = sortedPage(actual)
        }
        val found = sorted.cards.filter { matchesLetter(it.title, letter) }
        // The first page may start with titles of the letter before. From the
        // second page on, an empty result means the letter is done.
        if (found.isEmpty() && p == 1) {
            // A missing letter may appear after the catalog changed. Drop the
            // cached pages once, so the next call looks at the new catalog.
            sortedLock.withLock {
                cachedLetterStarts.clear()
                cachedTotalPages = null
            }
        }
        if (p > 1 && found.isEmpty()) return emptyList()
        return found
    }

    override suspend fun genres(): List<Genre> {
        val list = SourceDomains.html(id, "$base/genres") { doc ->
            Cards.genres(doc, base, "/genres/")
        }
        return list.ifEmpty { fallbackGenres }
    }

    override suspend fun byGenre(slug: String, page: Int): List<Card> {
        val p = page.coerceAtLeast(1)
        val url = if (p == 1) "$base/genres/$slug" else "$base/genres/$slug?page=$p"
        return SourceDomains.html(id, url) { doc -> cards(doc) }
    }

    override suspend fun searchWithPeople(query: String): SearchHits {
        if (query.isBlank()) return SearchHits()
        val url = "$base/search?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return SourceDomains.html(id, url) { doc ->
            SearchHits(cards(doc), people(doc))
        }
    }

    override suspend fun personWorks(url: String): List<Card> =
        SourceDomains.html(id, url) { doc -> cards(doc) }

    private fun people(doc: Element): List<PersonHit> {
        val out = LinkedHashMap<String, PersonHit>()
        for (a in doc.select("a.search-link-results__link[href*=/people/]")) {
            People.add(out, base, a.attr("href"), a.text(), null, id, kind)
        }
        return out.values.toList()
    }

    override suspend fun details(url: String): Details =
        SourceDomains.html(id, url) { doc ->
            val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
            val synopsis = doc.selectFirst("p.movie-detail-synopsis")?.text()
                ?: doc.selectFirst("meta[name=description]")?.attr("content")
            val poster = doc.selectFirst("meta[property=og:image]")?.attr("content")
            val year = field(doc, "Erscheinungsdatum")
                ?.let { YEAR.find(it)?.value }
            val runtime = field(doc, "Laufzeit")?.trim()
            val pageText = doc.text()
            val rating = RATING.find(pageText)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
                ?: RATING_FALLBACK.find(pageText)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
            val genres = fieldLinks(doc, "Genres")
            val directors = fieldLinks(doc, "Regie")
            val actors = fieldLinks(doc, "Darsteller")
            val countries = fieldLinks(doc, "Länder")

            Details(
                title = title.ifBlank { trim(url).substringAfterLast("/") },
                url = trim(url),
                source = id,
                kind = kind,
                poster = poster?.let { Net.absolute(base, it) },
                description = synopsis,
                year = year,
                genres = genres,
                rating = rating,
                extra = runtime,
                imdbId = Cards.imdbId(doc),
                seasons = listOf(Season("Film", trim(url), 1)),
                single = true,
                directors = directors,
                actors = actors,
                countries = countries,
                trailerUrl = Trailers.fromDocument(doc)
            )
        }

    override suspend fun episodes(seasonUrl: String): List<Episode> {
        val details = details(seasonUrl)
        return listOf(Episode(details.title, details.url, 1, 0, true))
    }

    override suspend fun hosters(pageUrl: String): List<Hoster> =
        SourceDomains.html(id, pageUrl) { doc ->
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
            out.distinctBy { it.trackLabel + "|" + it.name }
        }

    private data class ResolveTarget(val url: String, val referer: String)

    override suspend fun resolve(hoster: Hoster, pageUrl: String): Stream {
        val page = SourceDomains.rewrite(id, pageUrl)
        val target = try {
            resolveTarget(hoster, page)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            // A token and its session belong to one domain. After a domain
            // switch, load the page and its hoster tokens once more.
            if (!SourceDomains.recover(id, force = true)) throw t
            val fresh = try {
                hosters(page)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Throwable) {
                throw t
            }
            val again = fresh.firstOrNull {
                it.name == hoster.name && it.trackLabel == hoster.trackLabel
            } ?: fresh.firstOrNull { it.name.equals(hoster.name, ignoreCase = true) }
                ?: throw t
            resolveTarget(again, page)
        }
        return Extractors.resolve(hoster.name, target.url, target.referer)
    }

    private suspend fun resolveTarget(hoster: Hoster, pageUrl: String): ResolveTarget =
        withContext(Dispatchers.Default) {
            val token = hoster.url.substringBefore("|")
            val csrf = hoster.url.substringAfter("|", "")
            val page = SourceDomains.rewrite(id, pageUrl)
            val json = SourceDomains.postJson(id, "$base/n", """{"p":"$token"}""", page, csrf)
            val x = RESOLVE_LINK.find(json)?.groupValues?.get(1)
                ?: throw IllegalStateException("Kein Abspiel-Link auf dieser Seite.")
            var (target, body) = SourceDomains.follow(id, "$base/n/$x", page)
            if (SourceDomains.isSourceUrl(id, target)) {
                // Byse shows a small page with an "open" link to its embed domain.
                val open = SourceDomains.evaluateHtml(body, target) { doc ->
                    doc.selectFirst("a.open")?.attr("href")
                        ?.trim()
                        ?.let { Net.absolute(target, it) }
                }
                if (open.isNullOrBlank() || SourceDomains.isSourceUrl(id, open)) {
                    throw IllegalStateException("Die Weiterleitung hat nicht geklappt.")
                }
                target = open
            }
            ResolveTarget(target, page)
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
