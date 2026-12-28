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
import de.nova.player.core.SourceId
import de.nova.player.core.Stream
import kotlinx.serialization.Serializable
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** One anime title with its link and search aliases. */
@Serializable
internal data class AnimeCatalogEntry(
    val url: String,
    val title: String,
    val aliases: List<String>
)

/** Raw titles and search aliases of an anime catalog. */
internal data class AnimeCatalogTitles(val entries: List<AnimeCatalogEntry>)

/**
 * One catalog. The app shows three catalogs (movies, series, anime) and never
 * names the site behind them.
 */
interface ContentSource {
    val id: SourceId
    val kind: Kind
    val base: String

    suspend fun popular(): List<Card>

    /** The named groups of the popular page, in page order. */
    suspend fun popularRows(): List<PopularRow> = emptyList()

    /** One more page of a popular group, page 2 and up. */
    suspend fun popularPage(row: PopularRow, page: Int): List<Card> = emptyList()

    /** The complete list, or one page of it. Page 1 is the start. */
    suspend fun catalog(page: Int): List<Card>

    /** One letter of the A–Z index, page by page. Poster cards, unlike [catalog]. */
    suspend fun byLetter(letter: String, page: Int): List<Card> = emptyList()
    suspend fun genres(): List<Genre>
    suspend fun byGenre(slug: String, page: Int): List<Card>
    /** Titles of a search, kept for existing callers. */
    suspend fun search(query: String): List<Card> = searchWithPeople(query).cards

    /** One search request with titles and people. */
    suspend fun searchWithPeople(query: String): SearchHits

    /** Titles of one person page. */
    suspend fun personWorks(url: String): List<Card>

    suspend fun details(url: String): Details
    suspend fun episodes(seasonUrl: String): List<Episode>

    /** The title page URL without season, episode or film suffix. */
    fun titleUrl(pageUrl: String): String

    /** Language tracks and hoster links of an episode or movie page. */
    suspend fun hosters(pageUrl: String): List<Hoster>

    /** Turns a hoster entry into a direct stream the player can open. */
    suspend fun resolve(hoster: Hoster, pageUrl: String): Stream
}


/** The A–Z bar: "0-9" first (shown as "#"), then A to Z. */
object Letters {
    val all: List<String> = listOf("0-9") + ('A'..'Z').map { it.toString() }

    /** The A–Z bar of the start screen: A to Z first, then "0-9" ("#"). */
    val bar: List<String> = ('A'..'Z').map { it.toString() } + "0-9"

    fun label(letter: String): String = if (letter == "0-9") "#" else letter
}

object Sources {
    val aniworld: ContentSource by lazy { AniworldSource() }
    val serienstream: ContentSource by lazy { SerienstreamSource() }
    val filmo: ContentSource by lazy { FilmoSource() }
    val hdFilme: ContentSource by lazy { HdFilmeSource() }

    fun of(kind: Kind): ContentSource = when (kind) {
        Kind.ANIME -> aniworld
        Kind.SERIES -> serienstream
        Kind.MOVIE -> filmo
    }

    fun byId(id: SourceId): ContentSource = when (id) {
        SourceId.ANIWORLD -> aniworld
        SourceId.SERIENSTREAM -> serienstream
        SourceId.FILMO -> filmo
        SourceId.HD_FILME -> hdFilme
    }
}

/** Shared helpers for people search results. */
internal object People {
    private val PERSON_PATHS = listOf("/schauspieler/", "/regisseur/", "/produzent/", "/people/")

    fun isPersonUrl(url: String): Boolean = PERSON_PATHS.any { url.contains(it) }

    fun add(
        out: LinkedHashMap<String, PersonHit>,
        base: String,
        href: String,
        name: String,
        role: String?,
        source: SourceId,
        kind: Kind
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val url = Net.absolute(base, href) ?: return
        if (!isPersonUrl(url)) return
        val cleanRole = role?.trim()?.trim('(', ')')?.takeIf { it.isNotBlank() }
        val key = url + "|" + cleanRole.orEmpty().lowercase(java.util.Locale.ROOT)
        out.putIfAbsent(key, PersonHit(cleanName, url, cleanRole, source, kind))
    }
}

