package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ProgressEntry
import de.nova.player.data.TitleDiagnose
import de.nova.player.data.TitleText
import de.nova.player.metadata.KitsuClient
import de.nova.player.metadata.KitsuTitle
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps titles that SerienStream tags with the "Anime" genre out of the series
 * results. In the anime search, those titles are searched too and compared
 * with the AniWorld results, so AniWorld wins on duplicates.
 */
internal object SeriesAnimeFilter {
    // The AniWorld index refreshes after this time. The SerienStream anime
    // index is cached on disk and kept in memory until the app process ends.
    private const val TTL_MS = 30 * 60 * 1000L
    private const val INDEX_TTL_MS = 24L * 60 * 60 * 1000L
    private const val FAIL_TTL_MS = 60 * 1000L
    private const val IMDB_TTL_MS = 30 * 60 * 1000L
    private const val IMDB_MISS_TTL_MS = 60 * 1000L
    private const val MIN_ALIAS_KEY_LENGTH = 6
    private const val MAX_ST_ANIME_RESULTS = 40
    private const val MAX_IMDB_FETCH = 8
    private const val MAX_METADATA_CANDIDATES = 3
    private const val MAX_POSTER_FETCH = 12
    private const val POSTER_TTL_MS = 30 * 60 * 1000L
    private const val POSTER_MISS_TTL_MS = 60 * 1000L
    private const val POSTER_TIMEOUT_MS = 2_000L
    private const val IMDB_CALL_TIMEOUT_MS = 2_500L
    private const val IMDB_TOTAL_TIMEOUT_MS = 4_000L
    private val YEAR_SUFFIX = Regex("""[（(]((?:19|20)\d{2})[）)]\s*$""")
    private val YEAR_NUMBER = Regex("""(?:19|20)\d{2}""")

    @Serializable
    private data class IndexFile(
        val savedAt: Long = 0,
        val entries: List<AnimeCatalogEntry> = emptyList()
    )

    private data class CatalogEntry(
        val url: String,
        val title: String,
        val aliases: List<String>,
        val keys: Set<String>
    )

    private data class CatalogIndex(
        val keysByUrl: Map<String, Set<String>>,
        val aliasesByUrl: Map<String, List<String>>,
        val entries: List<CatalogEntry>,
        val byKey: Map<String, List<CatalogEntry>>
    ) {
        val urls: Set<String> get() = keysByUrl.keys
    }

    private sealed interface MatchOutcome {
        data class Duplicate(val reason: String) : MatchOutcome
        data class Replace(val entry: CatalogEntry, val reason: String) : MatchOutcome
        data class Keep(val reason: String, val doubtful: Boolean) : MatchOutcome
    }

    private data class ImdbConfirmation(
        val entry: CatalogEntry?,
        val reason: String,
        val doubtful: Boolean,
        val kitsuCandidates: List<CatalogEntry> = emptyList()
    )

    private sealed interface KitsuCheck {
        data class Same(val id: String) : KitsuCheck
        data class Different(val reason: String) : KitsuCheck
        data class Unclear(val reason: String, val transient: Boolean = false) : KitsuCheck
    }

    private sealed interface IndexPlan {
        data class Final(val outcome: MatchOutcome) : IndexPlan
        data class Confirm(
            val candidates: List<CatalogEntry>,
            val label: String,
            val appendChosen: Boolean
        ) : IndexPlan
        object None : IndexPlan
    }

    private data class ConfirmRequest(val index: Int, val plan: IndexPlan.Confirm)

    private data class PendingDetail(
        val entry: CatalogEntry,
        val candidates: List<CatalogEntry>
    )

    private data class PendingCard(
        val source: SourceId,
        val url: String,
        val title: String,
        val aliases: List<String>
    )

    private data class CachedImdb(val imdb: String?, val at: Long)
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
    private val detailsCache = ConcurrentHashMap<String, Details>()
    private val posterCache = ConcurrentHashMap<String, CachedPoster>()

    // Caps keep the caches small on TV sticks with little memory.
    private const val MAX_IMDB_CACHE = 512
    private const val MAX_DETAILS_CACHE = 128
    private const val MAX_POSTER_CACHE = 512
    private const val MAX_RESOLVED_CACHE = 512

    private fun <K : Any, V : Any> ConcurrentHashMap<K, V>.putBounded(
        key: K,
        value: V,
        maxEntries: Int
    ) {
        if (size >= maxEntries && !containsKey(key)) {
            while (size >= maxEntries) {
                val first = keys.firstOrNull() ?: break
                remove(first)
            }
        }
        put(key, value)
    }

    /** Cached IMDb ID by URL from the local cache or metadata store; no request. */
    @Volatile var cachedImdb: ((String) -> String?)? = null
    @Volatile var saveDetails: ((Details) -> Unit)? = null

    /** Reads and writes the cached SerienStream anime index. Wired by the app. */
    @Volatile var indexRead: (() -> String?)? = null
    @Volatile var indexWrite: ((String) -> Unit)? = null

    private val indexJson = Json { ignoreUnknownKeys = true }

    /** Extra log lines for the filter decisions and duplicates. */
    @Volatile var onTrace: ((String) -> Unit)? = null

    // Kitsu never runs during the search. Only an opened doubtful title is
    // compared once; the result redirects to AniWorld or keeps SerienStream.
    // "" in resolvedDetails means that SerienStream stays.
    private val pendingDetails = ConcurrentHashMap<String, PendingDetail>()
    private val resolvedDetails = ConcurrentHashMap<String, String>()
    private val detailMutex = Mutex()

    /** Test seam: shorter limits keep a hanging lookup from blocking a test. */
    @Volatile var posterTimeoutMs: Long = POSTER_TIMEOUT_MS
    @Volatile var imdbTotalTimeoutMs: Long = IMDB_TOTAL_TIMEOUT_MS

    private fun note(message: String, trace: ((String) -> Unit)? = null) {
        if (trace != null) trace(message) else onTrace?.invoke(message)
    }

    fun titleKey(title: String): String =
        TitleText.key(TitleText.cleanTitle(title))

