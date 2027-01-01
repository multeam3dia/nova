package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.PersonLink
import de.nova.player.core.SearchHits
import de.nova.player.core.SourceId
import de.nova.player.source.ContentSource
import de.nova.player.source.HdFilmePeople
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SeriesAnimeFilter
import de.nova.player.source.Sources
import java.net.SocketTimeoutException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** Search across all three catalogs at once. */
object SearchLogic {

    private data class CachedResult(
        val query: String,
        val hits: SearchHits,
        val extraMovieSource: Boolean = true
    )

    // Last result per scope (0 = all catalogs, 1 and up = the categories).
    // Kept until the app process ends, so the same search is shown at once.
    private val cache = java.util.concurrent.ConcurrentHashMap<Int, CachedResult>()

    // A hanging source or people lookup must not hold up the other results.
    private const val SOURCE_TIMEOUT_MS = 6_000L
    private const val EXTRA_SOURCE_TIMEOUT_MS = 4_000L
    private const val PEOPLE_TIMEOUT_MS = 1_500L

    // Test seams for the time limits.
    @Volatile internal var sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS
    @Volatile internal var extraSourceTimeoutMs: Long = EXTRA_SOURCE_TIMEOUT_MS
    @Volatile internal var peopleTimeoutMs: Long = PEOPLE_TIMEOUT_MS

    private val CONNECTOR_WORD = Regex("""(?i)(?<!\p{L})(?:und|and)(?!\p{L})""")
    private val AMPERSAND = Regex("""\s*[&+]\s*""")
    private val SPACES = Regex("""\s+""")

