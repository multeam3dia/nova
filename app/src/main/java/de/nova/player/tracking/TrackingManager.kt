package de.nova.player.tracking

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.TitleText
import de.nova.player.data.WatchEntry
import de.nova.player.data.WriteSource
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

interface TrackingLibraryPort {
    suspend fun progress(profile: String): List<ProgressEntry>
    suspend fun watchlist(profile: String): List<WatchEntry>
    suspend fun saveRemote(profile: String, entries: List<ProgressEntry>)
    suspend fun removeRemote(profile: String, keys: Set<String>)
}

class LibraryTrackingPort(private val libraryFor: (String) -> LibraryStore) : TrackingLibraryPort {
    override suspend fun progress(profile: String): List<ProgressEntry> =
        libraryFor(profile).progress.value.values.toList()

    override suspend fun watchlist(profile: String): List<WatchEntry> =
        libraryFor(profile).watchlist.value.values.toList()

    override suspend fun saveRemote(profile: String, entries: List<ProgressEntry>) {
        libraryFor(profile).saveProgress(entries, WriteSource.REMOTE)
    }

    override suspend fun removeRemote(profile: String, keys: Set<String>) {
        if (keys.isNotEmpty()) libraryFor(profile).removeProgress(keys, WriteSource.REMOTE)
    }
}

