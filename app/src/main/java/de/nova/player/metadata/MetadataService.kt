package de.nova.player.metadata

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.TitleDiagnose
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** Total episode count only when every numbered season has a cached non-empty episode list. */
fun completeEpisodeCount(details: Details?, episodesOf: (String) -> List<Episode>?): Int? {
    val seasons = details?.seasons?.filter { it.number != null }.orEmpty()
    if (seasons.isEmpty()) return null
    var total = 0
    for (season in seasons) {
        val episodes = episodesOf(season.url)
        if (episodes.isNullOrEmpty()) return null
        total += episodes.size
    }
    return total.takeIf { it > 0 }
}

/** Reads a runtime like "174 Min." from the source details. */
internal fun parseRuntimeMinutes(extra: String?): Int? =
    Regex("""(?i)(\d{1,4})\s*min""").find(extra.orEmpty())?.groupValues?.get(1)?.toIntOrNull()

/** Longest time a caller waits for a shared lookup. The lookup itself keeps running. */
private const val RESOLVE_WAIT_MS = 20_000L

class MetadataService(
    private val scope: CoroutineScope,
    private val store: MetadataStore,
    private val corrections: suspend () -> MetadataCorrections,
    private val loadDetails: suspend (Kind, SourceId, String) -> Details?,
    private val tmdbToken: suspend () -> String,
    private val mdbAuth: suspend () -> MdbListAuth?,
    private val newResolver: (MetadataProvider?, MetadataProvider?, MetadataCorrections) -> MetadataResolver,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {},
    private val trace: (String) -> Unit = {},
    /** Cheap check for stored MDBList credentials, without a token refresh. */
    private val mdbConfigured: (suspend () -> Boolean)? = null
) {
    /** One running lookup per title URL. ensure and resolve share it. */
    private val running = HashMap<String, Deferred<TitleMetadata?>>()

    fun ensure(
        kind: Kind,
        pageUrl: String,
        title: String,
        source: SourceId = Sources.of(kind).id
    ) {
        val titleUrl = try {
            Sources.byId(source).titleUrl(pageUrl)
        } catch (t: Throwable) {
            return
        }
        startOrJoin(kind, titleUrl, title, source)
    }

    suspend fun resolve(
        kind: Kind,
        pageUrl: String,
        title: String,
        source: SourceId = Sources.of(kind).id
    ): TitleMetadata? {
        val titleUrl = try {
            Sources.byId(source).titleUrl(pageUrl)
        } catch (t: Throwable) {
            pageUrl
        }
        val lookup = startOrJoin(kind, titleUrl, title, source)
        // Only the wait ends here. The shared lookup keeps running for ensure.
        return withTimeoutOrNull(RESOLVE_WAIT_MS) { lookup.await() }
    }

    /** Resolves a title inside a list (for example a film in "Filme") by its own name. */
    suspend fun resolveByTitle(
        kind: Kind,
        key: String,
        title: String,
        source: SourceId
    ): TitleMetadata? {
        val lookup = startOrJoin(kind, key, title, source, directTitleOnly = true)
        return withTimeoutOrNull(RESOLVE_WAIT_MS) { lookup.await() }
    }

    private fun startOrJoin(
        kind: Kind,
        titleUrl: String,
        title: String,
        source: SourceId,
        directTitleOnly: Boolean = false
    ): Deferred<TitleMetadata?> {
        var start = false
        var shared: Deferred<TitleMetadata?>? = null
        synchronized(running) {
            val existing = running[titleUrl]
            if (existing != null) {
                shared = existing
                return@synchronized
            }
            val lookup = scope.async(start = CoroutineStart.LAZY) {
                try {
                    resolveOnce(kind, titleUrl, title, source, directTitleOnly)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    onError(t)
                    null
                } finally {
                    synchronized(running) { running.remove(titleUrl) }
                }
            }
            running[titleUrl] = lookup
            // A lookup cancelled before it starts never runs its finally block.
            lookup.invokeOnCompletion {
                synchronized(running) {
                    if (running[titleUrl] === lookup) running.remove(titleUrl)
                }
            }
            shared = lookup
            start = true
        }
        val lookup = shared!!
        if (start) lookup.start()
        return lookup
    }

    private suspend fun resolveOnce(
        kind: Kind,
        titleUrl: String,
        title: String,
        source: SourceId,
        directTitleOnly: Boolean = false
    ): TitleMetadata? {
        val currentCorrections = corrections()
        val old = store.get(titleUrl)
        val slug = TitleDiagnose.slug(titleUrl)
        val nowMs = now()
        fun ageText(at: Long): String {
            val seconds = ((nowMs - at).coerceAtLeast(0L)) / 1000L
            return if (seconds >= 60L) "${seconds / 60L} min" else "$seconds s"
        }
        fun cacheFresh(hasMdbList: Boolean): Boolean = currentCorrections.get(titleUrl) == null &&
            old != null && !MetadataPolicy.isDue(old, nowMs, hasMdbList)
        fun logFresh() {
            if (old == null) return
            trace(
                "Prüfung Titel-Slug=$slug, Art=$kind, Quelle=$source: Cache aktuell " +
                    "(Status=${old.status.name}, Herkunft=${old.origin.name}, " +
                    "Alter=${ageText(old.checkedAt)}, IDs ${TitleDiagnose.ids(old.ids)})"
            )
        }
        // Check the cache before refreshing an MDBList token. A fresh record
        // needs no network call at all.
        val checkConfigured = mdbConfigured
        if (checkConfigured != null && cacheFresh(hasMdbList = false)) {
            val configured = try {
                checkConfigured()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                onError(t)
                true
            }
            if (!configured || cacheFresh(hasMdbList = true)) {
                logFresh()
                return old
            }
        }
        val token = try {
            tmdbToken()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            ""
        }
        val auth = try {
            mdbAuth()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            null
        }
        if (cacheFresh(hasMdbList = auth != null)) {
            logFresh()
            return old
        }
        trace(
            "Prüfung Titel-Slug=$slug, Art=$kind, Quelle=$source: auflösen " +
                "(MDBList=${if (auth != null) "ja" else "nein"}, " +
                "vorhanden=${if (old != null) old.status.name else "nein"}" +
                (if (old != null) ", Alter=${ageText(old.checkedAt)}" else "") + ")"
        )
        val detailsStarted = System.currentTimeMillis()
        trace(
            "Details-Schritt Titel-Slug=$slug, Quelle=$source: " +
                if (directTitleOnly) "übersprungen (Titel in Liste)" else "Start"
        )
        val details = if (directTitleOnly) null else try {
            loadDetails(kind, source, titleUrl)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            null
        }
        if (!directTitleOnly) {
            trace(
                "Details-Schritt Titel-Slug=$slug, Quelle=$source: fertig in " +
                    "${System.currentTimeMillis() - detailsStarted} ms, " +
                    "Ergebnis=${if (details != null) "ja" else "nein"}, " +
                    "Titel=${TitleDiagnose.quoted(details?.title.orEmpty())}, " +
                    "Quell-IMDb=${details?.imdbId ?: "keine"}, " +
                    "Quell-TMDB=${details?.tmdbId ?: "keine"}"
            )
        }
        val query = MetadataQuery(
            key = titleUrl,
            title = details?.title?.takeIf { it.isNotBlank() } ?: title,
            year = if (directTitleOnly) null else MetadataMatcher.parseYear(details?.year),
            kind = kind,
            source = source,
            sourceImdb = if (directTitleOnly) null else details?.imdbId,
            genres = if (directTitleOnly) emptyList() else details?.genres.orEmpty(),
            runtimeMinutes = if (directTitleOnly) null else parseRuntimeMinutes(details?.extra),
            description = if (directTitleOnly) null else details?.description,
            directors = if (directTitleOnly) emptyList() else details?.directors.orEmpty(),
            actors = if (directTitleOnly) emptyList() else details?.actors.orEmpty(),
            countries = if (directTitleOnly) emptyList() else details?.countries.orEmpty(),
            sourceTmdb = if (directTitleOnly) null else details?.tmdbId
        )
        val tmdb = token.trim().takeIf { it.isNotBlank() }?.let(::TmdbClient)
        val mdb = auth?.let(::MdbListClient)
        val resolverStarted = System.currentTimeMillis()
        trace("Resolver Titel-Slug=$slug: Start")
        val result = newResolver(tmdb, mdb, currentCorrections).resolve(query)
        trace(
            "Resolver Titel-Slug=$slug: fertig in ${System.currentTimeMillis() - resolverStarted} ms, " +
                "Status=${result.status.name}, " +
                "IDs ${TitleDiagnose.ids(result.ids)}"
        )
        return result
    }
}
