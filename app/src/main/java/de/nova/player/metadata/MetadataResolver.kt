package de.nova.player.metadata

import de.nova.player.core.Kind
import de.nova.player.data.TitleDiagnose
import kotlinx.coroutines.CancellationException

class MetadataResolver(
    private val imdb: MetadataProvider,
    private val mdb: MetadataProvider?,
    private val corrections: MetadataCorrections,
    private val store: MetadataStore,
    private val tmdb: MetadataProvider? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {},
    private val episodeCount: (String) -> Int? = { null },
    private val trace: (String) -> Unit = {}
) {
    suspend fun resolve(query: MetadataQuery, force: Boolean = false): TitleMetadata {
        val ts = now()
        corrections.get(query.key)?.let { correction ->
            trace(
                "Korrektur: IDs ${TitleDiagnose.ids(correction.ids)}, " +
                    "Notiz=${correction.note ?: "-"}"
            )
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
        if (!force && !MetadataPolicy.isDue(existing, ts, mdb != null)) {
            val cached = existing!!
            trace(
                "Cache: Status=${cached.status.name}, Herkunft=${cached.origin.name}, " +
                    "IDs ${TitleDiagnose.ids(cached.ids)}"
            )
            // A saved anime record can miss the MAL ID or TVDB ID until the
            // daily retry. One cheap ID lookup fills them in right now for the
            // skip mapping.
            if (mdb != null && query.kind == Kind.ANIME &&
                (cached.ids.mal == null || cached.ids.tvdb == null || cached.ids.tmdb == null)
            ) {
                val imdbId = (query.sourceImdb ?: cached.sourceImdb ?: cached.ids.imdb)
                    ?.takeIf { MetadataMatcher.isValidImdb(it) }
                if (imdbId != null) {
                    val hit = try {
                        mdb.byImdb(imdbId, Kind.ANIME)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        onError(t)
                        null
                    }
                    trace(
                        "Anime-IDs ergänzen per IMDb=$imdbId: " +
                            (if (hit != null) "Treffer ${TitleDiagnose.ids(hit.ids)}" else "kein Treffer") +
                            " (MAL=${cached.ids.mal ?: "fehlt"}, TMDB=${cached.ids.tmdb ?: "fehlt"}, " +
                            "TVDB=${cached.ids.tvdb ?: "fehlt"})"
                    )
                    if (hit != null) {
                        val updated = cached.copy(
                            ids = cached.ids.copy(
                                imdb = cached.ids.imdb ?: hit.ids.imdb,
                                tmdb = cached.ids.tmdb ?: hit.ids.tmdb,
                                trakt = cached.ids.trakt ?: hit.ids.trakt,
                                tvdb = cached.ids.tvdb ?: hit.ids.tvdb,
                                mal = cached.ids.mal ?: hit.ids.mal,
                                mdblist = cached.ids.mdblist ?: hit.ids.mdblist
                            )
                        )
                        store.put(updated)
                        return updated
                    }
                }
            }
            return cached
        }

        var candidates: List<MetadataCandidate> = emptyList()
        var origin = MetadataOrigin.IMDB
        var failed = false
        var mdbSearchOk = false

        if (tmdb != null || mdb != null) {
            var tmdbOk = false
            var mdbOk = false
            var tmdbHits: List<MetadataCandidate>? = null
            var mdbHits: List<MetadataCandidate>? = null

            if (tmdb != null) {
                val started = System.currentTimeMillis()
                trace("Anbieter TMDB: Suche Start (Titel=${TitleDiagnose.quoted(query.title)}, Jahr=${query.year ?: "-"})")
                try {
                    tmdbHits = tmdb.search(query.title, query.year, query.kind)
                    tmdbOk = true
                    trace("Anbieter TMDB: ${tmdbHits.size} Treffer in ${System.currentTimeMillis() - started} ms")
                } catch (e: CancellationException) {
                    trace("Anbieter TMDB: abgebrochen nach ${System.currentTimeMillis() - started} ms")
                    throw e
                } catch (t: Throwable) {
                    trace("Anbieter TMDB: Fehler ${t.javaClass.simpleName}: ${t.message.orEmpty()} nach ${System.currentTimeMillis() - started} ms")
                    onError(t)
                }
            }
            if (mdb != null) {
                val started = System.currentTimeMillis()
                trace("Anbieter MDBList: Suche Start (Titel=${TitleDiagnose.quoted(query.title)}, Jahr=${query.year ?: "-"})")
                try {
                    mdbHits = mdb.search(query.title, query.year, query.kind)
                    mdbOk = true
                    mdbSearchOk = true
                    trace("Anbieter MDBList: ${mdbHits.size} Treffer in ${System.currentTimeMillis() - started} ms")
                } catch (e: CancellationException) {
                    trace("Anbieter MDBList: abgebrochen nach ${System.currentTimeMillis() - started} ms")
                    throw e
                } catch (t: Throwable) {
                    trace("Anbieter MDBList: Fehler ${t.javaClass.simpleName}: ${t.message.orEmpty()} nach ${System.currentTimeMillis() - started} ms")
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
                val started = System.currentTimeMillis()
                trace("Anbieter IMDb: Suche Start (Titel=${TitleDiagnose.quoted(query.title)}, Jahr=${query.year ?: "-"})")
                try {
                    candidates = imdb.search(query.title, query.year, query.kind)
                    origin = MetadataOrigin.IMDB
                    trace("Anbieter IMDb: ${candidates.size} Treffer in ${System.currentTimeMillis() - started} ms")
                } catch (e: CancellationException) {
                    trace("Anbieter IMDb: abgebrochen nach ${System.currentTimeMillis() - started} ms")
                    throw e
                } catch (t: Throwable) {
                    trace("Anbieter IMDb: Fehler ${t.javaClass.simpleName}: ${t.message.orEmpty()} nach ${System.currentTimeMillis() - started} ms")
                    onError(t)
                    failed = true
                }
            }
        } else {
            val started = System.currentTimeMillis()
            trace("Anbieter IMDb: Suche Start (Titel=${TitleDiagnose.quoted(query.title)}, Jahr=${query.year ?: "-"})")
            try {
                candidates = imdb.search(query.title, query.year, query.kind)
                origin = MetadataOrigin.IMDB
                trace("Anbieter IMDb: ${candidates.size} Treffer in ${System.currentTimeMillis() - started} ms")
            } catch (e: CancellationException) {
                trace("Anbieter IMDb: abgebrochen nach ${System.currentTimeMillis() - started} ms")
                throw e
            } catch (t: Throwable) {
                trace("Anbieter IMDb: Fehler ${t.javaClass.simpleName}: ${t.message.orEmpty()} nach ${System.currentTimeMillis() - started} ms")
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
                ids = ExternalIds(imdb = query.sourceImdb?.takeIf { MetadataMatcher.isValidImdb(it) }),
                status = MetadataStatus.FAILED,
                origin = MetadataOrigin.IMDB,
                checkedAt = ts,
                note = "lookup_failed"
            )
            store.put(record)
            return record
        }

        val sourceImdb = query.sourceImdb?.takeIf { MetadataMatcher.isValidImdb(it) }
        if (sourceImdb != null) {
            var matching = candidates.firstOrNull { it.ids.imdb == sourceImdb }
            var triedMdbById = false
            if (matching == null) {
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
                    triedMdbById = true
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
                    matching = candidates.firstOrNull { it.ids.imdb == sourceImdb }
                }
            }
            // Search results can know the IMDb ID but miss the MAL ID (for example
            // when the title is localized). One direct lookup fills it in.
            if (matching != null && query.kind == Kind.ANIME && matching.ids.mal == null &&
                mdb != null && mdbSearchOk && !triedMdbById
            ) {
                try {
                    val hit = mdb.byImdb(sourceImdb, query.kind)
                    if (hit != null) candidates = mergeCandidates(candidates, listOf(hit))
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    onError(t)
                }
            }
        }

        val match = MetadataMatcher.decide(query, candidates, episodeCount(query.key))
        trace(
            "Entscheidung: Status=${match.status.name}, Notiz=${match.note ?: "-"}, " +
                "Kandidaten=${candidates.size}, IDs ${TitleDiagnose.ids(match.ids)}"
        )
        val finalOrigin = when (match.status) {
            MetadataStatus.KEPT -> MetadataOrigin.SOURCE
            MetadataStatus.FAILED -> MetadataOrigin.IMDB
            else -> origin
        }
        val provisional = TitleMetadata(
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
        val assigned = match.status == MetadataStatus.CONFIRMED ||
            match.status == MetadataStatus.CORRECTED ||
            match.status == MetadataStatus.FILLED ||
            match.status == MetadataStatus.KEPT
        val collisions = if (assigned && (match.ids.imdb != null || match.ids.tmdb != null)) {
            store.findCollisions(provisional)
        } else emptyList()
        val record = if (collisions.isNotEmpty()) {
            trace("Kollision: ${collisions.size} andere Titel mit gleicher ID")
            val targetIds = match.ids
            for (other in collisions) {
                // A manual correction stays as it is. The new match takes the review flag.
                if (other.status == MetadataStatus.CURATED) continue
                val flagged = reviewForCollision(other, other.collisionIds ?: targetIds)
                store.put(flagged)
                val report = store.report(flagged.key)
                store.putReport(report?.copy(record = flagged) ?: MetadataReport(flagged))
            }
            reviewForCollision(provisional, targetIds)
        } else provisional
        store.put(record)
        if (record.status == MetadataStatus.CORRECTED ||
            record.status == MetadataStatus.FILLED ||
            record.status == MetadataStatus.KEPT ||
            record.status == MetadataStatus.UNRESOLVED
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
    for (p in primary) {
        val idx = out.indexOfFirst { sharesIdentity(it, p) }
        if (idx >= 0) out[idx] = mergeCandidate(out[idx], p) else out.add(p)
    }
    for (s in secondary) {
        val idx = out.indexOfFirst { sharesIdentity(it, s) }
        if (idx >= 0) out[idx] = mergeCandidate(out[idx], s) else out.add(s)
    }
    return out
}

private fun sharesIdentity(a: MetadataCandidate, b: MetadataCandidate): Boolean {
    val aImdb = a.ids.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
    val bImdb = b.ids.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
    if (aImdb != null && bImdb != null) return aImdb == bImdb
    val aTmdb = a.ids.tmdb
    val bTmdb = b.ids.tmdb
    if (aImdb != null || bImdb != null) {
        return aTmdb != null && bTmdb != null && aTmdb == bTmdb
    }
    if (aTmdb != null && bTmdb != null) return aTmdb == bTmdb
    if (aTmdb != null || bTmdb != null) return false
    return MetadataMatcher.titleKey(a.title) == MetadataMatcher.titleKey(b.title) &&
        a.year == b.year && a.type == b.type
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
        episodeCount = primary.episodeCount ?: secondary.episodeCount,
        alternativeTitles = (primary.alternativeTitles + secondary.alternativeTitles)
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        genres = primary.genres.ifEmpty { secondary.genres },
        runtimeMinutes = primary.runtimeMinutes ?: secondary.runtimeMinutes,
        description = primary.description ?: secondary.description,
        directors = mergeValues(primary.directors, secondary.directors),
        actors = mergeValues(primary.actors, secondary.actors),
        countries = mergeValues(primary.countries, secondary.countries)
    )

private fun reviewForCollision(record: TitleMetadata, targetIds: ExternalIds): TitleMetadata {
    val keepImdb = record.sourceImdb?.takeIf { MetadataMatcher.isValidImdb(it) }
    return record.copy(
        ids = if (keepImdb != null) ExternalIds(imdb = keepImdb) else ExternalIds(),
        status = if (keepImdb != null) MetadataStatus.KEPT else MetadataStatus.UNRESOLVED,
        origin = if (keepImdb != null) MetadataOrigin.SOURCE else record.origin,
        note = "target_collision",
        band = ConfidenceBand.MEDIUM,
        evidence = (record.evidence + "target_collision").distinct(),
        collisionIds = targetIds
    )
}

private fun mergeValues(a: List<String>, b: List<String>): List<String> =
    (a + b).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