    /**
     * Loads the SerienStream anime genre list when it is first needed. A fresh
     * copy on disk is used without a request; the list stays in memory until
     * the app process ends.
     */
    suspend fun prepare() {
        stIndex()
    }

    /** All SerienStream title URLs with the site's "Anime" genre. */
    suspend fun animeUrls(): Set<String> = stIndex().urls

    private suspend fun stIndex(): CatalogIndex {
        val now = System.currentTimeMillis()
        stCatalog?.let { current ->
            note(
                "Serienstream-Index: aus Cache (${current.urls.size} Anime-Titel, " +
                    "Alter=${(now - stLoadedAt) / 1000} s)"
            )
            return current
        }
        if (now - stFailedAt <= FAIL_TTL_MS) return emptyIndex()
        return stMutex.withLock {
            val time = System.currentTimeMillis()
            stCatalog?.let { current -> return@withLock current }
            if (time - stFailedAt <= FAIL_TTL_MS) return@withLock emptyIndex()
            val stored = readStoredIndex()
            if (stored != null && time - stored.savedAt in 0..INDEX_TTL_MS) {
                val built = buildStoredIndex(stored)
                if (built != null) {
                    note(
                        "Serienstream-Index: aus Platte (${built.urls.size} Anime-Titel, " +
                            "Alter=${(time - stored.savedAt) / 1000} s)"
                    )
                    adoptStored(stored, built)
                    return@withLock built
                }
            }
            try {
                val catalog = SerienstreamSource().animeCatalogTitles()
                val built = withContext(Dispatchers.Default) { buildIndex(catalog) }
                if (built.urls.isEmpty()) {
                    note("Serienstream-Index: leer (${catalog.entries.size} Einträge)")
                    adoptStoredFallback(stored)?.let { return@withLock it }
                    stFailedAt = time
                    emptyIndex()
                } else {
                    note("Serienstream-Index: ${built.urls.size} Anime-Titel von ${catalog.entries.size} Einträgen")
                    val file = IndexFile(savedAt = time, entries = catalog.entries)
                    adoptStored(file, built)
                    writeStoredIndex(file)
                    built
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                note("Serienstream-Index fehlgeschlagen: ${t.javaClass.simpleName}: ${t.message.orEmpty()}")
                adoptStoredFallback(stored)?.let { return@withLock it }
                stFailedAt = time
                emptyIndex()
            }
        }
    }

    private fun adoptStored(file: IndexFile, index: CatalogIndex) {
        stCatalog = index
        stLoadedAt = file.savedAt
        stFailedAt = 0L
    }

    private suspend fun adoptStoredFallback(file: IndexFile?): CatalogIndex? {
        if (file == null) return null
        val old = buildStoredIndex(file) ?: return null
        note(
            "Serienstream-Index: alter Plattenstand genutzt " +
                "(${old.urls.size} Anime-Titel)"
        )
        adoptStored(file, old)
        return old
    }

    private suspend fun buildStoredIndex(file: IndexFile): CatalogIndex? {
        if (file.entries.isEmpty()) return null
        // Saved links may point to an earlier domain. Move them to the active
        // base, so the filter still matches the cards of this run.
        val entries = file.entries.map { entry ->
            val rewritten = SourceDomains.rewrite(SourceId.SERIENSTREAM, entry.url)
            if (rewritten == entry.url) entry else entry.copy(url = rewritten)
        }
        val built = withContext(Dispatchers.Default) {
            buildIndex(AnimeCatalogTitles(entries))
        }
        return built.takeIf { it.urls.isNotEmpty() }
    }

    private suspend fun readStoredIndex(): IndexFile? {
        val read = indexRead ?: return null
        return try {
            withContext(Dispatchers.IO) {
                val raw = read() ?: return@withContext null
                runCatching {
                    indexJson.decodeFromString(IndexFile.serializer(), raw)
                }.getOrNull()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun writeStoredIndex(file: IndexFile) {
        val write = indexWrite ?: return
        try {
            withContext(Dispatchers.IO) {
                val raw = runCatching {
                    indexJson.encodeToString(IndexFile.serializer(), file)
                }.getOrNull() ?: return@withContext
                write(raw)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            // A failed cache write must not stop the index use.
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
        CatalogIndex(emptyMap(), emptyMap(), emptyList(), emptyMap())

    private fun buildIndex(catalog: AnimeCatalogTitles): CatalogIndex {
        val keysByUrl = HashMap<String, Set<String>>()
        val aliasesByUrl = HashMap<String, List<String>>()
        val entries = ArrayList<CatalogEntry>()
        val byKey = HashMap<String, MutableList<CatalogEntry>>()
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
            val built = CatalogEntry(entry.url, entry.title, entry.aliases, keys)
            entries.add(built)
            for (key in keys) byKey.getOrPut(key) { ArrayList() }.add(built)
        }
        return CatalogIndex(keysByUrl, aliasesByUrl, entries, byKey)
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
     * SerienStream title is replaced by the AniWorld index title when both
     * are clearly the same work. Index matches run before the broad IMDb
     * check. If the check stays unclear, the SerienStream title remains and
     * is marked doubtful in the log.
     */
    suspend fun mergeAnimeSearch(
        query: String,
        aniworld: List<Card>,
        trace: ((String) -> Unit)? = null
    ): List<Card> {
        val searchStarted = System.currentTimeMillis()
        val st = stIndex()
        val needle = titleKey(query)
        val stMatches = if (needle.isEmpty() || st.entries.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                st.entries
                    .filter { entry -> entry.keys.any { it.contains(needle) } }
                    .sortedWith(compareBy({ searchRank(it.keys, needle) }, { it.title.lowercase() }))
                    .take(MAX_ST_ANIME_RESULTS)
            }
        }
        val aw = if (aniworld.isNotEmpty() || stMatches.isNotEmpty()) awIndex() else emptyIndex()
        val annotated = if (aw.urls.isEmpty()) aniworld else withContext(Dispatchers.Default) {
            aniworld.map { card ->
                val aliases = aw.aliasesByUrl[card.url].orEmpty()
                if (aliases.isEmpty()) card else card.copy(aliases = aliases)
            }
        }
        if (needle.isEmpty() || st.entries.isEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: übersprungen " +
                    "(Grund=${if (needle.isEmpty()) "leerer Suchbegriff" else "Serienstream-Index leer"}, " +
                    "Dauer=${System.currentTimeMillis() - searchStarted} ms)",
                trace
            )
            return annotated
        }
        note(
            "Anime-Suche ${TitleDiagnose.quoted(query)}: AniWorld=${aniworld.size}, " +
                "Serienstream-Treffer=${stMatches.size}, Serienstream-Index=${st.urls.size}, " +
                "AniWorld-Index=${aw.urls.size}, IMDb-Budget=$MAX_IMDB_FETCH, " +
                "Zeitbudget=${imdbTotalTimeoutMs} ms",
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
        val awUrls = annotated.mapTo(HashSet()) { it.url }
        val outcomes = arrayOfNulls<MatchOutcome>(stMatches.size)
        val searchRequests = ArrayList<ConfirmRequest>()
        val indexRequests = ArrayList<ConfirmRequest>()
        val broadIndices = ArrayList<Int>()
        fun planIndex(index: Int) {
            val entry = stMatches[index]
            when (val plan = exactPlan(entry, aw, awUrls)) {
                is IndexPlan.Final -> outcomes[index] = plan.outcome
                is IndexPlan.Confirm -> {
                    note(
                        "Prüfung ${TitleDiagnose.quoted(entry.title)}: ${plan.candidates.size} " +
                            "AniWorld-Index-Treffer (${plan.candidates.joinToString(", ") { TitleDiagnose.quoted(it.title) }}) " +
                            "-> IMDb vergleichen (${plan.label})",
                        trace
                    )
                    indexRequests.add(ConfirmRequest(index, plan))
                }
                IndexPlan.None -> when (val base = basePlan(entry, aw)) {
                    is IndexPlan.Confirm -> {
                        note(
                            "Prüfung ${TitleDiagnose.quoted(entry.title)}: ${base.candidates.size} mögliche " +
                                "AniWorld-Index-Treffer (${base.candidates.joinToString(", ") { TitleDiagnose.quoted(it.title) }}) " +
                                "-> IMDb vergleichen (${base.label})",
                            trace
                        )
                        indexRequests.add(ConfirmRequest(index, base))
                    }
                    is IndexPlan.Final -> outcomes[index] = base.outcome
                    IndexPlan.None -> broadIndices.add(index)
                }
            }
        }
        // Search hits and the catalogue index come first. Only entries without
        // such a match go to the broad IMDb check at the end, so those checks
        // cannot use up the budget for index replacements.
        for ((index, entry) in stMatches.withIndex()) {
            when (val plan = searchCardPlan(entry, annotated, aw)) {
                is IndexPlan.Final -> outcomes[index] = plan.outcome
                is IndexPlan.Confirm -> {
                    note(
                        "Prüfung ${TitleDiagnose.quoted(entry.title)}: ${plan.candidates.size} " +
                            "AniWorld-Suchtreffer (${plan.candidates.joinToString(", ") { TitleDiagnose.quoted(it.title) }}) " +
                            "-> IMDb vergleichen (${plan.label})",
                        trace
                    )
                    searchRequests.add(ConfirmRequest(index, plan))
                }
                IndexPlan.None -> planIndex(index)
            }
        }
        val imdbBudget = AtomicInteger(MAX_IMDB_FETCH)
        val metadataDeadline = System.currentTimeMillis() + imdbTotalTimeoutMs
        val timeBudgetHit = AtomicBoolean(false)
        val pendingKitsu = HashMap<Int, List<CatalogEntry>>()
        fun rememberKitsu(index: Int, candidates: List<CatalogEntry>) {
            if (candidates.isEmpty()) return
            pendingKitsu[index] = (pendingKitsu[index].orEmpty() + candidates)
                .distinctBy { it.url }
        }
        for (request in searchRequests) {
            val entry = stMatches[request.index]
            val check = confirmWithImdb(
                entry, request.plan.candidates, request.plan.label,
                imdbBudget, metadataDeadline, timeBudgetHit, trace
            )
            rememberKitsu(request.index, check.kitsuCandidates)
            val chosen = check.entry
            if (chosen != null) {
                val reason = if (request.plan.appendChosen) {
                    "${check.reason} (AniWorld ${TitleDiagnose.quoted(chosen.title)})"
                } else check.reason
                outcomes[request.index] = catalogOutcome(chosen, reason, awUrls)
            } else {
                // The search hit is another work (for example a remake);
                // still check whether the index has the right title.
                planIndex(request.index)
            }
        }
        for (request in indexRequests) {
            val entry = stMatches[request.index]
            val check = confirmWithImdb(
                entry, request.plan.candidates, request.plan.label,
                imdbBudget, metadataDeadline, timeBudgetHit, trace
            )
            rememberKitsu(request.index, check.kitsuCandidates)
            val chosen = check.entry
            outcomes[request.index] = if (chosen != null) {
                val reason = if (request.plan.appendChosen) {
                    "${check.reason} (AniWorld ${TitleDiagnose.quoted(chosen.title)})"
                } else check.reason
                catalogOutcome(chosen, reason, awUrls)
            } else {
                MatchOutcome.Keep(check.reason, check.doubtful)
            }
        }
        for (index in broadIndices) {
            val entry = stMatches[index]
            outcomes[index] = if (aniworld.isEmpty()) {
                MatchOutcome.Keep(
                    "kein AniWorld-Index-Treffer und keine AniWorld-Suchergebnisse",
                    false
                )
            } else {
                note(
                    "Prüfung ${TitleDiagnose.quoted(entry.title)}: kein Name/Alias- oder " +
                        "Haupttitel-Treffer im AniWorld-Index -> IMDb gegen ${aniworld.size} " +
                        "AniWorld-Suchergebnisse prüfen",
                    trace
                )
                val check = compareSearchResults(
                    entry, aniworld, aw, imdbBudget, metadataDeadline, timeBudgetHit, trace
                )
                rememberKitsu(index, check.kitsuCandidates)
                if (check.entry != null) {
                    MatchOutcome.Duplicate(check.reason)
                } else {
                    MatchOutcome.Keep(check.reason, check.doubtful)
                }
            }
        }
        val out = ArrayList<Card>(annotated)
        val pending = ArrayList<PendingCard>()
        var replaced = 0
        var removed = 0
        var doubtful = 0
        for ((index, entry) in stMatches.withIndex()) {
            val outcome = outcomes[index] ?: MatchOutcome.Keep("keine Prüfung möglich", true)
            when (outcome) {
                is MatchOutcome.Duplicate -> {
                    removed += 1
                    note(
                        "Anime-Suche ${TitleDiagnose.quoted(query)}: Serienstream " +
                            "${TitleDiagnose.quoted(entry.title)} zu AniWorld entfernt: ${outcome.reason}",
                        trace
                    )
                }
                is MatchOutcome.Replace -> {
                    val awEntry = outcome.entry
                    if (!awUrls.add(awEntry.url)) {
                        removed += 1
                        note(
                            "Anime-Suche ${TitleDiagnose.quoted(query)}: Serienstream " +
                                "${TitleDiagnose.quoted(entry.title)} zu AniWorld entfernt: " +
                                "${outcome.reason}; AniWorld-Titel ist schon in den Ergebnissen",
                            trace
                        )
                    } else {
                        replaced += 1
                        note(
                            "Anime-Suche ${TitleDiagnose.quoted(query)}: Serienstream " +
                                "${TitleDiagnose.quoted(entry.title)} durch AniWorld-Titel " +
                                "${TitleDiagnose.quoted(awEntry.title)} ersetzt: ${outcome.reason}",
                            trace
                        )
                        pending.add(
                            PendingCard(
                                source = SourceId.ANIWORLD,
                                url = awEntry.url,
                                title = awEntry.title,
                                aliases = replacementAliases(awEntry, entry)
                            )
                        )
                    }
                }
                is MatchOutcome.Keep -> {
                    if (outcome.doubtful) {
                        val candidates = pendingKitsu[index].orEmpty()
                        if (candidates.isNotEmpty()) {
                            rememberPending(entry, candidates)
                            note(
                                "Prüfung ${TitleDiagnose.quoted(entry.title)}: Kitsu wird erst " +
                                    "beim Öffnen der Detailseite geprüft " +
                                    "(${candidates.size} AniWorld-Titel)",
                                trace
                            )
                        }
                        doubtful += 1
                        note(
                            "Prüfung ${TitleDiagnose.quoted(entry.title)}: ${outcome.reason} " +
                                "-> als zweifelhaft gewertet, Serienstream behalten",
                            trace
                        )
                    } else {
                        note(
                            "Prüfung ${TitleDiagnose.quoted(entry.title)}: ${outcome.reason} " +
                                "-> behalten",
                            trace
                        )
                    }
                    pending.add(
                        PendingCard(
                            source = SourceId.SERIENSTREAM,
                            url = entry.url,
                            title = entry.title,
                            aliases = entry.aliases
                        )
                    )
                }
            }
        }
        val posterBudget = AtomicInteger(MAX_POSTER_FETCH)
        val posterStarted = System.currentTimeMillis()
        if (pending.isNotEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: Cover laden für " +
                    "${pending.size} Titel Start (Zeitlimit=$posterTimeoutMs ms)",
                trace
            )
        }
        val posters = coroutineScope {
            pending.map { item ->
                async { posterFor(item.source, item.url, posterBudget) }
            }.awaitAll()
        }
        if (pending.isNotEmpty()) {
            note(
                "Anime-Suche ${TitleDiagnose.quoted(query)}: Cover fertig in " +
                    "${System.currentTimeMillis() - posterStarted} ms",
                trace
            )
        }
        for ((index, item) in pending.withIndex()) {
            out.add(
                Card(
                    title = item.title,
                    url = item.url,
                    poster = posters[index],
                    source = item.source,
                    kind = Kind.ANIME,
                    aliases = item.aliases
                )
            )
        }
        val stAdded = pending.count { it.source == SourceId.SERIENSTREAM }
        note(
            "Anime-Suche ${TitleDiagnose.quoted(query)}: fertig in " +
                "${System.currentTimeMillis() - searchStarted} ms, AniWorld=${aniworld.size}, " +
                "Serienstream ergänzt=$stAdded, durch AniWorld ersetzt=$replaced, " +
                "entfernt=$removed, zweifelhaft=$doubtful",
            trace
        )
        return out
    }

    /** Loads the cover of a title from its detail page. */
    private suspend fun posterFor(source: SourceId, url: String, budget: AtomicInteger): String? {
        val key = source.name + "|" + url
        val now = System.currentTimeMillis()
        posterCache[key]?.let { cached ->
            val ttl = if (cached.poster == null) POSTER_MISS_TTL_MS else POSTER_TTL_MS
            if (now - cached.at <= ttl) return cached.poster
        }
        if (budget.decrementAndGet() < 0) return null
        return try {
            val details = withTimeoutOrNull(posterTimeoutMs.coerceAtLeast(1L)) {
                Sources.byId(source).details(url)
            }
            if (details == null) {
                posterCache.putBounded(key, CachedPoster(null, System.currentTimeMillis()), MAX_POSTER_CACHE)
                return null
            }
            withContext(Dispatchers.IO) { saveDetails?.invoke(details) }
            val poster = details.poster?.takeIf { it.isNotBlank() }
            posterCache.putBounded(key, CachedPoster(poster, System.currentTimeMillis()), MAX_POSTER_CACHE)
            poster
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            posterCache.putBounded(key, CachedPoster(null, System.currentTimeMillis()), MAX_POSTER_CACHE)
            null
        }
    }

    private fun searchRank(keys: Set<String>, needle: String): Int = when {
        keys.any { it == needle } -> 0
        keys.any { it.startsWith(needle) } -> 1
        else -> 2
    }

    /**
     * Checks the AniWorld search hits. A single match with an identical main
     * title and the same year (or both without a year) removes the
     * SerienStream title at once. Several hits, a different/missing year or a
     * match through an alias with another main title must pass IMDb.
     */
    private fun searchCardPlan(
        stEntry: CatalogEntry,
        aniworld: List<Card>,
        aw: CatalogIndex
    ): IndexPlan {
        val matched = aniworld.filter { card ->
            val awTitleKey = titleKey(card.title)
            (awTitleKey.isNotEmpty() && awTitleKey in stEntry.keys) ||
                card.aliases.any { titleKey(it) in stEntry.keys }
        }.distinctBy { it.url }
        if (matched.isEmpty()) return IndexPlan.None
        val candidates = matched.map { entryForCard(it, aw) }
        if (candidates.size == 1) {
            val card = matched[0]
            val stYear = titleYear(stEntry.title)
            val awYear = titleYear(card.title)
            val sameMainTitle = titleKey(card.title) == titleKey(stEntry.title)
            if (sameMainTitle && stYear == awYear) {
                return IndexPlan.Final(MatchOutcome.Duplicate(searchCardReason(stEntry, card)))
            }
            val label = if (sameMainTitle) {
                "gleicher Name/Alias wie AniWorld-Suchergebnis " +
                    "(AniWorld ${TitleDiagnose.quoted(card.title)}, " +
                    "Jahr Serienstream=${stYear ?: "ohne"}, AniWorld=${awYear ?: "ohne"})"
            } else {
                "gleicher Name/Alias wie AniWorld-Suchergebnis " +
                    "(AniWorld ${TitleDiagnose.quoted(card.title)}, Haupttitel unterschiedlich)"
            }
            return IndexPlan.Confirm(candidates, label, false)
        }
        return IndexPlan.Confirm(
            candidates,
            "gleicher Name/Alias wie AniWorld-Suchergebnisse",
            true
        )
    }

    private fun searchCardReason(stEntry: CatalogEntry, card: Card): String {
        val awTitleKey = titleKey(card.title)
        return if (awTitleKey.isNotEmpty() && awTitleKey in stEntry.keys) {
            "gleicher Name wie AniWorld ${TitleDiagnose.quoted(card.title)}"
        } else {
            "gleicher Alias wie AniWorld ${TitleDiagnose.quoted(card.title)}"
        }
    }

    private fun entryForCard(card: Card, aw: CatalogIndex): CatalogEntry {
        aw.entries.firstOrNull { it.url == card.url }?.let { return it }
        val keys = LinkedHashSet<String>()
        val main = titleKey(card.title)
        if (main.isNotEmpty()) keys.add(main)
        for (alias in card.aliases) {
            val key = titleKey(alias)
            if (key.length >= MIN_ALIAS_KEY_LENGTH) keys.add(key)
        }
        return CatalogEntry(card.url, card.title, card.aliases, keys)
    }

    /**
     * First look at the AniWorld index. Only an identical main title is enough
     * to replace without further checks. Several hits, a year that differs or
     * an alias match with another main title need the IMDb comparison, so
     * remakes and other parts of a franchise are not swapped by mistake.
     */
    private fun exactPlan(stEntry: CatalogEntry, aw: CatalogIndex, awUrls: Set<String>): IndexPlan {
        val exact = exactCandidates(stEntry, aw)
        if (exact.isEmpty()) return IndexPlan.None
        val ranked = rankExactCandidates(stEntry, exact)
        if (ranked.size > 1) {
            return IndexPlan.Confirm(ranked, "gleicher Name/Alias im AniWorld-Index", true)
        }
        val chosen = ranked[0]
        val stYear = titleYear(stEntry.title)
        val awYear = titleYear(chosen.title)
        if (stYear != null && awYear != null && stYear != awYear) {
            return IndexPlan.Final(
                MatchOutcome.Keep(
                    "gleicher Name/Alias im AniWorld-Index (AniWorld ${TitleDiagnose.quoted(chosen.title)}), " +
                        "aber anderes Jahr (Serienstream=$stYear, AniWorld=$awYear)",
                    false
                )
            )
        }
        if (stYear != awYear) {
            val label = "gleicher Name/Alias im AniWorld-Index " +
                "(AniWorld ${TitleDiagnose.quoted(chosen.title)}, " +
                "Jahr Serienstream=${stYear ?: "ohne"}, AniWorld=${awYear ?: "ohne"})"
            return IndexPlan.Confirm(ranked, label, false)
        }
        if (titleKey(chosen.title) != titleKey(stEntry.title)) {
            // Aliases can list other parts of a franchise or a remake. Only an
            // identical main title replaces without an IMDb check.
            val label = "gleicher Name/Alias im AniWorld-Index " +
                "(AniWorld ${TitleDiagnose.quoted(chosen.title)}, Haupttitel unterschiedlich)"
            return IndexPlan.Confirm(ranked, label, false)
        }
        val reason = exactReason(stEntry, chosen)
        return IndexPlan.Final(catalogOutcome(chosen, reason, awUrls))
    }

    /** The part before a subtitle mark matches an index title; confirm by IMDb. */
    private fun basePlan(stEntry: CatalogEntry, aw: CatalogIndex): IndexPlan {
        val base = baseCandidates(stEntry, aw) ?: return IndexPlan.None
        val (baseTitle, possible) = base
        val label = if (possible.size == 1) {
            "Haupttitel ${TitleDiagnose.quoted(baseTitle)} gleich wie AniWorld-Index " +
                TitleDiagnose.quoted(possible[0].title)
        } else {
            "Haupttitel ${TitleDiagnose.quoted(baseTitle)} gleich wie ${possible.size} " +
                "AniWorld-Index-Treffer"
        }
        return IndexPlan.Confirm(possible, label, false)
    }

    /** Last step for titles without an index hit: compare IMDb with the search hits. */
    private suspend fun compareSearchResults(
        stEntry: CatalogEntry,
        aniworld: List<Card>,
        aw: CatalogIndex,
        imdbBudget: AtomicInteger,
        metadataDeadline: Long,
        timeBudgetHit: AtomicBoolean,
        trace: ((String) -> Unit)?
    ): ImdbConfirmation {
        val stImdb = imdbFor(
            SourceId.SERIENSTREAM, stEntry.url, "Serienstream", stEntry.title,
            imdbBudget, metadataDeadline, timeBudgetHit, trace
        )
        note("Prüfung ${TitleDiagnose.quoted(stEntry.title)}: Serienstream-IMDb=${stImdb ?: "keine"}", trace)
        if (stImdb == null) {
            val why = budgetReason(timeBudgetHit, imdbBudget) ?: "keine Serienstream-IMDb"
            val candidates = aniworld.take(MAX_METADATA_CANDIDATES)
                .map { card -> entryForCard(card, aw) }
            return ImdbConfirmation(
                null,
                "kein Name/Alias- oder Haupttitel-Treffer im AniWorld-Index; $why",
                true,
                candidates
            )
        }
        var compared = 0
        var withoutImdb = 0
        val missing = ArrayList<CatalogEntry>()
        for (card in aniworld) {
            val awImdb = imdbFor(
                SourceId.ANIWORLD, card.url, "AniWorld", card.title,
                imdbBudget, metadataDeadline, timeBudgetHit, trace
            )
            if (awImdb == null) {
                withoutImdb += 1
                if (missing.size < MAX_METADATA_CANDIDATES) {
                    missing.add(entryForCard(card, aw))
                }
                continue
            }
            compared += 1
            if (awImdb == stImdb) {
                return ImdbConfirmation(
                    entryForCard(card, aw),
                    "gleiche IMDb-ID $stImdb wie AniWorld ${TitleDiagnose.quoted(card.title)}",
                    false
                )
            }
        }
        if (withoutImdb == 0) {
            return ImdbConfirmation(
                null,
                "keine Übereinstimmung (weder Name/Alias/Haupttitel im AniWorld-Index noch " +
                    "IMDb gegen ${aniworld.size} AniWorld-Suchergebnisse)",
                false
            )
        }
        val why = budgetReason(timeBudgetHit, imdbBudget) ?: "nicht alle AniWorld-Titel hatten IMDb"
        return ImdbConfirmation(
            null,
            "IMDb-Abgleich unvollständig (AniWorld mit IMDb=$compared, ohne IMDb=$withoutImdb; $why)",
            true,
            missing
        )
    }

    private fun exactCandidates(stEntry: CatalogEntry, aw: CatalogIndex): List<CatalogEntry> {
        val out = LinkedHashMap<String, CatalogEntry>()
        for (key in stEntry.keys) {
            for (entry in aw.byKey[key].orEmpty()) out.putIfAbsent(entry.url, entry)
        }
        return out.values.toList()
    }

    /** Prefers the same title and year when the index has several hits. */
    private fun rankExactCandidates(
        stEntry: CatalogEntry,
        candidates: List<CatalogEntry>
    ): List<CatalogEntry> {
        if (candidates.size <= 1) return candidates
        val stKey = titleKey(stEntry.title)
        val sameTitle = candidates.filter { titleKey(it.title) == stKey }
        val pool = if (sameTitle.isNotEmpty()) sameTitle else candidates
        if (pool.size <= 1) return pool
        val stYear = titleYear(stEntry.title) ?: return pool
        val sameYear = pool.filter { titleYear(it.title) == stYear }
        if (sameYear.size == 1) return sameYear
        val withoutYear = pool.filter { titleYear(it.title) == null }
        if (sameYear.isEmpty() && withoutYear.size == 1) return withoutYear
        return pool
    }

    private fun titleYear(title: String): String? =
        YEAR_SUFFIX.find(title.trim())?.groupValues?.get(1)

    private fun exactReason(stEntry: CatalogEntry, chosen: CatalogEntry): String =
        if (titleKey(chosen.title) == titleKey(stEntry.title)) {
            "gleicher Name wie AniWorld-Index ${TitleDiagnose.quoted(chosen.title)}"
        } else {
            "gleicher Name/Alias im AniWorld-Index (AniWorld ${TitleDiagnose.quoted(chosen.title)})"
        }

    /** Finds AniWorld index titles that equal the part before a subtitle mark. */
    private fun baseCandidates(
        stEntry: CatalogEntry,
        aw: CatalogIndex
    ): Pair<String, List<CatalogEntry>>? {
        val found = LinkedHashMap<String, CatalogEntry>()
        var label: String? = null
        for (text in listOf(stEntry.title) + stEntry.aliases) {
            for (separator in listOf(":", " - ")) {
                val index = text.indexOf(separator)
                if (index <= 0) continue
                val baseTitle = text.substring(0, index).trim()
                val baseKey = titleKey(baseTitle)
                if (baseKey.isEmpty()) continue
                val matches = aw.byKey[baseKey].orEmpty()
                if (matches.isEmpty()) continue
                if (label == null) label = baseTitle
                for (match in matches) found.putIfAbsent(match.url, match)
            }
        }
        val title = label ?: return null
        if (found.isEmpty()) return null
        return title to found.values.toList()
    }

    private suspend fun confirmWithImdb(
        stEntry: CatalogEntry,
        candidates: List<CatalogEntry>,
        label: String,
        imdbBudget: AtomicInteger,
        metadataDeadline: Long,
        timeBudgetHit: AtomicBoolean,
        trace: ((String) -> Unit)?
    ): ImdbConfirmation {
        val distinct = candidates.distinctBy { it.url }
        val limited = distinct.take(MAX_METADATA_CANDIDATES)
        val stImdb = imdbFor(
            SourceId.SERIENSTREAM, stEntry.url, "Serienstream", stEntry.title,
            imdbBudget, metadataDeadline, timeBudgetHit, trace
        )
        note(
            "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: $label, " +
                "Serienstream-IMDb=${stImdb ?: "keine"}",
            trace
        )
        var withImdb = 0
        var withoutImdb = 0
        val kitsuCandidates = ArrayList<CatalogEntry>()
        val details = ArrayList<String>()
        for (candidate in limited) {
            val awImdb = imdbFor(
                SourceId.ANIWORLD, candidate.url, "AniWorld", candidate.title,
                imdbBudget, metadataDeadline, timeBudgetHit, trace
            )
            if (awImdb == null) {
                withoutImdb += 1
                kitsuCandidates.add(candidate)
                details.add("${TitleDiagnose.quoted(candidate.title)} ohne IMDb")
                continue
            }
            withImdb += 1
            if (awImdb == stImdb) {
                return ImdbConfirmation(candidate, "$label und gleiche IMDb-ID $stImdb", false)
            }
            details.add("${TitleDiagnose.quoted(candidate.title)} IMDb=$awImdb")
        }
        val unexamined = distinct.size - limited.size
        if (stImdb == null) {
            val why = budgetReason(timeBudgetHit, imdbBudget) ?: "nicht alle AniWorld-Titel hatten IMDb"
            return ImdbConfirmation(
                null,
                "$label, aber keine Serienstream-IMDb (mit IMDb=$withImdb, " +
                    "ohne IMDb=$withoutImdb" +
                    (if (unexamined > 0) ", nicht geprüft=$unexamined" else "") +
                    "; $why)",
                true,
                kitsuCandidates
            )
        }
        if (withoutImdb == 0 && unexamined == 0) {
            return ImdbConfirmation(
                null,
                "$label, aber andere IMDb (Serienstream=$stImdb; ${details.joinToString("; ")})",
                false
            )
        }
        val why = budgetReason(timeBudgetHit, imdbBudget) ?: "nicht alle AniWorld-Titel hatten IMDb"
        return ImdbConfirmation(
            null,
            "$label, IMDb-Abgleich unvollständig (Serienstream=$stImdb, mit IMDb=$withImdb, " +
                "ohne IMDb=$withoutImdb" +
                (if (unexamined > 0) ", nicht geprüft=$unexamined" else "") +
                "; $why)",
            true,
            kitsuCandidates
        )
    }

    /**
     * Runs Kitsu only when the detail page of a doubtful SerienStream anime
     * title is opened. Returns the AniWorld URL when both titles resolve to the
     * same Kitsu entry, else null. Each title is checked at most once per
     * process.
     */
    suspend fun resolveDoubtfulOnOpen(
        url: String,
        trace: ((String) -> Unit)? = null
    ): String? {
        val key = pendingKey(url)
        resolvedDetails[key]?.let { return it.takeIf { target -> target.isNotEmpty() } }
        if (!pendingDetails.containsKey(key)) return null
        val log = trace ?: onTrace
        return detailMutex.withLock {
            resolvedDetails[key]?.let { return@withLock it.takeIf { target -> target.isNotEmpty() } }
            val current = pendingDetails[key] ?: return@withLock null
            val started = System.currentTimeMillis()
            val deadline = started + imdbTotalTimeoutMs
            val budget = AtomicInteger(MAX_IMDB_FETCH)
            val timeBudgetHit = AtomicBoolean(false)
            val stEntry = current.entry
            val candidates = current.candidates.distinctBy { it.url }
            note(
                "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: Kitsu beim Öffnen starten " +
                    "(${candidates.size} AniWorld-Titel, Zeitlimit=$imdbTotalTimeoutMs ms)",
                log
            )
            var target: String? = null
            var lastReason: String? = null
            var transientFailure = false
            for (candidate in candidates) {
                when (val check = checkWithKitsu(
                    stEntry, candidate, budget, deadline, timeBudgetHit, log
                )) {
                    is KitsuCheck.Same -> {
                        target = candidate.url
                        note(
                            "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: gleiche " +
                                "Kitsu-ID ${check.id} -> AniWorld " +
                                TitleDiagnose.quoted(candidate.title),
                            log
                        )
                    }
                    is KitsuCheck.Different -> lastReason = "andere Kitsu-ID (${check.reason})"
                    is KitsuCheck.Unclear -> {
                        if (check.transient) transientFailure = true
                        lastReason = if (check.transient) {
                            "Kitsu vorübergehend nicht verfügbar (${check.reason})"
                        } else {
                            "Kitsu unklar (${check.reason})"
                        }
                    }
                }
                if (target != null) break
            }
            if (target == null) {
                if (transientFailure) {
                    note(
                        "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: ${lastReason}; " +
                            "Serienstream bleibt und wird in diesem App-Lauf nicht erneut " +
                            "geprüft (Dauer=${System.currentTimeMillis() - started} ms)",
                        log
                    )
                } else {
                    note(
                        "Prüfung ${TitleDiagnose.quoted(stEntry.title)}: keine Dublette " +
                            "(${lastReason ?: "keine Zuordnung"}); Serienstream bleibt, " +
                            "Dauer=${System.currentTimeMillis() - started} ms",
                        log
                    )
                }
            }
            // One check per title and app run, also after a transient failure.
            resolvedDetails.putBounded(key, target.orEmpty(), MAX_RESOLVED_CACHE)
            pendingDetails.remove(key)
            target
        }
    }

    private fun rememberPending(entry: CatalogEntry, candidates: List<CatalogEntry>) {
        if (candidates.isEmpty()) return
        pendingDetails.compute(entry.url) { _, old ->
            PendingDetail(
                entry = old?.entry ?: entry,
                candidates = (old?.candidates.orEmpty() + candidates).distinctBy { it.url }
            )
        }
    }

    private fun pendingKey(url: String): String =
        if (url.contains("/serie/")) SerienstreamSource().titleUrl(url) else url

    /**
     * Uses Kitsu only when AniWorld has no IMDb ID. Both site titles must
     * resolve to the same Kitsu entry and match the page year (when known).
     * Movies are ignored because the compared SerienStream title is a series.
     * Several possible matches or a missing year with several entries keep
     * the title unchanged.
     */
    private suspend fun checkWithKitsu(
        stEntry: CatalogEntry,
        candidate: CatalogEntry,
        budget: AtomicInteger,
        deadline: Long,
        timeBudgetHit: AtomicBoolean,
        trace: ((String) -> Unit)?
    ): KitsuCheck {
        val now = System.currentTimeMillis()
        val remaining = deadline - now
        if (remaining <= 0L) {
            timeBudgetHit.set(true)
            return KitsuCheck.Unclear("Zeitbudget erreicht", transient = true)
        }
        if (budget.decrementAndGet() < 0) {
            return KitsuCheck.Unclear("Aufrufbudget erschöpft", transient = true)
        }
        val limit = minOf(IMDB_CALL_TIMEOUT_MS.coerceAtLeast(1L), remaining)
        val stDetails = detailsCache["${SourceId.SERIENSTREAM.name}|${stEntry.url}"]
        val awDetails = detailsCache["${SourceId.ANIWORLD.name}|${candidate.url}"]
        val stYear = detailYear(stDetails, stEntry.title)
        val awYear = detailYear(awDetails, candidate.title)
        note(
            "Kitsu prüfen Serienstream ${TitleDiagnose.quoted(stEntry.title)} und " +
                "AniWorld ${TitleDiagnose.quoted(candidate.title)}: Start " +
                "(Zeitlimit=$limit ms, Jahr Serienstream=${stYear ?: "ohne"}, " +
                "AniWorld=${awYear ?: "ohne"})",
            trace
        )
        return try {
            val pair = withTimeoutOrNull(limit) {
                coroutineScope {
                    val stAsync = async { KitsuClient.search(stEntry.title) }
                    val awAsync = async { KitsuClient.search(candidate.title) }
                    stAsync.await() to awAsync.await()
                }
            }
            if (pair == null) {
                note(
                    "Kitsu prüfen ${TitleDiagnose.quoted(stEntry.title)}: nach " +
                        "${System.currentTimeMillis() - now} ms abgebrochen (Zeitlimit=$limit ms)",
                    trace
                )
                KitsuCheck.Unclear("Zeitlimit", transient = true)
            } else {
                val stTitle = resolveKitsu(stEntry.title, stYear, pair.first)
                val awTitle = resolveKitsu(candidate.title, awYear, pair.second)
                val result = when {
                    stTitle != null && awTitle != null && stTitle.id == awTitle.id ->
                        KitsuCheck.Same(stTitle.id)
                    stTitle != null && awTitle != null -> KitsuCheck.Different(
                        "Kitsu-ID ${stTitle.id} (${stTitle.names.first()}) statt " +
                            "${awTitle.id} (${awTitle.names.first()})"
                    )
                    else -> KitsuCheck.Unclear(
                        "keine eindeutige Zuordnung (Serienstream=" +
                            "${stTitle?.id ?: "unklar"}, AniWorld=${awTitle?.id ?: "unklar"})"
                    )
                }
                note(
                    "Kitsu prüfen Serienstream ${TitleDiagnose.quoted(stEntry.title)} und " +
                        "AniWorld ${TitleDiagnose.quoted(candidate.title)}: " +
                        (when (result) {
                            is KitsuCheck.Same -> "gleiche Kitsu-ID ${result.id}"
                            is KitsuCheck.Different -> result.reason
                            is KitsuCheck.Unclear -> result.reason
                        }) + " in ${System.currentTimeMillis() - now} ms",
                    trace
                )
                result
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            note(
                "Kitsu prüfen ${TitleDiagnose.quoted(stEntry.title)}: Fehler nach " +
                    "${System.currentTimeMillis() - now} ms: ${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                trace
            )
            KitsuCheck.Unclear("Fehler", transient = true)
        }
    }

    private fun detailYear(details: Details?, title: String): Int? =
        details?.year?.let { year ->
            YEAR_NUMBER.find(year)?.value?.toIntOrNull()
        } ?: titleYear(title)?.toIntOrNull()

    private fun resolveKitsu(
        title: String,
        year: Int?,
        results: List<KitsuTitle>
    ): KitsuTitle? = KitsuClient.resolveTitle(title, year, results)

    private fun budgetReason(timeBudgetHit: AtomicBoolean, imdbBudget: AtomicInteger): String? =
        when {
            timeBudgetHit.get() -> "IMDb-Zeitbudget erreicht"
            imdbBudget.get() <= 0 -> "IMDb-Aufrufbudget erschöpft"
            else -> null
        }

    private fun catalogOutcome(
        awEntry: CatalogEntry,
        reason: String,
        awUrls: Set<String>
    ): MatchOutcome =
        if (awEntry.url in awUrls) {
            MatchOutcome.Duplicate("$reason; AniWorld-Titel ist schon in den Ergebnissen")
        } else {
            MatchOutcome.Replace(awEntry, reason)
        }

    private fun replacementAliases(
        awEntry: CatalogEntry,
        stEntry: CatalogEntry
    ): List<String> =
        (awEntry.aliases + stEntry.title + stEntry.aliases)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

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
        val savedImdb = withContext(Dispatchers.IO) { cachedImdb?.invoke(url) }
        savedImdb?.takeIf { MetadataMatcher.isValidImdb(it) }?.let { id ->
            imdbCache.putBounded(key, CachedImdb(id, now), MAX_IMDB_CACHE)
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
            detailsCache.putBounded(key, details, MAX_DETAILS_CACHE)
            withContext(Dispatchers.IO) { saveDetails?.invoke(details) }
            val id = details.imdbId?.takeIf { MetadataMatcher.isValidImdb(it) }
            imdbCache.putBounded(key, CachedImdb(id, System.currentTimeMillis()), MAX_IMDB_CACHE)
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
            imdbCache.putBounded(key, CachedImdb(null, System.currentTimeMillis()), MAX_IMDB_CACHE)
            null
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            note(
                "IMDb laden $label ${TitleDiagnose.quoted(title)}: Fehler nach " +
                    "${System.currentTimeMillis() - now} ms: ${t.javaClass.simpleName}: ${t.message.orEmpty()}",
                trace
            )
            imdbCache.putBounded(key, CachedImdb(null, System.currentTimeMillis()), MAX_IMDB_CACHE)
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
        imdbTotalTimeoutMs = IMDB_TOTAL_TIMEOUT_MS
        pendingDetails.clear()
        resolvedDetails.clear()
        imdbCache.clear()
        detailsCache.clear()
        posterCache.clear()
        KitsuClient.clearCache()
    }
}
