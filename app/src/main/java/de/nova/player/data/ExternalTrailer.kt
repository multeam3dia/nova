package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TmdbClient
import kotlinx.coroutines.CancellationException

/**
 * Looks up an external trailer link on demand, after the trailer button was
 * pressed and the source itself has no trailer. Results stay cached for a few hours.
 */
class ExternalTrailer(
    private val anilistTrailer: suspend (Int) -> String? =
        { id -> AniListClient().trailer(id) },
    private val now: () -> Long = System::currentTimeMillis
) {
    private val cache = object : LinkedHashMap<String, Pair<String, Long>>(16, 0.75f, true) {}

    suspend fun load(
        kind: Kind,
        details: Details,
        ids: ExternalIds?,
        resolveIds: suspend () -> ExternalIds?,
        tmdb: TmdbClient?
    ): String? {
        val key = details.url
        val started = now()
        synchronized(cache) {
            val hit = cache[key]
            if (hit != null && started - hit.second in 0 until TTL_MS) return hit.first
        }
        var resolved = false
        var current = ids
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
        val link: String? = when (kind) {
            Kind.MOVIE -> {
                val tmdbId = details.tmdbId ?: ids?.tmdb ?: resolve()?.tmdb
                if (tmdbId != null && tmdb != null) tmdb.trailer(tmdbId, Kind.MOVIE) else null
            }
            Kind.SERIES -> {
                val tmdbId = ids?.tmdb ?: resolve()?.tmdb
                if (tmdbId != null && tmdb != null) tmdb.trailer(tmdbId, Kind.SERIES) else null
            }
            Kind.ANIME -> {
                val malId = ids?.mal ?: resolve()?.mal
                var found: String? = null
                if (malId != null) {
                    found = try {
                        anilistTrailer(malId)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (found == null) {
                    val tmdbId = current?.tmdb ?: resolve()?.tmdb
                    if (tmdbId != null && tmdb != null) {
                        found = tmdb.trailer(tmdbId, if (details.single) Kind.MOVIE else Kind.SERIES)
                    }
                }
                found
            }
        }
        if (link != null) {
            synchronized(cache) {
                cache[key] = link to now()
                while (cache.size > MAX_ENTRIES) {
                    val it = cache.entries.iterator()
                    if (!it.hasNext()) break
                    it.next()
                    it.remove()
                }
            }
        }
        return link
    }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }

    companion object {
        const val TTL_MS = 6L * 60 * 60 * 1000
        const val MAX_ENTRIES = 64

        fun shouldFetchExternal(localUrl: String?, externalEnabled: Boolean, offline: Boolean): Boolean =
            !offline && externalEnabled && localUrl.isNullOrBlank()
    }
}
