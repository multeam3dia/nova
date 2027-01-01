package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Genre
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.SearchHits
import de.nova.player.core.SourceId
import de.nova.player.core.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder

/** Second movie source. [Sources.of] still returns Filmo for movies. */
class HdFilmeSource : ContentSource {

    override val id: SourceId = SourceId.HD_FILME
    override val kind: Kind = Kind.MOVIE
    override val base: String get() = SourceDomains.base(id)

    override suspend fun popular(): List<Card> = emptyList()

    override suspend fun catalog(page: Int): List<Card> = emptyList()

    override suspend fun genres(): List<Genre> = emptyList()

    override suspend fun byGenre(slug: String, page: Int): List<Card> = emptyList()

    override suspend fun searchWithPeople(query: String): SearchHits =
        searchWithPeople(query) { HdFilmePeople.search(query) }

    /**
     * Searches titles and joins [people]. A shared lookup lets all spelling
     * variants of one search use the same people result.
     */
    internal suspend fun searchWithPeople(
        query: String,
        people: suspend () -> List<PersonHit>
    ): SearchHits {
        if (query.isBlank()) return SearchHits()
        return coroutineScope {
            val cardsJob = async {
                try {
                    Result.success(searchCards(query))
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Result.failure<List<Card>>(t)
                }
            }
            val peopleJob = async { people() }
            val cards = cardsJob.await()
            val found = withTimeoutOrNull(PEOPLE_WAIT_MS) { peopleJob.await() } ?: run {
                peopleJob.cancel()
                emptyList()
            }
            if (cards.isFailure && found.isEmpty()) {
                throw cards.exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
            }
            SearchHits(cards = cards.getOrNull().orEmpty(), people = found)
        }
    }

    private suspend fun searchCards(query: String): List<Card> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val htmlUrl = "${base}/suche?q=$encoded"
        return try {
            SourceDomains.html(id, htmlUrl, timeoutSeconds = SEARCH_TIMEOUT_SECONDS) { doc ->
                HdFilmeParser.searchCards(doc, base)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (first: Throwable) {
            val body = try {
                withTimeoutOrNull(API_TIMEOUT_MS) {
                    val apiUrl = "${base}/api/suche?q=$encoded&g=1"
                    SourceDomains.follow(id, apiUrl).second
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                null
            }
            if (body == null) throw first
            try {
                HdFilmeParser.searchCardsFromJson(body, base)
            } catch (_: Throwable) {
                throw first
            }
        }
    }

    override suspend fun personWorks(url: String): List<Card> =
        SourceDomains.html(id, url) { doc -> HdFilmeParser.personCards(doc, base) }

    override suspend fun details(url: String): Details {
        val canonical = canonicalUrl(url)
        return SourceDomains.html(id, canonical) { doc -> HdFilmeParser.details(doc, canonical) }
    }

    override suspend fun episodes(seasonUrl: String): List<Episode> {
        val d = details(seasonUrl)
        return listOf(Episode(d.title, d.url, 1, 0, true))
    }

    override fun titleUrl(pageUrl: String): String = canonicalUrl(pageUrl)

    override suspend fun hosters(pageUrl: String): List<Hoster> = HdFilmePlayback.hosters(pageUrl)

    override suspend fun resolve(hoster: Hoster, pageUrl: String): Stream =
        HdFilmePlayback.resolve(hoster, pageUrl)

    companion object {
        const val CANONICAL_ORIGIN = "https://hdfilme.to"

        // A slow search page or fallback must not hold up the film results.
        private const val SEARCH_TIMEOUT_SECONDS = 3L
        private const val API_TIMEOUT_MS = 2_000L
        private const val PEOPLE_WAIT_MS = 1_500L

        /** Keeps the title or person path under the canonical origin. */
        fun canonicalUrl(url: String): String {
            val parsed = url.trim().toHttpUrlOrNull() ?: return url
            val segments = parsed.pathSegments.filter { it.isNotEmpty() }
            if (segments.size < 2) return url
            val head = segments[0]
            val slug = segments[1]
            return when (head) {
                "filme1" -> "$CANONICAL_ORIGIN/filme1/$slug"
                "actors", "director" -> "$CANONICAL_ORIGIN/$head/$slug"
                else -> url
            }
        }

        /**
         * Maps the image host of the source to TMDB, which serves the same
         * file under `/t/p/...`. The own image host can be blocked or slow.
         */
        fun tmdbImage(url: String?): String? {
            val value = url?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val parsed = value.toHttpUrlOrNull() ?: return value
            if (parsed.host.equals("image.tmdb.org", ignoreCase = true)) return value
            if (!parsed.encodedPath.startsWith("/t/p/")) return value
            val query = parsed.encodedQuery
            return "https://image.tmdb.org" + parsed.encodedPath + if (query == null) "" else "?$query"
        }

        /** Reads the TMDB movie id from `/filme1/<id>-<slug>-stream`. */
        fun tmdbId(url: String): Int? {
            val parsed = url.trim().toHttpUrlOrNull() ?: return null
            val segments = parsed.pathSegments.filter { it.isNotEmpty() }
            if (segments.size < 2 || segments[0] != "filme1") return null
            val prefix = segments[1].substringBefore('-')
            if (prefix.isEmpty() || !prefix.all { it.isDigit() }) return null
            return prefix.toIntOrNull()?.takeIf { it > 0 }
        }
    }
}
