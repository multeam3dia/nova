package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.data.ProgressEntry
import de.nova.player.data.TitleText
import de.nova.player.metadata.MetadataMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hides series from SerienStream when the same work exists on AniWorld.
 *
 * Titles and search aliases are matched offline. When a match is ambiguous
 * (a removed year suffix, an alias or a different main title), the IMDb IDs
 * of both detail pages are compared: the same ID hides the series, a
 * different ID keeps it. Already cached IDs avoid extra requests.
 */
internal object SeriesAnimeFilter {
    private const val TTL_MS = 30 * 60 * 1000L
    private const val FAIL_TTL_MS = 60 * 1000L
    private const val IMDB_TTL_MS = 30 * 60 * 1000L
    private const val IMDB_MISS_TTL_MS = 60 * 1000L
    private const val MIN_ALIAS_KEY_LENGTH = 6
    private const val MAX_VERIFY_PARALLEL = 4
    private const val MAX_VERIFY_DEFAULT = 8

    private data class AnimeIndex(
        val urlsByKey: Map<String, List<String>>,
        val mainKeyByUrl: Map<String, String>
    )

    private data class CachedImdb(val imdb: String?, val at: Long)

    private val mutex = Mutex()
    @Volatile private var index: AnimeIndex? = null
    @Volatile private var loadedAt = 0L
    @Volatile private var failedAt = 0L
    private val imdbCache = ConcurrentHashMap<String, CachedImdb>()

    /**
     * Optional app lookups for already cached details. They never make a
     * request and help with titles whose names differ completely.
     */
    @Volatile var cachedImdb: ((Kind, String) -> String?)? = null
    @Volatile var knownAnimeImdb: (() -> Set<String>)? = null
    @Volatile var saveDetails: ((Details) -> Unit)? = null

    fun titleKey(title: String): String =
        TitleText.key(TitleText.cleanTitle(title))

    /** Loads the anime index; call parallel to the series page. */
    suspend fun prepare() {
        animeIndex()
    }

