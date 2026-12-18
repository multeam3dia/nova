package de.nova.player.source

import de.nova.player.core.Card
import de.nova.player.data.ProgressEntry
import de.nova.player.data.TitleText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Hides series that also exist in the anime catalog. The anime title set is
 * loaded once and kept for a while, so the series views only pay one extra
 * catalog request on the first load.
 */
internal object SeriesAnimeFilter {
    private const val TTL_MS = 30 * 60 * 1000L
    private const val FAIL_TTL_MS = 60 * 1000L
    // Short aliases like "lupin" also match live-action series, so only
    // longer aliases are used for the duplicate check.
    private const val MIN_ALIAS_KEY_LENGTH = 6

    private val mutex = Mutex()
    @Volatile private var keys: Set<String>? = null
    @Volatile private var loadedAt = 0L
    @Volatile private var failedAt = 0L

    fun titleKey(title: String): String =
        TitleText.key(TitleText.cleanTitle(title))

    suspend fun animeTitleKeys(): Set<String> {
        val now = System.currentTimeMillis()
        val current = keys
        if (current != null) {
            if (now - loadedAt <= TTL_MS) return current
            // A failed refresh keeps the old set for a minute instead of
            // retrying on every series view.
            if (now - failedAt <= FAIL_TTL_MS) return current
        } else if (now - failedAt <= FAIL_TTL_MS) {
            return emptySet()
        }
        return mutex.withLock {
            val again = keys
            val time = System.currentTimeMillis()
            if (again != null) {
                if (time - loadedAt <= TTL_MS) return@withLock again
                if (time - failedAt <= FAIL_TTL_MS) return@withLock again
            } else if (time - failedAt <= FAIL_TTL_MS) {
                return@withLock emptySet()
            }
            try {
                val catalog = AniworldSource().catalogTitles()
                val loaded = withContext(Dispatchers.Default) {
                    val out = HashSet<String>()
                    for (title in catalog.titles) {
                        val key = titleKey(title)
                        if (key.isNotEmpty()) out.add(key)
                    }
                    for (alias in catalog.aliases) {
                        val key = titleKey(alias)
                        if (key.length >= MIN_ALIAS_KEY_LENGTH) out.add(key)
                    }
                    out
                }
                if (loaded.isEmpty()) {
                    // An empty list is a broken page, not a valid empty catalog.
                    failedAt = time
                    again ?: emptySet()
                } else {
                    keys = loaded
                    loadedAt = time
                    loaded
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                failedAt = time
                again ?: emptySet()
            }
        }
    }

    fun filter(cards: List<Card>, animeKeys: Set<String>): List<Card> {
        if (cards.isEmpty() || animeKeys.isEmpty()) return cards
        return cards.filterNot { card ->
            val key = titleKey(card.title)
            key.isNotEmpty() && key in animeKeys
        }
    }

    fun filterProgress(
        entries: List<ProgressEntry>,
        animeKeys: Set<String>
    ): List<ProgressEntry> {
        if (entries.isEmpty() || animeKeys.isEmpty()) return entries
        return entries.filterNot { entry ->
            val key = titleKey(entry.showTitle.ifBlank { entry.title })
            key.isNotEmpty() && key in animeKeys
        }
    }

    /** Test seam: drops the cached title set. */
    fun clear() {
        keys = null
        loadedAt = 0L
        failedAt = 0L
    }
}