class TrackingManager(
    private val configForProfile: suspend (String) -> TrackingConfig,
    private val store: TrackingStore,
    private val providers: Map<TrackingService, TrackerProvider>,
    private val auth: TrackingAuthManager,
    private val resolver: TrackingResolver,
    private val libraryPort: TrackingLibraryPort,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val onBindingSaved: (String, TrackingService, String) -> Unit = { _, _, _ -> }
) {

    private data class LocalTitle(
        val titleKey: String,
        val titleText: String,
        val kind: Kind,
        val source: SourceId,
        val resolved: TrackingTitle,
        val progress: List<ProgressEntry>,
        val watch: WatchEntry?
    ) {
        val scope: MediaScope get() = scopeOf(kind)
    }

    private class SyncCounts(var unassigned: Int = 0)

    private data class PendingPush(
        val row: TrackingOutboxRow,
        val title: TrackingTitle,
        val target: TrackingTarget,
        val intent: TrackingIntent,
        val command: PushCommand
    )

    private class ServiceRun(
        val service: TrackingService,
        val provider: TrackerProvider?,
        val startedAt: Long
    ) {
        var auth: TrackerAuth? = null
        var snapshot: RemoteSnapshot? = null
        var available: Boolean = false
        var ok: Boolean = true
        var imported: Int = 0
        var pushed: Int = 0
        var failed: Int = 0
        var unassigned: Int = 0
        var error: String? = null

        fun fail(message: String) {
            ok = false
            failed++
            if (error == null) error = message
        }
    }

    private val syncLocks = HashMap<String, Mutex>()

    private fun syncLock(profile: String): Mutex = synchronized(syncLocks) {
        syncLocks.getOrPut(profile) { Mutex() }
    }

    /** Only one sync per profile runs at a time. Other profiles stay free. */
    suspend fun sync(profile: String): TrackingReport =
        syncLock(profile).withLock { syncLocked(profile) }

    private suspend fun syncLocked(profile: String): TrackingReport {
        val at = now()
        val config = configForProfile(profile)
        val plan = TrackingSelection.plan(config)
        if (!plan.active) return TrackingReport(at)

        val importServices = linkedSetOf<TrackingService>()
        plan.imports(MediaScope.VIDEO)?.let { importServices += it }
        plan.imports(MediaScope.ANIME)?.let { importServices += it }
        val targetServices = linkedSetOf<TrackingService>()
        targetServices += plan.targets(MediaScope.VIDEO)
        targetServices += plan.targets(MediaScope.ANIME)
        val services = linkedSetOf<TrackingService>().apply {
            addAll(importServices)
            addAll(targetServices)
        }

        // A removed target must not receive a provider call, but its pending rows
        // become skipped so they cannot be retried forever.
        for (service in providers.keys - services) {
            for (row in store.pending(profile, service)) {
                if (service !in plan.targets(scopeOf(row.intent.kind))) {
                    store.updateOutbox(row.id, OutboxState.SKIPPED, 0L, null)
                }
            }
        }

        val runs = LinkedHashMap<TrackingService, ServiceRun>()
        for (service in services) {
            val run = ServiceRun(service, providers[service], at)
            runs[service] = run
            val provider = run.provider
            if (provider == null) {
                run.fail("Nicht konfiguriert")
                continue
            }
            val serviceAuth = auth.auth(profile, service)
            if (serviceAuth == null) {
                run.fail("Nicht verbunden")
                continue
            }
            run.auth = serviceAuth
            val snapshot = pullWithRefresh(profile, run, serviceAuth)
            if (snapshot == null) {
                run.available = false
            } else {
                run.snapshot = snapshot
                run.available = true
                store.saveRemote(profile, snapshot)
            }
        }

        val counts = SyncCounts()
        val sourceTitles = collectLocalTitles(profile)
        for (service in importServices) {
            val run = runs[service] ?: continue
            if (!run.available) continue
            processSource(profile, run, plan, sourceTitles, counts)
        }

        val targetTitles = collectLocalTitles(profile)
        for (service in targetServices) {
            val run = runs[service] ?: continue
            if (!run.available) continue
            processTarget(profile, run, plan, targetTitles)
        }

        for (run in runs.values) {
            drainOutbox(profile, plan, run)
        }

        val reports = runs.values.map { run ->
            ServiceReport(
                service = run.service.name,
                at = at,
                ok = run.ok,
                imported = run.imported,
                pushed = run.pushed,
                failed = run.failed,
                error = run.error,
                unassigned = run.unassigned
            )
        }
        for (report in reports) store.saveServiceReport(profile, report)
        return TrackingReport(at, reports, counts.unassigned)
    }

    private suspend fun pullWithRefresh(
        profile: String,
        run: ServiceRun,
        firstAuth: TrackerAuth
    ): RemoteSnapshot? {
        val provider = run.provider ?: return null
        return try {
            provider.pull(firstAuth)
        } catch (c: CancellationException) {
            throw c
        } catch (e: TrackingApiException) {
            if (e.status == 401) {
                val refreshed = auth.refresh(profile, run.service)
                if (refreshed != null) {
                    run.auth = refreshed
                    try {
                        provider.pull(refreshed)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e2: Throwable) {
                        run.fail(TrackingErrors.publicMessage(run.service, e2))
                        null
                    }
                } else {
                    run.fail("Anmeldung erneuern")
                    null
                }
            } else {
                run.fail(TrackingErrors.publicMessage(run.service, e))
                null
            }
        } catch (e: Throwable) {
            run.fail(TrackingErrors.publicMessage(run.service, e))
            null
        }
    }

    private data class EntryIdentity(
        val source: SourceId,
        val titleKey: String,
        val kind: Kind,
        val title: String
    )

    private fun progressIdentity(entry: ProgressEntry): EntryIdentity? {
        val source = runCatching { SourceId.valueOf(entry.source) }.getOrNull() ?: return null
        val kind = runCatching { Kind.valueOf(entry.kind) }.getOrNull() ?: return null
        val baseKey = runCatching { Sources.byId(source).titleUrl(entry.url) }.getOrNull() ?: return null
        val embeddedFilm = kind != Kind.MOVIE && entry.season <= 0 && entry.number > 0
        return EntryIdentity(
            source = source,
            titleKey = TrackingKeys.titleKey(baseKey, kind, entry.season, entry.number),
            kind = if (embeddedFilm) TrackingKeys.filmKind(kind) else kind,
            title = if (embeddedFilm) {
                entry.title.ifBlank { entry.showTitle }
            } else {
                entry.showTitle.ifBlank { entry.title }
            }
        )
    }

    private suspend fun collectLocalTitles(profile: String): List<LocalTitle> {
        class Accum(val text: String) {
            val progress = mutableListOf<ProgressEntry>()
            var watch: WatchEntry? = null
        }

        val groups = LinkedHashMap<Triple<String, Kind, SourceId>, Accum>()
        for (entry in libraryPort.progress(profile)) {
            val identity = progressIdentity(entry) ?: continue
            val key = Triple(identity.titleKey, identity.kind, identity.source)
            val accum = groups.getOrPut(key) { Accum(identity.title) }
            accum.progress += entry
        }
        for (entry in libraryPort.watchlist(profile)) {
            val source = runCatching { SourceId.valueOf(entry.source) }.getOrNull() ?: continue
            val kind = runCatching { Kind.valueOf(entry.kind) }.getOrNull() ?: continue
            val titleKey = runCatching { Sources.byId(source).titleUrl(entry.url) }.getOrNull() ?: continue
            val key = Triple(titleKey, kind, source)
            val accum = groups.getOrPut(key) { Accum(entry.title) }
            accum.watch = entry
        }
        val result = mutableListOf<LocalTitle>()
        for ((groupKey, accum) in groups) {
            val (titleKey, kind, source) = groupKey
            val resolved = resolver.resolveTitle(
                profile, kind, titleKey, accum.text, source
            ) ?: continue
            result += LocalTitle(
                titleKey = resolved.titleKey,
                titleText = resolved.title.ifBlank { accum.text },
                kind = kind,
                source = source,
                resolved = resolved,
                progress = accum.progress,
                watch = accum.watch
            )
        }
        return result
    }

    private data class RemoteMatch(val item: RemoteItem, val key: MediaKey, val explicit: Boolean)

    private fun enrichTitle(
        title: TrackingTitle,
        service: TrackingService,
        snapshot: RemoteSnapshot?,
        bindings: List<TrackingBinding>
    ): TrackingTitle {
        val candidates = mutableListOf<TrackingIds>()
        for (binding in bindings.filter { it.service == service && it.titleKey == title.titleKey }) {
            binding.remoteIds?.let { candidates += it }
            snapshot?.let { snapshotItemFor(it, binding) }?.let { candidates += it.ids }
        }
        snapshot?.items
            ?.filter { kindCompatible(title.kind, it.kind, service) && sharesAnyId(title.ids, it.ids) }
            ?.forEach { candidates += it.ids }
        var ids = title.ids
        for (candidate in candidates) {
            ids = ids.copy(
                imdb = ids.imdb ?: candidate.imdb?.takeIf { it.isNotBlank() },
                tmdb = ids.tmdb ?: candidate.tmdb,
                tvdb = ids.tvdb ?: candidate.tvdb,
                kitsu = ids.kitsu ?: candidate.kitsu,
                mdblist = ids.mdblist ?: candidate.mdblist,
                mal = if (title.kind == Kind.ANIME) ids.mal ?: candidate.mal else ids.mal
            )
        }
        val best = snapshot?.let {
            bestTitleItem(title.title, title.year, title.kind, service, it.items)
        }
        val mal = if (title.kind == Kind.ANIME) {
            title.ids.mal
                ?: best?.ids?.mal
                ?: candidates.firstNotNullOfOrNull { it.mal }
                ?: ids.mal
        } else title.ids.mal
        ids = ids.copy(mal = mal)
        if (ids == title.ids && title.malId == mal) return title
        return title.copy(ids = ids, malId = title.malId ?: mal)
    }

    /** A split entry that is not in the snapshot yet but has a computed target. */
    private fun TrackingBinding.canPushToComputedEntry(): Boolean =
        !manual && remoteId == bucket && bucket.startsWith("mal:") && remoteIds?.mal != null

    private fun conflictsWithComputed(item: RemoteItem, computed: TrackingTarget): Boolean {
        val a = item.ids
        val b = computed.ref.ids
        return (a.mal != null && b.mal != null && a.mal != b.mal) ||
            (a.simkl != null && b.simkl != null && a.simkl != b.simkl) ||
            (a.tvdb != null && b.tvdb != null && a.tvdb != b.tvdb) ||
            (a.tmdb != null && b.tmdb != null && a.tmdb != b.tmdb) ||
            (a.imdb != null && b.imdb != null && a.imdb != b.imdb)
    }

    private suspend fun autoBind(
        profile: String,
        titles: List<LocalTitle>,
        service: TrackingService,
        snapshot: RemoteSnapshot,
        bindings: MutableList<TrackingBinding>
    ) {
        val known = bindings.map { Triple(it.titleKey, it.service, it.bucket) }.toMutableSet()
        val manualTitles = bindings.filter { it.service == service && it.manual }
            .map { it.titleKey }.toSet()
        for (local in titles) {
            if (local.titleKey in manualTitles) continue
            var added = false
            for (entry in local.progress) {
                val match = matchEpisode(
                    local.resolved, local.kind, service, entry.season, entry.number,
                    snapshot, bindings.filter { it.titleKey == local.titleKey && it.service == service }
                )
                if (match != null) {
                    if (addAutoBinding(profile, local, service, match.item, match.key, known, bindings)) {
                        added = true
                    }
                    continue
                }
                val target = resolver.target(local.resolved, service, entry.season, entry.number)
                    ?: continue
                val item = snapshot.items.singleOrNull { remote ->
                    remote.bucket == target.ref.bucket &&
                        filmAwareCompatible(local.kind, local.titleKey, remote.kind, service) &&
                        idsMatch(target.ref.ids, remote.ids)
                }
                if (item != null) {
                    if (addAutoBinding(profile, local, service, item, target.key, known, bindings)) {
                        added = true
                    }
                    continue
                }
                val hasBinding = bindings.any {
                    it.titleKey == local.titleKey && it.service == service
                }
                val malBucket = target.ref.bucket.startsWith("mal:") &&
                    target.ref.ids.mal != null
                // MAL entries use "mal:<id>" as remote and bucket ID. A season
                // mapped to its own MAL entry can be bound before that entry
                // exists in the snapshot.
                val synthesize = local.kind == Kind.ANIME && malBucket && when (service) {
                    TrackingService.SIMKL -> hasBinding
                    TrackingService.MAL -> target.ref.ids.mal != local.resolved.ids.mal
                    TrackingService.MDBLIST -> false
                }
                if (synthesize &&
                    addSyntheticBinding(profile, local, service, target, known, bindings)
                ) {
                    added = true
                }
            }
            if (!added) {
                // Watchlist titles have no episodes yet, so their resolver
                // target can be empty. Match them by any shared ID, then by
                // an exact title and year. When several split entries match
                // the same IDs and no episode covered them, stay unbound.
                val exact = snapshot.items.filter { remote ->
                    filmAwareCompatible(local.kind, local.titleKey, remote.kind, service) &&
                        idsMatch(local.resolved.ids, remote.ids)
                }
                val item = when {
                    exact.size == 1 -> exact.single()
                    exact.isEmpty() && local.watch != null -> bestTitleItem(
                        local.titleText, local.resolved.year, local.kind, service, snapshot.items
                    )
                    else -> null
                }
                if (item != null) {
                    addAutoBinding(profile, local, service, item, null, known, bindings)
                }
            }
        }
    }

    private suspend fun addSyntheticBinding(
        profile: String,
        local: LocalTitle,
        service: TrackingService,
        target: TrackingTarget,
        known: MutableSet<Triple<String, TrackingService, String>>,
        bindings: MutableList<TrackingBinding>
    ): Boolean {
        val bucket = target.ref.bucket
        if (Triple(local.titleKey, service, bucket) in known) return false
        if (bindings.any {
                it.titleKey == local.titleKey && it.service == service && it.bucket == bucket
            }
        ) return false
        val ids = target.ref.ids
        if (ids.mal == null) return false
        val binding = TrackingBinding(
            profile = profile,
            titleKey = local.titleKey,
            service = service,
            bucket = bucket,
            remoteId = bucket,
            manual = false,
            numbering = "ANIME_ABSOLUTE",
            title = local.titleText,
            updatedAt = now(),
            kind = local.kind,
            source = local.source,
            remoteKind = target.ref.kind,
            remoteIds = ids
        )
        store.putBinding(binding)
        bindings += binding
        known += Triple(local.titleKey, service, bucket)
        return true
    }

    private suspend fun addAutoBinding(
        profile: String,
        local: LocalTitle,
        service: TrackingService,
        item: RemoteItem,
        key: MediaKey?,
        known: MutableSet<Triple<String, TrackingService, String>>,
        bindings: MutableList<TrackingBinding>
    ): Boolean {
        val binding = putAutoBinding(
            profile, local.titleKey, local.kind, local.source, local.titleText,
            service, item, key, bindings
        ) ?: return false
        known += Triple(local.titleKey, service, binding.bucket)
        return true
    }

    private suspend fun putAutoBinding(
        profile: String,
        titleKey: String,
        kind: Kind,
        source: SourceId,
        titleText: String,
        service: TrackingService,
        item: RemoteItem,
        key: MediaKey?,
        bindings: MutableList<TrackingBinding>
    ): TrackingBinding? {
        val existing = bindings.filter { it.titleKey == titleKey && it.service == service }
        if (existing.any { it.remoteId == item.remoteId }) return null
        val bucket = if (existing.any { it.bucket == item.bucket }) {
            "remote:${item.remoteId}"
        } else item.bucket
        if (existing.any { it.bucket == bucket }) return null
        val binding = TrackingBinding(
            profile = profile,
            titleKey = titleKey,
            service = service,
            bucket = bucket,
            remoteId = item.remoteId,
            manual = false,
            numbering = numberingFor(kind, key, item),
            title = titleText,
            updatedAt = now(),
            kind = kind,
            source = source,
            remoteKind = item.kind,
            remoteIds = item.ids
        )
        store.putBinding(binding)
        bindings += binding
        return binding
    }

    private fun anchorsFor(
        title: TrackingTitle,
        kind: Kind,
        service: TrackingService,
        snapshot: RemoteSnapshot?,
        bindings: List<TrackingBinding>
    ): List<TrackingIds> {
        val out = mutableListOf(title.ids)
        for (binding in bindings.filter {
            it.service == service && it.titleKey == title.titleKey
        }) {
            binding.remoteIds?.let { out += it }
            snapshot?.let { snapshotItemFor(it, binding) }?.let { out += it.ids }
        }
        snapshot?.items
            ?.filter { kindCompatible(kind, it.kind, service) && sharesAnyId(title.ids, it.ids) }
            ?.forEach { out += it.ids }
        return out
    }

    private fun RemoteItem.tvdbKeyFor(season: Int, number: Int): MediaKey? =
        tvdbKeyForCoordinate(ServiceEpisode(season, number))

    private fun RemoteItem.tvdbKeyForCoordinate(coordinate: ServiceEpisode): MediaKey? =
        tvdbEpisodes.entries.firstOrNull { (_, known) -> known == coordinate }?.key

    /**
     * Episode key of this Simkl anime entry for a TVDB coordinate. Split Simkl
     * entries often use another TVDB season than the source (Black Clover
     * season 5 is TVDB season 2). Known coordinates win; with partial episode
     * data the offset inside the TVDB season is used.
     */
    private fun RemoteItem.simklKeyForTvdb(coordinate: ServiceEpisode): MediaKey? {
        if (coordinate.season < 0 || coordinate.episode <= 0) return null
        tvdbKeyForCoordinate(coordinate)?.let { return it }
        val known = tvdbEpisodes.entries.filter { (key, c) ->
            key.season == null && key.number > 0 &&
                c.season == coordinate.season && c.episode > 0
        }
        val offsets = known.map { (key, c) -> c.episode - key.number }.distinct()
        if (offsets.size == 1) {
            val number = coordinate.episode - offsets.single()
            if (validEpisodeNumber(number)) return MediaKey(null, number)
        }
        if (known.isEmpty() && coordinate.season > 0 &&
            mappedTvdbSeasons == listOf(coordinate.season) &&
            validEpisodeNumber(coordinate.episode)
        ) {
            return MediaKey(null, coordinate.episode)
        }
        return null
    }

    /** Rejects episode numbers beyond the entry size, e.g. the next split part. */
    private fun RemoteItem.validEpisodeNumber(number: Int): Boolean =
        number > 0 && (episodeCount == null || number <= episodeCount)

    private fun RemoteItem.coversTvdbSeason(season: Int): Boolean =
        season > 0 && (
            season in mappedTvdbSeasons ||
                tvdbEpisodes.values.any { it.season == season }
            )

    private fun RemoteItem.coversSeason(season: Int): Boolean =
        season > 0 && (
            season in coveredSeasons ||
                season in mappedTvdbSeasons ||
                tvdbEpisodes.values.any { it.season == season } ||
                watched.any { it.season == season } ||
                resume.any { it.key.season == season }
            )

    private suspend fun simklTvdbCoordinateFor(
        title: TrackingTitle,
        season: Int,
        number: Int,
        items: List<RemoteItem>
    ): ServiceEpisode? {
        if (title.kind != Kind.ANIME || season <= 0 || number <= 0) return null
        val absolute = resolver.absoluteEpisode(title, season, number) ?: return null
        val tvdbId = items.firstNotNullOfOrNull { it.ids.tvdb } ?: title.ids.tvdb
        val tmdbId = if (tvdbId == null) {
            items.firstNotNullOfOrNull { it.ids.tmdb } ?: title.ids.tmdb
        } else null
        val mapped = resolver.tvdbEpisode(absolute, tmdbId, tvdbId)
        return mapped ?: tvdbCoordinateFromItems(items, absolute)
    }

    /** TVDB order from the item episode coordinates when no TVDB lookup is available. */
    private fun tvdbCoordinateFromItems(items: List<RemoteItem>, absolute: Int): ServiceEpisode? {
        if (absolute <= 0) return null
        val coordinates = items.flatMap { it.tvdbEpisodes.values }
            .filter { it.season > 0 && it.episode > 0 }
            .distinct()
            .sortedWith(compareBy({ it.season }, { it.episode }))
        if (coordinates.size < absolute) return null
        if (coordinates.first() != ServiceEpisode(1, 1)) return null
        for (i in 1 until coordinates.size) {
            val prev = coordinates[i - 1]
            val cur = coordinates[i]
            val next = if (cur.season == prev.season) {
                cur.episode == prev.episode + 1
            } else {
                cur.season == prev.season + 1 && cur.episode == 1
            }
            if (!next) return null
        }
        return coordinates[absolute - 1]
    }

    private suspend fun simklEntryKey(
        item: RemoteItem,
        title: TrackingTitle,
        season: Int,
        number: Int,
        snapshot: RemoteSnapshot?
    ): MediaKey? {
        if (title.kind != Kind.ANIME || season <= 0 || number <= 0) return null
        val related = snapshot?.items.orEmpty().filter {
            it.kind == TrackKind.ANIME &&
                (it.remoteId == item.remoteId || sharesAnyId(item.ids, it.ids))
        }.ifEmpty { listOf(item) }
        val coordinate = simklTvdbCoordinateFor(title, season, number, related) ?: return null
        return item.simklKeyForTvdb(coordinate)
    }

    private fun preferItem(
        items: List<RemoteItem>,
        target: TrackingTarget?,
        bindings: List<TrackingBinding>,
        snapshot: RemoteSnapshot?
    ): RemoteItem? {
        if (items.isEmpty()) return null
        val manualIds = bindings.filter { it.manual }.mapNotNull { binding ->
            snapshotItemFor(snapshot, binding)?.remoteId ?: binding.remoteId
        }.toSet()
        return items.firstOrNull { it.remoteId in manualIds }
            ?: target?.let { value -> items.firstOrNull { idsMatch(value.ref.ids, it.ids) } }
            ?: items.first()
    }

    private suspend fun keyForCoveredItem(
        item: RemoteItem,
        title: TrackingTitle,
        kind: Kind,
        service: TrackingService,
        season: Int,
        number: Int,
        computed: TrackingTarget?
    ): MediaKey? = when {
        kind == Kind.MOVIE -> MediaKey.MOVIE
        kind == Kind.SERIES -> MediaKey(season, number)
        kind == Kind.ANIME && service == TrackingService.SIMKL -> {
            val exact = item.tvdbKeyFor(season, number)
            if (exact != null) exact else {
                val seasons = item.mappedTvdbSeasons.ifEmpty {
                    item.tvdbEpisodes.values.map { it.season }.filter { it > 0 }.distinct()
                }.ifEmpty { item.coveredSeasons.filter { it > 0 }.toList() }
                when {
                    season !in seasons -> null
                    seasons.size == 1 -> {
                        // When the local season matches the TVDB season, the exact
                        // coordinate already failed above. A split part can start
                        // later inside the season, so the local number is not its key.
                        val knownTvdbSeason = item.tvdbEpisodes.values.any { it.season == season }
                        when {
                            knownTvdbSeason -> null
                            item.validEpisodeNumber(number) -> MediaKey(null, number)
                            else -> null
                        }
                    }
                    else -> {
                        val absolute = resolver.absoluteEpisode(title, season, number)
                        MediaKey(null, absolute ?: number)
                    }
                }
            }
        }
        else -> computed?.key
    }

    private suspend fun matchEpisode(
        title: TrackingTitle,
        kind: Kind,
        service: TrackingService,
        season: Int,
        number: Int,
        snapshot: RemoteSnapshot?,
        bindings: List<TrackingBinding>
    ): RemoteMatch? {
        if (snapshot == null) return null
        val computed = resolver.target(title, service, season, number)
        val isMovie = kind == Kind.MOVIE || (kind == Kind.ANIME && (number <= 0 ||
            (season <= 0 && TrackingKeys.isFilmKey(title.titleKey))))
        if (isMovie) {
            val target = computed ?: return null
            val candidates = snapshot.items.filter { remote ->
                filmAwareCompatible(kind, title.titleKey, remote.kind, service) &&
                    idsMatch(target.ref.ids, remote.ids)
            }
            val chosen = preferItem(candidates, target, bindings, snapshot) ?: return null
            return RemoteMatch(chosen, target.key, explicit = true)
        }
        val anchors = anchorsFor(title, kind, service, snapshot, bindings)
        val compatible = snapshot.items.filter { remote ->
            kindCompatible(kind, remote.kind, service) &&
                anchors.any { sharesAnyId(it, remote.ids) }
        }.toMutableList()
        if (computed != null) {
            snapshot.items.filter { remote ->
                kindCompatible(kind, remote.kind, service) &&
                    idsMatch(computed.ref.ids, remote.ids) &&
                    remote !in compatible
            }.forEach { compatible += it }
        }
        val tvdbCoordinate = if (kind == Kind.ANIME && service == TrackingService.SIMKL) {
            simklTvdbCoordinateFor(title, season, number, compatible)
        } else null
        if (tvdbCoordinate != null) {
            val matches = compatible.filter { it.simklKeyForTvdb(tvdbCoordinate) != null }
            if (matches.isNotEmpty()) {
                // An exact TVDB coordinate wins over a key guessed from an offset,
                // because several split parts can share one TVDB season.
                val exact = matches.filter { it.tvdbKeyForCoordinate(tvdbCoordinate) != null }
                val pool = exact.ifEmpty { matches }
                val chosen = preferItem(pool, computed, bindings, snapshot)!!
                return RemoteMatch(chosen, chosen.simklKeyForTvdb(tvdbCoordinate)!!, explicit = true)
            }
        }
        if (kind == Kind.SERIES) {
            // Split entries of a series can have different external IDs. The
            // entry that covers the local season wins over the one whose IDs
            // happen to match the metadata.
            val coveredSeries = compatible.filter { it.coversSeason(season) }
            if (coveredSeries.isNotEmpty()) {
                val chosen = preferItem(coveredSeries, computed, bindings, snapshot)!!
                return RemoteMatch(chosen, MediaKey(season, number), explicit = true)
            }
        }
        if (computed != null) {
            val matching = compatible.filter { idsMatch(computed.ref.ids, it.ids) }
            if (matching.size == 1) {
                return RemoteMatch(matching.single(), computed.key, explicit = true)
            }
        }
        if (kind == Kind.ANIME && service == TrackingService.SIMKL) {
            val exact = compatible.filter { it.tvdbKeyFor(season, number) != null }
            if (exact.isNotEmpty()) {
                val chosen = preferItem(exact, computed, bindings, snapshot)!!
                return RemoteMatch(chosen, chosen.tvdbKeyFor(season, number)!!, explicit = true)
            }
        }
        val covered = compatible.filter {
            it.coversSeason(season) ||
                (tvdbCoordinate != null && it.coversTvdbSeason(tvdbCoordinate.season))
        }
        if (covered.isNotEmpty()) {
            val keyed = covered.mapNotNull { item ->
                val key = (tvdbCoordinate?.let { item.simklKeyForTvdb(it) })
                    ?: keyForCoveredItem(item, title, kind, service, season, number, computed)
                if (key != null) item to key else null
            }
            if (keyed.isNotEmpty()) {
                val chosen = preferItem(keyed.map { it.first }, computed, bindings, snapshot)!!
                return RemoteMatch(chosen, keyed.first { it.first == chosen }.second, explicit = true)
            }
        }
        if (computed != null && compatible.size == 1 &&
            !conflictsWithComputed(compatible.single(), computed)
        ) {
            return RemoteMatch(compatible.single(), computed.key, explicit = false)
        }
        return null
    }

    private fun mergeTrackingIds(old: TrackingIds, fresh: TrackingIds): TrackingIds = TrackingIds(
        imdb = fresh.imdb ?: old.imdb,
        tmdb = fresh.tmdb ?: old.tmdb,
        tvdb = fresh.tvdb ?: old.tvdb,
        mal = fresh.mal ?: old.mal,
        kitsu = fresh.kitsu ?: old.kitsu,
        mdblist = fresh.mdblist ?: old.mdblist,
        simkl = fresh.simkl ?: old.simkl
    )

    private fun bestTitleItem(
        localTitle: String,
        localYear: Int?,
        kind: Kind,
        service: TrackingService,
        items: List<RemoteItem>
    ): RemoteItem? {
        val scored = items.mapNotNull { item ->
            if (!kindCompatible(kind, item.kind, service)) return@mapNotNull null
            val score = titleScore(localTitle, localYear, item)
            if (score > 0) score to item else null
        }
        if (scored.isEmpty()) return null
        val best = scored.maxByOrNull { it.first } ?: return null
        if (scored.count { it.first == best.first } > 1) return null
        return best.second
    }

    private fun titleScore(localTitle: String, localYear: Int?, remote: RemoteItem): Int {
        val a = normalizedTitle(localTitle)
        val b = normalizedTitle(remote.title)
        if (a.isEmpty() || b.isEmpty() || a != b) return 0
        return when {
            localYear == null || remote.year == null -> 30
            localYear == remote.year -> 32
            abs(localYear - remote.year) <= 1 -> 31
            else -> 0
        }
    }

    private fun normalizedTitle(title: String): String {
        val words = TitleText.words(TitleText.cleanTitle(title)).toMutableList()
        while (words.size > 1 && words.first() in TITLE_ARTICLES) words.removeAt(0)
        return words.joinToString("")
    }

    private suspend fun processSource(
        profile: String,
        run: ServiceRun,
        plan: TrackingPlan,
        allTitles: List<LocalTitle>,
        counts: SyncCounts
    ) {
        val service = run.service
        val snapshot = run.snapshot ?: return
        val sourceScopes = MediaScope.entries.filter { plan.imports(it) == service }.toSet()
        if (sourceScopes.isEmpty()) return
        val bindings = store.bindings(profile).toMutableList()
        val scoped = allTitles.filter { plan.imports(it.scope) == service }.map { local ->
            local.copy(resolved = enrichTitle(local.resolved, service, snapshot, bindings))
        }
        autoBind(profile, scoped, service, snapshot, bindings)
        val localBindings = bindings.filter { it.service == service }
        val boundItems = mutableSetOf<Pair<String, String>>()
        for (binding in localBindings) {
            val local = scoped.firstOrNull { it.titleKey == binding.titleKey } ?: continue
            if (plan.imports(local.scope) != service) continue
            val remote = snapshotItemFor(snapshot, binding)
                ?: snapshot.items.firstOrNull {
                    it.bucket == binding.bucket &&
                        filmAwareCompatible(local.kind, local.titleKey, it.kind, service) &&
                        idsMatch(local.resolved.ids, it.ids)
                }
            if (remote == null && !binding.manual && !binding.canPushToComputedEntry()) continue
            if (remote != null) boundItems += remote.remoteId to remote.bucket
            val mapping = mapLocalEntries(
                local, service, binding, snapshot,
                localBindings.filter { it.titleKey == local.titleKey }
            )
            val localState = localState(profile, mapping, service, storedResume = true)
            val fullRemote = if (remote != null) remoteState(remote) else TrackingState()
            val known = mapping.keys
            val unknown = (fullRemote.watched + fullRemote.resume.keys).filter { it !in known }.toSet()
            counts.unassigned += unknown.size
            run.unassigned += unknown.size
            val filteredRemote = fullRemote.copy(
                watched = fullRemote.watched.filter { it in known }.toSet(),
                resume = fullRemote.resume.filterKeys { it in known }
            )
            val base = store.baseline(profile, binding.titleKey, service, binding.bucket)
            val merged = TrackingMerge.merge(
                base, localState, filteredRemote, service, binding.titleKey, binding.bucket
            )

            val toSave = mutableListOf<ProgressEntry>()
            val toRemove = mutableSetOf<String>()
            for (action in merged.apply) {
                var applied = false
                if (action.watched != null) {
                    val entry = mapping[action.key]
                    if (entry != null) {
                        if (action.watched) {
                            val duration = if (entry.durationMs > 0) entry.durationMs else 1L
                            val updated = entry.copy(
                                positionMs = maxOf(duration, 1L),
                                durationMs = duration,
                                updatedAt = remote?.watchedAt?.get(action.key)?.takeIf { it > 0 } ?: now()
                            )
                            toSave += updated
                            toRemove -= entry.key
                            store.consumeResume(profile, entry.url)
                        } else {
                            toRemove += entry.key
                            toSave.removeAll { it.key == entry.key }
                        }
                        applied = true
                    }
                } else if (action.clearResume || action.resumePercent != null) {
                    val entry = mapping[action.key]
                    if (entry != null) {
                        if (action.resumePercent != null) {
                            if (!entry.finished) {
                                val percent = action.resumePercent.coerceIn(1, 93)
                                store.saveResume(profile, entry.url, service, percent, now())
                                applied = true
                            }
                        } else if (action.clearResume && !entry.finished) {
                            toRemove += entry.key
                            toSave.removeAll { it.key == entry.key }
                            store.consumeResume(profile, entry.url)
                            applied = true
                        }
                    }
                } else if (action.applyStatus && action.status != null) {
                    applied = true
                }
                if (applied) run.imported++
            }
            if (toSave.isNotEmpty()) libraryPort.saveRemote(profile, toSave)
            if (toRemove.isNotEmpty()) libraryPort.removeRemote(profile, toRemove)

            val nextBase = baselineWithDeferred(merged.nextBase, base, merged.push)
            store.saveBaseline(profile, binding.titleKey, service, binding.bucket, nextBase)
            for (conflict in merged.conflicts) saveConflictIfNew(profile, conflict)

            val pending = store.pending(profile, service).map { it.intent }.toMutableList()
            for (change in merged.push) {
                val entry = mapping[change.key] ?: local.progress.firstOrNull()
                val intent = intentForChange(local, entry, change) ?: continue
                if (pending.any { equivalent(it, intent) }) continue
                if (store.enqueue(profile, singleServicePlan(intent.kind, service), intent)) {
                    pending += intent
                }
            }
        }
        val unboundSeen = mutableSetOf<Pair<String, String>>()
        for (item in snapshot.items) {
            val key = item.remoteId to item.bucket
            if (key in boundItems || !unboundSeen.add(key)) continue
            if (!sourceHandlesKind(item.kind, service, sourceScopes)) continue
            counts.unassigned++
            run.unassigned++
        }
    }

    private suspend fun processTarget(
        profile: String,
        run: ServiceRun,
        plan: TrackingPlan,
        allTitles: List<LocalTitle>
    ) {
        val service = run.service
        val provider = run.provider ?: return
        val caps = provider.capabilities
        val snapshot = run.snapshot ?: return
        fun isParallel(local: LocalTitle): Boolean {
            val scope = local.scope
            return plan.imports(scope) != service && service in plan.targets(scope)
        }
        val bindings = store.bindings(profile).toMutableList()
        val scoped = allTitles.filter { isParallel(it) }.map { local ->
            local.copy(resolved = enrichTitle(local.resolved, service, snapshot, bindings))
        }
        if (scoped.isEmpty()) return
        autoBind(profile, scoped, service, snapshot, bindings)
        val localBindings = bindings.filter { it.service == service }
        for (binding in localBindings) {
            val local = scoped.firstOrNull { it.titleKey == binding.titleKey } ?: continue
            if (!isParallel(local)) continue
            if (trackKindOf(local.kind) !in caps.kinds) continue
            val remote = snapshotItemFor(snapshot, binding)
                ?: snapshot.items.firstOrNull {
                    it.bucket == binding.bucket &&
                        filmAwareCompatible(local.kind, local.titleKey, it.kind, service) &&
                        idsMatch(local.resolved.ids, it.ids)
                }
            if (remote == null && !binding.manual && !binding.canPushToComputedEntry()) continue
            val mapping = mapLocalEntries(
                local, service, binding, snapshot,
                localBindings.filter { it.titleKey == local.titleKey }
            )
            val localState = localState(profile, mapping, service, storedResume = false).forCapabilities(caps)
            val targetState = (if (remote != null) remoteState(remote) else TrackingState())
                .forCapabilities(caps)
            val base = store.baseline(profile, binding.titleKey, service, binding.bucket)
                .forCapabilities(caps)
            val merged = TrackingMerge.mergeTarget(
                base, localState, targetState, service, binding.titleKey, binding.bucket
            )
            for (conflict in merged.conflicts) saveConflictIfNew(profile, conflict)

            val pendingIntents = store.pending(profile, service).map { it.intent }
            val direct = mutableListOf<PushCommand>()
            val deferred = mutableListOf<PushChange>()
            for (change in merged.push) {
                if (change.watched != null && trackKindOf(local.kind) !in caps.kinds) continue
                if (change.resumePercent != null && !caps.resume) continue
                if (change.status != null && !caps.status) continue
                val entry = mapping[change.key] ?: local.progress.firstOrNull()
                val ref = refFor(local, entry, binding, remote, service) ?: continue
                val command = commandForChange(ref, change)
                if (command == null) {
                    val marker = intentForChange(local, entry, change)
                    if (marker != null && pendingIntents.any { equivalent(it, marker) }) {
                        deferred += change
                    }
                    continue
                }
                val marker = intentForChange(local, entry, change)
                if (marker != null && pendingIntents.any { equivalent(it, marker) }) {
                    deferred += change
                } else {
                    direct += command
                }
            }

            var directOk = true
            if (direct.isNotEmpty()) {
                val serviceAuth = run.auth
                if (serviceAuth == null) {
                    directOk = false
                    run.fail("Nicht verbunden")
                } else {
                    val outcomes = try {
                        provider.push(serviceAuth, direct)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Throwable) {
                        run.fail(TrackingErrors.publicMessage(run.service, e))
                        directOk = false
                        emptyList()
                    }
                    if (outcomes.size != direct.size || outcomes.any { it.status != PushStatus.OK && it.status != PushStatus.DUPLICATE }) {
                        directOk = false
                        if (outcomes.isEmpty()) run.fail("Zielabgleich fehlgeschlagen")
                        else {
                            val bad = outcomes.firstOrNull { it.status != PushStatus.OK && it.status != PushStatus.DUPLICATE }
                            run.fail(bad?.message?.let { sanitizeText(it) } ?: "Zielabgleich fehlgeschlagen")
                        }
                    } else {
                        run.pushed += direct.size
                    }
                }
            }

            if (directOk) {
                val nextBase = if (deferred.isNotEmpty()) {
                    baselineWithDeferred(merged.nextBase, base, deferred)
                } else {
                    merged.nextBase
                }
                store.saveBaseline(profile, binding.titleKey, service, binding.bucket, nextBase)
            }
        }
    }

    private suspend fun drainOutbox(profile: String, plan: TrackingPlan, run: ServiceRun) {
        val service = run.service
        val provider = run.provider
        val rows = store.pending(profile, service).sortedBy { it.id }
        val batch = ArrayList<PendingPush>()
        var authRefreshed = false
        suspend fun sendItems(items: List<PendingPush>) {
            val tracker = provider
            if (items.isEmpty() || tracker == null) return
            // One provider call per title: a failure or auth error for one title must
            // not mark already sent changes of other titles for another attempt.
            for ((_, group) in items.groupBy { it.command.ref }) {
                val groupAuth = run.auth ?: return
                var outcomes = pushBatch(tracker, service, groupAuth, group.map { it.command })
                val authIndices = group.indices.filter { outcomes[it].status == PushStatus.AUTH }
                if (authIndices.isNotEmpty() && !authRefreshed) {
                    authRefreshed = true
                    val refreshed = auth.refresh(profile, service)
                    if (refreshed != null) {
                        run.auth = refreshed
                        val retried = pushBatch(
                            tracker, service, refreshed,
                            authIndices.map { group[it].command }
                        )
                        val next = outcomes.toMutableList()
                        for ((slot, index) in authIndices.withIndex()) {
                            next[index] = retried.getOrNull(slot) ?: PushOutcome(PushStatus.RETRY)
                        }
                        outcomes = next
                    }
                }
                for ((index, item) in group.withIndex()) {
                    applyPushOutcome(profile, run, item, outcomes[index])
                }
            }
        }
        suspend fun flushBatch() {
            if (batch.isEmpty()) return
            val items = batch.toList()
            batch.clear()
            sendItems(items)
        }
        for (row in rows) {
            val intent = row.intent
            val scope = scopeOf(intent.kind)
            if (service !in plan.targets(scope)) {
                store.updateOutbox(row.id, OutboxState.SKIPPED, 0L, null)
                continue
            }
            if (!run.available || provider == null) continue
            if (row.nextAttemptAt > now()) continue
            val serviceAuth = run.auth
            if (serviceAuth == null) continue

            val title = resolver.resolveTitle(profile, intent.kind, intent.titleKey, intent.title, intent.source)
            if (title == null) {
                store.updateOutbox(row.id, OutboxState.NEEDS_BINDING, row.nextAttemptAt, "Zuordnung fehlt")
                run.fail("Zuordnung fehlt")
                continue
            }
            val target = deliveredTarget(
                profile, title, service, intent.season, intent.number, run.snapshot
            )
            if (target == null) {
                store.updateOutbox(row.id, OutboxState.NEEDS_BINDING, row.nextAttemptAt, "Zuordnung fehlt")
                run.fail("Zuordnung fehlt")
                continue
            }
            if (target.ref.kind !in provider.capabilities.kinds) {
                store.updateOutbox(row.id, OutboxState.SKIPPED, row.nextAttemptAt, null)
                continue
            }
            if (intent is TrackingIntent.Playback && !provider.capabilities.resume) {
                store.updateOutbox(row.id, OutboxState.SKIPPED, row.nextAttemptAt, null)
                continue
            }
            if (intent is TrackingIntent.Status && !provider.capabilities.status) {
                store.updateOutbox(row.id, OutboxState.SKIPPED, row.nextAttemptAt, null)
                continue
            }
            if (blockedByConflict(profile, service, title.titleKey, target.ref.bucket, target.key, intent)) {
                continue
            }
            if (service != plan.imports(scope)) {
                val conflict = targetSafetyConflict(profile, service, run.snapshot, title.titleKey, target, intent)
                if (conflict != null) {
                    saveConflictIfNew(profile, conflict)
                    store.updateOutbox(row.id, OutboxState.SKIPPED, row.nextAttemptAt, "Konflikt")
                    continue
                }
            }
            val command = commandForIntent(profile, title, target, intent)
            if (command == null) {
                store.updateOutbox(row.id, OutboxState.FAILED, row.nextAttemptAt, "Ungültig")
                run.fail("Ungültig")
                continue
            }
            val item = PendingPush(row, title, target, intent, command)
            if (service != plan.imports(scope)) {
                // Safety checks for parallel targets depend on earlier pushes, so
                // these rows keep the sequential order and per-row baseline.
                flushBatch()
                sendItems(listOf(item))
            } else {
                batch += item
            }
        }
        flushBatch()
    }

    private suspend fun applyPushOutcome(
        profile: String,
        run: ServiceRun,
        item: PendingPush,
        outcome: PushOutcome
    ) {
        val row = item.row
        val title = item.title
        val target = item.target
        val intent = item.intent
        when (outcome.status) {
            PushStatus.OK, PushStatus.DUPLICATE -> {
                store.updateOutbox(row.id, OutboxState.SENT, 0L, null)
                updateBaselineAfterPush(profile, title, target, intent)
                run.pushed++
            }
            PushStatus.AUTH -> {
                store.updateOutbox(row.id, OutboxState.FAILED, row.nextAttemptAt, "Anmeldung erneuern")
                run.fail("Anmeldung erneuern")
            }
            PushStatus.RATE_LIMIT -> {
                val delayMs = outcome.retryAfterMs ?: 300_000L
                val message = outcome.message?.let { sanitizeText(it) } ?: "Zu viele Anfragen"
                store.updateOutbox(row.id, OutboxState.PENDING, now() + delayMs, message)
                run.fail(message)
            }
            PushStatus.RETRY -> {
                val message = outcome.message?.let { sanitizeText(it) } ?: "Netzwerkfehler"
                store.updateOutbox(
                    row.id, OutboxState.PENDING,
                    now() + TrackingOutboxPolicy.retryDelayMs(row.attempts), message
                )
                run.fail(message)
            }
            PushStatus.NOT_FOUND -> {
                store.updateOutbox(row.id, OutboxState.FAILED, row.nextAttemptAt, "Nicht gefunden")
                run.fail("Nicht gefunden")
            }
            PushStatus.INVALID -> {
                val message = outcome.message?.let { sanitizeText(it) } ?: "Ungültig"
                store.updateOutbox(row.id, OutboxState.FAILED, row.nextAttemptAt, message)
                run.fail(message)
            }
        }
    }

    private suspend fun pushBatch(
        provider: TrackerProvider,
        service: TrackingService,
        serviceAuth: TrackerAuth,
        commands: List<PushCommand>
    ): List<PushOutcome> {
        if (commands.isEmpty()) return emptyList()
        return try {
            val outcomes = provider.push(serviceAuth, commands)
            if (outcomes.size == commands.size) outcomes
            else List(commands.size) { index ->
                outcomes.getOrNull(index) ?: PushOutcome(PushStatus.RETRY)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: TrackingApiException) {
            val outcome = when (e.status) {
                401 -> PushOutcome(PushStatus.AUTH)
                429 -> PushOutcome(PushStatus.RATE_LIMIT, e.retryAfterSeconds?.times(1000L), "Zu viele Anfragen")
                404 -> PushOutcome(PushStatus.NOT_FOUND)
                400, 422 -> PushOutcome(PushStatus.INVALID)
                else -> PushOutcome(PushStatus.RETRY, null, TrackingErrors.publicMessage(service, e))
            }
            List(commands.size) { outcome }
        } catch (e: Throwable) {
            val outcome = PushOutcome(PushStatus.RETRY, null, TrackingErrors.publicMessage(service, e))
            List(commands.size) { outcome }
        }
    }

    private suspend fun blockedByConflict(
        profile: String,
        service: TrackingService,
        titleKey: String,
        bucket: String,
        key: MediaKey,
        intent: TrackingIntent
    ): Boolean {
        val fields = intentFields(intent)
        val open = store.conflicts(profile).first()
        return open.any { conflict ->
            val fieldMatches = if (conflict.field == MergeField.STATUS.name) {
                conflict.field in fields && conflict.mediaKey == null
            } else {
                conflict.field in fields && conflict.mediaKey == key
            }
            conflict.resolvedAt == null &&
                conflict.service == service &&
                conflict.titleKey == titleKey &&
                conflict.bucket == bucket &&
                fieldMatches
        }
    }

    private suspend fun targetSafetyConflict(
        profile: String,
        service: TrackingService,
        snapshot: RemoteSnapshot?,
        titleKey: String,
        target: TrackingTarget,
        intent: TrackingIntent
    ): ConflictSpec? {
        val binding = store.bindings(profile).firstOrNull {
            it.service == service && it.titleKey == titleKey && it.bucket == target.ref.bucket
        } ?: return null
        val item = snapshotItemFor(snapshot, binding) ?: snapshot?.items?.firstOrNull {
            it.bucket == binding.bucket && idsMatch(target.ref.ids, it.ids)
        } ?: return null
        val base = store.baseline(profile, binding.titleKey, service, binding.bucket)
        val targetState = remoteState(item)
        val key = target.key
        return when (intent) {
            is TrackingIntent.Watch -> {
                val baseV = key in base.watched
                val targetV = key in targetState.watched
                if (targetV != baseV && !targetV) {
                    ConflictSpec(service, titleKey, binding.bucket, key, MergeField.WATCHED, "true", targetV.toString())
                } else null
            }
            is TrackingIntent.Unwatch -> {
                val baseV = key in base.watched
                val targetV = key in targetState.watched
                if (targetV != baseV && targetV) {
                    ConflictSpec(service, titleKey, binding.bucket, key, MergeField.WATCHED, "false", targetV.toString())
                } else null
            }
            is TrackingIntent.Playback -> {
                if (intent.signal == PlaybackSignal.STOP) {
                    val baseV = key in base.watched
                    val targetV = key in targetState.watched
                    if (targetV != baseV && !targetV) {
                        ConflictSpec(service, titleKey, binding.bucket, key, MergeField.WATCHED, "true", targetV.toString())
                    } else null
                } else {
                    val baseV = base.resume[key]
                    val targetV = targetState.resume[key]
                    if (targetV != baseV && targetV != intent.percent) {
                        ConflictSpec(
                            service, titleKey, binding.bucket, key, MergeField.RESUME,
                            intent.percent.toString(), targetV?.toString().orEmpty()
                        )
                    } else null
                }
            }
            is TrackingIntent.Status -> {
                val baseV = base.status
                val targetV = targetState.status
                if (targetV != baseV && targetV != intent.status) {
                    ConflictSpec(service, titleKey, binding.bucket, null, MergeField.STATUS, intent.status.name, targetV.name)
                } else null
            }
        }
    }

    private suspend fun commandForIntent(
        profile: String,
        title: TrackingTitle,
        target: TrackingTarget,
        intent: TrackingIntent
    ): PushCommand? {
        val service = target.service
        return when (intent) {
            is TrackingIntent.Watch -> {
                if (service == TrackingService.MAL) {
                    malWatchedCommand(profile, title, target, intent.at, watched = true)
                } else PushCommand.Watched(target.ref, target.key, intent.at)
            }
            is TrackingIntent.Unwatch -> {
                if (service == TrackingService.MAL) {
                    malWatchedCommand(profile, title, target, intent.at, watched = false)
                } else PushCommand.Unwatched(target.ref, target.key)
            }
            is TrackingIntent.Playback -> PushCommand.Playback(
                target.ref, target.key, intent.signal, intent.percent.coerceIn(0, 100),
                intent.signal == PlaybackSignal.STOP
            )
            is TrackingIntent.Status -> PushCommand.Status(target.ref, intent.status)
        }
    }

    private suspend fun malWatchedCommand(
        profile: String,
        title: TrackingTitle,
        target: TrackingTarget,
        at: Long,
        watched: Boolean
    ): PushCommand? {
        val keys = malWatchedKeys(profile, title, target.ref.bucket)
        val prefix = MalTracker.contiguousPrefix(keys)
        if (prefix <= 0) {
            return if (watched) null else PushCommand.Unwatched(target.ref, target.key)
        }
        return PushCommand.Watched(target.ref, target.key, at, count = prefix)
    }

    private suspend fun malWatchedKeys(
        profile: String,
        title: TrackingTitle,
        bucket: String
    ): Set<MediaKey> {
        val result = linkedSetOf<MediaKey>()
        val bindings = store.bindings(profile)
        val snapshot = store.remote(profile, TrackingService.MAL)
        for (entry in libraryPort.progress(profile)) {
            if (!entry.finished) continue
            val identity = progressIdentity(entry) ?: continue
            val localTitle = if (identity.titleKey == title.titleKey &&
                identity.kind == title.kind && identity.source == title.source
            ) {
                title
            } else {
                resolver.resolveTitle(
                    profile, identity.kind, identity.titleKey, identity.title, identity.source
                ) ?: continue
            }
            val target = deliveredTarget(
                profile, localTitle, TrackingService.MAL, entry.season, entry.number, snapshot, bindings
            ) ?: continue
            if (target.ref.bucket == bucket) result += target.key
        }
        return result
    }

    private suspend fun updateBaselineAfterPush(
        profile: String,
        title: TrackingTitle,
        target: TrackingTarget,
        intent: TrackingIntent
    ) {
        val service = target.service
        val base = store.baseline(profile, title.titleKey, service, target.ref.bucket)
        val next = when (intent) {
            is TrackingIntent.Watch -> base.copy(watched = base.watched + target.key)
            is TrackingIntent.Unwatch -> base.copy(watched = base.watched - target.key)
            is TrackingIntent.Playback -> when (intent.signal) {
                PlaybackSignal.STOP -> base.copy(
                    watched = base.watched + target.key,
                    resume = base.resume - target.key
                )
                PlaybackSignal.START, PlaybackSignal.PAUSE -> {
                    val percent = intent.percent.coerceIn(0, 100)
                    if (percent > 0) base.copy(resume = base.resume + (target.key to percent))
                    else base.copy(resume = base.resume - target.key)
                }
            }
            is TrackingIntent.Status -> base.copy(status = intent.status)
        }
        store.saveBaseline(profile, title.titleKey, service, target.ref.bucket, next)
    }

    private suspend fun saveConflictIfNew(profile: String, spec: ConflictSpec): Long {
        val existing = store.conflicts(profile).first().firstOrNull { conflict ->
            conflict.resolvedAt == null &&
                conflict.service == spec.service &&
                conflict.titleKey == spec.titleKey &&
                conflict.bucket == spec.bucket &&
                conflict.mediaKey == spec.key &&
                conflict.field == spec.field.name
        }
        if (existing != null) return existing.id
        return store.saveConflict(
            profile,
            TrackingConflict(
                id = 0,
                service = spec.service,
                titleKey = spec.titleKey,
                bucket = spec.bucket,
                mediaKey = spec.key,
                field = spec.field.name,
                localValue = spec.localValue,
                remoteValue = spec.remoteValue
            )
        )
    }

    suspend fun resolveConflict(profile: String, conflictId: Long, chooseLocal: Boolean) {
        val plan = TrackingSelection.plan(configForProfile(profile))
        if (!plan.active) return
        val conflict = store.conflict(profile, conflictId) ?: return
        if (conflict.resolvedAt != null) return
        val context = conflictContext(profile, conflict)
        if (chooseLocal) {
            if (context == null) return
            if (conflict.service !in plan.targets(scopeOf(context.kind))) return
            val title = context.title
            val intent = when (conflict.field) {
                MergeField.WATCHED.name -> when (conflict.localValue.trim().lowercase()) {
                    "true" -> TrackingIntent.Watch(
                        title.titleKey, context.kind, title.title, context.source,
                        context.season, context.number, context.episodeKey, newId(), now()
                    )
                    "false" -> TrackingIntent.Unwatch(
                        title.titleKey, context.kind, title.title, context.source,
                        context.season, context.number, context.episodeKey, newId(), now()
                    )
                    else -> null
                }
                MergeField.RESUME.name -> {
                    val percent = conflict.localValue.trim().toIntOrNull()
                        ?: if (conflict.localValue.isBlank()) 0 else null
                    if (percent == null) null else TrackingIntent.Playback(
                        title.titleKey, context.kind, title.title, context.source,
                        context.season, context.number, context.episodeKey, newId(), now(),
                        PlaybackSignal.PAUSE, percent.coerceIn(0, 100)
                    )
                }
                MergeField.STATUS.name -> {
                    val status = WatchStatus.entries.firstOrNull { it.name == conflict.localValue.trim() }
                    if (status == null) null else TrackingIntent.Status(
                        title.titleKey, context.kind, title.title, context.source,
                        context.season, context.number, context.episodeKey, newId(), now(), status
                    )
                }
                else -> null
            } ?: return
            store.enqueue(profile, singleServicePlan(context.kind, conflict.service), intent)
            store.resolveConflict(profile, conflict.id, now())
        } else {
            if (context != null) applyRemoteConflict(profile, conflict, context)
            val key = conflict.mediaKey
            val base = store.baseline(profile, conflict.titleKey, conflict.service, conflict.bucket)
            val next = when (conflict.field) {
                MergeField.WATCHED.name -> if (key == null) base else {
                    val watched = conflict.remoteValue.trim().lowercase() == "true"
                    base.copy(watched = if (watched) base.watched + key else base.watched - key)
                }
                MergeField.RESUME.name -> if (key == null) base else {
                    val percent = conflict.remoteValue.trim().toIntOrNull()
                    base.copy(
                        resume = if (percent != null && percent in 1..93) {
                            base.resume + (key to percent)
                        } else {
                            base.resume - key
                        }
                    )
                }
                MergeField.STATUS.name -> {
                    val status = WatchStatus.entries.firstOrNull { it.name == conflict.remoteValue.trim() }
                    if (status == null) base else base.copy(status = status)
                }
                else -> base
            }
            store.saveBaseline(profile, conflict.titleKey, conflict.service, conflict.bucket, next)
            store.resolveConflict(profile, conflict.id, now())
        }
    }

    private data class ConflictContext(
        val title: TrackingTitle,
        val kind: Kind,
        val source: SourceId,
        val season: Int,
        val number: Int,
        val episodeKey: String,
        val entry: ProgressEntry?
    )

    private suspend fun conflictContext(profile: String, conflict: TrackingConflict): ConflictContext? {
        val bindings = store.bindings(profile)
        val snapshot = store.remote(profile, conflict.service)
        for (entry in libraryPort.progress(profile)) {
            val identity = progressIdentity(entry) ?: continue
            if (identity.titleKey != conflict.titleKey) continue
            val title = resolver.resolveTitle(
                profile, identity.kind, identity.titleKey, identity.title, identity.source
            ) ?: continue
            val target = deliveredTarget(
                profile, title, conflict.service, entry.season, entry.number, snapshot, bindings
            ) ?: continue
            if (target.ref.bucket != conflict.bucket) continue
            if (conflict.mediaKey != null && target.key != conflict.mediaKey) continue
            return ConflictContext(
                title, identity.kind, identity.source, entry.season, entry.number, entry.url, entry
            )
        }
        for (watch in libraryPort.watchlist(profile)) {
            val source = runCatching { SourceId.valueOf(watch.source) }.getOrNull() ?: continue
            val kind = runCatching { Kind.valueOf(watch.kind) }.getOrNull() ?: continue
            val key = runCatching { Sources.byId(source).titleUrl(watch.url) }.getOrNull() ?: continue
            if (key != conflict.titleKey) continue
            val title = resolver.resolveTitle(profile, kind, key, watch.title, source) ?: continue
            val season = if (kind == Kind.MOVIE) 0 else 1
            val number = if (kind == Kind.MOVIE) 0 else 1
            val target = deliveredTarget(
                profile, title, conflict.service, season, number, snapshot, bindings
            ) ?: continue
            if (target.ref.bucket != conflict.bucket) continue
            if (conflict.mediaKey != null && target.key != conflict.mediaKey) continue
            return ConflictContext(title, kind, source, season, number, watch.url, null)
        }
        val binding = bindings.firstOrNull {
            it.service == conflict.service && it.titleKey == conflict.titleKey &&
                it.bucket == conflict.bucket
        } ?: return null
        val kind = binding.kind ?: return null
        val source = binding.source ?: return null
        val title = resolver.resolveTitle(profile, kind, binding.titleKey, binding.title, source)
            ?: return null
        val mediaKey = conflict.mediaKey
        val season = when {
            kind == Kind.MOVIE -> 0
            mediaKey?.season != null -> mediaKey.season
            else -> 1
        }
        val number = when {
            kind == Kind.MOVIE -> 0
            mediaKey?.number != null -> mediaKey.number
            else -> 1
        }
        return ConflictContext(title, kind, source, season, number, binding.titleKey, null)
    }

    private suspend fun applyRemoteConflict(
        profile: String,
        conflict: TrackingConflict,
        context: ConflictContext
    ) {
        val local = libraryPort.progress(profile)
        val entry = context.entry?.let { e -> local.firstOrNull { it.key == e.key } ?: e }
            ?: local.firstOrNull { it.url == context.episodeKey }
        when (conflict.field) {
            MergeField.WATCHED.name -> {
                val watched = conflict.remoteValue.trim().lowercase() == "true"
                if (watched) {
                    if (entry != null) {
                        val duration = if (entry.durationMs > 0) entry.durationMs else 1L
                        libraryPort.saveRemote(
                            profile,
                            listOf(entry.copy(positionMs = maxOf(duration, 1L), durationMs = duration, updatedAt = now()))
                        )
                    }
                } else if (entry != null) {
                    libraryPort.removeRemote(profile, setOf(entry.key))
                }
            }
            MergeField.RESUME.name -> {
                val percent = conflict.remoteValue.trim().toIntOrNull()
                if (entry != null) {
                    if (percent != null && percent in 1..93 && entry.durationMs > 0) {
                        val pos = (entry.durationMs * percent / 100L).coerceAtLeast(1L)
                        libraryPort.saveRemote(profile, listOf(entry.copy(positionMs = pos, updatedAt = now())))
                    } else if (!entry.finished) {
                        libraryPort.removeRemote(profile, setOf(entry.key))
                    }
                }
            }
            MergeField.STATUS.name -> Unit
        }
    }

    suspend fun applyRemoteToEpisodes(
        profile: String,
        titleKey: String,
        kind: Kind,
        title: String,
        source: SourceId,
        episodes: List<Episode>,
        refreshRemote: Boolean = false
    ): Int {
        val config = configForProfile(profile)
        val plan = TrackingSelection.plan(config)
        if (!plan.active) return 0
        val scope = scopeOf(kind)
        val service = plan.imports(scope) ?: return 0
        val hasEmbeddedFilms = kind != Kind.MOVIE && episodes.any {
            it.season <= 0 && it.number > 0
        }
        val resolvedTitle = resolver.resolveTitle(profile, kind, titleKey, title, source)
        if (resolvedTitle == null && !hasEmbeddedFilms) return 0
        val stored = store.remote(profile, service)
        if (stored == null && !refreshRemote) return 0
        val snapshot = if (refreshRemote && resolvedTitle != null) {
            refreshSnapshotForTitle(
                profile, resolvedTitle, kind, service,
                stored ?: RemoteSnapshot(service, emptyList(), 0L)
            )
        } else stored ?: RemoteSnapshot(service, emptyList(), 0L)
        val baseTitleKey = resolvedTitle?.titleKey ?: titleKey
        val onlyEmbeddedFilms = kind != Kind.MOVIE && episodes.isNotEmpty() &&
            episodes.all { it.season <= 0 && it.number > 0 }
        var bindings = if (resolvedTitle != null && !onlyEmbeddedFilms) {
            store.bindings(profile).filter {
                it.service == service && it.titleKey == resolvedTitle.titleKey
            }
        } else emptyList()
        var workingTitle = resolvedTitle?.let {
            enrichTitle(it, service, snapshot, bindings)
        }
        if (workingTitle != null && bindings.isEmpty() && !onlyEmbeddedFilms) {
            // Opening a detail page is the moment the episodes are known. Find
            // the remote title now, even when it is not in progress or on the
            // watchlist, and import its watched state below.
            bindings = autoBindForTitle(
                profile, workingTitle, kind, title, source, service, snapshot, episodes
            )
            workingTitle = enrichTitle(workingTitle, service, snapshot, bindings)
        }
        var changed = 0
        for (episode in episodes) {
            val embeddedFilm = kind != Kind.MOVIE && episode.season <= 0 && episode.number > 0
            val episodeKind = if (embeddedFilm) TrackingKeys.filmKind(kind) else kind
            val localTitle: TrackingTitle
            var localBindings: List<TrackingBinding>
            if (embeddedFilm) {
                val filmName = episode.title.ifBlank { title }
                val filmKey = if (TrackingKeys.isFilmKey(baseTitleKey)) baseTitleKey
                else TrackingKeys.filmKey(baseTitleKey, episode.number)
                localTitle = resolver.resolveTitle(
                    profile, episodeKind, filmKey, filmName, source
                ) ?: continue
                localBindings = store.bindings(profile).filter {
                    it.service == service && it.titleKey == filmKey
                }
                if (localBindings.isEmpty()) {
                    localBindings = autoBindForTitle(
                        profile, localTitle, episodeKind, filmName, source, service,
                        snapshot, listOf(episode)
                    )
                }
                if (localBindings.isEmpty()) continue
            } else {
                localTitle = workingTitle ?: continue
                localBindings = bindings
                if (localBindings.isEmpty()) continue
            }
            var target = deliveredTarget(
                profile, localTitle, service, episode.season, episode.number,
                snapshot, localBindings
            )
            if (target == null && !embeddedFilm && kind == Kind.ANIME &&
                service == TrackingService.SIMKL
            ) {
                // A Simkl-only anime has absolute episode numbers. Map the
                // local episode without a MAL entry when the IDs allow it.
                for (binding in localBindings) {
                    val item = snapshotItemFor(snapshot, binding) ?: continue
                    val ids = binding.remoteIds ?: continue
                    val key = simklEntryKey(
                        item, localTitle, episode.season, episode.number, snapshot
                    ) ?: continue
                    target = TrackingTarget(
                        service,
                        RemoteRef(TrackKind.ANIME, ids, binding.bucket, item.title, item.year),
                        key
                    )
                    break
                }
                if (target == null && localBindings.size == 1) {
                    val binding = localBindings.single()
                    val item = snapshotItemFor(snapshot, binding)
                    val ids = binding.remoteIds
                    val absolute = resolver.absoluteEpisode(localTitle, episode.season, episode.number)
                    if (item != null && ids != null && absolute != null) {
                        target = TrackingTarget(
                            service,
                            RemoteRef(TrackKind.ANIME, ids, binding.bucket, item.title, item.year),
                            MediaKey(null, absolute)
                        )
                    }
                }
            }
            val resolvedTarget = target ?: continue
            val binding = localBindings.firstOrNull { it.bucket == resolvedTarget.ref.bucket }
                ?: (if (embeddedFilm) localBindings.firstOrNull() else null)
                ?: continue
            val item = snapshotItemFor(snapshot, binding) ?: snapshot.items.firstOrNull {
                it.bucket == binding.bucket && idsMatch(resolvedTarget.ref.ids, it.ids)
            } ?: continue
            val allProgress = libraryPort.progress(profile)
            val existing = allProgress.firstOrNull { it.key == episode.url }
                ?: allProgress.firstOrNull { it.url == episode.url }
            if (existing?.finished == true) continue
            if (resolvedTarget.key in item.watched) {
                val watchedAt = item.watchedAt[resolvedTarget.key]?.takeIf { it > 0 } ?: now()
                if (existing != null &&
                    existing.positionMs >= LibraryLogic.MIN_PROGRESS_MS &&
                    existing.updatedAt >= watchedAt
                ) continue
                val base = existing ?: ProgressEntry(
                    key = episode.url, title = episode.title, showTitle = title, url = episode.url,
                    source = source.name, kind = kind.name, season = episode.season, number = episode.number
                )
                val duration = if (base.durationMs > 0) base.durationMs else 1L
                val watchedEntry = base.copy(
                    positionMs = maxOf(duration, 1L),
                    durationMs = duration,
                    updatedAt = watchedAt
                )
                if (existing == watchedEntry) continue
                libraryPort.saveRemote(profile, listOf(watchedEntry))
                changed++
                continue
            }
            val resume = item.resume.firstOrNull { it.key == resolvedTarget.key }
            if (resume != null && resume.percent in 1..93) {
                val localTooFar = existing != null &&
                    existing.positionMs >= LibraryLogic.MIN_PROGRESS_MS
                if (!localTooFar && store.resumePercent(profile, episode.url) != resume.percent) {
                    store.saveResume(profile, episode.url, service, resume.percent, now())
                    changed++
                }
            }
        }
        return changed
    }

    private suspend fun refreshSnapshotForTitle(
        profile: String,
        title: TrackingTitle,
        kind: Kind,
        service: TrackingService,
        stored: RemoteSnapshot
    ): RemoteSnapshot {
        val provider = providers[service] ?: return stored
        val serviceAuth = auth.auth(profile, service) ?: return stored
        val trackKind = trackKindOf(kind)
        val refresh = try {
            provider.refreshTitle(serviceAuth, title, trackKind)
        } catch (e: TrackingApiException) {
            if (e.status != 401) return stored
            val renewed = auth.refresh(profile, service) ?: return stored
            try {
                provider.refreshTitle(renewed, title, trackKind)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                return stored
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return stored
        } ?: return stored
        val item = refresh.item
        val oldIndex = stored.items.indexOfFirst { candidate ->
            if (!filmAwareCompatible(kind, title.titleKey, candidate.kind, service)) {
                return@indexOfFirst false
            }
            if (item != null && candidate.remoteId == item.remoteId) return@indexOfFirst true
            if (idsMatch(title.ids, candidate.ids)) return@indexOfFirst true
            if (item != null && idsMatch(item.ids, candidate.ids)) return@indexOfFirst true
            titleScore(title.title, title.year, candidate) > 0
        }
        val old = stored.items.getOrNull(oldIndex)
        val items = stored.items.toMutableList()
        if (oldIndex >= 0) items.removeAt(oldIndex)
        if (item != null) {
            // The live lookup echoes only the IDs we sent. Keep IDs and the
            // resume state that only the full sync snapshot had.
            val ids = if (old != null) mergeTrackingIds(old.ids, item.ids) else item.ids
            val bucket = if (kind == Kind.ANIME && ids.mal != null) {
                "mal:${ids.mal}"
            } else item.bucket
            val resume = if (item.resume.isEmpty()) old?.resume.orEmpty() else item.resume
            val tvdb = if (item.tvdbEpisodes.isEmpty()) {
                old?.tvdbEpisodes.orEmpty()
            } else item.tvdbEpisodes
            val seasons = if (item.mappedTvdbSeasons.isEmpty()) {
                old?.mappedTvdbSeasons.orEmpty()
            } else item.mappedTvdbSeasons
            val covered = if (item.coveredSeasons.isEmpty()) {
                old?.coveredSeasons.orEmpty()
            } else item.coveredSeasons
            items += item.copy(
                ids = ids, bucket = bucket, resume = resume,
                tvdbEpisodes = tvdb, mappedTvdbSeasons = seasons,
                coveredSeasons = covered
            )
        }
        val next = stored.copy(items = items, fetchedAt = now())
        store.saveRemote(profile, next)
        return next
    }

    private suspend fun autoBindForTitle(
        profile: String,
        title: TrackingTitle,
        kind: Kind,
        localTitle: String,
        source: SourceId,
        service: TrackingService,
        snapshot: RemoteSnapshot,
        episodes: List<Episode> = emptyList()
    ): List<TrackingBinding> {
        val all = store.bindings(profile).toMutableList()
        val name = localTitle.ifBlank { title.title }
        val bindingTitle = title.title.ifBlank { localTitle }
        var added = false
        for (episode in episodes) {
            if (kind != Kind.MOVIE && episode.season <= 0 && episode.number <= 0) continue
            val match = matchEpisode(
                title, kind, service, episode.season, episode.number, snapshot,
                all.filter { it.service == service && it.titleKey == title.titleKey }
            ) ?: continue
            if (putAutoBinding(
                    profile, title.titleKey, kind, source, bindingTitle,
                    service, match.item, match.key, all
                ) != null
            ) {
                added = true
            }
        }
        val current = all.filter { it.service == service && it.titleKey == title.titleKey }
        if (!added && current.isEmpty()) {
            // Only items from the remote account count. A catalog search hit would
            // create bindings for titles the user does not track.
            val matched = snapshot.items.firstOrNull { remote ->
                filmAwareCompatible(kind, title.titleKey, remote.kind, service) &&
                    idsMatch(title.ids, remote.ids)
            } ?: bestTitleItem(name, title.year, kind, service, snapshot.items)
            if (matched != null) {
                putAutoBinding(
                    profile, title.titleKey, kind, source, bindingTitle,
                    service, matched, null, all
                )
            }
        }
        return store.bindings(profile).filter {
            it.service == service && it.titleKey == title.titleKey
        }
    }

    suspend fun searchForBinding(
        profile: String,
        service: TrackingService,
        query: String,
        kind: TrackKind
    ): List<RemoteItem> {
        val config = configForProfile(profile)
        val plan = TrackingSelection.plan(config)
        if (!plan.active) return emptyList()
        val scope = if (kind == TrackKind.ANIME) MediaScope.ANIME else MediaScope.VIDEO
        if (service !in plan.targets(scope)) return emptyList()
        val provider = providers[service] ?: return emptyList()
        if (kind !in provider.capabilities.kinds) return emptyList()
        val serviceAuth = auth.auth(profile, service) ?: return emptyList()
        return provider.search(serviceAuth, query, kind).filter(::bindable)
    }

    suspend fun bindManually(
        profile: String,
        service: TrackingService,
        titleKey: String,
        kind: Kind,
        title: String,
        source: SourceId,
        remote: RemoteItem
    ): Boolean {
        val config = configForProfile(profile)
        val plan = TrackingSelection.plan(config)
        if (!plan.active) return false
        val scope = scopeOf(kind)
        if (service !in plan.targets(scope)) return false
        val provider = providers[service] ?: return false
        if (trackKindOf(kind) !in provider.capabilities.kinds) return false
        if (!bindable(remote)) return false
        val resolved = resolver.resolveTitle(profile, kind, titleKey, title, source) ?: return false
        val numbering = if (kind == Kind.ANIME && (
                remote.bucket.startsWith("mal:") ||
                    remote.bucket.startsWith("simkl:") ||
                    remote.watched.any { it.season == null } ||
                    remote.resume.any { it.key.season == null }
                )
        ) "ANIME_ABSOLUTE" else "STANDARD"
        val previous = store.bindings(profile).filter {
            it.titleKey == resolved.titleKey && it.service == service
        }
        for (old in previous) {
            store.deleteBinding(profile, resolved.titleKey, service, old.bucket)
        }
        store.putBinding(
            TrackingBinding(
                profile = profile,
                titleKey = resolved.titleKey,
                service = service,
                bucket = remote.bucket,
                remoteId = remote.remoteId,
                manual = true,
                numbering = numbering,
                title = remote.title.ifBlank { resolved.title },
                updatedAt = now(),
                kind = kind,
                source = source,
                remoteKind = remote.kind,
                remoteIds = remote.ids
            )
        )
        // A manual binding can clear open "Zuordnung fehlt" rows. Start the
        // sync right away, outside the screen that saved the binding.
        onBindingSaved(profile, service, resolved.titleKey)
        return true
    }

    suspend fun resumePercent(profile: String, episodeKey: String): Int? =
        store.resumePercent(profile, episodeKey)

    suspend fun consumeResume(profile: String, episodeKey: String) =
        store.consumeResume(profile, episodeKey)

    private suspend fun mapLocalEntries(
        local: LocalTitle,
        service: TrackingService,
        binding: TrackingBinding,
        snapshot: RemoteSnapshot? = null,
        titleBindings: List<TrackingBinding> = emptyList()
    ): Map<MediaKey, ProgressEntry> {
        val result = LinkedHashMap<MediaKey, ProgressEntry>()
        val item = snapshotItemFor(snapshot, binding)
        val allBindings = titleBindings.filter {
            it.service == service && it.titleKey == local.titleKey
        }.ifEmpty { listOf(binding) }
        val simklAnimeExplicit = local.kind == Kind.ANIME && service == TrackingService.SIMKL &&
            item != null && (item.tvdbEpisodes.isNotEmpty() || item.mappedTvdbSeasons.isNotEmpty())
        for (entry in local.progress) {
            val computed = resolver.target(local.resolved, service, entry.season, entry.number)
            val match = matchEpisode(
                local.resolved, local.kind, service, entry.season, entry.number,
                snapshot, allBindings
            )
            val key: MediaKey? = if (binding.manual) {
                val tvdbKey = if (local.kind == Kind.ANIME &&
                    service == TrackingService.SIMKL && item != null &&
                    entry.season > 0 && entry.number > 0
                ) {
                    simklEntryKey(item, local.resolved, entry.season, entry.number, snapshot)
                } else null
                val coveredKey = if (local.kind == Kind.ANIME &&
                    service == TrackingService.SIMKL && item != null &&
                    entry.season > 0 && entry.number > 0 && item.coversSeason(entry.season)
                ) {
                    keyForCoveredItem(
                        item, local.resolved, local.kind, service,
                        entry.season, entry.number, computed
                    )
                } else null
                computed?.takeIf { it.ref.bucket == binding.bucket }?.key
                    ?: tvdbKey
                    ?: coveredKey
                    ?: manualKey(local.kind, entry.season, entry.number, binding)
                    ?: animeFallbackKey(
                        local.resolved, service, entry.season, entry.number, binding,
                        item?.episodeCount
                    )
            } else if (match != null) {
                if (match.item.remoteId != binding.remoteId) {
                    null
                } else {
                    val allowed = match.explicit || !simklAnimeExplicit ||
                        item?.coversSeason(entry.season) == true
                    if (allowed) match.key else null
                }
            } else {
                val itemIds = item?.ids ?: binding.remoteIds ?: local.resolved.ids
                val splitSiblings = snapshot?.items?.any { other ->
                    other.remoteId != binding.remoteId &&
                        filmAwareCompatible(local.kind, local.titleKey, other.kind, service) &&
                        sharesAnyId(itemIds, other.ids)
                } == true
                val fallbackAllowed = !simklAnimeExplicit && !splitSiblings
                if (fallbackAllowed && computed != null && computed.ref.bucket == binding.bucket) {
                    computed.key
                } else null
            }
            if (key == null) continue
            val old = result[key]
            if (old == null || entry.updatedAt >= old.updatedAt) result[key] = entry
        }
        return result
    }

    private suspend fun deliveredTarget(
        profile: String,
        title: TrackingTitle,
        service: TrackingService,
        season: Int,
        number: Int,
        snapshot: RemoteSnapshot?,
        bindings: List<TrackingBinding>? = null
    ): TrackingTarget? {
        val all = bindings ?: store.bindings(profile)
        val forTitle = all.filter { it.service == service && it.titleKey == title.titleKey }
        val workingTitle = enrichTitle(title, service, snapshot, forTitle)
        val computed = resolver.target(workingTitle, service, season, number)
        val match = if (forTitle.any { it.manual }) null else {
            matchEpisode(workingTitle, workingTitle.kind, service, season, number, snapshot, forTitle)
        }
        if (match != null) {
            val binding = forTitle.firstOrNull { it.remoteId == match.item.remoteId }
            val bucket = binding?.bucket ?: match.item.bucket
            val ref = RemoteRef(
                match.item.kind, match.item.ids, bucket,
                match.item.title.ifBlank { binding?.title.orEmpty() }.ifBlank { workingTitle.title },
                match.item.year ?: workingTitle.year
            )
            return TrackingTarget(service, ref, match.key)
        }
        if (forTitle.isEmpty()) return computed
        val candidates = forTitle.filter { it.manual }.ifEmpty { forTitle }
        val binding = candidates.firstOrNull { it.bucket == computed?.ref?.bucket }
            ?: candidates.singleOrNull()?.takeIf { computed == null || it.manual }
            ?: return computed
        val item = snapshotItemFor(snapshot, binding) ?: snapshot?.items?.firstOrNull {
            it.bucket == binding.bucket && computed != null && idsMatch(computed.ref.ids, it.ids)
        }
        val computedKey = computed?.takeIf { it.ref.bucket == binding.bucket }?.key
        val tvdbKey = if (item != null && workingTitle.kind == Kind.ANIME &&
            service == TrackingService.SIMKL
        ) {
            simklEntryKey(item, workingTitle, season, number, snapshot)
        } else null
        val coveredKey = if (item != null && workingTitle.kind == Kind.ANIME &&
            service == TrackingService.SIMKL && item.coversSeason(season)
        ) {
            keyForCoveredItem(item, workingTitle, workingTitle.kind, service, season, number, computed)
        } else null
        val key = computedKey
            ?: tvdbKey
            ?: coveredKey
            ?: manualKey(workingTitle.kind, season, number, binding)
            ?: animeFallbackKey(workingTitle, service, season, number, binding, item?.episodeCount)
            ?: return computed?.takeIf { it.ref.bucket == binding.bucket }
        val kind = item?.kind ?: binding.remoteKind ?: computed?.ref?.kind
        val ids = item?.ids ?: binding.remoteIds ?: computed?.ref?.ids
        if (kind == null || ids == null) {
            return computed?.takeIf { it.ref.bucket == binding.bucket }
        }
        val text = item?.title?.ifBlank { binding.title }?.ifBlank { workingTitle.title }
            ?: workingTitle.title
        val ref = RemoteRef(kind, ids, binding.bucket, text, item?.year ?: workingTitle.year)
        return TrackingTarget(service, ref, key)
    }

    // A manual binding from a Simkl search result can use "simkl:<id>" while the
    // synced anime entry uses "mal:<id>". The remote ID stays the same.
    private fun snapshotItemFor(snapshot: RemoteSnapshot?, binding: TrackingBinding): RemoteItem? {
        val items = snapshot?.items ?: return null
        return items.firstOrNull { it.remoteId == binding.remoteId && it.bucket == binding.bucket }
            ?: items.firstOrNull { it.remoteId == binding.remoteId }
            ?: binding.remoteIds?.let { ids ->
                items.firstOrNull { it.bucket == binding.bucket && idsMatch(ids, it.ids) }
            }
    }

    private fun manualKey(
        kind: Kind,
        season: Int,
        number: Int,
        binding: TrackingBinding
    ): MediaKey? = when {
        kind == Kind.MOVIE -> MediaKey.MOVIE
        kind == Kind.SERIES && season > 0 && number > 0 -> MediaKey(season, number)
        kind == Kind.ANIME && (number <= 0 || season <= 0) ->
            if (binding.bucket.startsWith("mal:") || binding.bucket.startsWith("simkl:")) {
                MediaKey(null, 1)
            } else MediaKey.MOVIE
        else -> null
    }

    /**
     * Maps an anime episode when the MAL episode mapping is missing but the
     * binding already names the remote anime. Uses the absolute episode number
     * derived from the source seasons, like the import when opening a title.
     */
    private suspend fun animeFallbackKey(
        title: TrackingTitle,
        service: TrackingService,
        season: Int,
        number: Int,
        binding: TrackingBinding,
        episodeCount: Int? = null
    ): MediaKey? {
        if (title.kind != Kind.ANIME || season <= 0 || number <= 0) return null
        val animeBinding = binding.remoteKind == TrackKind.ANIME ||
            binding.bucket.startsWith("mal:") || binding.bucket.startsWith("simkl:")
        if (!animeBinding) return null
        when (service) {
            // Simkl anime episodes are flat absolute numbers for the bound item.
            TrackingService.SIMKL -> Unit
            // For MAL only when no MAL entry is known; with one, a later season
            // can be a separate MAL entry and the absolute number would be wrong.
            TrackingService.MAL -> if (title.malId != null) return null
            TrackingService.MDBLIST -> return null
        }
        val absolute = resolver.absoluteEpisode(title, season, number) ?: return null
        if (episodeCount != null && absolute > episodeCount) return null
        return MediaKey(null, absolute)
    }

    private fun TrackingState.forCapabilities(caps: TrackerCapabilities): TrackingState =
        copy(
            resume = if (caps.resume) resume else emptyMap(),
            status = if (caps.status) status else WatchStatus.UNKNOWN
        )

    private fun sourceHandlesKind(kind: TrackKind, service: TrackingService, scopes: Set<MediaScope>): Boolean =
        when (kind) {
            TrackKind.MOVIE -> MediaScope.VIDEO in scopes
            TrackKind.SHOW -> MediaScope.VIDEO in scopes ||
                (MediaScope.ANIME in scopes && service == TrackingService.MDBLIST)
            TrackKind.ANIME -> MediaScope.ANIME in scopes
        }

    private suspend fun localState(
        profile: String,
        mapping: Map<MediaKey, ProgressEntry>,
        service: TrackingService,
        storedResume: Boolean
    ): TrackingState {
        val watched = linkedSetOf<MediaKey>()
        val resume = linkedMapOf<MediaKey, Int>()
        for ((key, entry) in mapping) {
            if (entry.finished) {
                watched += key
                if (storedResume) store.consumeResume(profile, entry.url)
                continue
            }
            var percent: Int? = null
            if (entry.durationMs > 0 && entry.positionMs >= LibraryLogic.MIN_PROGRESS_MS) {
                val value = ((entry.positionMs.toDouble() / entry.durationMs) * 100.0)
                    .roundToInt().coerceIn(0, 100)
                if (value in 1..93) percent = value
            }
            if (percent == null && storedResume) {
                percent = store.remoteResumePercent(profile, entry.url, service)
                    ?.takeIf { it in 1..93 }
            }
            if (percent != null) resume[key] = percent
        }
        return TrackingState(watched, resume, WatchStatus.UNKNOWN)
    }

    private fun remoteState(item: RemoteItem): TrackingState = TrackingState(
        watched = item.watched,
        resume = item.resume.associate { it.key to it.percent.coerceIn(0, 100) },
        status = item.status ?: WatchStatus.UNKNOWN
    )

    private fun intentForChange(
        local: LocalTitle,
        entry: ProgressEntry?,
        change: PushChange
    ): TrackingIntent? {
        val season = entry?.season ?: 0
        val number = entry?.number ?: 0
        val episodeKey = entry?.url ?: local.watch?.url ?: local.titleKey
        return when {
            change.watched != null -> if (change.watched) {
                TrackingIntent.Watch(
                    local.titleKey, local.kind, local.titleText, local.source,
                    season, number, episodeKey, newId(), now()
                )
            } else {
                TrackingIntent.Unwatch(
                    local.titleKey, local.kind, local.titleText, local.source,
                    season, number, episodeKey, newId(), now()
                )
            }
            change.resumePercent != null -> TrackingIntent.Playback(
                local.titleKey, local.kind, local.titleText, local.source,
                season, number, episodeKey, newId(), now(),
                PlaybackSignal.PAUSE, change.resumePercent.coerceIn(0, 100)
            )
            change.status != null -> TrackingIntent.Status(
                local.titleKey, local.kind, local.titleText, local.source,
                season, number, episodeKey, newId(), now(), change.status
            )
            else -> null
        }
    }

    private fun commandForChange(ref: RemoteRef, change: PushChange): PushCommand? = when {
        change.watched != null -> if (change.watched) {
            PushCommand.Watched(ref, change.key, now())
        } else {
            PushCommand.Unwatched(ref, change.key)
        }
        change.resumePercent != null && change.resumePercent > 0 -> PushCommand.Playback(
            ref, change.key, PlaybackSignal.PAUSE, change.resumePercent.coerceIn(0, 100), false
        )
        change.status != null -> PushCommand.Status(ref, change.status)
        else -> null
    }

    private suspend fun refFor(
        local: LocalTitle,
        entry: ProgressEntry?,
        binding: TrackingBinding,
        remote: RemoteItem?,
        service: TrackingService
    ): RemoteRef? {
        val item = remote?.takeIf { it.bucket == binding.bucket || it.remoteId == binding.remoteId }
        if (item != null) {
            return RemoteRef(item.kind, item.ids, binding.bucket, item.title.ifBlank { local.titleText }, item.year)
        }
        val remoteKind = binding.remoteKind
        val remoteIds = binding.remoteIds
        if (remoteKind != null && remoteIds != null) {
            return RemoteRef(
                remoteKind, remoteIds, binding.bucket,
                binding.title.ifBlank { local.titleText }, local.resolved.year
            )
        }
        if (entry == null) return null
        return resolver.target(local.resolved, service, entry.season, entry.number)?.ref
    }

    private fun equivalent(a: TrackingIntent, b: TrackingIntent): Boolean {
        if (a::class != b::class) return false
        if (a.titleKey != b.titleKey || a.kind != b.kind || a.title != b.title ||
            a.source != b.source || a.season != b.season || a.number != b.number ||
            a.episodeKey != b.episodeKey
        ) return false
        return when (a) {
            is TrackingIntent.Watch, is TrackingIntent.Unwatch -> true
            is TrackingIntent.Playback -> b is TrackingIntent.Playback &&
                a.signal == b.signal && a.percent == b.percent
            is TrackingIntent.Status -> b is TrackingIntent.Status && a.status == b.status
        }
    }

    private fun baselineWithDeferred(
        next: TrackingState,
        old: TrackingState,
        deferred: List<PushChange>
    ): TrackingState {
        var watched = next.watched
        var resume = next.resume
        var status = next.status
        for (change in deferred) {
            if (change.watched != null) {
                watched = if (change.key in old.watched) watched + change.key else watched - change.key
            }
            if (change.resumePercent != null) {
                resume = if (change.key in old.resume) resume + (change.key to old.resume.getValue(change.key))
                else resume - change.key
            }
            if (change.status != null) status = old.status
        }
        return TrackingState(watched, resume, status)
    }

    private fun intentFields(intent: TrackingIntent): List<String> = when (intent) {
        is TrackingIntent.Watch, is TrackingIntent.Unwatch -> listOf(MergeField.WATCHED.name)
        is TrackingIntent.Playback -> if (intent.signal == PlaybackSignal.STOP) {
            listOf(MergeField.WATCHED.name, MergeField.RESUME.name)
        } else {
            listOf(MergeField.RESUME.name)
        }
        is TrackingIntent.Status -> listOf(MergeField.STATUS.name)
    }

    private fun singleServicePlan(kind: Kind, service: TrackingService): TrackingPlan {
        val scope = scopeOf(kind)
        return TrackingPlan(
            active = true,
            importSource = mapOf(scope to service),
            pushTargets = mapOf(scope to setOf(service))
        )
    }

    private fun numberingFor(kind: Kind, key: MediaKey?, item: RemoteItem): String {
        if (kind == Kind.ANIME && (
                key?.season == null ||
                    item.bucket.startsWith("mal:") ||
                    item.bucket.startsWith("simkl:") ||
                    item.watched.any { it.season == null } ||
                    item.resume.any { it.key.season == null }
                )
        ) return "ANIME_ABSOLUTE"
        return "STANDARD"
    }

    private fun kindCompatible(local: Kind, remote: TrackKind, service: TrackingService): Boolean =
        when (local) {
            Kind.MOVIE -> remote == TrackKind.MOVIE
            Kind.SERIES -> remote == TrackKind.SHOW
            Kind.ANIME -> when (service) {
                TrackingService.MAL, TrackingService.SIMKL -> remote == TrackKind.ANIME
                TrackingService.MDBLIST -> remote == TrackKind.SHOW || remote == TrackKind.ANIME
            }
        }

    private fun filmAwareCompatible(
        local: Kind,
        titleKey: String,
        remote: TrackKind,
        service: TrackingService
    ): Boolean {
        val animeFilm = local == Kind.ANIME && TrackingKeys.isFilmKey(titleKey)
        if (animeFilm && remote == TrackKind.MOVIE) return true
        return kindCompatible(local, remote, service)
    }

    private fun idsMatch(a: TrackingIds, b: TrackingIds): Boolean {
        val pairs: List<Pair<Any?, Any?>> = listOf(
            a.imdb?.takeIf { it.isNotBlank() } to b.imdb?.takeIf { it.isNotBlank() },
            a.tmdb to b.tmdb,
            a.tvdb to b.tvdb,
            a.mal to b.mal,
            a.kitsu to b.kitsu,
            a.mdblist?.takeIf { it.isNotBlank() } to b.mdblist?.takeIf { it.isNotBlank() },
            a.simkl to b.simkl
        )
        var shared = false
        for ((x, y) in pairs) {
            if (x != null && y != null) {
                if (x != y) return false
                shared = true
            }
        }
        return shared
    }

    /** Shares at least one ID. Split Simkl anime entries can differ in other IDs. */
    private fun sharesAnyId(a: TrackingIds, b: TrackingIds): Boolean {
        val pairs: List<Pair<Any?, Any?>> = listOf(
            a.imdb?.takeIf { it.isNotBlank() } to b.imdb?.takeIf { it.isNotBlank() },
            a.tmdb to b.tmdb,
            a.tvdb to b.tvdb,
            a.mal to b.mal,
            a.kitsu to b.kitsu,
            a.mdblist?.takeIf { it.isNotBlank() } to b.mdblist?.takeIf { it.isNotBlank() },
            a.simkl to b.simkl
        )
        return pairs.any { (x, y) -> x != null && y != null && x == y }
    }

    private fun bindable(remote: RemoteItem): Boolean =
        remote.remoteId.isNotBlank() && remote.bucket.isNotBlank() && hasAnyId(remote.ids)

    private fun hasAnyId(ids: TrackingIds): Boolean =
        !ids.imdb.isNullOrBlank() || ids.tmdb != null || ids.tvdb != null ||
            ids.mal != null || ids.kitsu != null || !ids.mdblist.isNullOrBlank() ||
            ids.simkl != null

    private fun trackKindOf(kind: Kind): TrackKind = when (kind) {
        Kind.MOVIE -> TrackKind.MOVIE
        Kind.SERIES -> TrackKind.SHOW
        Kind.ANIME -> TrackKind.ANIME
    }

    private fun sanitizeText(raw: String): String {
        val noUrl = raw.replace(Regex("https?://\\S+"), "").trim()
        val noToken = noUrl.replace(
            Regex("(?i)(apikey|access_token|refresh_token|token)=[^\\s&]+"),
            "$1=…"
        )
        return noToken.take(80).ifBlank { "Fehler" }
    }

    private companion object {
        val TITLE_ARTICLES = setOf("der", "die", "das", "the", "a", "an")

        fun scopeOf(kind: Kind): MediaScope =
            if (kind == Kind.ANIME) MediaScope.ANIME else MediaScope.VIDEO
    }
}