    /** Searches movies, series and anime together and joins the results in that order. */
    suspend fun all(
        query: String,
        trace: (String) -> Unit = {},
        extraMovieSource: Boolean = true
    ): SearchHits = coroutineScope {
        val variants = queries(query)
        if (variants.isEmpty()) return@coroutineScope SearchHits()
        val jobs = Kind.entries.map { kind ->
            async { searchKind(kind, variants, trace, extraMovieSource) }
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
    fun remember(
        scope: Int,
        query: String,
        hits: SearchHits,
        extraMovieSource: Boolean = true
    ) {
        val key = queryKey(query)
        if (key.isEmpty()) return
        cache[scope] = CachedResult(key, hits, extraMovieSource)
    }

    /** The kept result for this scope, text and setting, or null when it does not match. */
    fun cached(scope: Int, query: String, extraMovieSource: Boolean = true): SearchHits? {
        val key = queryKey(query)
        if (key.isEmpty()) return null
        val hit = cache[scope] ?: return null
        return if (hit.query == key && hit.extraMovieSource == extraMovieSource) hit.hits else null
    }

    /** Test seam: drops all kept search results and resets the time limits. */
    fun clearCache() {
        cache.clear()
        sourceTimeoutMs = SOURCE_TIMEOUT_MS
        extraSourceTimeoutMs = EXTRA_SOURCE_TIMEOUT_MS
        peopleTimeoutMs = PEOPLE_TIMEOUT_MS
    }

    private fun queryKey(query: String): String =
        query.trim().replace(SPACES, " ").lowercase()

    /** Searches one catalog with every spelling variant and joins the hits. */
    suspend fun one(
        kind: Kind,
        query: String,
        trace: (String) -> Unit = {},
        extraMovieSource: Boolean = true
    ): SearchHits {
        val variants = queries(query)
        if (variants.isEmpty()) return SearchHits()
        val found = searchKind(kind, variants, trace, extraMovieSource).getOrThrow()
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
        trace: (String) -> Unit,
        extraMovieSource: Boolean
    ): Result<SearchHits> =
        coroutineScope {
            val useExtraMovie = kind == Kind.MOVIE && extraMovieSource
            // One TMDB people lookup per film search, shared by all spelling variants.
            // Without the extra film source, no lookup runs.
            val moviePeople: Deferred<List<PersonHit>>? = if (useExtraMovie) {
                async<List<PersonHit>> {
                    withTimeoutOrNull(peopleTimeoutMs.coerceAtLeast(1L)) {
                        HdFilmePeople.search(variants.first())
                    } ?: emptyList<PersonHit>()
                }
            } else {
                null
            }
            val jobs = variants.map { variant ->
                async {
                    if (useExtraMovie && moviePeople != null) {
                        searchMovieVariant(variant, moviePeople, trace)
                    } else {
                        searchSource(kind, Sources.of(kind), variant, trace)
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

    /** Searches one source with one spelling variant. Never wraps cancellation in a Result. */
    private suspend fun searchSource(
        kind: Kind,
        source: ContentSource,
        variant: String,
        trace: (String) -> Unit,
        timeoutMs: Long? = null,
        call: suspend () -> SearchHits = { source.searchWithPeople(variant) }
    ): Result<SearchHits> {
        val started = System.currentTimeMillis()
        trace(
            "Art=${kind.name}, Quelle=${source.id.name}, " +
                "Suchbegriff=${TitleDiagnose.quoted(variant)}: Start"
        )
        return try {
            val limit = (timeoutMs ?: sourceTimeoutMs).coerceAtLeast(1L)
            val hits = withTimeoutOrNull(limit) { call() }
            if (hits == null) {
                trace(
                    "Art=${kind.name}, Quelle=${source.id.name}: " +
                        "Zeitüberschreitung nach ${System.currentTimeMillis() - started} ms"
                )
                Result.failure(SocketTimeoutException("Zeitüberschreitung"))
            } else {
                trace(
                    "Art=${kind.name}, Quelle=${source.id.name}: " +
                        "${hits.cards.size} Treffer, ${hits.people.size} Personen in " +
                        "${System.currentTimeMillis() - started} ms"
                )
                Result.success(hits)
            }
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

    /** Movies search the first and the extra film source at the same time; first results come first. */
    private suspend fun searchMovieVariant(
        variant: String,
        extraPeople: Deferred<List<PersonHit>>,
        trace: (String) -> Unit
    ): Result<SearchHits> = coroutineScope {
        val primarySource = Sources.of(Kind.MOVIE)
        val extraSource = Sources.byId(SourceId.HD_FILME)
        val primaryJob = async { searchSource(Kind.MOVIE, primarySource, variant, trace) }
        val hdJob = async {
            val extra = extraSource as? HdFilmeSource
            if (extra != null) {
                searchSource(
                    Kind.MOVIE,
                    extra,
                    variant,
                    trace,
                    timeoutMs = extraSourceTimeoutMs,
                    call = { extra.searchWithPeople(variant) { extraPeople.await() } }
                )
            } else {
                searchSource(Kind.MOVIE, extraSource, variant, trace)
            }
        }
        val primary = primaryJob.await()
        val hd = hdJob.await()
        if (primary.isFailure && hd.isFailure) {
            return@coroutineScope Result.failure(
                primary.exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
            )
        }
        if (primary.isFailure) {
            trace(
                "Art=${Kind.MOVIE.name}, Quelle=${primarySource.id.name}: ausgefallen " +
                    "(${failureName(primary.exceptionOrNull())}), andere Quelle liefert"
            )
        }
        if (hd.isFailure) {
            trace(
                "Art=${Kind.MOVIE.name}, Quelle=${extraSource.id.name}: ausgefallen " +
                    "(${failureName(hd.exceptionOrNull())}), andere Quelle liefert"
            )
        }
        val cards = listOfNotNull(primary.getOrNull()?.cards, hd.getOrNull()?.cards)
        val people = listOfNotNull(primary.getOrNull()?.people, hd.getOrNull()?.people)
        Result.success(
            SearchHits(
                cards = merge(cards, trace),
                people = mergePeople(people, trace)
            )
        )
    }

    private fun failureName(error: Throwable?): String =
        error?.javaClass?.simpleName ?: "Unbekannt"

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
     * Joins people from several lists in order. For movies, the same person
     * from several sources becomes one chip: same normalized name, matching
     * role and matching TMDB id. The chip keeps the first main link and gets
     * the other links as extra links. The same person in two roles stays
     * twice. For series and anime the same source, kind, URL and role stays
     * once.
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
                if (person.kind != Kind.MOVIE) {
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
                    continue
                }
                val index = out.indexOfFirst { existing -> sameMoviePerson(existing, person) }
                if (index >= 0) {
                    val existing = out[index]
                    out[index] = mergeMoviePerson(existing, person)
                    trace("Person zusammengeführt: ${TitleDiagnose.quoted(existing.name)}")
                } else {
                    out.add(person)
                }
            }
        }
        return out
    }

    private fun sameMoviePerson(first: PersonHit, second: PersonHit): Boolean {
        if (first.kind != Kind.MOVIE) return false
        if (TitleText.words(first.name).joinToString(" ") !=
            TitleText.words(second.name).joinToString(" ")
        ) return false
        val roleA = first.role.orEmpty().trim()
        val roleB = second.role.orEmpty().trim()
        if (roleA.isNotEmpty() && roleB.isNotEmpty() && !roleA.equals(roleB, ignoreCase = true)) {
            return false
        }
        val tmdbA = first.tmdbId
        val tmdbB = second.tmdbId
        return tmdbA == null || tmdbB == null || tmdbA == tmdbB
    }

    private fun mergeMoviePerson(existing: PersonHit, incoming: PersonHit): PersonHit {
        val extras = ArrayList<PersonLink>()
        val mainKey = existing.source.name + "|" + existing.url.trim()
        fun add(link: PersonLink) {
            if (link.url.isBlank()) return
            val key = link.source.name + "|" + link.url.trim()
            if (key == mainKey || extras.any { it.source.name + "|" + it.url.trim() == key }) return
            extras.add(link)
        }
        for (link in existing.extraLinks) add(link)
        if (incoming.source != existing.source || incoming.url.trim() != existing.url.trim()) {
            add(PersonLink(incoming.source, incoming.url))
        }
        for (link in incoming.extraLinks) add(link)
        val role = existing.role?.trim()?.takeIf { it.isNotEmpty() }
            ?: incoming.role?.trim()?.takeIf { it.isNotEmpty() }
        return existing.copy(
            role = role,
            tmdbId = existing.tmdbId ?: incoming.tmdbId,
            extraLinks = extras
        )
    }

    /**
     * Joins the lists in the given order. The same link stays once. The same
     * TMDB id stays once per kind. The same title stays once per kind, except
     * that two cards with different known TMDB ids are different works (a
     * remake) and both stay. A movie and a movie-like title of another kind
     * are different works, so the movie stays. Between anime and series the
     * anime wins: a series with the same title as an anime is dropped.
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
        val seenTmdb = HashSet<String>()
        // Kept cards per kind and title, with their TMDB ids (null when unknown).
        val keptByTitle = HashMap<String, MutableList<Int?>>()
        val out = ArrayList<Card>()
        for (list in lists) {
            for (card in list) {
                if (card.url.isBlank()) continue
                if (!seenUrls.add(card.url)) {
                    trace("Dublette entfernt (gleiche Seite): ${TitleDiagnose.card(card)}")
                    continue
                }
                val key = titleKey(card.title)
                if (key.isNotEmpty() && card.kind == Kind.SERIES && key in animeTitles) {
                    trace("Dublette entfernt (Serie mit Anime-Titel): ${TitleDiagnose.card(card)}")
                    continue
                }
                val titleSlot = if (key.isEmpty()) "" else card.kind.name + "|" + key
                val tmdb = card.tmdbId
                if (tmdb != null && !seenTmdb.add(card.kind.name + "|" + tmdb)) {
                    trace("Dublette entfernt (gleiche TMDB-ID): ${TitleDiagnose.card(card)}")
                    continue
                }
                if (titleSlot.isNotEmpty()) {
                    val kept = keptByTitle[titleSlot]
                    if (kept != null) {
                        val duplicate = if (tmdb == null) {
                            true
                        } else {
                            // A card without a TMDB id or the same id is the same work;
                            // different known ids are a remake and stay both.
                            kept.any { it == null || it == tmdb }
                        }
                        if (duplicate) {
                            trace("Dublette entfernt (Titel und Art schon da): ${TitleDiagnose.card(card)}")
                            continue
                        }
                    }
                }
                out.add(card)
                if (titleSlot.isNotEmpty()) {
                    keptByTitle.getOrPut(titleSlot) { ArrayList() }.add(tmdb)
                }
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
