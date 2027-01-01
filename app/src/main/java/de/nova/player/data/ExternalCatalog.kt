package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalTitle
import de.nova.player.metadata.MetadataMatcher
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.min

/**
 * Checks external title suggestions against the app's own catalogs.
 * Only titles that can be played from one of the sources are kept.
 */
object ExternalCatalog {
    const val LIMIT = 10
    const val MAX_CHECKS = 16
    const val WORKERS = 4
    const val SEARCH_TIMEOUT_MS = 6_000L
    const val TOTAL_TIMEOUT_MS = 12_000L

    fun sources(kind: Kind, extraMovieSource: Boolean): List<SourceId> = when (kind) {
        Kind.MOVIE ->
            if (extraMovieSource) listOf(SourceId.FILMO, SourceId.HD_FILME)
            else listOf(SourceId.FILMO)
        Kind.SERIES -> listOf(SourceId.SERIENSTREAM)
        Kind.ANIME -> listOf(SourceId.ANIWORLD)
    }

    /** The card of [cards] that matches [candidate] best, or null when none fits. */
    fun best(cards: List<Card>, candidate: ExternalTitle): Card? {
        fun keys(text: String): String = TitleText.key(TitleText.cleanTitle(text))
        val candKeys = (listOf(candidate.title) + candidate.alternativeTitles)
            .map(::keys).filter { it.length >= 2 }.distinct()
        if (candKeys.isEmpty()) return null
        var bestCard: Card? = null
        var bestRank = Int.MAX_VALUE
        for (card in cards) {
            val cardKeys = (listOf(card.title) + card.aliases)
                .map(::keys).filter { it.isNotEmpty() }.distinct()
            if (cardKeys.isEmpty()) continue
            var rank = Int.MAX_VALUE
            for (cardKey in cardKeys) {
                for (candKey in candKeys) {
                    val r = when {
                        cardKey == candKey -> 0
                        cardKey.length >= 4 && candKey.startsWith(cardKey) -> 1
                        candKey.length >= 4 && cardKey.startsWith(candKey) -> 1
                        cardKey.length >= 6 && candKey.contains(cardKey) -> 2
                        candKey.length >= 6 && cardKey.contains(candKey) -> 2
                        else -> Int.MAX_VALUE
                    }
                    if (r < rank) rank = r
                }
            }
            if (rank == Int.MAX_VALUE) continue
            val cardYear = MetadataMatcher.parseYear(card.note)
            if (candidate.year != null && cardYear != null &&
                abs(candidate.year - cardYear) > 1
            ) continue
            if (rank < bestRank) {
                bestRank = rank
                bestCard = card
            }
        }
        return bestCard
    }

    /** Searches one source, without the extra people lookup of the second film source. */
    suspend fun searchSource(id: SourceId, query: String): List<Card> {
        val source = Sources.byId(id)
        return when (source) {
            is HdFilmeSource -> source.searchWithPeople(query) { emptyList() }.cards
            else -> source.search(query)
        }
    }

    /**
     * Checks the candidates in waves of [WORKERS], at most [maxChecks] titles
     * and within [totalTimeoutMs]. Every title search has its own timeout.
     */
    suspend fun verify(
        kind: Kind,
        candidates: List<ExternalTitle>,
        extraMovieSource: Boolean,
        limit: Int = LIMIT,
        maxChecks: Int = MAX_CHECKS,
        searchTimeoutMs: Long = SEARCH_TIMEOUT_MS,
        totalTimeoutMs: Long = TOTAL_TIMEOUT_MS,
        now: () -> Long = System::currentTimeMillis,
        search: suspend (SourceId, String) -> List<Card> = { id, query -> searchSource(id, query) },
        trace: (String) -> Unit = {},
        onFailure: () -> Unit = {}
    ): List<Card> = coroutineScope {
        if (limit <= 0) return@coroutineScope emptyList()
        val queue = ArrayList<ExternalTitle>()
        val seenKeys = HashSet<String>()
        for (candidate in candidates) {
            if (queue.size >= maxChecks.coerceAtLeast(0)) break
            val title = candidate.title.trim()
            if (title.isEmpty()) continue
            val key = TitleText.key(TitleText.cleanTitle(title))
            if (!seenKeys.add(key)) continue
            queue.add(candidate.copy(title = title))
        }
        val sourceIds = sources(kind, extraMovieSource)
        val deadline = now() + totalTimeoutMs.coerceAtLeast(0)
        val out = ArrayList<Card>()
        val seenUrls = HashSet<String>()
        var checked = 0
        var index = 0
        while (index < queue.size && out.size < limit && now() < deadline) {
            val end = min(index + WORKERS, queue.size)
            val wave = queue.subList(index, end)
            index = end
            val results = wave.map { candidate ->
                async {
                    var match: Card? = null
                    for (id in sourceIds) {
                        val remaining = deadline - now()
                        if (remaining <= 0) {
                            onFailure()
                            break
                        }
                        val cards = try {
                            withTimeoutOrNull(min(searchTimeoutMs.coerceAtLeast(1), remaining)) {
                                search(id, candidate.title)
                            }
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            trace("Bestand: Suche fehlgeschlagen Quelle=${id.name}: ${t.javaClass.simpleName}")
                            null
                        }
                        if (cards != null) {
                            val found = best(cards, candidate)
                            if (found != null) {
                                match = found
                                break
                            }
                        } else {
                            onFailure()
                        }
                    }
                    match
                }
            }.awaitAll()
            checked += wave.size
            for (card in results) {
                if (card == null) continue
                if (out.size >= limit) break
                val url = card.url.trim().trimEnd('/')
                if (!seenUrls.add(url)) continue
                out.add(card)
            }
        }
        if (out.isEmpty() && index < queue.size) onFailure()
        trace("Bestand: Art=${kind.name}, Geprüft=$checked, Treffer=${out.size}")
        out
    }
}