/** Shared reading helpers. All three sites build their lists the same way. */
internal object Cards {
    private val IMDB_ID = Regex("""imdb\.com/title/(tt\d+)""")
    private val EPISODE_HREF = Regex("""'([^']*/episode-\d+)'""")
    private val LEADING_NOISE = Regex("^[^\\p{L}\\p{N}]+")

    fun imdbId(doc: Document): String? {
        val href = doc.selectFirst("a[href*=imdb.com/title/tt]")?.attr("href") ?: return null
        return IMDB_ID.find(href)?.groupValues?.get(1)
    }

    /** Reads the links of one labelled "li.series-group" row, e.g. "Besetzung" or "Land". */
    fun seriesGroup(doc: Element, labels: Set<String>): List<String> {
        for (li in doc.select("li.series-group")) {
            val raw = li.selectFirst("strong")?.text()?.trim()?.trimEnd(':') ?: continue
            if (raw.lowercase(java.util.Locale.ROOT) !in labels) continue
            return li.select("a").map { it.text().trim() }
                .filter { it.isNotEmpty() }.distinct()
        }
        return emptyList()
    }

    fun poster(img: Element): String? {
        val raw = sequenceOf("data-src", "data-original", "src")
            .map { img.attr(it) }
            .firstOrNull { it.isNotBlank() && !it.startsWith("data:") }
        return raw
    }

    /**
     * Reads every poster card whose link starts with [prefix].
     * [trim] cuts the link down to the title page, so a season link does not
     * produce a second entry.
     */
    fun parse(
        doc: Element,
        base: String,
        prefix: String,
        source: SourceId,
        kind: Kind,
        trim: (String) -> String
    ): List<Card> {
        val out = LinkedHashMap<String, Card>()
        for (a in doc.select("a[href]")) {
            val href = a.attr("href")
            if (!href.contains(prefix)) continue
            val abs = Net.absolute(base, href) ?: continue
            val url = trim(abs)
            if (url in out) continue
            val img = a.selectFirst("img") ?: continue
            var title = img.attr("alt").trim()
            if (title.isBlank()) title = a.attr("title").trim()
            if (title.isBlank()) {
                title = a.selectFirst(
                    ".popular-spotlight-card__title, .movie-poster-grid-card__title, .v2-poster__title, .show-title, h6, h3"
                )?.text()?.trim().orEmpty()
            }
            if (title.isBlank()) {
                // Drop genre badges first, so the fallback text is the title only.
                val clean = a.clone().also { it.select(".swiper-card-badge, .label-container").remove() }
                title = clean.text().trim()
            }
            if (title.isBlank()) continue
            val poster = poster(img)?.let { Net.absolute(base, it) }
            val note = a.selectFirst(".v2-poster__sub, .show-genre")?.text()?.trim()
            out[url] = Card(title, url, poster, source, kind, note?.takeIf { it.isNotBlank() })
        }
        return out.values.toList()
    }

    /** Reads the plain A–Z index that one of the sites serves without posters. */
    fun textList(
        doc: Document,
        base: String,
        prefix: String,
        itemSelector: String,
        source: SourceId,
        kind: Kind
    ): List<Card> {
        val out = LinkedHashMap<String, Card>()
        for (a in doc.select("$itemSelector a[href]")) {
            val href = a.attr("href")
            if (!href.contains(prefix)) continue
            val url = Net.absolute(base, href) ?: continue
            val title = a.text().trim().ifBlank { a.attr("title").trim() }
            if (title.isBlank()) continue
            out.putIfAbsent(url, Card(title, url, null, source, kind))
        }
        return out.values.toList()
    }

