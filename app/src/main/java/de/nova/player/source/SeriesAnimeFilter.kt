package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ProgressEntry
import de.nova.player.data.TitleDiagnose
import de.nova.player.data.TitleText
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MetadataMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps titles that SerienStream tags with the "Anime" genre out of the series
 * results. In the anime search, those titles are searched too and compared
 * with the AniWorld results, so AniWorld wins on duplicates.
 */
internal object SeriesAnimeFilter {
    private const val TTL_MS = 30 * 60 * 1000L
    private const val FAIL_TTL_MS = 60 * 1000L
    private const val IMDB_TTL_MS = 30 * 60 * 1000L
    private const val IMDB_MISS_TTL_MS = 60 * 1000L
    private const val MIN_ALIAS_KEY_LENGTH = 6
    private const val MAX_ST_ANIME_RESULTS = 40
    private const val MAX_IMDB_FETCH = 8
    private const val MAX_RESOLVER_CALLS = 4
    private const val MAX_POSTER_FETCH = 12
    private const val POSTER_TTL_MS = 30 * 60 * 1000L
    private const val POSTER_MISS_TTL_MS = 60 * 1000L
    private const val POSTER_TIMEOUT_MS = 2_000L
    private const val IMDB_CALL_TIMEOUT_MS = 2_500L
    private const val RESOLVER_CALL_TIMEOUT_MS = 3_000L
    private const val RESOLVER_TOTAL_TIMEOUT_MS = 4_000L

    private data class CatalogEntry(
        val url: String,
        val title: String,
        val aliases: List<String>,
        val keys: Set<String>
    )

    private data class CatalogIndex(
        val keysByUrl: Map<String, Set<String>>,
        val aliasesByUrl: Map<String, List<String>>,
        val entries: List<CatalogEntry>
    ) {
        val urls: Set<String> get() = keysByUrl.keys
    }

    private data class CachedImdb(val imdb: String?, val at: Long)
    private data class CachedIds(val ids: ExternalIds?, val at: Long)
    private data class CachedPoster(val poster: String?, val at: Long)

    private val stMutex = Mutex()
    private val awMutex = Mutex()
    @Volatile private var stCatalog: CatalogIndex? = null
    @Volatile private var stLoadedAt = 0L
    @Volatile private var stFailedAt = 0L
    @Volatile private var awCatalog: CatalogIndex? = null
    @Volatile private var awLoadedAt = 0L
    @Volatile private var awFailedAt = 0L
    private val imdbCache = ConcurrentHashMap<String, CachedImdb>()
    private val resolvedCache = ConcurrentHashMap<String, CachedIds>()
    private val posterCache = ConcurrentHashMap<String, CachedPoster>()

    /** Cached IMDb ID by URL from the local cache or metadata store; no request. */
    @Volatile var cachedImdb: ((String) -> String?)? = null
    @Volatile var saveDetails: ((Details) -> Unit)? = null

    /**
     * Full metadata resolver lookup, the same one the skip feature uses.
     * It receives the kind, the source, the page URL and the title.
     */
    @Volatile var resolveIds: (suspend (Kind, SourceId, String, String) -> ExternalIds?)? = null

    /** Extra log lines for the filter decisions and duplicates. */
    @Volatile var onTrace: ((String) -> Unit)? = null

    /** Test seam: shorter limits keep a hanging lookup from blocking a test. */
    @Volatile var posterTimeoutMs: Long = POSTER_TIMEOUT_MS
    @Volatile var resolverCallTimeoutMs: Long = RESOLVER_CALL_TIMEOUT_MS
    @Volatile var resolverTotalTimeoutMs: Long = RESOLVER_TOTAL_TIMEOUT_MS

    private fun note(message: String, trace: ((String) -> Unit)? = null) {
        if (trace != null) trace(message) else onTrace?.invoke(message)
    }

    fun titleKey(title: String): String =
        TitleText.key(TitleText.cleanTitle(title))

    /** Loads the SerienStream anime genre list; call parallel to the series page. */
    suspend fun prepare() {
        stIndex()
    }

    /** All SerienStream title URLs with the site's "Anime" genre. */
    suspend fun animeUrls(): Set<String> = stIndex().urls