    private suspend fun animeIndex(): AnimeIndex {
        val now = System.currentTimeMillis()
        index?.let { current ->
            if (now - loadedAt <= TTL_MS) return current
            if (now - failedAt <= FAIL_TTL_MS) return current
        }
        if (index == null && now - failedAt <= FAIL_TTL_MS) {
            return AnimeIndex(emptyMap(), emptyMap())
        }
        return mutex.withLock {
            val time = System.currentTimeMillis()
            val current = index
            if (current != null) {
                if (time - loadedAt <= TTL_MS) return@withLock current
                if (time - failedAt <= FAIL_TTL_MS) return@withLock current
            } else if (time - failedAt <= FAIL_TTL_MS) {
                return@withLock AnimeIndex(emptyMap(), emptyMap())
            }
            try {
                val catalog = AniworldSource().catalogTitles()
                val built = withContext(Dispatchers.Default) { buildIndex(catalog) }
                if (built.urlsByKey.isEmpty()) {
                    failedAt = time
                    current ?: AnimeIndex(emptyMap(), emptyMap())
                } else {
                    index = built
                    loadedAt = time
                    failedAt = 0L
                    built
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                failedAt = time
                current ?: AnimeIndex(emptyMap(), emptyMap())
            }
        }
    }

    private fun buildIndex(catalog: AnimeCatalogTitles): AnimeIndex {
        val urlsByKey = HashMap<String, MutableList<String>>()
        val mainKeyByUrl = HashMap<String, String>()
        for (entry in catalog.entries) {
            val mainKey = titleKey(entry.title)
            if (mainKey.isNotEmpty()) {
                mainKeyByUrl[entry.url] = mainKey
                val list = urlsByKey.getOrPut(mainKey) { ArrayList() }
                if (entry.url !in list) list.add(entry.url)
            }
            for (alias in entry.aliases) {
                val aliasKey = titleKey(alias)
                if (aliasKey.length >= MIN_ALIAS_KEY_LENGTH) {
                    val list = urlsByKey.getOrPut(aliasKey) { ArrayList() }
                    if (entry.url !in list) list.add(entry.url)
                }
            }
        }
        return AnimeIndex(urlsByKey, mainKeyByUrl)
    }

    private fun cachedImdbId(kind: Kind, url: String): String? {
        val id = cachedImdb?.invoke(kind, url) ?: return null
        return id.takeIf { MetadataMatcher.isValidImdb(it) }
    }

    private suspend fun imdbFor(kind: Kind, url: String): String? {
        val key = kind.name + "|" + url
        val now = System.currentTimeMillis()
        imdbCache[key]?.let { cached ->
            val ttl = if (cached.imdb == null) IMDB_MISS_TTL_MS else IMDB_TTL_MS
            if (now - cached.at <= ttl) return cached.imdb
        }
        cachedImdbId(kind, url)?.let { id ->
            imdbCache[key] = CachedImdb(id, now)
            return id
        }
        return try {
            val details = Sources.of(kind).details(url)
            saveDetails?.invoke(details)
            val id = details.imdbId?.takeIf { MetadataMatcher.isValidImdb(it) }
            imdbCache[key] = CachedImdb(id, System.currentTimeMillis())
            id
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // A short miss cache avoids hammering a failing page on every view.
            imdbCache[key] = CachedImdb(null, System.currentTimeMillis())
            null
        }
    }

    private suspend fun shouldHide(
        title: String,
        url: String,
        urls: List<String>,
        index: AnimeIndex,
        knownAnime: Set<String>,
        verifyImdb: Boolean,
        budget: AtomicInteger
    ): Boolean {
        val rawKey = TitleText.key(title)
        val cleanKey = titleKey(title)
        val exact = rawKey == cleanKey && urls.any { index.mainKeyByUrl[it] == cleanKey }
        val seriesKnown = cachedImdbId(Kind.SERIES, url)
        if (seriesKnown != null) {
            if (seriesKnown in knownAnime) return true
            val animeKnown = urls.mapNotNull { cachedImdbId(Kind.ANIME, it) }
            if (animeKnown.any { it == seriesKnown }) return true
            if (animeKnown.isNotEmpty() && animeKnown.none { it == seriesKnown }) return false
            if (exact) return true
        }
        if (exact || !verifyImdb) return true
        if (budget.decrementAndGet() < 0) return true
        val seriesImdb = imdbFor(Kind.SERIES, url) ?: return true
        val animeImdb = urls.map { imdbFor(Kind.ANIME, it) }.filterNotNull()
        if (animeImdb.isEmpty()) return true
        return animeImdb.any { it == seriesImdb }
    }

    /**
     * Keeps series cards that have no matching anime work. Exact title
     * matches hide without a request; ambiguous matches compare IMDb IDs.
     * [maxVerify] limits detail requests per list.
     */
    suspend fun filterCards(
        cards: List<Card>,
        verifyImdb: Boolean = true,
        maxVerify: Int = MAX_VERIFY_DEFAULT
    ): List<Card> {
        if (cards.isEmpty()) return cards
        val index = animeIndex()
        if (index.urlsByKey.isEmpty()) return cards
        val knownAnime = withContext(Dispatchers.Default) {
            knownAnimeImdb?.invoke().orEmpty()
        }
        val hidden = BooleanArray(cards.size)
        val matches = ArrayList<Pair<Int, List<String>>>()
        for (i in cards.indices) {
            val card = cards[i]
            val key = titleKey(card.title)
            val urls = if (key.isNotEmpty()) index.urlsByKey[key].orEmpty() else emptyList()
            if (urls.isNotEmpty()) {
                matches.add(i to urls)
            } else if (knownAnime.isNotEmpty()) {
                val seriesImdb = cachedImdbId(Kind.SERIES, card.url)
                if (seriesImdb != null && seriesImdb in knownAnime) hidden[i] = true
            }
        }
        val budget = AtomicInteger(maxVerify)
        for (chunk in matches.chunked(MAX_VERIFY_PARALLEL)) {
            coroutineScope {
                chunk.map { (i, urls) ->
                    async {
                        hidden[i] = withContext(Dispatchers.IO) {
                            shouldHide(
                                title = cards[i].title,
                                url = cards[i].url,
                                urls = urls,
                                index = index,
                                knownAnime = knownAnime,
                                verifyImdb = verifyImdb,
                                budget = budget
                            )
                        }
                    }
                }.awaitAll()
            }
        }
        return cards.filterIndexed { i, _ -> !hidden[i] }
    }

    /** Same filter for the Continue row. */
    suspend fun filterProgress(
        entries: List<ProgressEntry>,
        verifyImdb: Boolean = true,
        maxVerify: Int = MAX_VERIFY_DEFAULT
    ): List<ProgressEntry> {
        if (entries.isEmpty()) return entries
        val index = animeIndex()
        if (index.urlsByKey.isEmpty()) return entries
        val knownAnime = withContext(Dispatchers.Default) {
            knownAnimeImdb?.invoke().orEmpty()
        }
        val hidden = BooleanArray(entries.size)
        val matches = ArrayList<Pair<Int, List<String>>>()
        for (i in entries.indices) {
            val entry = entries[i]
            val title = entry.showTitle.ifBlank { entry.title }
            val key = titleKey(title)
            val urls = if (key.isNotEmpty()) index.urlsByKey[key].orEmpty() else emptyList()
            if (urls.isNotEmpty()) {
                matches.add(i to urls)
            } else if (knownAnime.isNotEmpty()) {
                val seriesImdb = cachedImdbId(Kind.SERIES, progressTitleUrl(entry.url))
                if (seriesImdb != null && seriesImdb in knownAnime) hidden[i] = true
            }
        }
        val budget = AtomicInteger(maxVerify)
        for (chunk in matches.chunked(MAX_VERIFY_PARALLEL)) {
            coroutineScope {
                chunk.map { (i, urls) ->
                    async {
                        val entry = entries[i]
                        hidden[i] = withContext(Dispatchers.IO) {
                            shouldHide(
                                title = entry.showTitle.ifBlank { entry.title },
                                url = progressTitleUrl(entry.url),
                                urls = urls,
                                index = index,
                                knownAnime = knownAnime,
                                verifyImdb = verifyImdb,
                                budget = budget
                            )
                        }
                    }
                }.awaitAll()
            }
        }
        return entries.filterIndexed { i, _ -> !hidden[i] }
    }

    /** Progress URLs point to an episode; the IMDb ID lives on the series page. */
    private fun progressTitleUrl(url: String): String =
        if (url.contains("/serie/")) Sources.of(Kind.SERIES).titleUrl(url) else url

    /** Test seam: drops the cached title set and IMDb results. */
    fun clear() {
        index = null
        loadedAt = 0L
        failedAt = 0L
        imdbCache.clear()
    }
}
