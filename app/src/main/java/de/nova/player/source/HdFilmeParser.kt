package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Pure parsers for the HD-Filme pages: search, person works, details, playback. */
internal object HdFilmeParser {

    private const val MOVIE_PREFIX = "/filme1/"
    private const val DEVIDEOSRC_ORIGIN = "https://devideosrc.co"
    private val YEAR = Regex("""\b(19|20)\d{2}\b""")
    private val RUNTIME = Regex("""(\d{1,3})\s*Min""")
    private val RATING = Regex("""★\s*([\d.,]+)""")
    private val IMDB_JSON = Regex(""""imdb"\s*:\s*"(tt\d+)"""")
    private val DEVIDEOSRC_EMBED = Regex("""https?://devideosrc\.co/custom/movie/tt\d+""")
    private val json = Json { ignoreUnknownKeys = true }

    data class PlayLinks(val playUrl: String?, val embedUrl: String?)

    fun searchCards(doc: Element, base: String): List<Card> = cards(doc, base)

    fun personCards(doc: Element, base: String): List<Card> = cards(doc, base)

    fun searchCardsFromJson(raw: String, base: String): List<Card> {
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val rows = root["righe"] as? JsonArray ?: return emptyList()
        val out = LinkedHashMap<String, Card>()
        for (entry in rows) {
            val row = entry as? JsonObject ?: continue
            val tipo = row.string("tipo")
            if (!tipo.isNullOrEmpty() && !tipo.equals("movie", ignoreCase = true)) continue
            val href = row.string("url").orEmpty()
            if (!href.contains(MOVIE_PREFIX)) continue
            val abs = Net.absolute(base, href) ?: continue
            val canonical = HdFilmeSource.canonicalUrl(abs)
            if (!canonical.contains(MOVIE_PREFIX)) continue
            if (canonical in out) continue
            val title = row.string("titolo").orEmpty()
            if (title.isBlank()) continue
            val poster = row.string("poster")
                ?.let { Net.absolute(base, it) }
                ?.let { HdFilmeSource.tmdbImage(it) }
            val id = (row["id"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
            out[canonical] = Card(
                title = title,
                url = canonical,
                poster = poster,
                source = SourceId.HD_FILME,
                kind = Kind.MOVIE,
                tmdbId = HdFilmeSource.tmdbId(canonical) ?: id
            )
        }
        return out.values.toList()
    }

    fun details(doc: Document, url: String): Details {
        val metaText = doc.selectFirst(".dmeta")?.text().orEmpty()
        val year = YEAR.find(metaText)?.value
        val runtime = RUNTIME.find(metaText)?.groupValues?.get(1)?.toIntOrNull()
        val rating = RATING.find(metaText)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        val genres = doc.select(".dmeta a[href*=/genre/]")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
        val countries = doc.select(".dmeta a[href*=/land/]")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
        val directors = doc.select(".dati a[href*=/director/]")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
        val actors = doc.select(".dati a[href*=/actors/]")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
        val description = doc.selectFirst(".dsyn")?.text()?.trim()?.takeIf { it.isNotBlank() }
        val posterBase = doc.location().trim().ifBlank { HdFilmeSource.CANONICAL_ORIGIN }
        val poster = doc.selectFirst(".scheda .poster img")
            ?.let { Cards.poster(it) }
            ?.let { Net.absolute(posterBase, it) }
            ?.let { HdFilmeSource.tmdbImage(it) }
        val backdrop = doc.selectFirst("meta[property=og:image]")
            ?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
            ?.let { HdFilmeSource.tmdbImage(it) }
        val imdb = Cards.imdbId(doc) ?: IMDB_JSON.find(doc.html())?.groupValues?.get(1)
        val title = doc.selectFirst("h1.dh1, h1")?.text()?.trim().orEmpty()
        return Details(
            title = title,
            url = url,
            source = SourceId.HD_FILME,
            kind = Kind.MOVIE,
            poster = poster,
            backdrop = backdrop,
            description = description,
            year = year,
            genres = genres,
            rating = rating,
            extra = runtime?.let { "$it Min." },
            imdbId = imdb,
            seasons = listOf(Season("Film", url, 1)),
            single = true,
            directors = directors,
            actors = actors,
            countries = countries,
            trailerUrl = Trailers.fromDocument(doc),
            tmdbId = HdFilmeSource.tmdbId(url)
        )
    }

    fun playLinks(doc: Document, base: String): PlayLinks {
        val html = doc.html().replace("\\/", "/")
        val embed = DEVIDEOSRC_EMBED.find(html)?.value
            ?: IMDB_JSON.find(html)?.groupValues?.get(1)
                ?.let { "$DEVIDEOSRC_ORIGIN/custom/movie/$it" }
        val play = doc.selectFirst("a[href*=/filme1/dl/]")
            ?.attr("href")
            ?.let { Net.absolute(base, it) }
        return PlayLinks(playUrl = play, embedUrl = embed)
    }

    fun blockedPage(html: String): Boolean {
        val lower = html.lowercase()
        return "kein vpn" in lower || "vpn zugang" in lower
    }

    fun resolvePayload(embedUrl: String, embedHtml: String): String? {
        val doc = Jsoup.parse(embedHtml, embedUrl)
        val main = doc.selectFirst("main[data-resolve-token][data-id]") ?: return null
        val token = main.attr("data-resolve-token").trim()
        val id = main.attr("data-id").trim()
        if (token.isEmpty() || id.isEmpty()) return null
        return buildJsonObject {
            put("token", token)
            put("id", id)
            for ((attr, key) in listOf(
                "data-type" to "type",
                "data-season" to "season",
                "data-episode" to "episode",
                "data-mode" to "mode"
            )) {
                val value = main.attr(attr).trim()
                if (value.isNotEmpty()) put(key, value)
            }
        }.toString()
    }

    fun resolveSources(raw: String): List<Hoster> {
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val ok = (root["ok"] as? JsonPrimitive)?.booleanOrNull == true
        if (!ok) return emptyList()
        val sources = root["sources"] as? JsonArray ?: return emptyList()
        val out = ArrayList<Hoster>()
        val seen = HashSet<String>()
        var unnamed = 0
        for (entry in sources) {
            val item = entry as? JsonObject ?: continue
            val url = item.string("url").orEmpty()
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            if (!seen.add(url)) continue
            val host = url.toHttpUrlOrNull()?.host?.lowercase().orEmpty()
            val name = knownHosterName(host) ?: "Server ${++unnamed} ($host)"
            out.add(Hoster(name, "Deutsch", url))
        }
        return out
    }

    /** Known hosts use the names from `SettingsChoices.hosters` so the preference sorts them. */
    private fun knownHosterName(host: String): String? = when {
        host.startsWith("voe.") -> "VOE"
        host.startsWith("doodstream.") -> "Doodstream"
        host.startsWith("filemoon.") -> "Filemoon"
        host.startsWith("vidmoly.") -> "Vidmoly"
        host.startsWith("byse.") -> "Byse"
        else -> null
    }

    fun isDirectMedia(url: String): Boolean {
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mp4")
    }

    private fun cards(doc: Element, base: String): List<Card> {
        val out = LinkedHashMap<String, Card>()
        for (a in doc.select("a.cv[href], a.cw[href]")) {
            val href = a.attr("href")
            if (!href.contains(MOVIE_PREFIX)) continue
            val abs = Net.absolute(base, href) ?: continue
            val canonical = HdFilmeSource.canonicalUrl(abs)
            if (!canonical.contains(MOVIE_PREFIX)) continue
            if (canonical in out) continue
            val title = a.selectFirst(".cv-t, .cw-t")?.text()?.trim().orEmpty()
                .ifBlank { a.attr("title").trim() }
            if (title.isBlank()) continue
            val poster = a.selectFirst("img")
                ?.let { Cards.poster(it) }
                ?.let { Net.absolute(base, it) }
                ?.let { HdFilmeSource.tmdbImage(it) }
            out[canonical] = Card(
                title = title,
                url = canonical,
                poster = poster,
                source = SourceId.HD_FILME,
                kind = Kind.MOVIE,
                tmdbId = HdFilmeSource.tmdbId(canonical)
            )
        }
        return out.values.toList()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
}