    private suspend fun stIndex(): CatalogIndex {
        val now = System.currentTimeMillis()
        stCatalog?.let { current ->
            if (now - stLoadedAt <= TTL_MS) {
                note(
                    "Serienstream-Index: aus Cache (${current.urls.size} Anime-Titel, " +
                        "Alter=${(now - stLoadedAt) / 1000} s)"
                )
                return current
            }
            if (now - stFailedAt <= FAIL_TTL_MS) return current
        }
        if (stCatalog == null && now - stFailedAt <= FAIL_TTL_MS) return emptyIndex()
        return stMutex.withLock {
            val time = System.currentTimeMillis()
            val current = stCatalog
            if (current != null) {
                if (time - stLoadedAt <= TTL_MS) return@withLock current
                if (time - stFailedAt <= FAIL_TTL_MS) return@withLock current
            } else if (time - stFailedAt <= FAIL_TTL_MS) {
                return@withLock emptyIndex()
            }
            try {
                val catalog = SerienstreamSource().animeCatalogTitles()
                val built = withContext(Dispatchers.Default) { buildIndex(catalog) }
                if (built.urls.isEmpty()) {
                    note("Serienstream-Index: leer (${catalog.entries.size} Einträge)")
                    stFailedAt = time
                    current ?: emptyIndex()
                } else {
                    note("Serienstream-Index: ${built.urls.size} Anime-Titel von ${catalog.entries.size} Einträgen")
                    stCatalog = built
                    stLoadedAt = time
                    stFailedAt = 0L
                    built
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                note("Serienstream-Index fehlgeschlagen: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
                stFailedAt = time
                current ?: emptyIndex()
            }
        }
    }

    private suspend fun awIndex(): CatalogIndex {
        val now = System.currentTimeMillis()
        awCatalog?.let { current ->
            if (now - awLoadedAt <= TTL_MS) {
                note(
                    "AniWorld-Index: aus Cache (${current.urls.size} Titel, " +
                        "Alter=${(now - awLoadedAt) / 1000} s)"
                )
                return current
            }
            if (now - awFailedAt <= FAIL_TTL_MS) return current
        }
        if (awCatalog == null && now - awFailedAt <= FAIL_TTL_MS) return emptyIndex()
        return awMutex.withLock {
            val time = System.currentTimeMillis()
            val current = awCatalog
            if (current != null) {
                if (time - awLoadedAt <= TTL_MS) return@withLock current
                if (time - awFailedAt <= FAIL_TTL_MS) return@withLock current
            } else if (time - awFailedAt <= FAIL_TTL_MS) {
                return@withLock emptyIndex()
            }
            try {
                val catalog = AniworldSource().catalogTitles()
                val built = withContext(Dispatchers.Default) { buildIndex(catalog) }
                if (built.urls.isEmpty()) {
                    note("AniWorld-Index: leer (${catalog.entries.size} Einträge)")
                    awFailedAt = time
                    current ?: emptyIndex()
                } else {
                    note("AniWorld-Index: ${built.urls.size} Titel von ${catalog.entries.size} Einträgen")
                    awCatalog = built
                    awLoadedAt = time
                    awFailedAt = 0L
                    built
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                note("AniWorld-Index fehlgeschlagen: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
                awFailedAt = time
                current ?: emptyIndex()
            }
        }
    }

    private fun emptyIndex(): CatalogIndex =
        CatalogIndex(emptyMap(), emptyMap(), emptyList())

    private fun buildIndex(catalog: AnimeCatalogTitles): CatalogIndex {
        val keysByUrl = HashMap<String, Set<String>>()
        val aliasesByUrl = HashMap<String, List<String>>()
        val entries = ArrayList<CatalogEntry>()
        for (entry in catalog.entries) {
            val keys = LinkedHashSet<String>()
            val mainKey = titleKey(entry.title)
            if (mainKey.isNotEmpty()) keys.add(mainKey)
            for (alias in entry.aliases) {
                val aliasKey = titleKey(alias)
                if (aliasKey.length >= MIN_ALIAS_KEY_LENGTH) keys.add(aliasKey)
            }
            keysByUrl[entry.url] = keys
            aliasesByUrl[entry.url] = entry.aliases
            entries.add(CatalogEntry(entry.url, entry.title, entry.aliases, keys))
        }
        return CatalogIndex(keysByUrl, aliasesByUrl, entries)
    }

    /** Removes every SerienStream title that the site tags as anime. */
    suspend fun filterCards(cards: List<Card>): List<Card> {
        if (cards.isEmpty()) return cards
        val urls = stIndex().urls
        if (urls.isEmpty()) return cards
        val removed = cards.filter { it.url in urls }
        if (removed.isNotEmpty()) {
            note(
                "Serien-Filter: ${removed.size} von ${cards.size} entfernt: " +
                    TitleDiagnose.cardList(removed)
            )
        }
        return cards.filterNot { it.url in urls }
    }

    /** Same filter for the Continue row. */
    suspend fun filterProgress(entries: List<ProgressEntry>): List<ProgressEntry> {
        if (entries.isEmpty()) return entries
        val urls = stIndex().urls
        if (urls.isEmpty()) return entries
        val removed = entries.filter { progressTitleUrl(it.url) in urls }
        if (removed.isNotEmpty()) {
            note(
                "Weiterschauen-Filter: ${removed.size} von ${entries.size} entfernt: " +
                    removed.joinToString("; ") { TitleDiagnose.quoted(it.showTitle) }
            )
        }
        return entries.filterNot { progressTitleUrl(it.url) in urls }
    }

    /** Progress URLs point to an episode; the title page URL identifies the title. */
    private fun progressTitleUrl(url: String): String =
        if (url.contains("/serie/")) Sources.byId(SourceId.SERIENSTREAM).titleUrl(url) else url

    /**
     * Adds matching SerienStream anime titles to the AniWorld results. A
     * SerienStream title is dropped when it is the same work as an AniWorld
     * result: same name or alias, same IMDb ID, or (in doubt) the same
     * identity from the full metadata resolver.
     */
    suspend fun mergeAnimeSearch(
        query: String,
        aniworld: List<Card>,
        trace: ((String) -> Unit)? = null
    ): List<Card> {
        val searchStarted = System.currentTimeMillis()
        val st = stIndex()
        val aw = if (aniworld.isEmpty()) null else awIndex()
        val annotated = if (aw == null) aniworld else withContext(Dispatchers.Default) {
            aniworld.map { card ->
                val aliases = aw.aliasesByUrl[card.url].orEmpty()
                if (aliases.isEmpty()) card else card.copy(aliases = aliases)
            }
        }
        val needle = titleKey(query)
        if (needle.isEmpty() || st.entries.isEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: übersprungen " +
                    "(Grund=${if (needle.isEmpty()) "leerer Suchbegriff" else "Serienstream-Index leer"}, " +
                    "Dauer=${System.currentTimeMillis() - searchStarted} ms)",
                trace
            )
            return annotated
        }
        val stMatches = withContext(Dispatchers.Default) {
            st.entries
                .filter { entry -> entry.keys.any { it.contains(needle) } }
                .sortedWith(compareBy({ searchRank(it.keys, needle) }, { it.title.lowercase() }))
                .take(MAX_ST_ANIME_RESULTS)
        }
        note(
            "Anime-Suche ${TitleDiagnose.quoted(query)}: AniWorld=${aniworld.size}, " +
                "Serienstream-Treffer=${stMatches.size}, Serienstream-Index=${st.urls.size}, " +
                "IDs-Budget=$MAX_RESOLVER_CALLS, Zeitbudget=${resolverTotalTimeoutMs} ms",
            trace
        )
        if (stMatches.isEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: fertig in " +
                    "${System.currentTimeMillis() - searchStarted} ms, keine Serienstream-Treffer",
                trace
            )
            return annotated
        }
        val imdbBudget = AtomicInteger(MAX_IMDB_FETCH)
        val resolverBudget = AtomicInteger(MAX_RESOLVER_CALLS)
        val metadataDeadline = System.currentTimeMillis() + resolverTotalTimeoutMs
        val timeBudgetHit = AtomicBoolean(false)
        val out = ArrayList<Card>(annotated)
        val stOnly = ArrayList<CatalogEntry>()
        for (entry in stMatches) {
            val reason = if (aniworld.isNotEmpty()) {
                duplicateReason(
                    entry, aniworld, imdbBudget, resolverBudget,
                    metadataDeadline, timeBudgetHit, trace
                )
            } else null
            if (reason != null) {
                note(
                    "Anime-Suche ${TitleDiagnose.quoted(query)}: Serienstream " +
                        "${TitleDiagnose.quoted(entry.title)} zu AniWorld entfernt: $reason",
                    trace
                )
            } else {
                note(
                    "Anime-Suche ${TitleDiagnose.quoted(query)}: Serienstream " +
                        "${TitleDiagnose.quoted(entry.title)} behalten",
                    trace
                )
                stOnly.add(entry)
            }
        }
        val posterBudget = AtomicInteger(MAX_POSTER_FETCH)
        val posterStarted = System.currentTimeMillis()
        if (stOnly.isNotEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: Cover laden für " +
                    "${stOnly.size} Serienstream-Titel Start (Zeitlimit=$posterTimeoutMs ms)",
                trace
            )
        }
        val posters = coroutineScope {
            stOnly.map { entry ->
                async { posterFor(entry.url, posterBudget) }
            }.awaitAll()
        }
        if (stOnly.isNotEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: Cover fertig in " +
                    "${System.currentTimeMillis() - posterStarted} ms",
                trace
            )
        }
        for ((index, entry) in stOnly.withIndex()) {
            out.add(
                Card(
                    title = entry.title,
                    url = entry.url,
                    poster = posters[index],
                    source = SourceId.SERIENSTREAM,
                    kind = Kind.ANIME,
                    aliases = entry.aliases
                )
            )
        }
        note(
            "Anime-Suche ${TitleDiagnose.quoted(query)}: fertig in " +
                "${System.currentTimeMillis() - searchStarted} ms, AniWorld=${aniworld.size}, " +
                "Serienstream ergänzt=${stOnly.size}, entfernt=${stMatches.size - stOnly.size}",
            trace
        )
        return out
    }