    /**
     * The real episode title of one row of the episode table. The sites keep
     * the German title in the first line and the English one below it.
     */
    fun episodeTitle(row: Element): String? {
        val cell = row.selectFirst(".episode-title-cell") ?: return null
        val de = cell.selectFirst(".episode-title-ger")
        val text = de?.attr("title")?.trim().takeUnless { it.isNullOrBlank() }
            ?: de?.text()?.trim().takeUnless { it.isNullOrBlank() }
        if (text != null) return text
        val en = cell.selectFirst(".episode-title-eng")
        return en?.attr("title")?.trim().takeUnless { it.isNullOrBlank() }
            ?: en?.text()?.trim().takeUnless { it.isNullOrBlank() }
    }

    /** The episode link inside one table row, taken from the row click. */
    fun episodeHref(row: Element): String? {
        val click = EPISODE_HREF.find(row.attr("onclick"))
        if (click != null) return click.groupValues[1]
        return row.selectFirst("a[href*=/episode-]")?.attr("href")
    }

    /**
     * Splits a page into its named blocks. Each block has one heading and its
     * own cards, e.g. "Top Kinofilme" or "Neue Staffeln diese Woche".
     */
    fun rows(
        root: Element,
        blockSelector: String,
        headingSelector: String,
        cards: (Element) -> List<Card>,
        /** The link to the full list of the block, if the block has one. */
        moreUrl: (Element) -> String? = { null }
    ): List<PopularRow> {
        val out = LinkedHashMap<String, PopularRow>()
        for (block in root.select(blockSelector)) {
            val heading = block.selectFirst(headingSelector) ?: continue
            // The heading holds a "Mehr anzeigen" link and an icon. Both go.
            val clean = heading.clone().also { it.select("a, svg, span").remove() }
            val name = clean.text()
                .replace(LEADING_NOISE, "")
                .trim()
            if (name.isBlank()) continue
            val list = runCatching { cards(block) }.getOrDefault(emptyList())
            if (list.isEmpty()) continue
            val more = moreUrl(block)
            val known = out[name]
            out[name] = if (known == null) PopularRow(name, list, more)
            else PopularRow(
                name,
                (known.cards + list).distinctBy { it.url },
                known.moreUrl ?: more
            )
        }
        return out.values.toList()
    }

    /** The cards of [next] that [shown] does not hold yet. */
    fun newOnly(shown: List<Card>, next: List<Card>): List<Card> {
        if (shown.isEmpty()) return next.distinctBy { it.url }
        val seen = shown.mapTo(HashSet()) { it.url }
        return next.distinctBy { it.url }.filter { it.url !in seen }
    }

    /** Adds the page number to a list link, e.g. "/genre/action?page=2". */
    fun withPage(url: String, page: Int): String {
        if (page <= 1) return url
        val join = if (url.contains("?")) "&" else "?"
        return "$url${join}page=$page"
    }

    /**
     * Reads the search aliases from a site's `data-search` text. The first
     * part often holds the title and its main alias without a comma, so the
     * title is stripped to keep that alias.
     */
    fun searchAliases(raw: String, title: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<String>()
        for (part in raw.split(',', '|')) {
            val clean = part.trim()
            if (clean.isNotEmpty()) out.add(clean)
        }
        val first = raw.substringBefore(',').substringBefore('|').trim()
        if (title.isNotEmpty() && first.startsWith(title, ignoreCase = true)) {
            val rest = first.substring(title.length).trim()
            if (rest.isNotEmpty() && !rest.equals(title, ignoreCase = true)) out.add(rest)
        }
        return out.distinct()
    }

    fun genres(doc: Document, base: String, pattern: String): List<Genre> {        val seen = LinkedHashMap<String, Genre>()
        for (a in doc.select("a[href*=$pattern]")) {
            val href = a.attr("href")
            val slug = href.substringAfterLast("/").substringBefore("?").trim()
            val name = a.text().trim().ifBlank { slug }
            if (slug.isBlank() || name.isBlank()) continue
            if (name.lowercase() in setOf("mehr", "alle", "mehr anzeigen")) continue
            seen.putIfAbsent(slug, Genre(name.replaceFirstChar { it.uppercase() }, slug))
        }
        return seen.values.toList()
    }
}
