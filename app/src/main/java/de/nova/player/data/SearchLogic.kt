package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.source.Sources
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Search across all three catalogs at once. */
object SearchLogic {

    /** Searches movies, series and anime together and joins the results in that order. */
    suspend fun all(query: String): List<Card> = coroutineScope {
        val jobs = Kind.entries.map { kind ->
            async { runCatching { Sources.of(kind).search(query) } }
        }
        val done = jobs.awaitAll()
        if (done.all { it.isFailure }) {
            throw done.first().exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
        }
        merge(done.mapNotNull { it.getOrNull() })
    }

    /** Joins the lists and keeps every title only once, in the given order. */
    fun merge(lists: List<List<Card>>): List<Card> {
        val seen = HashSet<String>()
        val out = ArrayList<Card>()
        for (list in lists) {
            for (card in list) {
                if (card.url.isNotBlank() && seen.add(card.url)) out.add(card)
            }
        }
        return out
    }
}