    /** Loads the cover of a SerienStream anime title from its detail page. */
    private suspend fun posterFor(url: String, budget: AtomicInteger): String? {
        val now = System.currentTimeMillis()
        posterCache[url]?.let { cached ->
            val ttl = if (cached.poster == null) POSTER_MISS_TTL_MS else POSTER_TTL_MS
            if (now - cached.at <= ttl) return cached.poster
        }
        if (budget.decrementAndGet() < 0) return null
        return try {
            val details = withTimeoutOrNull(posterTimeoutMs.coerceAtLeast(1L)) {
                Sources.byId(SourceId.SERIENSTREAM).details(url)
            }
            if (details == null) {
                posterCache[url] = CachedPoster(null, System.currentTimeMillis())
                return null
            }
            saveDetails?.invoke(details)
            val poster = details.poster?.takeIf { it.isNotBlank() }
            posterCache[url] = CachedPoster(poster, System.currentTimeMillis())
            poster
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            posterCache[url] = CachedPoster(null, System.currentTimeMillis())
            null
        }
    }

    private fun searchRank(keys: Set<String>, needle: String): Int = when {
        keys.any { it == needle } -> 0
        keys.any { it.startsWith(needle) } -> 1
        else -> 2
    }

    /** Says why a SerienStream title is the same work as an AniWorld hit, or null. */
    private suspend fun duplicateReason(
        stEntry: CatalogEntry,
        aniworld: List<Card>,
        imdbBudget: AtomicInteger,
        resolverBudget: AtomicInteger,
        metadataDeadline: Long,
        timeBudgetHit: AtomicBoolean,
        trace: ((String) -> Unit)?
    ): String? {
        for (card in aniworld) {
            val awTitleKey = titleKey(card.title)
            if (awTitleKey.isNotEmpty() && awTitleKey in stEntry.keys) {
                return "gleicher Name wie AniWorld ${TitleDiagnose.quoted(card.title)}"
            }
            if (card.aliases.any { titleKey(it) in stEntry.keys }) {
                return "gleicher Alias wie AniWorld ${TitleDiagnose.quoted(card.title)}"
            }
        }
        val stImdb = imdbFor(
            SourceId.SERIENSTREAM, stEntry.url, "Serienstream", stEntry.title,
            imdbBudget, metadataDeadline, timeBudgetHit, trace
        )
        note("Prüfung ${TitleDiagnose.quoted(stEntry.title)}: Serienstream-IMDb=${stImdb ?: "keine"}", trace)
        if (stImdb != null) {
            var allCompared = true
            var withImdb = 0
            var withoutImdb = 0
            for (card in aniworld) {
                val awImdb = imdbFor(
                    SourceId.ANIWORLD, card.url, "AniWorld", card.title,
                    imdbBudget, metadataDeadline, timeBudgetHit, trace
                )
                if (awImdb == null) {
                    allCompared = false
                    withoutImdb += 1
                    continue
                }
                withImdb += 1
                if (awImdb == stImdb) {
                    return "gleiche IMDb-ID $stImdb wie AniWorld ${TitleDiagnose.quoted(card.title)}"
                }
            }
            if (allCompared) {
                note(
                    "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: keine Übereinstimmung " +
                        "(Name/Alias und IMDb gegen ${aniworld.size} AniWorld-Titel geprüft) -> behalten",
                    trace
                )
                return null
            }
            note(
                "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: IMDb nicht entscheidend " +
                    "(AniWorld mit IMDb=$withImdb, ohne IMDb=$withoutImdb) -> Metadaten-IDs prüfen",
                trace
            )
        } else {
            note(
                "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: " +
                    "keine Serienstream-IMDb -> Metadaten-IDs prüfen",
                trace
            )
        }
        // Names and IMDb did not decide: ask the full metadata resolver, but only
        // for a short, bounded time so the search can finish.
        val stIds = resolveFor(
            SourceId.SERIENSTREAM, stEntry.url, stEntry.title, "Serienstream", stEntry.title,
            resolverBudget, metadataDeadline, timeBudgetHit, trace
        )
        note(
            "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: " +
                "Serienstream-IDs=${TitleDiagnose.ids(stIds)}",
            trace
        )
        if (stIds != null) {
            var allCompared = true
            for (card in aniworld) {
                val awIds = resolveFor(
                    SourceId.ANIWORLD, card.url, card.title, "AniWorld", stEntry.title,
                    resolverBudget, metadataDeadline, timeBudgetHit, trace
                )
                if (awIds == null) {
                    allCompared = false
                    continue
                }
                matchingIdentity(stIds, awIds)?.let { id ->
                    return "gleiche Identität ($id) wie AniWorld ${TitleDiagnose.quoted(card.title)}"
                }
            }
            if (allCompared) {
                note(
                    "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: keine Übereinstimmung " +
                        "(Name/Alias, IMDb und IDs gegen ${aniworld.size} AniWorld-Titel geprüft) -> behalten",
                    trace
                )
                return null
            }
        }
        val incomplete = when {
            timeBudgetHit.get() -> "Zeitbudget erreicht"
            resolverBudget.get() <= 0 -> "Aufrufbudget erschöpft"
            else -> "nicht alle Titel hatten IDs"
        }
        note(
            "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: Metadaten-Prüfung unvollständig " +
                "($incomplete) -> behalten",
            trace
        )
        return null
    }

