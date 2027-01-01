package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Kind
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.Trailers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Looks up trailer links on demand, after the trailer button was pressed and
 * the source itself has no direct trailer. Found links and videos stay cached
 * for a few hours. An empty result is cached for a short time only, so a
 * repeated click does not read the same page or service again at once. A real
 * error is not cached, so the next click tries again and can report the error.
 */
class ExternalTrailer(
    private val anilistTrailer: suspend (Int) -> String? =
        { id -> AniListClient().trailer(id) },
    private val now: () -> Long = System::currentTimeMillis,
    private val externalGraceMs: Long = EXTERNAL_GRACE_MS
) {
    private data class PageEntry(val link: String?, val at: Long)

    private data class EarlyExternal(val attempted: Boolean, val link: String?)

    private sealed interface PageResult {
        data class Video(val link: String) : PageResult
        object Empty : PageResult
        object Failed : PageResult
    }

    private val cache = object : LinkedHashMap<String, Pair<String, Long>>(16, 0.75f, true) {}
    private val misses = object : LinkedHashMap<String, Long>(16, 0.75f, true) {}
    private val pages = object : LinkedHashMap<String, PageEntry>(16, 0.75f, true) {}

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
        synchronized(misses) {
            val at = misses[key]
            if (at != null && started - at in 0 until MISS_TTL_MS) return null
        }
        var resolved = false
        var queried = false
        var current = ids
        var error: Throwable? = null
        suspend fun resolve(): ExternalIds? {
            if (!resolved) {
                resolved = true
                current = try {
                    resolveIds()
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    if (error == null) error = t
                    null
                }
            }
            return current
        }
        val link: String? = when (kind) {
            Kind.MOVIE -> {
                val tmdbId = details.tmdbId ?: ids?.tmdb ?: resolve()?.tmdb
                if (tmdbId != null && tmdb != null) {
                    queried = true
                    tmdb.trailer(tmdbId, Kind.MOVIE)
                } else {
                    null
                }
            }
            Kind.SERIES -> {
                val tmdbId = ids?.tmdb ?: resolve()?.tmdb
                if (tmdbId != null && tmdb != null) {
                    queried = true
                    tmdb.trailer(tmdbId, Kind.SERIES)
                } else {
                    null
                }
            }
            Kind.ANIME -> {
                val malId = ids?.mal ?: resolve()?.mal
                var found: String? = null
                if (malId != null) {
                    queried = true
                    found = try {
                        anilistTrailer(malId)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        if (error == null) error = t
                        null
                    }
                }
                if (found == null) {
                    val tmdbId = current?.tmdb ?: resolve()?.tmdb
                    if (tmdbId != null && tmdb != null) {
                        queried = true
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
            synchronized(misses) { misses.remove(key) }
        } else if (queried && error == null) {
            synchronized(misses) {
                misses[key] = now()
                while (misses.size > MAX_ENTRIES) {
                    val it = misses.entries.iterator()
                    if (!it.hasNext()) break
                    it.next()
                    it.remove()
                }
            }
        }
        val failure = error
        if (link == null && failure != null) throw failure
        return link
    }

    /**
     * Reads the video of a source trailer page. Found videos and empty pages
     * are cached briefly. A failed fetch is returned as [PageResult.Failed]
     * and is not cached, so the next click tries the page again.
     */
    private suspend fun pageVideo(
        pageUrl: String,
        extract: suspend (String) -> String?
    ): PageResult {
        val started = now()
        synchronized(pages) {
            val hit = pages[pageUrl]
            if (hit != null) {
                val ttl = if (hit.link != null) PAGE_TTL_MS else PAGE_MISS_TTL_MS
                if (started - hit.at in 0 until ttl) {
                    return hit.link?.let { PageResult.Video(it) } ?: PageResult.Empty
                }
            }
        }
        val found = try {
            extract(pageUrl)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            synchronized(pages) { pages.remove(pageUrl) }
            return PageResult.Failed
        }
        synchronized(pages) {
            pages[pageUrl] = PageEntry(found, now())
            while (pages.size > PAGE_MAX_ENTRIES) {
                val it = pages.entries.iterator()
                if (!it.hasNext()) break
                it.next()
                it.remove()
            }
        }
        return found?.let { PageResult.Video(it) } ?: PageResult.Empty
    }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
        synchronized(misses) { misses.clear() }
        synchronized(pages) { pages.clear() }
    }

    companion object {
        const val TTL_MS = 6L * 60 * 60 * 1000
        const val MAX_ENTRIES = 64
        const val MISS_TTL_MS = 15L * 60 * 1000
        const val PAGE_TTL_MS = 6L * 60 * 60 * 1000
        const val PAGE_MISS_TTL_MS = 10L * 60 * 1000
        const val PAGE_MAX_ENTRIES = 64
        const val EXTERNAL_GRACE_MS = 1500L

        /**
         * True when an external trailer may be used. A page link from the source
         * is not a delivered trailer; its embedded video is tried first.
         */
        fun shouldFetchExternal(localUrl: String?, externalEnabled: Boolean, offline: Boolean): Boolean =
            !offline && externalEnabled &&
                (localUrl.isNullOrBlank() || !Trailers.isVideo(localUrl))
    }

    /**
     * Picks the link for one trailer click. A source video is used directly.
     * A source page is read first and its embedded video is used. Only when
     * the source delivers no direct trailer is an external trailer used. The
     * page link stays the fallback when no video is found.
     *
     * When reading the page takes longer than [externalGraceMs], the external
     * lookup starts in parallel so the click does not wait for both in turn.
     * Its result counts only when the page yields no video. A fast page or a
     * fast empty page makes no parallel external request.
     *
     * [extractLocal] throws a non-cancellation exception when the page fetch
     * fails. Such a failure is not cached. It also does not fall back to the
     * page link; the caller can report the error. An empty page still falls
     * back to the page link.
     */
    suspend fun pickTrailer(
        local: String?,
        externalEnabled: Boolean,
        offline: Boolean,
        extractLocal: suspend (String) -> String?,
        loadExternal: suspend () -> String?
    ): String? {
        val source = local?.takeIf { it.isNotBlank() }
        if (source != null && Trailers.isVideo(source)) return source
        if (offline) return source
        return coroutineScope {
            val page = if (source != null) async { pageVideo(source, extractLocal) } else null
            val early = if (shouldFetchExternal(source, externalEnabled, offline)) async {
                // Wait a short time. A page that answers fast skips the
                // external lookup here; it is then used only when needed.
                val answered = page != null &&
                    withTimeoutOrNull(externalGraceMs) { page.join() } != null
                if (answered) {
                    EarlyExternal(attempted = false, link = null)
                } else {
                    EarlyExternal(attempted = true, link = loadExternal())
                }
            } else {
                null
            }
            val pageResult = page?.await()
            if (pageResult is PageResult.Video) {
                early?.cancel()
                return@coroutineScope pageResult.link
            }
            val result = early?.await()
            val externalLink = when {
                result == null -> null
                result.attempted -> result.link
                else -> loadExternal()
            }
            externalLink ?: if (pageResult is PageResult.Failed) null else source
        }
    }
}
