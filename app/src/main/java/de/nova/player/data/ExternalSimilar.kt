package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.ExternalTitle
import de.nova.player.metadata.ImdbGraphqlClient
import de.nova.player.metadata.MetadataMatcher
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException

/**
 * Loads similar titles from an optional external provider, checks them against
 * the own catalogs and caches the confirmed row for a short time.
 */
class ExternalSimilar(
    private val imdbMoreLikeThis: suspend (String, Int) -> List<ExternalTitle> =
        { id, limit -> ImdbGraphqlClient().moreLikeThis(id, limit) },
    private val anilistRecommendations: suspend (Int, Int) -> List<ExternalTitle> =
        { id, limit -> AniListClient().recommendations(id, limit) },
    private val search: suspend (SourceId, String) -> List<Card> =
        { id, query -> ExternalCatalog.searchSource(id, query) },
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class Cached(val cards: List<Card>, val at: Long)

    private val cache = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {}
    private val misses = object : LinkedHashMap<String, Long>(16, 0.75f, true) {}

    suspend fun load(
        kind: Kind,
        details: Details,
        ids: ExternalIds?,
        resolveIds: suspend () -> ExternalIds?,
        tmdb: TmdbClient?,
        extraMovieSource: Boolean,
        limit: Int = ExternalCatalog.LIMIT,
        trace: (String) -> Unit = {}
    ): List<Card> {
        if (limit <= 0) return emptyList()
        val key = "${kind.name}|${details.url}|$extraMovieSource|$limit"
        val started = now()
        synchronized(cache) {
            val hit = cache[key]
            if (hit != null && started - hit.at in 0 until TTL_MS) return hit.cards
        }
        val missKey = "$key|${ids?.imdb.orEmpty()}|${ids?.tmdb ?: ""}|${ids?.mal ?: ""}"
        synchronized(misses) {
            val at = misses[missKey]
            if (at != null && started - at in 0 until MISS_TTL_MS) return emptyList()
        }
        var resolved = false
        var current = ids
        var queried = false
        var failed = false
        suspend fun resolve(): ExternalIds? {
            if (!resolved) {
                resolved = true
                current = try {
                    resolveIds()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    null
                }
            }
            return current
        }
        suspend fun fetch(label: String, block: suspend () -> List<ExternalTitle>): List<ExternalTitle> =
            try {
                block()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                failed = true
                trace("Empfehlungen: Anbieter $label fehlgeschlagen: ${t.javaClass.simpleName}")
                emptyList()
            }

        val candidates = when (kind) {
            Kind.MOVIE -> {
                val tmdbId = details.tmdbId ?: ids?.tmdb ?: resolve()?.tmdb
                if (tmdbId == null || tmdb == null) emptyList()
                else {
                    queried = true
                    fetch("TMDB") { tmdb.recommendations(tmdbId, Kind.MOVIE, PROVIDER_LIMIT) }
                }
            }
            Kind.SERIES -> {
                var imdbId = details.imdbId?.takeIf { MetadataMatcher.isValidImdb(it) }
                    ?: ids?.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
                if (imdbId == null) {
                    imdbId = resolve()?.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
                }
                val fromImdb = if (imdbId != null) {
                    queried = true
                    fetch("IMDb") { imdbMoreLikeThis(imdbId, PROVIDER_LIMIT) }
                } else emptyList()
                if (fromImdb.isNotEmpty()) {
                    fromImdb
                } else {
                    val tmdbId = current?.tmdb ?: resolve()?.tmdb
                    if (tmdbId == null || tmdb == null) emptyList()
                    else {
                        queried = true
                        fetch("TMDB") { tmdb.recommendations(tmdbId, Kind.SERIES, PROVIDER_LIMIT) }
                    }
                }
            }
            Kind.ANIME -> {
                val malId = ids?.mal ?: resolve()?.mal
                if (malId == null) emptyList()
                else {
                    queried = true
                    fetch("AniList") { anilistRecommendations(malId, PROVIDER_LIMIT) }
                }
            }
        }

        val ownKey = TitleText.key(TitleText.cleanTitle(details.title))
        val unique = ArrayList<ExternalTitle>()
        val seen = HashSet<String>()
        for (candidate in candidates) {
            if (unique.size >= PROVIDER_LIMIT) break
            val title = candidate.title.trim()
            if (title.isEmpty()) continue
            val titleKey = TitleText.key(TitleText.cleanTitle(title))
            if (titleKey.isEmpty() || titleKey == ownKey) continue
            if (!seen.add(titleKey)) continue
            unique.add(candidate.copy(title = title))
        }

        var verifyFailed = false
        val cards = ExternalCatalog.verify(
            kind = kind,
            candidates = unique,
            extraMovieSource = extraMovieSource,
            limit = limit,
            search = search,
            trace = trace,
            onFailure = { verifyFailed = true }
        )
        if (cards.isNotEmpty()) {
            synchronized(cache) {
                cache[key] = Cached(cards, now())
                while (cache.size > MAX_ENTRIES) {
                    val it = cache.entries.iterator()
                    if (!it.hasNext()) break
                    it.next()
                    it.remove()
                }
            }
            synchronized(misses) { misses.remove(missKey) }
        } else if (queried && !failed && !verifyFailed) {
            synchronized(misses) {
                misses[missKey] = now()
                while (misses.size > MAX_ENTRIES) {
                    val it = misses.entries.iterator()
                    if (!it.hasNext()) break
                    it.next()
                    it.remove()
                }
            }
        }
        trace(
            "Empfehlungen: Art=${kind.name}, Kandidaten=${unique.size}, " +
                "Treffer=${cards.size}, Dauer=${now() - started} ms"
        )
        return cards
    }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
        synchronized(misses) { misses.clear() }
    }

    companion object {
        const val TTL_MS = 30L * 60 * 1000
        const val MISS_TTL_MS = 15L * 60 * 1000
        const val MAX_ENTRIES = 64
        const val PROVIDER_LIMIT = 20
    }
}