    private fun hasIdentity(ids: ExternalIds?): Boolean =
        ids != null && (ids.imdb != null || ids.tmdb != null || ids.mal != null || ids.tvdb != null)

    private fun matchingIdentity(a: ExternalIds, b: ExternalIds): String? {
        if (a.imdb != null && b.imdb != null) {
            return if (a.imdb == b.imdb) "IMDb=${a.imdb}" else null
        }
        if (a.tmdb != null && b.tmdb != null) {
            return if (a.tmdb == b.tmdb) "TMDB=${a.tmdb}" else null
        }
        if (a.mal != null && b.mal != null) {
            return if (a.mal == b.mal) "MAL=${a.mal}" else null
        }
        if (a.tvdb != null && b.tvdb != null) {
            return if (a.tvdb == b.tvdb) "TVDB=${a.tvdb}" else null
        }
        return null
    }

    private suspend fun imdbFor(
        source: SourceId,
        url: String,
        label: String,
        title: String,
        budget: AtomicInteger,
        deadline: Long,
        timeBudgetHit: AtomicBoolean,
        trace: ((String) -> Unit)?
    ): String? {
        val key = source.name + "|" + url
        val now = System.currentTimeMillis()
        imdbCache[key]?.let { cached ->
            val ttl = if (cached.imdb == null) IMDB_MISS_TTL_MS else IMDB_TTL_MS
            if (now - cached.at <= ttl) return cached.imdb
        }
        cachedImdb?.invoke(url)?.takeIf { MetadataMatcher.isValidImdb(it) }?.let { id ->
            imdbCache[key] = CachedImdb(id, now)
            return id
        }
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0L) {
            timeBudgetHit.set(true)
            return null
        }
        if (budget.decrementAndGet() < 0) return null
        val limit = minOf(IMDB_CALL_TIMEOUT_MS.coerceAtLeast(1L), remaining)
        note(
            "IMDb laden $label ${TitleDiagnose.quoted(title)}: Start (Zeitlimit=$limit ms)",
            trace
        )
        return try {
            val details = withTimeout(limit) { Sources.byId(source).details(url) }
            saveDetails?.invoke(details)
            val id = details.imdbId?.takeIf { MetadataMatcher.isValidImdb(it) }
            imdbCache[key] = CachedImdb(id, System.currentTimeMillis())
            note(
                "IMDb laden $label ${TitleDiagnose.quoted(title)}: " +
                    "${id ?: "keine"} in ${System.currentTimeMillis() - now} ms",
                trace
            )
            id
        } catch (t: TimeoutCancellationException) {
            if (remaining <= limit) timeBudgetHit.set(true)
            note(
                "IMDb laden $label ${TitleDiagnose.quoted(title)}: nach " +
                    "${System.currentTimeMillis() - now} ms abgebrochen (Zeitlimit=$limit ms)",
                trace
            )
            imdbCache[key] = CachedImdb(null, System.currentTimeMillis())
            null
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            note(
                "IMDb laden $label ${TitleDiagnose.quoted(title)}: Fehler nach " +
                    "${System.currentTimeMillis() - now} ms: ${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                trace
            )
            imdbCache[key] = CachedImdb(null, System.currentTimeMillis())
            null
        }
    }

    private suspend fun resolveFor(
        source: SourceId,
        url: String,
        title: String,
        label: String,
        contextTitle: String,
        budget: AtomicInteger,
        deadline: Long,
        timeBudgetHit: AtomicBoolean,
        trace: ((String) -> Unit)?
    ): ExternalIds? {
        val key = source.name + "|" + url
        val now = System.currentTimeMillis()
        resolvedCache[key]?.let { cached ->
            val ttl = if (hasIdentity(cached.ids)) IMDB_TTL_MS else IMDB_MISS_TTL_MS
            if (now - cached.at <= ttl) return cached.ids
        }
        val resolver = resolveIds ?: return null
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0L) {
            timeBudgetHit.set(true)
            return null
        }
        if (budget.decrementAndGet() < 0) return null
        val limit = minOf(resolverCallTimeoutMs.coerceAtLeast(1L), remaining)
        note(
            "Prüfung ${TitleDiagnose.quoted(contextTitle)}: $label ${TitleDiagnose.quoted(title)} -> " +
                "Metadaten-IDs Start (Zeitlimit=$limit ms)",
            trace
        )
        return try {
            val ids = withTimeout(limit) { resolver(Kind.ANIME, source, url, title) }
            val elapsed = System.currentTimeMillis() - now
            note(
                "Prüfung ${TitleDiagnose.quoted(contextTitle)}: $label ${TitleDiagnose.quoted(title)} -> " +
                    "IDs ${TitleDiagnose.ids(ids)} in $elapsed ms",
                trace
            )
            resolvedCache[key] = CachedIds(ids, System.currentTimeMillis())
            ids
        } catch (t: TimeoutCancellationException) {
            val elapsed = System.currentTimeMillis() - now
            if (remaining <= limit) timeBudgetHit.set(true)
            note(
                "Prüfung ${TitleDiagnose.quoted(contextTitle)}: $label ${TitleDiagnose.quoted(title)} -> " +
                    "nach $elapsed ms abgebrochen (Zeitlimit=$limit ms)",
                trace
            )
            resolvedCache[key] = CachedIds(null, System.currentTimeMillis())
            null
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val elapsed = System.currentTimeMillis() - now
            note(
                "Prüfung ${TitleDiagnose.quoted(contextTitle)}: $label ${TitleDiagnose.quoted(title)} -> " +
                    "Fehler nach $elapsed ms: ${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                trace
            )
            resolvedCache[key] = CachedIds(null, System.currentTimeMillis())
            null
        }
    }

    /** Test seam: drops the loaded catalogs and cached lookup results. */
    fun clear() {
        stCatalog = null
        stLoadedAt = 0L
        stFailedAt = 0L
        awCatalog = null
        awLoadedAt = 0L
        awFailedAt = 0L
        posterTimeoutMs = POSTER_TIMEOUT_MS
        resolverCallTimeoutMs = RESOLVER_CALL_TIMEOUT_MS
        resolverTotalTimeoutMs = RESOLVER_TOTAL_TIMEOUT_MS
        imdbCache.clear()
        resolvedCache.clear()
        posterCache.clear()
    }
}
