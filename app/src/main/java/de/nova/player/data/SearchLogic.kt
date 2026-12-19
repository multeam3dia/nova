package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.SearchHits
import de.nova.player.source.SeriesAnimeFilter
import de.nova.player.source.Sources
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Search across all three catalogs at once. */
object SearchLogic {

    private data class CachedResult(val query: String, val hits: SearchHits)

    // Last result per scope (0 = all catalogs, 1 and up = the categories).
    // Kept until the app process ends, so the same search is shown at once.
    private val cache = java.util.concurrent.ConcurrentHashMap<Int, CachedResult>()

    private val CONNECTOR_WORD = Regex("""(?i)(?<!\p{L})(?:und|and)(?!\p{L})""")
    private val AMPERSAND = Regex("""\s*[&+]\s*""")
    private val SPACES = Regex("""\s+""")

    /** Searches movies, series and anime together and joins the results in that order. */
    suspend fun all(query: String, trace: (String) -> Unit = {}): SearchHits = coroutineScope {
        val variants = queries(query)
        if (variants.isEmpty()) return@coroutineScope SearchHits()
        val jobs = Kind.entries.map { kind ->
            async { searchKind(kind, variants, trace) }
        }
        val done = jobs.awaitAll()
        if (done.all { it.isFailure }) {
            throw done.first().exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
        }
        val hits = done.mapIndexedNotNull { index, result ->
            val kind = Kind.entries[index]
            val found = result.getOrNull() ?: return@mapIndexedNotNull null
            if (kind == Kind.ANIME) {
                found.copy(cards = mergeAnime(query, found.cards, trace))
            } else {
                found
            }
        }
        SearchHits(
            cards = merge(hits.map { it.cards }, trace),
            people = mergePeople(hits.map { it.people }, trace)
        )
    }

    /** Keeps the result of a search until another text is searched in this scope. */
    fun remember(scope: Int, query: String, hits: SearchHits) {
        val key = queryKey(query)
        if (key.isEmpty()) return
        cache[scope] = CachedResult(key, hits)
    }

    /** The kept result for this scope and text, or null when another text was searched. */
    fun cached(scope: Int, query: String): SearchHits? {
        val key = queryKey(query)
        if (key.isEmpty()) return null
        val hit = cache[scope] ?: return null
        return if (hit.query == key) hit.hits else null
    }

    /** Test seam: drops all kept search results. */
    fun clearCache() {
        cache.clear()
    }

    private fun queryKey(query: String): String =
        query.trim().replace(SPACES, " ").lowercase()

    /** Searches one catalog with every spelling variant and joins the hits. */
    suspend fun one(kind: Kind, query: String, trace: (String) -> Unit = {}): SearchHits {
        val variants = queries(query)
        if (variants.isEmpty()) return SearchHits()
        val found = searchKind(kind, variants, trace).getOrThrow()
        val cards = if (kind != Kind.ANIME) {
            found.cards
        } else {
            merge(listOf(mergeAnime(query, found.cards, trace)), trace)
        }
        return SearchHits(cards = cards, people = found.people)
    }

    /** Filters and ranks the titles; people stay as they are. */
    fun rank(hits: SearchHits, query: String): SearchHits =
        hits.copy(cards = relevance(hits.cards, query))

