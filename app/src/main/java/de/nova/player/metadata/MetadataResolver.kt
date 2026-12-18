package de.nova.player.metadata

import de.nova.player.core.Kind
import de.nova.player.data.SearchLogic
import kotlinx.coroutines.CancellationException

class MetadataResolver(
    private val imdb: MetadataProvider,
    private val mdb: MetadataProvider?,
    private val corrections: MetadataCorrections,
    private val store: MetadataStore,
    private val tmdb: MetadataProvider? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {},
    private val episodeCount: (String) -> Int? = { null }
) {
    suspend fun resolve(query: MetadataQuery, force: Boolean = false): TitleMetadata {
        val ts = now()
        corrections.get(query.key)?.let { correction ->
            val record = TitleMetadata(
                key = query.key,
                title = query.title,
                year = query.year,
                kind = query.kind,
                source = query.source,
                sourceImdb = query.sourceImdb,
                ids = correction.ids,
                status = MetadataStatus.CURATED,
                origin = MetadataOrigin.CORRECTION,
                checkedAt = ts,
                note = correction.note
            )
            store.put(record)
            return record
        }

        val existing = store.get(query.key)
        if (!force && !MetadataPolicy.isDue(existing, ts, mdb != null)) return existing!!

        var candidates: List<MetadataCandidate> = emptyList()
        var origin = MetadataOrigin.IMDB
        var failed = false

        if (tmdb != null || mdb != null) {
            var tmdbOk = false
            var mdbOk = false
            var tmdbHits: List<MetadataCandidate>? = null
            var mdbHits: List<MetadataCandidate>? = null

            if (tmdb != null) {
                try {
                    tmdbHits = tmdb.search(query.title, query.year, query.kind)
                    tmdbOk = true
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    onError(t)
                }
            }
            if (mdb != null) {
                try {
                    mdbHits = mdb.search(query.title, query.year, query.kind)
                    mdbOk = true
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    onError(t)
                }
            }

            if (tmdbOk || mdbOk) {
                candidates = mergeCandidates(tmdbHits.orEmpty(), mdbHits.orEmpty())
                origin = when {
                    !tmdbHits.isNullOrEmpty() -> MetadataOrigin.TMDB
                    !mdbHits.isNullOrEmpty() -> MetadataOrigin.MDBLIST
                    tmdbOk -> MetadataOrigin.TMDB
                    else -> MetadataOrigin.MDBLIST
                }
            } else {
                try {
                    candidates = imdb.search(query.title, query.year, query.kind)
                    origin = MetadataOrigin.IMDB
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    onError(t)
                    failed = true
                }
            }
        } else {
            try {
                candidates = imdb.search(query.title, query.year, query.kind)
                origin = MetadataOrigin.IMDB
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onError(t)
                failed = true
            }
        }

        if (failed) {
            val record = TitleMetadata(
                key = query.key,
                title = query.title,
                year = query.year,
                kind = query.kind,
                source = query.source,
                sourceImdb = query.sourceImdb,
                ids = ExternalIds(imdb = query.sourceImdb),
                status = MetadataStatus.FAILED,
                origin = MetadataOrigin.IMDB,
                checkedAt = ts,
                note = "lookup_failed"
            )
            store.put(record)
            return record
        }

        val sourceImdb = query.sourceImdb?.takeIf { MetadataMatcher.isValidImdb(it) }
        if (sourceImdb != null && candidates.none { it.ids.imdb == sourceImdb }) {
            val wasEmpty = candidates.isEmpty()
            var hit: MetadataCandidate? = null
            var hitOrigin: MetadataOrigin? = null
            if (tmdb != null) {
                try {
                    hit = tmdb.byImdb(sourceImdb, query.kind)
                    if (hit != null) hitOrigin = MetadataOrigin.TMDB
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    onError(t)
                }
            }
            if (hit == null && mdb != null) {
                try {
                    hit = mdb.byImdb(sourceImdb, query.kind)
                    if (hit != null) hitOrigin = MetadataOrigin.MDBLIST
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    onError(t)
                }
            }
            if (hit != null) {
                candidates = candidates + hit
                if (wasEmpty && hitOrigin != null) origin = hitOrigin
            }
        }

        val match = MetadataMatcher.decide(query, candidates, episodeCount(query.key))
        val finalOrigin = when (match.status) {
            MetadataStatus.KEPT -> MetadataOrigin.SOURCE
            MetadataStatus.FAILED -> MetadataOrigin.IMDB
            else -> origin
        }
        val record = TitleMetadata(
            key = query.key,
            title = query.title,
            year = query.year,
            kind = query.kind,
            source = query.source,
            sourceImdb = query.sourceImdb,
            ids = match.ids,
            status = match.status,
            origin = finalOrigin,
            checkedAt = ts,
            note = match.note,
            band = match.band,
            margin = match.margin,
            evidence = match.evidence
        )
        store.put(record)
        if (match.status == MetadataStatus.CORRECTED ||
            match.status == MetadataStatus.FILLED ||
            match.status == MetadataStatus.KEPT ||
            match.status == MetadataStatus.UNRESOLVED
        ) {
            store.putReport(MetadataReport(record, candidates.take(5)))
        }
        return record
    }
}

internal fun mergeCandidates(
    primary: List<MetadataCandidate>,
    secondary: List<MetadataCandidate>
): List<MetadataCandidate> {
    val out = ArrayList<MetadataCandidate>()
    val seen = HashSet<String>()
    val secondaryByKey = LinkedHashMap<String, MetadataCandidate>()
    for (s in secondary) secondaryByKey.putIfAbsent(candidateKey(s), s)
    val matched = HashSet<String>()

    for (p in primary) {
        val key = candidateKey(p)
        if (!seen.add(key)) continue
        val s = secondaryByKey[key]
        if (s != null) matched.add(key)
        out.add(if (s == null) p else mergeCandidate(p, s))
    }
    for (s in secondary) {
        val key = candidateKey(s)
        if (key in matched) continue
        if (!seen.add(key)) continue
        out.add(s)
    }
    return out
}

private fun candidateKey(c: MetadataCandidate): String {
    val imdb = c.ids.imdb
    if (MetadataMatcher.isValidImdb(imdb)) return "imdb:$imdb"
    val tmdb = c.ids.tmdb
    if (tmdb != null) return "tmdb:$tmdb"
    return "title:${SearchLogic.titleKey(c.title)}|${c.year}|${c.type}"
}

private fun mergeCandidate(primary: MetadataCandidate, secondary: MetadataCandidate): MetadataCandidate =
    primary.copy(
        ids = ExternalIds(
            imdb = primary.ids.imdb ?: secondary.ids.imdb,
            tmdb = primary.ids.tmdb ?: secondary.ids.tmdb,
            trakt = primary.ids.trakt ?: secondary.ids.trakt,
            tvdb = primary.ids.tvdb ?: secondary.ids.tvdb,
            mal = primary.ids.mal ?: secondary.ids.mal,
            mdblist = primary.ids.mdblist ?: secondary.ids.mdblist
        ),
        episodeCount = primary.episodeCount ?: secondary.episodeCount
    )