    /** Adds SerienStream anime titles to the AniWorld hits, without duplicates. */
    private suspend fun mergeAnime(
        query: String,
        aniworld: List<Card>,
        trace: (String) -> Unit
    ): List<Card> =
        try {
            SeriesAnimeFilter.mergeAnimeSearch(query, aniworld, trace)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            trace("Anime-Zusammenführung fehlgeschlagen: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
            aniworld
        }

    private suspend fun searchKind(
        kind: Kind,
        variants: List<String>,
        trace: (String) -> Unit
    ): Result<SearchHits> =
        coroutineScope {
            val source = Sources.of(kind)
            val jobs = variants.map { variant ->
                async {
                    val started = System.currentTimeMillis()
                    trace(
                        "Art=${kind.name}, Quelle=${source.id.name}, " +
                            "Suchbegriff=${TitleDiagnose.quoted(variant)}: Start"
                    )
                    try {
                        val hits = source.searchWithPeople(variant)
                        trace(
                            "Art=${kind.name}, Quelle=${source.id.name}: " +
                                "${hits.cards.size} Treffer, ${hits.people.size} Personen in " +
                                "${System.currentTimeMillis() - started} ms"
                        )
                        Result.success(hits)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        trace(
                            "Art=${kind.name}, Quelle=${source.id.name}: Fehler nach " +
                                "${System.currentTimeMillis() - started} ms: " +
                                "${t.javaClass.simpleName}: ${t.message.orEmpty()}"
                        )
                        Result.failure(t)
                    }
                }
            }
            val done = jobs.awaitAll()
            if (done.all { it.isFailure }) {
                Result.failure(
                    done.first().exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
                )
            } else {
                val found = done.mapNotNull { it.getOrNull() }
                Result.success(
                    SearchHits(
                        cards = merge(found.map { it.cards }, trace),
                        people = mergePeople(found.map { it.people }, trace)
                    )
                )
            }
        }

    /**
     * Texts to send to a catalog search. The typed text always comes first.
     * When it uses "und", "and" or "&", the other common spellings are added,
     * so "Dick und Doof" also finds "Dick & Doof" and the other way round.
     */
    fun queries(query: String): List<String> {
        val base = query.trim().replace(SPACES, " ")
        if (base.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        out.add(base)
        // A lone "und", "and" or "&" has no other word to search with.
        if (!TitleText.words(base).any { it != "und" }) return out.toList()
        fun add(text: String) {
            val clean = text.replace(SPACES, " ").trim()
            if (clean.isNotEmpty() && clean.any { it.isLetterOrDigit() }) out.add(clean)
        }
        if (base.contains('&') || base.contains('+')) {
            val plain = base.replace('+', '&')
            add(AMPERSAND.replace(plain, " und "))
            add(AMPERSAND.replace(plain, " and "))
        } else {
            add(CONNECTOR_WORD.replace(base, "&"))
            add(CONNECTOR_WORD.replace(base, "und"))
            add(CONNECTOR_WORD.replace(base, "and"))
        }
        return out.toList()
    }

    /**
     * Joins people from several lists in order. The same source, kind, URL and
     * role stays once; the same person in another role stays twice.
     */
    fun mergePeople(
        lists: List<List<PersonHit>>,
        trace: (String) -> Unit = {}
    ): List<PersonHit> {
        val seen = HashSet<String>()
        val out = ArrayList<PersonHit>()
        for (list in lists) {
            for (person in list) {
                if (person.name.isBlank() || person.url.isBlank()) continue
                val key = listOf(
                    person.kind.name,
                    person.source.name,
                    person.url.trim(),
                    person.role.orEmpty().trim().lowercase()
                ).joinToString("|")
                if (!seen.add(key)) {
                    trace("Person-Dublette entfernt: ${TitleDiagnose.quoted(person.name)}")
                    continue
                }
                out.add(person)
            }
        }
        return out
    }

    /**
     * Joins the lists in the given order. The same link stays once. The same
     * title stays once per kind. A movie and a movie-like title of another
     * kind are different works, so the movie stays. Between anime and series
     * the anime wins: a series with the same title as an anime is dropped.
     */
    fun merge(lists: List<List<Card>>, trace: (String) -> Unit = {}): List<Card> {
        val animeTitles = HashSet<String>()
        for (list in lists) {
            for (card in list) {
                if (card.kind != Kind.ANIME) continue
                val key = titleKey(card.title)
                if (key.isNotEmpty()) animeTitles.add(key)
            }
        }
        val seenUrls = HashSet<String>()
        val seenTitles = HashSet<String>()
        val out = ArrayList<Card>()
        for (list in lists) {
            for (card in list) {
                if (card.url.isBlank()) continue
                if (!seenUrls.add(card.url)) {
                    trace("Dublette entfernt (gleiche Seite): ${TitleDiagnose.card(card)}")
                    continue
                }
                val key = titleKey(card.title)
                if (key.isNotEmpty()) {
                    if (card.kind == Kind.SERIES && key in animeTitles) {
                        trace("Dublette entfernt (Serie mit Anime-Titel): ${TitleDiagnose.card(card)}")
                        continue
                    }
                    if (!seenTitles.add(card.kind.name + "|" + key)) {
                        trace("Dublette entfernt (Titel und Art schon da): ${TitleDiagnose.card(card)}")
                        continue
                    }
                }
                out.add(card)
            }
        }
        return out
    }

    /**
     * Puts the closest title matches first: exact title, then titles that start
     * with the query, then a whole word, then any other hit. Titles that do not
     * contain the query are dropped when at least one title matches. If no title
     * matches, the list stays as it is (the source may use another name).
     */
    fun relevance(cards: List<Card>, query: String): List<Card> {
        val needle = titleKey(query)
        if (needle.isEmpty()) return cards
        val wanted = TitleText.words(query)
        fun rank(card: Card): Int {
            val keys = ArrayList<String>()
            val main = titleKey(card.title)
            if (main.isNotEmpty()) keys.add(main)
            for (alias in card.aliases) {
                val key = titleKey(alias)
                if (key.isNotEmpty()) keys.add(key)
            }
            val titleWords = TitleText.words(card.title)
            return when {
                keys.any { it == needle } -> 0
                keys.any { it.startsWith(needle) } -> 1
                titleWords.any { it == needle } -> 2
                keys.any { it.contains(needle) } -> 3
                inOrder(titleWords, wanted) -> 4
                else -> 5
            }
        }
        val ranked = cards.sortedBy { rank(it) }
        val matching = ranked.filter { rank(it) < 5 }
        return if (matching.isNotEmpty()) matching else cards
    }

    /** Same spelling rules as the search: "Dick & Doof" and "Dick und Doof" match. */
    fun matches(title: String, query: String): Boolean {
        val needle = titleKey(query)
        if (needle.isEmpty()) return true
        return titleKey(title).contains(needle)
    }

    /** Lower case letters and digits only: "One Piece" and "one-piece!" give the same key. */
    fun titleKey(title: String): String = TitleText.key(title)

    /** True when every [wanted] word appears in [title] in the same order. */
    private fun inOrder(title: List<String>, wanted: List<String>): Boolean {
        if (wanted.isEmpty()) return false
        var at = 0
        for (word in title) {
            if (at < wanted.size && word == wanted[at]) at += 1
        }
        return at == wanted.size
    }
}
