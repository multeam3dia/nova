package de.nova.player

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchEntry
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.MappedSkipEpisodes
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.metadata.TitleMetadata
import de.nova.player.source.Sources
import de.nova.player.tracking.AnimeTrackingMode
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.MediaScope
import de.nova.player.tracking.OutboxState
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.PushCommand
import de.nova.player.tracking.PushOutcome
import de.nova.player.tracking.PushStatus
import de.nova.player.tracking.RemoteItem
import de.nova.player.tracking.RemoteRef
import de.nova.player.tracking.RemoteResume
import de.nova.player.tracking.RemoteSnapshot
import de.nova.player.tracking.ServiceReport
import de.nova.player.tracking.StoredTokens
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackerAuth
import de.nova.player.tracking.TrackerCapabilities
import de.nova.player.tracking.TrackerProvider
import de.nova.player.tracking.TrackingApiException
import de.nova.player.tracking.TrackingAuthManager
import de.nova.player.tracking.TrackingBinding
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingConflict
import de.nova.player.tracking.TrackingIds
import de.nova.player.tracking.TrackingIntent
import de.nova.player.tracking.TrackingLibraryPort
import de.nova.player.tracking.TrackingManager
import de.nova.player.tracking.TrackingMediaLookup
import de.nova.player.tracking.TrackingOutboxRow
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingResolver
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingTitle
import de.nova.player.tracking.TitleRefresh
import de.nova.player.tracking.TrackingState
import de.nova.player.tracking.TrackingStore
import de.nova.player.tracking.TrackingTokenStore
import de.nova.player.tracking.TokenRefresher
import de.nova.player.tracking.WatchStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingManagerTest {
    private class Tokens : TrackingTokenStore {
        override suspend fun load(profile: String, service: TrackingService) =
            StoredTokens("access-${service.name}", "refresh", Long.MAX_VALUE)
        override suspend fun save(profile: String, service: TrackingService, tokens: StoredTokens) = Unit
        override suspend fun clear(profile: String, service: TrackingService) = Unit
        override suspend fun loadMdbListKey(profile: String): String? = "own-key"
        override suspend fun saveMdbListKey(profile: String, key: String) = Unit
    }

    private class Provider(
        override val service: TrackingService,
        override val capabilities: TrackerCapabilities = TrackerCapabilities(
            setOf(TrackKind.MOVIE, TrackKind.SHOW, TrackKind.ANIME), true, true
        )
    ) : TrackerProvider {
        var snapshot = RemoteSnapshot(service, emptyList(), 0L)
        var pullError: Throwable? = null
        var pushError: Throwable? = null
        var failTitle: String? = null
        var failError: Throwable = IOException("Titel nicht erreichbar")
        var expireAuthOnOldToken: String? = null
        var expiredAuthTitles: Set<String> = emptySet()
        val pulled = mutableListOf<TrackerAuth>()
        val pushed = mutableListOf<PushCommand>()
        val pushBatches = mutableListOf<List<PushCommand>>()
        val pushAuths = mutableListOf<TrackerAuth>()
        var onPull: suspend () -> Unit = {}
        var searchItems: List<RemoteItem> = emptyList()
        val searched = mutableListOf<Pair<String, TrackKind>>()
        var refresh = TitleRefresh(null)
        var refreshCalls = 0
        override suspend fun refreshTitle(
            auth: TrackerAuth,
            title: TrackingTitle,
            kind: TrackKind
        ): TitleRefresh? {
            refreshCalls++
            return refresh
        }
        override suspend fun pull(auth: TrackerAuth): RemoteSnapshot {
            pulled += auth
            onPull()
            pullError?.let { throw it }
            return snapshot
        }
        override suspend fun push(auth: TrackerAuth, commands: List<PushCommand>): List<PushOutcome> {
            pushed += commands
            pushBatches += commands
            pushAuths += auth
            pushError?.let { throw it }
            if (failTitle != null && commands.any { it.ref.title == failTitle }) throw failError
            val expired = expireAuthOnOldToken != null &&
                auth is TrackerAuth.Bearer && auth.accessToken == expireAuthOnOldToken &&
                commands.any { it.ref.title in expiredAuthTitles }
            if (expired) throw TrackingApiException(401, message = "Anmeldung abgelaufen")
            return commands.map { PushOutcome(PushStatus.OK) }
        }
        override suspend fun search(auth: TrackerAuth, query: String, kind: TrackKind): List<RemoteItem> {
            searched += query to kind
            return searchItems
        }
    }

    private class ProgressPort(
        initial: List<ProgressEntry>,
        private val watch: List<WatchEntry> = emptyList()
    ) : TrackingLibraryPort {
        var progress = initial
        val saved = mutableListOf<ProgressEntry>()
        val removed = mutableListOf<String>()
        override suspend fun progress(profile: String) = progress
        override suspend fun watchlist(profile: String) = watch
        override suspend fun saveRemote(profile: String, entries: List<ProgressEntry>) {
            saved += entries
            progress = progress.filterNot { old -> entries.any { it.key == old.key } } + entries
        }
        override suspend fun removeRemote(profile: String, keys: Set<String>) {
            removed += keys
            progress = progress.filterNot { it.key in keys }
        }
    }

    private class MemoryStore : TrackingStore {
        val bindings = mutableListOf<TrackingBinding>()
        val remotes = mutableMapOf<TrackingService, RemoteSnapshot>()
        val baselines = mutableMapOf<String, TrackingState>()
        val outbox = mutableListOf<TrackingOutboxRow>()
        val conflicts = mutableListOf<TrackingConflict>()
        val reports = mutableListOf<ServiceReport>()
        private var nextId = 1L

        override fun bindingFlow(profile: String) = flowOf(bindings.filter { it.profile == profile })
        override suspend fun bindings(profile: String) = bindings.filter { it.profile == profile }
        override suspend fun putBinding(binding: TrackingBinding) {
            bindings.removeAll { it.profile == binding.profile && it.titleKey == binding.titleKey && it.service == binding.service && it.bucket == binding.bucket }
            bindings += binding
        }
        override suspend fun deleteBinding(profile: String, titleKey: String, service: TrackingService, bucket: String) {
            bindings.removeAll { it.profile == profile && it.titleKey == titleKey && it.service == service && it.bucket == bucket }
        }
        override suspend fun remote(profile: String, service: TrackingService) = remotes[service]
        override suspend fun saveRemote(profile: String, snapshot: RemoteSnapshot) { remotes[snapshot.service] = snapshot }
        override suspend fun baseline(profile: String, titleKey: String, service: TrackingService, bucket: String) =
            baselines["$profile|$titleKey|${service.name}|$bucket"] ?: TrackingState()
        override suspend fun saveBaseline(profile: String, titleKey: String, service: TrackingService, bucket: String, state: TrackingState) {
            baselines["$profile|$titleKey|${service.name}|$bucket"] = state
        }
        val resumes = mutableMapOf<String, Int>()
        override suspend fun saveResume(profile: String, episodeKey: String, service: TrackingService, percent: Int, at: Long) {
            resumes["$profile|$episodeKey"] = percent
        }
        override suspend fun resumePercent(profile: String, episodeKey: String): Int? =
            resumes["$profile|$episodeKey"]
        override suspend fun consumeResume(profile: String, episodeKey: String) {
            resumes.remove("$profile|$episodeKey")
        }
        override suspend fun enqueue(profile: String, plan: TrackingPlan, intent: TrackingIntent): Boolean {
            val scope = if (intent.kind == Kind.ANIME) MediaScope.ANIME else MediaScope.VIDEO
            val targets = plan.targets(scope)
            targets.forEach { service ->
                outbox += TrackingOutboxRow(nextId++, profile, service, intent, OutboxState.PENDING, 0, 0L, null)
            }
            return targets.isNotEmpty()
        }
        override suspend fun pending(profile: String, service: TrackingService) =
            outbox.filter {
                it.profile == profile && it.service == service &&
                    (it.state == OutboxState.PENDING || it.state == OutboxState.NEEDS_BINDING)
            }
        override suspend fun updateOutbox(id: Long, state: OutboxState, nextAttemptAt: Long, lastError: String?) {
            val index = outbox.indexOfFirst { it.id == id }
            if (index >= 0) outbox[index] = outbox[index].copy(
                state = state,
                attempts = if (state == OutboxState.PENDING) outbox[index].attempts + 1 else outbox[index].attempts,
                nextAttemptAt = nextAttemptAt,
                lastError = lastError
            )
        }
        override fun pendingCount(profile: String) = flowOf(outbox.count {
            it.profile == profile &&
                (it.state == OutboxState.PENDING || it.state == OutboxState.NEEDS_BINDING)
        })
        override fun needsBinding(profile: String) = flowOf(outbox.filter {
            it.profile == profile && it.state == OutboxState.NEEDS_BINDING
        })
        override suspend fun saveConflict(profile: String, conflict: TrackingConflict): Long {
            val id = nextId++
            conflicts += conflict.copy(id = id)
            return id
        }
        override fun conflicts(profile: String) = flowOf(conflicts.toList())
        override suspend fun conflict(profile: String, id: Long) = conflicts.firstOrNull { it.id == id }
        override suspend fun resolveConflict(profile: String, id: Long, resolvedAt: Long) {
            val index = conflicts.indexOfFirst { it.id == id }
            if (index >= 0) conflicts[index] = conflicts[index].copy(resolvedAt = resolvedAt)
        }
        override suspend fun saveServiceReport(profile: String, report: ServiceReport) { reports += report }
        override fun reports(profile: String): Flow<List<ServiceReport>> = flowOf(reports.toList())
        override suspend fun clearService(profile: String, service: TrackingService) = Unit
    }

    private open class Lookup : TrackingMediaLookup {
        override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
            TitleMetadata(titleUrl, "Show", 2020, kind, source, "tt1",
                ExternalIds(imdb = "tt1", tmdb = 1, tvdb = 22, mal = 16498), MetadataStatus.FILLED,
                MetadataOrigin.MDBLIST, 1L, null, null)
        override suspend fun malEpisode(titleUrl: String, source: SourceId, malId: Int, season: Int, number: Int): MappedMalEpisode? =
            MappedMalEpisode(if (season == 2) 2 else malId, number, number, season, number, false)
        override suspend fun absoluteEpisode(titleUrl: String, source: SourceId, season: Int, number: Int) = number
        override suspend fun skipEpisodes(absolute: Int, tmdbId: Int?, tvdbId: Int?) =
            MappedSkipEpisodes(ServiceEpisode(1, absolute), ServiceEpisode(1, absolute))
    }

    private fun entry(
        key: String = "ep-1",
        season: Int = 1,
        number: Int = 1,
        finished: Boolean = false,
        positionMs: Long = if (finished) 100_000L else 1_000L,
        durationMs: Long = 100_000L,
        kind: Kind = Kind.SERIES,
        url: String = "/show/staffel-$season/episode-$number"
    ) = ProgressEntry(
        key = key, title = "Folge $number", showTitle = "Show", url = url,
        source = SourceId.ANIWORLD.name, kind = kind.name, season = season, number = number,
        positionMs = positionMs, durationMs = durationMs
    )

    private fun snapshot(service: TrackingService, watched: Set<MediaKey>) =
        RemoteSnapshot(service, listOf(RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW, ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22),
            title = "Show", watched = watched
        )), 1L)

    private fun manager(
        config: TrackingConfig,
        store: MemoryStore,
        providers: List<Provider>,
        library: ProgressPort,
        lookup: Lookup = Lookup(),
        onBindingSaved: (String, TrackingService, String) -> Unit = { _, _, _ -> },
        now: () -> Long = { 1_000L },
        refreshers: Map<TrackingService, TokenRefresher> = emptyMap()
    ): TrackingManager = TrackingManager(
        configForProfile = { config }, store = store, providers = providers.associateBy { it.service },
        auth = TrackingAuthManager(Tokens(), refreshers, now = { 0L }),
        resolver = TrackingResolver(lookup), libraryPort = library, now = now, newId = { "id" },
        onBindingSaved = onBindingSaved
    )

    private fun twoTitleLookup() = object : Lookup() {
        override suspend fun metadata(
            kind: Kind,
            titleUrl: String,
            title: String,
            source: SourceId
        ): TitleMetadata {
            val second = titleUrl.contains("show-b")
            return TitleMetadata(
                titleUrl, if (second) "Show B" else "Show A", 2020, kind, source,
                if (second) "tt2" else "tt1",
                if (second) ExternalIds(imdb = "tt2", tmdb = 2, tvdb = 23)
                else ExternalIds(imdb = "tt1", tmdb = 1, tvdb = 22),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
    }

    private suspend fun enqueueTwoTitles(store: MemoryStore) {
        val plan = singlePlan(TrackingService.SIMKL)
        val urlA = "/show-a/staffel-1/episode-1"
        val urlB = "/show-b/staffel-1/episode-1"
        assertTrue(store.enqueue("p", plan, TrackingIntent.Watch(
            titleUrl(urlA), Kind.SERIES, "Show A", SourceId.ANIWORLD, 1, 1, urlA, "w1", 100L
        )))
        assertTrue(store.enqueue("p", plan, TrackingIntent.Watch(
            titleUrl(urlB), Kind.SERIES, "Show B", SourceId.ANIWORLD, 1, 1, urlB, "w2", 110L
        )))
    }

    private fun plan() = TrackingPlan(
        active = true,
        importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL, MediaScope.ANIME to TrackingService.SIMKL),
        pushTargets = mapOf(MediaScope.VIDEO to setOf(TrackingService.SIMKL), MediaScope.ANIME to setOf(TrackingService.SIMKL))
    )

    private fun singlePlan(service: TrackingService): TrackingPlan =
        TrackingPlan(
            active = true,
            importSource = mapOf(MediaScope.VIDEO to service, MediaScope.ANIME to service),
            pushTargets = mapOf(MediaScope.VIDEO to setOf(service), MediaScope.ANIME to setOf(service))
        )

    private fun titleUrl(url: String): String = Sources.byId(SourceId.ANIWORLD).titleUrl(url)

    // Real data for Attack on Titan: one Simkl entry per cour, TVDB 267440.
    // Season 3 part 2 starts at TVDB S3E13, Final Season part 2 at TVDB S4E17.
    private fun attackOnTitanLookup() = object : Lookup() {
        override suspend fun metadata(
            kind: Kind,
            titleUrl: String,
            title: String,
            source: SourceId
        ) = TitleMetadata(
            titleUrl, "Attack on Titan", 2013, kind, source, "tt2560140",
            ExternalIds(imdb = "tt2560140", tmdb = 1429, tvdb = 267440, mal = 16498),
            MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
        )
        override suspend fun malEpisode(
            titleUrl: String,
            source: SourceId,
            malId: Int,
            season: Int,
            number: Int
        ) = MappedMalEpisode(malId, number, number, season, number, false)
        override suspend fun absoluteEpisode(
            titleUrl: String,
            source: SourceId,
            season: Int,
            number: Int
        ) = when (season) {
            1 -> number
            2 -> 25 + number
            3 -> 37 + number
            else -> 59 + number
        }
        override suspend fun skipEpisodes(
            absolute: Int,
            tmdbId: Int?,
            tvdbId: Int?
        ) = MappedSkipEpisodes(
            tvdb = when (absolute) {
                in 1..25 -> ServiceEpisode(1, absolute)
                in 26..37 -> ServiceEpisode(2, absolute - 25)
                in 38..59 -> ServiceEpisode(3, absolute - 37)
                in 60..87 -> ServiceEpisode(4, absolute - 59)
                else -> null
            }
        )
    }

    private fun attackOnTitanItem(
        simkl: Int,
        mal: Int,
        season: Int,
        firstTvdb: Int,
        count: Int,
        title: String,
        year: Int
    ) = RemoteItem(
        remoteId = "simkl:anime:$simkl", kind = TrackKind.ANIME,
        ids = TrackingIds(
            imdb = "tt2560140", tmdb = 1429, tvdb = 267440, mal = mal, simkl = simkl
        ),
        title = title, year = year, bucket = "mal:$mal",
        tvdbEpisodes = (1..count).associate {
            MediaKey(null, it) to ServiceEpisode(season, firstTvdb + it - 1)
        },
        mappedTvdbSeasons = listOf(season), coveredSeasons = setOf(season),
        episodeCount = count
    )

    // Like the app log: cached metadata has only the IMDb ID, Simkl anime items
    // carry only MAL and Simkl IDs, and the existing binding is on the base entry.
    private fun blackCloverImdbOnlyLookup() = object : Lookup() {
        override suspend fun metadata(
            kind: Kind,
            titleUrl: String,
            title: String,
            source: SourceId
        ) = TitleMetadata(
            titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
            ExternalIds(imdb = "tt7441658"),
            MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
        )
        override suspend fun malEpisode(
            titleUrl: String,
            source: SourceId,
            malId: Int,
            season: Int,
            number: Int
        ) = if (malId == 34572 && season == 5) {
            MappedMalEpisode(61967, number, 170 + number, season, number, false)
        } else {
            MappedMalEpisode(malId, 170 + number, 170 + number, season, number, false)
        }
        override suspend fun absoluteEpisode(
            titleUrl: String,
            source: SourceId,
            season: Int,
            number: Int
        ) = if (season == 5) 170 + number else number
        override suspend fun skipEpisodes(
            absolute: Int,
            tmdbId: Int?,
            tvdbId: Int?
        ) = MappedSkipEpisodes()
    }

    private fun blackCloverBaseItem() = RemoteItem(
        remoteId = "simkl:anime:644079", kind = TrackKind.ANIME,
        ids = TrackingIds(mal = 34572, simkl = 644079),
        title = "Black Clover", year = 2017, bucket = "mal:34572",
        tvdbEpisodes = (1..170).associate {
            MediaKey(null, it) to ServiceEpisode(1, it)
        },
        mappedTvdbSeasons = listOf(1), coveredSeasons = setOf(1), episodeCount = 170
    )

    private fun blackCloverSplitItem() = RemoteItem(
        remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
        ids = TrackingIds(mal = 61967, simkl = 2829490),
        title = "Black Clover 2nd Season", year = 2026, bucket = "mal:61967",
        tvdbEpisodes = (1..13).associate {
            MediaKey(null, it) to ServiceEpisode(2, it)
        },
        mappedTvdbSeasons = listOf(2), coveredSeasons = setOf(2), episodeCount = 13
    )

    @Test fun disabledTrackingMakesNoProviderCalls() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val report = manager(TrackingConfig(enabled = false, connected = setOf(TrackingService.SIMKL), importService = TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertTrue(source.pulled.isEmpty())
        assertTrue(source.pushed.isEmpty())
        assertTrue(report.services.isEmpty())
    }

    @Test fun searchDropsResultsWithoutUsableIds() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply {
            searchItems = listOf(
                RemoteItem("mdblist:search:Ohne", TrackKind.MOVIE, TrackingIds(), "Ohne"),
                RemoteItem("simkl:movie:2", TrackKind.MOVIE, TrackingIds(imdb = " "), "Leer"),
                RemoteItem("simkl:movie:1", TrackKind.MOVIE, TrackingIds(tmdb = 1), "Mit")
            )
        }
        val manager = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            MemoryStore(),
            listOf(source),
            ProgressPort(emptyList())
        )
        val results = manager.searchForBinding("p", TrackingService.SIMKL, "Mit", TrackKind.MOVIE)
        assertEquals(listOf("Mit"), results.map { it.title })
    }

    @Test fun remoteWatchIsSavedWithoutOutboxEcho() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { snapshot = snapshot(TrackingService.SIMKL, setOf(MediaKey(1, 1))) }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val report = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertEquals(1, library.saved.size)
        assertTrue(library.saved.single().finished)
        assertTrue(source.pushed.isEmpty())
        assertEquals(1, store.bindings.size)
        assertTrue(report.services.single().ok)
    }

    @Test fun remoteWatchForUnknownEpisodeDoesNotCreateProgress() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { snapshot = snapshot(TrackingService.SIMKL, setOf(MediaKey(9, 9))) }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val report = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertTrue(library.saved.isEmpty())
        assertTrue(source.pushed.isEmpty())
        assertEquals(1, report.unassigned)
    }

    @Test fun targetFailureDoesNotBlockSourcePush() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val target = Provider(TrackingService.MDBLIST).apply { pullError = TrackingApiException(500, null, "down") }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL, TrackingService.MDBLIST), TrackingService.SIMKL, parallelEnabled = true, parallelTargets = setOf(TrackingService.MDBLIST))
        val intent = TrackingIntent.Watch("/show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "w1", 100L)
        assertTrue(store.enqueue("p", TrackingSelection.plan(config), intent))
        val report = manager(config, store, listOf(source, target), library).sync("p")
        assertTrue(source.pushed.any { it is PushCommand.Watched })
        assertTrue(target.pushed.isEmpty())
        assertTrue(store.pending("p", TrackingService.MDBLIST).isNotEmpty())
        assertTrue(report.services.any { !it.ok })
    }

    @Test fun sourcePullFailureSkipsSourceWritesButKeepsOutbox() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { pullError = TrackingApiException(500, null, "down") }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val intent = TrackingIntent.Watch("/show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "w1", 100L)
        assertTrue(store.enqueue("p", plan(), intent))
        manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        assertTrue(source.pushed.isEmpty())
        assertTrue(store.pending("p", TrackingService.SIMKL).isNotEmpty())
    }

    @Test fun networkFailureShowsNetworkErrorReasonInReport() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply {
            pullError = TrackingApiException(0, null, "Netzwerkfehler")
        }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry()))
        val intent = TrackingIntent.Watch("/show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "w1", 100L)
        assertTrue(store.enqueue("p", plan(), intent))
        val report = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library
        ).sync("p")
        val serviceReport = report.services.single()
        assertFalse(serviceReport.ok)
        assertEquals("Simkl: Netzwerkfehler", serviceReport.error)
    }

    @Test fun networkPushFailureShowsNetworkErrorReason() = runBlocking {
        val localEntry = entry(finished = true)
        val store = MemoryStore()
        val source = Provider(TrackingService.SIMKL).apply {
            pushError = TrackingApiException(0, null, "Netzwerkfehler")
            snapshot = RemoteSnapshot(
                TrackingService.SIMKL,
                listOf(RemoteItem(
                    remoteId = "simkl:1", kind = TrackKind.SHOW,
                    ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show"
                )),
                1L
            )
        }
        val library = ProgressPort(listOf(localEntry))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val report = manager(config, store, listOf(source), library).sync("p")
        val serviceReport = report.services.single()
        assertFalse(serviceReport.ok)
        assertEquals("Simkl: Netzwerkfehler", serviceReport.error)
        assertEquals("Simkl: Netzwerkfehler", store.outbox.single().lastError)
    }

    @Test fun pendingOutboxIsResolvedPushedAndNotDuplicated() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply { snapshot = snapshot(TrackingService.SIMKL, emptySet()) }
        val store = MemoryStore(); val library = ProgressPort(listOf(entry(finished = true)))
        val intent = TrackingIntent.Watch(
            titleUrl(entry(finished = true).url), Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1,
            entry(finished = true).url, "w1", 100L
        )
        assertTrue(store.enqueue("p", singlePlan(TrackingService.SIMKL), intent))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val m = manager(config, store, listOf(source), library)
        m.sync("p")
        assertEquals(1, source.pushed.filterIsInstance<PushCommand.Watched>().size)
        assertTrue(store.pending("p", TrackingService.SIMKL).isEmpty())
        assertTrue(store.outbox.single().state == OutboxState.SENT)
        source.snapshot = snapshot(TrackingService.SIMKL, setOf(MediaKey(1, 1)))
        m.sync("p")
        assertEquals(1, source.pushed.filterIsInstance<PushCommand.Watched>().size)
    }

    @Test fun readyOutboxChangesArePushedInOneBatch() = runBlocking {
        val first = entry(key = "ep-1", number = 1, finished = true)
        val second = entry(key = "ep-2", number = 2, finished = true)
        val source = Provider(TrackingService.SIMKL).apply { snapshot = snapshot(TrackingService.SIMKL, emptySet()) }
        val store = MemoryStore()
        val library = ProgressPort(listOf(first, second))
        val plan = singlePlan(TrackingService.SIMKL)
        val intent1 = TrackingIntent.Watch(
            titleUrl(first.url), Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, first.url, "w1", 100L
        )
        val intent2 = TrackingIntent.Watch(
            titleUrl(second.url), Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 2, second.url, "w2", 110L
        )
        assertTrue(store.enqueue("p", plan, intent1))
        assertTrue(store.enqueue("p", plan, intent2))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        manager(config, store, listOf(source), library).sync("p")
        assertEquals(2, source.pushed.filterIsInstance<PushCommand.Watched>().size)
        assertTrue(source.pushBatches.any { it.size == 2 })
        assertTrue(store.pending("p", TrackingService.SIMKL).isEmpty())
    }

    @Test fun pushFailureForOneTitleDoesNotResendSuccessfulTitle() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, emptyList(), 1L)
            failTitle = "Show B"
        }
        val store = MemoryStore()
        enqueueTwoTitles(store)
        var clock = 1_000L
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val m = manager(
            config, store, listOf(source), ProgressPort(emptyList()),
            lookup = twoTitleLookup(), now = { clock }
        )
        m.sync("p")
        val urlA = titleUrl("/show-a/staffel-1/episode-1")
        val urlB = titleUrl("/show-b/staffel-1/episode-1")
        assertEquals(OutboxState.SENT, store.outbox.first { it.intent.titleKey == urlA }.state)
        assertEquals(OutboxState.PENDING, store.outbox.first { it.intent.titleKey == urlB }.state)
        assertEquals(listOf("Show A", "Show B"), source.pushed.map { it.ref.title })
        assertEquals(listOf(1, 1), source.pushBatches.map { it.size })

        source.failTitle = null
        clock += 600_000L
        m.sync("p")
        assertEquals(OutboxState.SENT, store.outbox.first { it.intent.titleKey == urlA }.state)
        assertEquals(OutboxState.SENT, store.outbox.first { it.intent.titleKey == urlB }.state)
        assertEquals(1, source.pushed.count { it.ref.title == "Show A" })
        assertEquals(2, source.pushed.count { it.ref.title == "Show B" })
        assertEquals(listOf("Show A", "Show B", "Show B"), source.pushed.map { it.ref.title })
        assertTrue(store.pending("p", TrackingService.SIMKL).isEmpty())
    }

    @Test fun pushAuthRenewalRetriesOnlyAffectedTitle() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, emptyList(), 1L)
            expireAuthOnOldToken = "access-SIMKL"
            expiredAuthTitles = setOf("Show B")
        }
        val store = MemoryStore()
        enqueueTwoTitles(store)
        val refreshes = AtomicInteger()
        val refreshers = mapOf<TrackingService, TokenRefresher>(
            TrackingService.SIMKL to TokenRefresher {
                refreshes.incrementAndGet()
                StoredTokens("new-access", "refresh-next", Long.MAX_VALUE)
            }
        )
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        manager(
            config, store, listOf(source), ProgressPort(emptyList()),
            lookup = twoTitleLookup(), refreshers = refreshers
        ).sync("p")
        assertEquals(1, refreshes.get())
        assertEquals(listOf("Show A", "Show B", "Show B"), source.pushed.map { it.ref.title })
        assertEquals(
            listOf(
                TrackerAuth.Bearer("access-SIMKL"),
                TrackerAuth.Bearer("access-SIMKL"),
                TrackerAuth.Bearer("new-access")
            ),
            source.pushAuths
        )
        assertEquals(listOf(1, 1, 1), source.pushBatches.map { it.size })
        assertTrue(store.pending("p", TrackingService.SIMKL).isEmpty())
        assertTrue(store.outbox.all { it.state == OutboxState.SENT })
    }

    @Test fun parallelTargetPendingRowsSeeUpdatedBaseline() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val key = titleUrl(url)
        val source = Provider(TrackingService.SIMKL)
        val remote = RemoteItem(
            remoteId = "mdblist:tt1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22),
            title = "Show", watched = setOf(MediaKey(1, 1))
        )
        val target = Provider(TrackingService.MDBLIST).apply {
            snapshot = RemoteSnapshot(TrackingService.MDBLIST, listOf(remote), 1L)
        }
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = key, service = TrackingService.MDBLIST,
                bucket = "title", remoteId = "mdblist:tt1", manual = false,
                numbering = "", title = "Show", updatedAt = 1L,
                kind = Kind.SERIES, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.SHOW,
                remoteIds = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22)
            )
        )
        val plan = singlePlan(TrackingService.MDBLIST)
        assertTrue(store.enqueue("p", plan, TrackingIntent.Watch(
            key, Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, url, "w1", 100L
        )))
        assertTrue(store.enqueue("p", plan, TrackingIntent.Unwatch(
            key, Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, url, "w2", 110L
        )))
        val config = TrackingConfig(
            true, setOf(TrackingService.SIMKL, TrackingService.MDBLIST),
            TrackingService.SIMKL, parallelEnabled = true,
            parallelTargets = setOf(TrackingService.MDBLIST)
        )
        manager(config, store, listOf(source, target), ProgressPort(emptyList())).sync("p")
        assertEquals(2, target.pushed.size)
        assertTrue(target.pushed[0] is PushCommand.Watched)
        assertTrue(target.pushed[1] is PushCommand.Unwatched)
        assertTrue(store.conflicts.isEmpty())
        assertTrue(store.pending("p", TrackingService.MDBLIST).isEmpty())
    }

    @Test fun animeWatchIsPushedWithBoundSimklWhenMalMappingIsMissing() = runBlocking {
        val url = "/anime/show/staffel-1/episode-3"
        val titleKey = titleUrl(url)
        val lookup = object : Lookup() {
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ): MappedMalEpisode? = null
        }
        val item = RemoteItem(
            remoteId = "simkl:anime:439744", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 16498, simkl = 439744), title = "Show",
            bucket = "mal:16498"
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(item), 1L)
        }
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "mal:16498", remoteId = "simkl:anime:439744", manual = false,
                numbering = "ABSOLUTE", title = "Show", updatedAt = 1L,
                kind = Kind.ANIME, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.ANIME, remoteIds = TrackingIds(mal = 16498, simkl = 439744)
            )
        )
        val library = ProgressPort(listOf(entry(key = url, season = 1, number = 3, finished = true, kind = Kind.ANIME, url = url)))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val intent = TrackingIntent.Watch(
            titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, 1, 3, url, "w1", 100L
        )
        assertTrue(store.enqueue("p", singlePlan(TrackingService.SIMKL), intent))
        manager(config, store, listOf(source), library, lookup).sync("p")
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().singleOrNull()
        assertNotNull(watched)
        assertEquals(MediaKey(null, 3), watched!!.key)
        assertEquals("mal:16498", watched.ref.bucket)
        assertEquals(OutboxState.SENT, store.outbox.single().state)
    }

    @Test fun twoAnimeBucketsStaySeparate() = runBlocking {
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(
                TrackingService.SIMKL,
                listOf(
                    RemoteItem("simkl:16498", TrackKind.ANIME, TrackingIds(mal = 16498), "Show", bucket = "mal:16498"),
                    RemoteItem("simkl:2", TrackKind.ANIME, TrackingIds(mal = 2), "Show", bucket = "mal:2", watched = setOf(MediaKey(null, 1)))
                ),
                1L
            )
        }
        val store = MemoryStore()
        val ep1 = entry(key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L, kind = Kind.ANIME, url = "/anime/show/staffel-1/episode-1")
        val ep2 = entry(key = "ep2", season = 2, number = 1, finished = false, positionMs = 50_000L, kind = Kind.ANIME, url = "/anime/show/staffel-2/episode-1")
        val library = ProgressPort(listOf(ep1, ep2))
        manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("mal:16498", "mal:2"), bindings.map { it.bucket }.toSet())
        val untouched = library.progress.first { it.key == "ep1" }
        assertEquals(50_000L, untouched.positionMs)
        assertFalse(untouched.finished)
        assertTrue(library.progress.first { it.key == "ep2" }.finished)
    }

    @Test fun simklSplitAnimeSeasonsBindByTvdbCoordinatesWithoutMalRules() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(
                    imdb = "tt7441658", tmdb = 73223, tvdb = 331753, mal = 34572
                ),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = if (season >= 5) 170 + number else number
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes(
                tvdb = if (absolute > 170) ServiceEpisode(5, absolute - 170)
                else ServiceEpisode(1, absolute)
            )
        }
        val base = RemoteItem(
            remoteId = "simkl:anime:644079", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tmdb = 73223, tvdb = 331753, mal = 34572, simkl = 644079
            ),
            title = "Black Clover", year = 2017, bucket = "mal:34572",
            tvdbEpisodes = mapOf(MediaKey(null, 1) to ServiceEpisode(1, 1))
        )
        val split = RemoteItem(
            remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tmdb = 336735, tvdb = 331753, mal = 61967, simkl = 2829490
            ),
            title = "Black Clover 2nd Season", year = 2019, bucket = "mal:61967",
            watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 5_000L),
            tvdbEpisodes = mapOf(MediaKey(null, 1) to ServiceEpisode(5, 1)),
            mappedTvdbSeasons = listOf(5)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val ep1 = entry(
            key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L,
            kind = Kind.ANIME, url = "/anime/show/staffel-1/episode-1"
        )
        val ep5 = entry(
            key = "ep5", season = 5, number = 1, finished = false, positionMs = 50_000L,
            kind = Kind.ANIME, url = "/anime/show/staffel-5/episode-1"
        )
        val library = ProgressPort(listOf(ep1, ep5))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("mal:34572", "mal:61967"), bindings.map { it.bucket }.toSet())
        assertEquals(
            "simkl:anime:2829490",
            bindings.first { it.bucket == "mal:61967" }.remoteId
        )
        assertFalse(library.progress.first { it.key == "ep1" }.finished)
        assertTrue(library.progress.first { it.key == "ep5" }.finished)
    }

    @Test fun simklSplitAnimeMappedSeasonBindsWithoutLocalTvdbOrMalRule() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(mal = 34572),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(malId, number, number, season, number, false)
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = if (season >= 5) 170 + number else number
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes(
                tvdb = if (absolute > 170) ServiceEpisode(5, absolute - 170)
                else ServiceEpisode(1, absolute)
            )
        }
        val base = RemoteItem(
            remoteId = "simkl:anime:644079", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 34572, simkl = 644079
            ),
            title = "Black Clover", year = 2017, bucket = "mal:34572",
            watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 4_000L),
            tvdbEpisodes = mapOf(MediaKey(null, 1) to ServiceEpisode(1, 1)),
            mappedTvdbSeasons = listOf(1, 2, 3, 4)
        )
        val split = RemoteItem(
            remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 61967, simkl = 2829490
            ),
            title = "Black Clover Season 5", year = 2024, bucket = "mal:61967",
            mappedTvdbSeasons = listOf(5)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val ep1 = entry(
            key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-1/episode-1"
        )
        val ep5 = entry(
            key = "ep5", season = 5, number = 1, finished = true,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-1"
        )
        val library = ProgressPort(listOf(ep1, ep5))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("mal:34572", "mal:61967"), bindings.map { it.bucket }.toSet())
        assertEquals(
            "simkl:anime:2829490",
            bindings.first { it.bucket == "mal:61967" }.remoteId
        )
        assertTrue(library.progress.first { it.key == "ep1" }.finished)
        val pushed = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(61967, pushed.ref.ids.mal)
        assertEquals(MediaKey(null, 1), pushed.key)
    }

    @Test fun simklSplitShowSeasonsBindAndPushToRightEntry() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Show", 2020, kind, source, "tt99",
                ExternalIds(imdb = "tt99", tmdb = 10, tvdb = 99),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
        val first = RemoteItem(
            remoteId = "simkl:show:100", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, simkl = 100),
            title = "Split Show", year = 2020,
            watched = setOf(MediaKey(1, 1)), watchedAt = mapOf(MediaKey(1, 1) to 5_000L),
            coveredSeasons = setOf(1, 2)
        )
        val second = RemoteItem(
            remoteId = "simkl:show:101", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, simkl = 101),
            title = "Split Show Season 3", year = 2022,
            coveredSeasons = setOf(3)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(first, second), 1L)
        }
        val store = MemoryStore()
        val ep1 = entry(
            key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L,
            url = "/show/split/staffel-1/episode-1"
        )
        val ep3 = entry(
            key = "ep3", season = 3, number = 1, finished = true,
            url = "/show/split/staffel-3/episode-1"
        )
        val library = ProgressPort(listOf(ep1, ep3))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("simkl:show:100", "simkl:show:101"), bindings.map { it.remoteId }.toSet())
        assertTrue(library.progress.first { it.key == "ep1" }.finished)
        val pushed = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(101, pushed.ref.ids.simkl)
        assertEquals(MediaKey(3, 1), pushed.key)
    }

    @Test fun simklSplitShowWithDifferentImdbAndSeasonCoveragePushesToRightEntries() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Show", 2020, kind, source, "tt99",
                ExternalIds(imdb = "tt99"),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
        val base = RemoteItem(
            remoteId = "simkl:show:100", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, simkl = 100),
            title = "Split Show", year = 2020, coveredSeasons = setOf(1, 2)
        )
        val split = RemoteItem(
            remoteId = "simkl:show:101", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt100", tmdb = 10, tvdb = 99, simkl = 101),
            title = "Split Show Season 3", year = 2022, coveredSeasons = setOf(3)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val ep1 = entry(
            key = "ep1", season = 1, number = 1, finished = true,
            url = "/show/split/staffel-1/episode-1"
        )
        val ep3 = entry(
            key = "ep3", season = 3, number = 1, finished = true,
            url = "/show/split/staffel-3/episode-1"
        )
        val library = ProgressPort(listOf(ep1, ep3))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
            .associate { (it.ref.ids.simkl ?: 0) to it.key }
        assertEquals(
            mapOf(100 to MediaKey(1, 1), 101 to MediaKey(3, 1)),
            watched
        )
    }

    @Test fun splitShowUncoveredSeasonStaysUnbound() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Show", 2020, kind, source, "tt99",
                ExternalIds(imdb = "tt99", tmdb = 10, tvdb = 99),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
        val first = RemoteItem(
            remoteId = "simkl:show:100", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, simkl = 100),
            title = "Split Show", year = 2020, coveredSeasons = setOf(1, 2)
        )
        val second = RemoteItem(
            remoteId = "simkl:show:101", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, simkl = 101),
            title = "Split Show Season 3", year = 2022, coveredSeasons = setOf(3)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(first, second), 1L)
        }
        val store = MemoryStore()
        val ep4 = entry(
            key = "ep4", season = 4, number = 1, finished = true,
            url = "/show/split/staffel-4/episode-1"
        )
        val library = ProgressPort(listOf(ep4))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        assertTrue(store.bindings.isEmpty())
        assertTrue(source.pushed.isEmpty())
    }

    @Test fun manualSplitAnimeBindingMapsRelativeEpisodesWithoutTvdbEpisodes() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(mal = 34572),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(malId, number, number, season, number, false)
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = if (season >= 5) number + 170 else number
        }
        val titleKey = titleUrl("/anime/black-clover/staffel-5/episode-1")
        val split = RemoteItem(
            remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 61967, simkl = 2829490
            ),
            title = "Black Clover Season 5", year = 2024, bucket = "mal:61967",
            watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 8_000L),
            mappedTvdbSeasons = listOf(5)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(split), 1L)
        }
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "mal:61967", remoteId = "simkl:anime:2829490", manual = true,
                numbering = "ANIME_ABSOLUTE", title = "Black Clover Season 5", updatedAt = 1L,
                kind = Kind.ANIME, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.ANIME,
                remoteIds = TrackingIds(mal = 61967, tvdb = 331753)
            )
        )
        val ep1 = entry(
            key = "ep1", season = 5, number = 1, finished = false, positionMs = 50_000L,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-1"
        )
        val ep2 = entry(
            key = "ep2", season = 5, number = 2, finished = true,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-2"
        )
        val library = ProgressPort(listOf(ep1, ep2))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        assertTrue(library.progress.first { it.key == "ep1" }.finished)
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
        assertEquals(1, watched.size)
        assertEquals(61967, watched.single().ref.ids.mal)
        assertEquals(MediaKey(null, 2), watched.single().key)
    }

    @Test fun simklAttackOnTitanSeasonTwoWithOwnMalIdMapsToOwnEntry() = runBlocking {
        val lookup = attackOnTitanLookup()
        val base = attackOnTitanItem(39687, 16498, 1, 1, 25, "Attack on Titan", 2013)
        val season2 = attackOnTitanItem(
            439744, 25777, 2, 1, 12, "Attack on Titan Season 2", 2017
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, season2), 1L)
        }
        val store = MemoryStore()
        val ep2 = entry(
            key = "ep2", season = 2, number = 1, finished = true,
            kind = Kind.ANIME, url = "/anime/attack-on-titan/staffel-2/episode-1"
        )
        val library = ProgressPort(listOf(ep2))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val binding = store.bindings.single()
        assertEquals("mal:25777", binding.bucket)
        assertEquals("simkl:anime:439744", binding.remoteId)
        val pushed = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(25777, pushed.ref.ids.mal)
        assertEquals(MediaKey(null, 1), pushed.key)
    }

    @Test fun simklAttackOnTitanPartsInSameTvdbSeasonPickRightEntry() = runBlocking {
        val lookup = attackOnTitanLookup()
        val items = listOf(
            attackOnTitanItem(39687, 16498, 1, 1, 25, "Attack on Titan", 2013),
            attackOnTitanItem(439744, 25777, 2, 1, 12, "Attack on Titan Season 2", 2017),
            attackOnTitanItem(694485, 35760, 3, 1, 12, "Attack on Titan Season 3", 2018),
            attackOnTitanItem(
                931899, 38524, 3, 13, 10, "Attack on Titan Season 3 Part 2", 2019
            ),
            attackOnTitanItem(
                1120029, 40028, 4, 1, 16, "Attack on Titan Final Season", 2020
            ),
            attackOnTitanItem(
                1579947, 48583, 4, 17, 12,
                "Attack on Titan Final Season Part 2", 2022
            )
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, items, 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(
            listOf(
                entry(
                    key = "ep3-5", season = 3, number = 5, finished = true,
                    kind = Kind.ANIME, url = "/anime/attack-on-titan/staffel-3/episode-5"
                ),
                entry(
                    key = "ep3-13", season = 3, number = 13, finished = true,
                    kind = Kind.ANIME, url = "/anime/attack-on-titan/staffel-3/episode-13"
                ),
                entry(
                    key = "ep4-17", season = 4, number = 17, finished = true,
                    kind = Kind.ANIME, url = "/anime/attack-on-titan/staffel-4/episode-17"
                )
            )
        )
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(
            setOf("mal:35760", "mal:38524", "mal:48583"),
            bindings.map { it.bucket }.toSet()
        )
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
            .associate { it.ref.bucket to it.key }
        assertEquals(
            mapOf(
                "mal:35760" to MediaKey(null, 5),
                "mal:38524" to MediaKey(null, 1),
                "mal:48583" to MediaKey(null, 1)
            ),
            watched
        )
    }

    @Test fun simklJoJoPartTwoInSameTvdbSeasonMapsToOwnEntry() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "JoJo's Bizarre Adventure", 2012, kind, source, "tt2359704",
                ExternalIds(imdb = "tt2359704", tmdb = 45790, tvdb = 262954, mal = 14719),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(malId, number, number, season, number, false)
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = when (season) {
                1 -> number
                2 -> 26 + number
                else -> 74 + number
            }
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes(
                tvdb = when (absolute) {
                    in 1..26 -> ServiceEpisode(1, absolute)
                    in 27..74 -> ServiceEpisode(2, absolute - 26)
                    else -> null
                }
            )
        }
        fun jojoItem(
            simkl: Int,
            mal: Int,
            season: Int,
            firstTvdb: Int,
            count: Int,
            title: String,
            year: Int
        ) = RemoteItem(
            remoteId = "simkl:anime:$simkl", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt2359704", tmdb = 45790, tvdb = 262954, mal = mal, simkl = simkl
            ),
            title = title, year = year, bucket = "mal:$mal",
            tvdbEpisodes = (1..count).associate {
                MediaKey(null, it) to ServiceEpisode(season, firstTvdb + it - 1)
            },
            mappedTvdbSeasons = listOf(season), coveredSeasons = setOf(season),
            episodeCount = count
        )
        val items = listOf(
            jojoItem(38049, 14719, 1, 1, 26, "JoJo's Bizarre Adventure", 2012),
            jojoItem(
                45984, 20899, 2, 1, 24,
                "JoJo's Bizarre Adventure: Stardust Crusaders", 2014
            ),
            jojoItem(
                419352, 26055, 2, 25, 24,
                "JoJo's Bizarre Adventure: Stardust Crusaders - Battle in Egypt", 2015
            )
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, items, 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(
            listOf(
                entry(
                    key = "ep2-25", season = 2, number = 25, finished = true,
                    kind = Kind.ANIME,
                    url = "/anime/jojos-bizarre-adventure/staffel-2/episode-25"
                )
            )
        )
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val binding = store.bindings.single()
        assertEquals("mal:26055", binding.bucket)
        assertEquals("simkl:anime:419352", binding.remoteId)
        val pushed = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(26055, pushed.ref.ids.mal)
        assertEquals(MediaKey(null, 1), pushed.key)
    }

    @Test fun simklSplitAnimeMapsLocalSeasonByAbsoluteTvdbEpisode() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(imdb = "tt7441658", mal = 34572),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ): MappedMalEpisode {
                val absolute = absoluteEpisode(titleUrl, source, season, number)
                return if (season >= 5) {
                    MappedMalEpisode(61967, number, absolute, season, number, true)
                } else {
                    MappedMalEpisode(34572, absolute, absolute, season, number, false)
                }
            }
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ): Int = when (season) {
                1 -> number
                2 -> 51 + number
                3 -> 102 + number
                4 -> 154 + number
                else -> 170 + number
            }
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes(
                tvdb = when {
                    absolute in 1..170 -> ServiceEpisode(1, absolute)
                    absolute in 171..183 -> ServiceEpisode(2, absolute - 170)
                    else -> null
                }
            )
        }
        val base = RemoteItem(
            remoteId = "simkl:anime:644079", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tmdb = 73223, tvdb = 331753, mal = 34572, simkl = 644079
            ),
            title = "Black Clover", year = 2017, bucket = "mal:34572",
            tvdbEpisodes = (1..170).associate {
                MediaKey(null, it) to ServiceEpisode(1, it)
            },
            mappedTvdbSeasons = listOf(1),
            coveredSeasons = setOf(1)
        )
        val split = RemoteItem(
            remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tmdb = 336735, tvdb = 331753, mal = 61967, simkl = 2829490
            ),
            title = "Black Clover 2nd Season", year = 2026, bucket = "mal:61967",
            tvdbEpisodes = (1..13).associate {
                MediaKey(null, it) to ServiceEpisode(2, it)
            },
            mappedTvdbSeasons = listOf(2),
            coveredSeasons = setOf(2)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val ep1 = entry(
            key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-1/episode-1"
        )
        val ep2 = entry(
            key = "ep2", season = 2, number = 1, finished = true,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-2/episode-1"
        )
        val ep5 = entry(
            key = "ep5", season = 5, number = 2, finished = true,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-2"
        )
        val library = ProgressPort(listOf(ep1, ep2, ep5))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("mal:34572", "mal:61967"), bindings.map { it.bucket }.toSet())
        assertEquals(
            "simkl:anime:2829490",
            bindings.first { it.bucket == "mal:61967" }.remoteId
        )
        assertFalse(library.progress.first { it.key == "ep1" }.finished)
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
            .associate { it.ref.bucket to it.key }
        assertEquals(
            mapOf("mal:34572" to MediaKey(null, 52), "mal:61967" to MediaKey(null, 2)),
            watched
        )
    }

    @Test fun simklSplitAnimeUsesTvdbCoordinateWithoutMalRuleOrLookup() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(imdb = "tt7441658", mal = 34572),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(malId, 170 + number, 170 + number, season, number, false)
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = 170 + number
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes()
        }
        val base = RemoteItem(
            remoteId = "simkl:anime:644079", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 34572, simkl = 644079
            ),
            title = "Black Clover", year = 2017, bucket = "mal:34572",
            tvdbEpisodes = (1..170).associate {
                MediaKey(null, it) to ServiceEpisode(1, it)
            },
            mappedTvdbSeasons = listOf(1),
            coveredSeasons = setOf(1)
        )
        val split = RemoteItem(
            remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 61967, simkl = 2829490
            ),
            title = "Black Clover 2nd Season", year = 2026, bucket = "mal:61967",
            tvdbEpisodes = (1..13).associate {
                MediaKey(null, it) to ServiceEpisode(2, it)
            },
            mappedTvdbSeasons = listOf(2),
            coveredSeasons = setOf(2)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val ep5 = entry(
            key = "ep5", season = 5, number = 1, finished = true,
            kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-1"
        )
        val library = ProgressPort(listOf(ep5))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val binding = store.bindings.single()
        assertEquals("mal:61967", binding.bucket)
        assertEquals("simkl:anime:2829490", binding.remoteId)
        val pushed = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(61967, pushed.ref.ids.mal)
        assertEquals(MediaKey(null, 1), pushed.key)
    }

    @Test fun manualSplitAnimeBindingMapsEpisodesByTvdbSeason() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(imdb = "tt7441658", mal = 34572),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(malId, 170 + number, 170 + number, season, number, false)
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = 170 + number
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes(
                tvdb = if (absolute in 171..183) ServiceEpisode(2, absolute - 170) else null
            )
        }
        val url1 = "/anime/black-clover/staffel-5/episode-1"
        val url2 = "/anime/black-clover/staffel-5/episode-2"
        val titleKey = titleUrl(url1)
        val base = RemoteItem(
            remoteId = "simkl:anime:644079", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 34572, simkl = 644079
            ),
            title = "Black Clover", year = 2017, bucket = "mal:34572",
            tvdbEpisodes = (1..170).associate {
                MediaKey(null, it) to ServiceEpisode(1, it)
            },
            mappedTvdbSeasons = listOf(1),
            coveredSeasons = setOf(1)
        )
        val split = RemoteItem(
            remoteId = "simkl:anime:2829490", kind = TrackKind.ANIME,
            ids = TrackingIds(
                imdb = "tt7441658", tvdb = 331753, mal = 61967, simkl = 2829490
            ),
            title = "Black Clover 2nd Season", year = 2026, bucket = "mal:61967",
            watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 5_000L),
            tvdbEpisodes = (1..13).associate {
                MediaKey(null, it) to ServiceEpisode(2, it)
            },
            mappedTvdbSeasons = listOf(2),
            coveredSeasons = setOf(2)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "mal:61967", remoteId = "simkl:anime:2829490", manual = true,
                numbering = "ANIME_ABSOLUTE", title = "Black Clover 2nd Season", updatedAt = 1L,
                kind = Kind.ANIME, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.ANIME,
                remoteIds = TrackingIds(mal = 61967, tvdb = 331753, simkl = 2829490)
            )
        )
        val ep1 = entry(
            key = "ep1", season = 5, number = 1, finished = false, positionMs = 50_000L,
            kind = Kind.ANIME, url = url1
        )
        val ep2 = entry(
            key = "ep2", season = 5, number = 2, finished = true,
            kind = Kind.ANIME, url = url2
        )
        val library = ProgressPort(listOf(ep1, ep2))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        assertTrue(library.progress.first { it.key == "ep1" }.finished)
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(61967, watched.ref.ids.mal)
        assertEquals("mal:61967", watched.ref.bucket)
        assertEquals(MediaKey(null, 2), watched.key)
    }

    @Test fun mdbListSplitShowSeasonsBindAndPushToRightEntry() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Show", 2020, kind, source, "tt99",
                ExternalIds(imdb = "tt99", tmdb = 10, tvdb = 99),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
        val first = RemoteItem(
            remoteId = "mdblist:a", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, mdblist = "a"),
            title = "Split Show", year = 2020,
            watched = setOf(MediaKey(1, 1)), coveredSeasons = setOf(1, 2)
        )
        val second = RemoteItem(
            remoteId = "mdblist:b", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, mdblist = "b"),
            title = "Split Show Season 3", year = 2022, coveredSeasons = setOf(3)
        )
        val source = Provider(TrackingService.MDBLIST).apply {
            snapshot = RemoteSnapshot(TrackingService.MDBLIST, listOf(first, second), 1L)
        }
        val store = MemoryStore()
        val ep1 = entry(
            key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L,
            url = "/show/split/staffel-1/episode-1"
        )
        val ep3 = entry(
            key = "ep3", season = 3, number = 1, finished = true,
            url = "/show/split/staffel-3/episode-1"
        )
        val library = ProgressPort(listOf(ep1, ep3))
        manager(
            TrackingConfig(true, setOf(TrackingService.MDBLIST), TrackingService.MDBLIST),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.MDBLIST }
        assertEquals(setOf("mdblist:a", "mdblist:b"), bindings.map { it.remoteId }.toSet())
        assertTrue(library.progress.first { it.key == "ep1" }.finished)
        val pushed = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals("b", pushed.ref.ids.mdblist)
        assertEquals(MediaKey(3, 1), pushed.key)
    }

    @Test fun eachFilmInMoviesListGetsOwnBindingAndManualAssignment() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ): TitleMetadata {
                if (titleUrl.contains("#film=")) {
                    val number = titleUrl.substringAfter("#film=").substringBefore('.').toIntOrNull() ?: 0
                    return TitleMetadata(
                        titleUrl, title, 2020 + number, Kind.MOVIE, source, "tt50$number",
                        ExternalIds(imdb = "tt50$number", tmdb = 500 + number),
                        MetadataStatus.FILLED, MetadataOrigin.TMDB, 1L, null, null
                    )
                }
                return super.metadata(kind, titleUrl, title, source)
            }
        }
        val film1 = ProgressEntry(
            key = "/serie/show/staffel-0/episode-1", title = "Film Eins", showTitle = "Show",
            url = "/serie/show/staffel-0/episode-1", source = SourceId.SERIENSTREAM.name,
            kind = Kind.SERIES.name, season = 0, number = 1,
            positionMs = 1_000L, durationMs = 100_000L
        )
        val film2 = ProgressEntry(
            key = "/serie/show/staffel-0/episode-2", title = "Film Zwei", showTitle = "Show",
            url = "/serie/show/staffel-0/episode-2", source = SourceId.SERIENSTREAM.name,
            kind = Kind.SERIES.name, season = 0, number = 2,
            positionMs = 100_000L, durationMs = 100_000L
        )
        val remote1 = RemoteItem(
            remoteId = "simkl:movie:501", kind = TrackKind.MOVIE,
            ids = TrackingIds(imdb = "tt501", tmdb = 501), title = "Film Eins",
            watched = setOf(MediaKey.MOVIE), watchedAt = mapOf(MediaKey.MOVIE to 9_000L)
        )
        val remote2 = RemoteItem(
            remoteId = "simkl:movie:502", kind = TrackKind.MOVIE,
            ids = TrackingIds(imdb = "tt502", tmdb = 502), title = "Film Zwei"
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(remote1, remote2), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(film1, film2))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(2, bindings.size)
        assertEquals(setOf("tt501", "tt502"), bindings.mapNotNull { it.remoteIds?.imdb }.toSet())
        assertEquals(
            setOf("simkl:movie:501", "simkl:movie:502"),
            bindings.map { it.remoteId }.toSet()
        )
        assertTrue(bindings.all { it.titleKey.contains("#film=") })
        assertTrue(library.progress.first { it.key == film1.key }.finished)
        val pushed = source.pushed.single() as PushCommand.Watched
        assertEquals(502, pushed.ref.ids.tmdb)
        assertEquals(MediaKey.MOVIE, pushed.key)

        var savedTitleKey: String? = null
        val manualStore = MemoryStore()
        val manualManager = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            manualStore, listOf(source), ProgressPort(emptyList()), lookup,
            onBindingSaved = { _, _, key -> savedTitleKey = key }
        )
        val searchHit = RemoteItem(
            remoteId = "simkl:movie:777", kind = TrackKind.MOVIE,
            ids = TrackingIds(imdb = "tt777", tmdb = 777), title = "Anderer Film"
        )
        val ok = manualManager.bindManually(
            "p", TrackingService.SIMKL,
            "/serie/show#film=2", Kind.MOVIE, "Film Zwei", SourceId.SERIENSTREAM, searchHit
        )
        assertTrue(ok)
        assertEquals("/serie/show#film=2", savedTitleKey)
        assertTrue(manualStore.bindings.single().titleKey.endsWith("#film=2"))
    }

    @Test fun filmInMoviesListUsesOwnMetadataAndMovieTarget() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ): TitleMetadata {
                if (titleUrl.contains("#film=")) {
                    assertEquals(Kind.MOVIE, kind)
                    assertEquals("Der Film", title)
                    return TitleMetadata(
                        titleUrl, title, 2020, Kind.MOVIE, source, "tt555",
                        ExternalIds(imdb = "tt555", tmdb = 555),
                        MetadataStatus.FILLED, MetadataOrigin.TMDB, 1L, null, null
                    )
                }
                return super.metadata(kind, titleUrl, title, source)
            }
        }
        val film = ProgressEntry(
            key = "/serie/show/staffel-0/episode-5", title = "Der Film", showTitle = "Show",
            url = "/serie/show/staffel-0/episode-5", source = SourceId.SERIENSTREAM.name,
            kind = Kind.SERIES.name, season = 0, number = 5,
            positionMs = 1_000L, durationMs = 100_000L
        )
        val remote = RemoteItem(
            remoteId = "simkl:movie:555", kind = TrackKind.MOVIE,
            ids = TrackingIds(imdb = "tt555", tmdb = 555), title = "Der Film",
            watched = setOf(MediaKey.MOVIE), watchedAt = mapOf(MediaKey.MOVIE to 9_000L)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(remote), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(film))
        val report = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, lookup
        ).sync("p")
        val binding = store.bindings.single()
        assertTrue(binding.titleKey.endsWith("#film=5"))
        assertEquals("title", binding.bucket)
        assertEquals("simkl:movie:555", binding.remoteId)
        assertTrue(library.progress.single { it.key == film.key }.finished)
        assertEquals(0, report.unassigned)
    }

    @Test fun animeFilmInMoviesListBindsMdbListMovieEntry() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ): TitleMetadata {
                if (titleUrl.contains("#film=")) {
                    assertEquals(Kind.ANIME, kind)
                    return TitleMetadata(
                        titleUrl, title, 2020, Kind.ANIME, source, "tt777",
                        ExternalIds(imdb = "tt777", tmdb = 777),
                        MetadataStatus.FILLED, MetadataOrigin.TMDB, 1L, null, null
                    )
                }
                return super.metadata(kind, titleUrl, title, source)
            }
        }
        val film = ProgressEntry(
            key = "/anime/show/filme/film-7", title = "Anime Film", showTitle = "Show",
            url = "/anime/show/filme/film-7", source = SourceId.ANIWORLD.name,
            kind = Kind.ANIME.name, season = 0, number = 7,
            positionMs = 1_000L, durationMs = 100_000L
        )
        val remote = RemoteItem(
            remoteId = "mdblist:777", kind = TrackKind.MOVIE,
            ids = TrackingIds(imdb = "tt777", tmdb = 777), title = "Anime Film",
            bucket = "title", watched = setOf(MediaKey.MOVIE),
            watchedAt = mapOf(MediaKey.MOVIE to 9_000L)
        )
        val source = Provider(TrackingService.MDBLIST).apply {
            snapshot = RemoteSnapshot(TrackingService.MDBLIST, listOf(remote), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(film))
        val report = manager(
            TrackingConfig(true, setOf(TrackingService.MDBLIST), TrackingService.MDBLIST),
            store, listOf(source), library, lookup
        ).sync("p")
        val binding = store.bindings.single()
        assertTrue(binding.titleKey.endsWith("/anime/show#film=7"))
        assertEquals("mdblist:777", binding.remoteId)
        assertTrue(binding.titleKey.contains("#film="))
        assertTrue(library.progress.single { it.key == film.key }.finished)
        assertEquals(0, report.unassigned)
    }

    @Test fun conflictResolveLocalQueuesPushAndRemoteAppliesWithoutEcho() = runBlocking {
        val localEntry = entry(finished = false, positionMs = 50_000L, durationMs = 100_000L)
        val conflictTitle = titleUrl(localEntry.url)

        val localStore = MemoryStore()
        localStore.baselines["p|$conflictTitle|SIMKL|title"] = TrackingState(resume = mapOf(MediaKey(1, 1) to 40))
        val localConflict = localStore.saveConflict("p", TrackingConflict(
            id = 0, service = TrackingService.SIMKL, titleKey = conflictTitle, bucket = "title",
            mediaKey = MediaKey(1, 1), field = "RESUME", localValue = "50", remoteValue = "70"
        ))
        val localProvider = Provider(TrackingService.SIMKL)
        val localLibrary = ProgressPort(listOf(localEntry))
        val localManager = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), localStore, listOf(localProvider), localLibrary)
        localManager.resolveConflict("p", localConflict, chooseLocal = true)
        val queued = localStore.pending("p", TrackingService.SIMKL).single().intent as TrackingIntent.Playback
        assertEquals(PlaybackSignal.PAUSE, queued.signal)
        assertEquals(50, queued.percent)
        assertTrue(localProvider.pushed.isEmpty())
        assertNotNull(localStore.conflicts.first { it.id == localConflict }.resolvedAt)
        assertEquals(40, localStore.baseline("p", conflictTitle, TrackingService.SIMKL, "title").resume[MediaKey(1, 1)])

        val remoteStore = MemoryStore()
        remoteStore.baselines["p|$conflictTitle|SIMKL|title"] = TrackingState(resume = mapOf(MediaKey(1, 1) to 40))
        val remoteConflict = remoteStore.saveConflict("p", TrackingConflict(
            id = 0, service = TrackingService.SIMKL, titleKey = conflictTitle, bucket = "title",
            mediaKey = MediaKey(1, 1), field = "RESUME", localValue = "50", remoteValue = "70"
        ))
        val remoteProvider = Provider(TrackingService.SIMKL)
        val remoteLibrary = ProgressPort(listOf(localEntry))
        val remoteManager = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), remoteStore, listOf(remoteProvider), remoteLibrary)
        remoteManager.resolveConflict("p", remoteConflict, chooseLocal = false)
        assertTrue(remoteStore.pending("p", TrackingService.SIMKL).isEmpty())
        assertTrue(remoteProvider.pushed.isEmpty())
        val applied = remoteLibrary.saved.single()
        assertEquals(70_000L, applied.positionMs)
        assertFalse(applied.finished)
        assertEquals(70, remoteStore.baseline("p", conflictTitle, TrackingService.SIMKL, "title").resume[MediaKey(1, 1)])
        assertNotNull(remoteStore.conflicts.first { it.id == remoteConflict }.resolvedAt)
    }

    @Test fun malPushReceivesContiguousPrefixCount() = runBlocking {
        val source = Provider(TrackingService.MAL).apply {
            snapshot = RemoteSnapshot(
                TrackingService.MAL,
                listOf(RemoteItem("mal:16498", TrackKind.ANIME, TrackingIds(mal = 16498), "Show", bucket = "mal:16498")),
                1L
            )
        }
        val store = MemoryStore()
        val entries = listOf(1, 2, 4).map { n ->
            entry(key = "ep$n", season = 1, number = n, finished = true, kind = Kind.ANIME, url = "/anime/show/staffel-1/episode-$n")
        }
        val library = ProgressPort(entries)
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.MAL), importService = null,
            animeMode = de.nova.player.tracking.AnimeTrackingMode.MAL
        )
        manager(config, store, listOf(source), library).sync("p")
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
        assertTrue(watched.isNotEmpty())
        assertTrue(watched.all { it.count == 2 })
    }

    @Test fun unboundRemoteTitleIsCountedInReport() = runBlocking {
        val remote = RemoteItem(
            remoteId = "simkl:999", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt999", tmdb = 999, tvdb = 999), title = "Other",
            watched = setOf(MediaKey(1, 1))
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(remote), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(entry(finished = false, positionMs = 50_000L)))
        val report = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library
        ).sync("p")
        assertEquals(1, report.unassigned)
        assertTrue(library.saved.isEmpty())
        assertTrue(source.pushed.isEmpty())
        assertTrue(store.bindings.isEmpty())
    }

    @Test fun targetSkipsUnsupportedResumeAndDoesNotFail() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val malCaps = TrackerCapabilities(setOf(TrackKind.ANIME), status = true, resume = false)
        val malSnapshot = RemoteSnapshot(
            TrackingService.MAL,
            listOf(RemoteItem("mal:16498", TrackKind.ANIME, TrackingIds(mal = 16498), "Show", bucket = "mal:16498")),
            1L
        )
        val target = Provider(TrackingService.MAL, malCaps).apply { snapshot = malSnapshot }
        val animeEntry = entry(
            key = "anime-1", season = 1, number = 1, finished = false,
            positionMs = 50_000L, kind = Kind.ANIME, url = "/anime/show/staffel-1/episode-1"
        )
        val library = ProgressPort(listOf(animeEntry))
        val store = MemoryStore()
        val config = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.SIMKL, TrackingService.MAL),
            importService = TrackingService.SIMKL,
            parallelEnabled = true,
            parallelTargets = setOf(TrackingService.MAL)
        )
        val report = manager(config, store, listOf(source, target), library).sync("p")
        assertTrue(target.pushed.isEmpty())
        assertTrue(store.conflicts.isEmpty())
        assertTrue(store.pending("p", TrackingService.MAL).isEmpty())
        val malReport = report.services.firstOrNull { it.service == "MAL" }
        assertNotNull(malReport)
        assertTrue(malReport!!.ok)
        assertTrue(store.baseline("p", titleUrl(animeEntry.url), TrackingService.MAL, "mal:16498").resume.isEmpty())
    }

    @Test fun targetCommitsSafePushWhenAnotherFieldConflicts() = runBlocking {
        val ep1 = entry(key = "ep1", season = 1, number = 1, finished = false, positionMs = 50_000L)
        val ep2 = entry(key = "ep2", season = 1, number = 2, finished = true, url = "/show/staffel-1/episode-2")
        val library = ProgressPort(listOf(ep1, ep2))
        val targetItem = RemoteItem(
            remoteId = "mdblist:tt1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show",
            watched = emptySet(), resume = listOf(RemoteResume(MediaKey(1, 1), 70, 1L))
        )
        val target = Provider(TrackingService.MDBLIST).apply {
            snapshot = RemoteSnapshot(TrackingService.MDBLIST, listOf(targetItem), 1L)
        }
        val source = Provider(TrackingService.SIMKL)
        val store = MemoryStore()
        val config = TrackingConfig(
            enabled = true,
            connected = setOf(TrackingService.SIMKL, TrackingService.MDBLIST),
            importService = TrackingService.SIMKL,
            parallelEnabled = true,
            parallelTargets = setOf(TrackingService.MDBLIST)
        )
        val m = manager(config, store, listOf(source, target), library)
        val first = m.sync("p")
        assertEquals(1, target.pushed.size)
        assertTrue(target.pushed.single() is PushCommand.Watched)
        assertEquals(1, store.conflicts.count { it.resolvedAt == null && it.field == "RESUME" })
        val titleKey = titleUrl(ep2.url)
        assertTrue(MediaKey(1, 2) in store.baseline("p", titleKey, TrackingService.MDBLIST, "title").watched)
        assertTrue(first.services.first { it.service == "MDBLIST" }.ok)
        target.snapshot = RemoteSnapshot(
            TrackingService.MDBLIST,
            listOf(targetItem.copy(watched = setOf(MediaKey(1, 2)))),
            2L
        )
        m.sync("p")
        assertEquals(1, target.pushed.size)
        assertEquals(1, store.conflicts.count { it.resolvedAt == null && it.field == "RESUME" })
    }

    @Test fun applyRemoteToEpisodesOnlyKeepsNewerLocalUnfinishedProgress() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val remoteItem = RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show",
            watched = setOf(MediaKey(1, 1)), watchedAt = mapOf(MediaKey(1, 1) to 1_000L)
        )
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)

        fun binding() = TrackingBinding(
            profile = "p", titleKey = titleKey, service = TrackingService.SIMKL, bucket = "title",
            remoteId = "simkl:1", manual = true, numbering = "STANDARD", title = "Show", updatedAt = 1L
        )
        val older = entry(key = "ep-1", finished = false, positionMs = 50_000L).copy(updatedAt = 500L)
        val olderStore = MemoryStore()
        olderStore.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L))
        olderStore.putBinding(binding())
        val olderLibrary = ProgressPort(listOf(older))
        val changedOlder = manager(config, olderStore, listOf(Provider(TrackingService.SIMKL)), olderLibrary)
            .applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(1, changedOlder)
        assertTrue(olderLibrary.saved.single().finished)
        val changedOlderAgain = manager(config, olderStore, listOf(Provider(TrackingService.SIMKL)), olderLibrary)
            .applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(0, changedOlderAgain)
        assertEquals(1, olderLibrary.saved.size)
        assertEquals(1_000L, olderLibrary.progress.single().updatedAt)

        val finishedLocal = older.copy(
            positionMs = 100_000L,
            durationMs = 100_000L,
            updatedAt = 5_000L
        )
        val finishedStore = MemoryStore()
        finishedStore.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L))
        finishedStore.putBinding(binding())
        val finishedLibrary = ProgressPort(listOf(finishedLocal))
        val changedFinished = manager(config, finishedStore, listOf(Provider(TrackingService.SIMKL)), finishedLibrary)
            .applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(0, changedFinished)
        assertTrue(finishedLibrary.saved.isEmpty())
        assertEquals(5_000L, finishedLibrary.progress.single().updatedAt)

        val newer = older.copy(updatedAt = 2_000L)
        val newerStore = MemoryStore()
        newerStore.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L))
        newerStore.putBinding(binding())
        val newerLibrary = ProgressPort(listOf(newer))
        val changedNewer = manager(config, newerStore, listOf(Provider(TrackingService.SIMKL)), newerLibrary)
            .applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(0, changedNewer)
        assertTrue(newerLibrary.saved.isEmpty())
        assertFalse(newerLibrary.progress.single().finished)
    }

    @Test fun applyRemoteToEpisodesResumeIsIdempotent() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val remoteItem = RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show",
            resume = listOf(RemoteResume(MediaKey(1, 1), 40, 1_000L))
        )
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val binding = TrackingBinding(
            profile = "p", titleKey = titleKey, service = TrackingService.SIMKL, bucket = "title",
            remoteId = "simkl:1", manual = true, numbering = "STANDARD", title = "Show", updatedAt = 1L
        )
        val store = MemoryStore()
        store.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L))
        store.putBinding(binding)
        val library = ProgressPort(listOf(entry(key = "ep-1", positionMs = 1_000L)))
        val remoteManager = manager(config, store, listOf(Provider(TrackingService.SIMKL)), library)
        assertEquals(
            1,
            remoteManager.applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        )
        assertEquals(40, store.resumePercent("p", episode.url))
        assertEquals(
            0,
            remoteManager.applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        )
        assertEquals(40, store.resumePercent("p", episode.url))
    }

    @Test fun applyRemoteToEpisodesAutoBindsOnOpenFromSnapshot() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val remoteItem = RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show",
            watched = setOf(MediaKey(1, 1)), watchedAt = mapOf(MediaKey(1, 1) to 1_000L)
        )
        val store = MemoryStore()
        store.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L))
        val library = ProgressPort(emptyList())
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val changed = manager(config, store, listOf(Provider(TrackingService.SIMKL)), library)
            .applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(1, changed)
        assertTrue(library.saved.single().finished)
        val binding = store.bindings.single()
        assertFalse(binding.manual)
        assertEquals(titleKey, binding.titleKey)
        assertEquals("title", binding.bucket)
    }

    @Test fun applyRemoteToEpisodesDoesNotBindTitleOutsideAccount() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val store = MemoryStore()
        store.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, emptyList(), 1L))
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL).apply {
            searchItems = listOf(
                RemoteItem(
                    remoteId = "simkl:search:9", kind = TrackKind.SHOW,
                    ids = TrackingIds(tmdb = 99), title = "Show", year = 2020,
                    watched = setOf(MediaKey(1, 1))
                )
            )
        }
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val changed = manager(config, store, listOf(source), library)
            .applyRemoteToEpisodes("p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(0, changed)
        assertTrue(source.searched.isEmpty())
        assertTrue(store.bindings.isEmpty())
    }

    @Test fun applyRemoteToEpisodesBindsSimklMovieFromTmdbLookupWhenNotInLibrary() = runBlocking {
        val url = "/film/muppets"
        val titleKey = titleUrl(url)
        val movie = Episode(title = "Film", url = url, number = 1, season = 0, isMovie = true)
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Die Muppets Weihnachtsgeschichte", 1992, kind, source,
                    "tt0104940", ExternalIds(imdb = "tt0104940", tmdb = 10437),
                    MetadataStatus.FILLED, MetadataOrigin.TMDB, 1L, null, null
                )
        }
        val remoteItem = RemoteItem(
            remoteId = "simkl:movie:64032", kind = TrackKind.MOVIE,
            ids = TrackingIds(imdb = "tt0104940", tmdb = 10437, simkl = 64032),
            title = "The Muppet Christmas Carol", year = 1992
        )
        val store = MemoryStore()
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL).apply {
            refresh = TitleRefresh(remoteItem)
        }
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        manager(config, store, listOf(source), library, lookup).applyRemoteToEpisodes(
            "p", titleKey, Kind.MOVIE, "Die Muppets Weihnachtsgeschichte", SourceId.ANIWORLD,
            listOf(movie), refreshRemote = true
        )
        val binding = store.bindings.single()
        assertEquals("simkl:movie:64032", binding.remoteId)
        assertEquals(64032, binding.remoteIds?.simkl)
        assertEquals(10437, binding.remoteIds?.tmdb)
        assertEquals(1, source.refreshCalls)
    }

    @Test fun applyRemoteToEpisodesRefreshesLiveSimklStateOnOpen() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val remoteItem = RemoteItem(
            remoteId = "simkl:show:11121", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22, simkl = 11121), title = "Show",
            watched = setOf(MediaKey(1, 1)), watchedAt = mapOf(MediaKey(1, 1) to 1_000L)
        )
        val store = MemoryStore()
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL).apply {
            refresh = TitleRefresh(remoteItem)
        }
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val changed = manager(config, store, listOf(source), library)
            .applyRemoteToEpisodes(
                "p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode),
                refreshRemote = true
            )
        assertEquals(1, source.refreshCalls)
        assertEquals(1, changed)
        assertTrue(library.saved.single().finished)
        assertTrue(
            store.remote("p", TrackingService.SIMKL)!!.items.any {
                it.remoteId == "simkl:show:11121"
            }
        )
    }

    @Test fun refreshWithoutSimklEntryDropsStaleWatchedState() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val stale = RemoteItem(
            remoteId = "simkl:show:11121", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22, simkl = 11121), title = "Show",
            watched = setOf(MediaKey(1, 1)), watchedAt = mapOf(MediaKey(1, 1) to 1_000L)
        )
        val store = MemoryStore()
        store.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(stale), 1L))
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL).apply {
            refresh = TitleRefresh(null)
        }
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val changed = manager(config, store, listOf(source), library)
            .applyRemoteToEpisodes(
                "p", titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, listOf(episode),
                refreshRemote = true
            )
        assertEquals(1, source.refreshCalls)
        assertEquals(0, changed)
        assertTrue(library.saved.isEmpty())
        assertTrue(store.remote("p", TrackingService.SIMKL)!!.items.isEmpty())
    }

    @Test fun refreshKeepsOldIdsAndAnimeBucket() = runBlocking {
        val url = "/anime/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Show", 2024, kind, source, null,
                    ExternalIds(tmdb = 1), MetadataStatus.FILLED,
                    MetadataOrigin.MDBLIST, 1L, null, null
                )
        }
        val oldItem = RemoteItem(
            remoteId = "simkl:anime:439744", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 16498, simkl = 439744, tmdb = 1), title = "Show",
            bucket = "mal:16498", watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 500L),
            resume = listOf(RemoteResume(MediaKey(null, 2), 40, 500L))
        )
        val fresh = RemoteItem(
            remoteId = "simkl:anime:439744", kind = TrackKind.ANIME,
            ids = TrackingIds(simkl = 439744), title = "Show",
            bucket = "simkl:439744", watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 1_000L)
        )
        val store = MemoryStore()
        store.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(oldItem), 1L))
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL).apply {
            refresh = TitleRefresh(fresh)
        }
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val changed = manager(config, store, listOf(source), library, lookup)
            .applyRemoteToEpisodes(
                "p", titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, listOf(episode),
                refreshRemote = true
            )
        assertEquals(1, changed)
        val updated = store.remote("p", TrackingService.SIMKL)!!.items.single()
        assertEquals("mal:16498", updated.bucket)
        assertEquals(16498, updated.ids.mal)
        assertEquals(1, updated.resume.size)
    }

    @Test fun animeWithoutMalImportsByAbsoluteSimklNumber() = runBlocking {
        val url = "/anime/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Show", 2024, kind, source, null,
                    ExternalIds(tmdb = 1), MetadataStatus.FILLED,
                    MetadataOrigin.MDBLIST, 1L, null, null
                )
        }
        val remoteItem = RemoteItem(
            remoteId = "simkl:anime:727", kind = TrackKind.ANIME,
            ids = TrackingIds(simkl = 727), title = "Show", year = 2024,
            bucket = "simkl:727", watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 1_000L)
        )
        val store = MemoryStore()
        store.saveRemote("p", RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L))
        val library = ProgressPort(emptyList())
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val changed = manager(config, store, listOf(Provider(TrackingService.SIMKL)), library, lookup)
            .applyRemoteToEpisodes("p", titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, listOf(episode))
        assertEquals(1, changed)
        assertTrue(library.saved.single().finished)
    }

    @Test fun showTitleCloseToAnotherShowIsNotAutoBound() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Dark", 2008, kind, source, null,
                    ExternalIds(tmdb = 1), MetadataStatus.FILLED,
                    MetadataOrigin.MDBLIST, 1L, null, null
                )
        }
        val url = "/serie/dark"
        val watch = WatchEntry(
            url = url, title = "Dark", source = SourceId.SERIENSTREAM.name,
            kind = Kind.SERIES.name, addedAt = 1L
        )
        val remoteItem = RemoteItem(
            remoteId = "simkl:show:9", kind = TrackKind.SHOW,
            ids = TrackingIds(tmdb = 99), title = "Dark Matter", year = 2008
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L)
        }
        val store = MemoryStore()
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        manager(config, store, listOf(source), ProgressPort(emptyList(), listOf(watch)), lookup).sync("p")
        assertTrue(store.bindings.isEmpty())
    }

    @Test fun animeWatchlistBindsOnSyncAndImportsWatchedOnOpen() = runBlocking {
        val url = "/anime/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val watch = WatchEntry(
            url = url, title = "Show", source = SourceId.ANIWORLD.name,
            kind = Kind.ANIME.name, addedAt = 1L
        )
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Show", 2024, kind, source, null,
                    ExternalIds(tmdb = 1, tvdb = 22), MetadataStatus.FILLED,
                    MetadataOrigin.MDBLIST, 1L, null, null
                )
        }
        val remoteItem = RemoteItem(
            remoteId = "simkl:anime:439744", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 16498, simkl = 439744, tmdb = 1), title = "Die Show",
            bucket = "mal:16498", watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 1_000L)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(emptyList(), listOf(watch))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val m = manager(config, store, listOf(source), library, lookup)
        m.sync("p")
        val binding = store.bindings.single()
        assertEquals("mal:16498", binding.bucket)
        assertFalse(binding.manual)
        val episode = Episode(title = "Folge 1", url = url, number = 1, season = 1)
        val changed = m.applyRemoteToEpisodes(
            "p", titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, listOf(episode)
        )
        assertEquals(1, changed)
        assertTrue(library.saved.single().finished)
    }

    @Test fun openStatusConflictKeepsQueuedStatusPending() = runBlocking {
        val localEntry = entry()
        val titleKey = titleUrl(localEntry.url)
        val store = MemoryStore()
        val library = ProgressPort(listOf(localEntry))
        val remoteItem = RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show",
            status = WatchStatus.WATCHING
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(remoteItem), 1L)
        }
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL, bucket = "title",
                remoteId = "simkl:1", manual = true, numbering = "STANDARD", title = "Show", updatedAt = 1L
            )
        )
        store.saveConflict(
            "p",
            TrackingConflict(
                id = 0, service = TrackingService.SIMKL, titleKey = titleKey, bucket = "title",
                mediaKey = null, field = "STATUS", localValue = "COMPLETED", remoteValue = "WATCHING"
            )
        )
        val intent = TrackingIntent.Status(
            titleKey = titleKey, kind = Kind.SERIES, title = "Show", source = SourceId.ANIWORLD,
            season = 1, number = 1, episodeKey = "ep-1", eventId = "st1", at = 100L,
            status = WatchStatus.COMPLETED
        )
        assertTrue(store.enqueue("p", singlePlan(TrackingService.SIMKL), intent))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        manager(config, store, listOf(source), library).sync("p")
        assertTrue(source.pushed.isEmpty())
        assertTrue(store.pending("p", TrackingService.SIMKL).any { it.intent == intent })
    }

    @Test fun malWatchWithNoFinishedPrefixDoesNotPushUnwatched() = runBlocking {
        val localEntry = entry(
            key = "ep1", finished = false, positionMs = 1_000L, kind = Kind.ANIME,
            url = "/anime/show/staffel-1/episode-1"
        )
        val titleKey = titleUrl(localEntry.url)
        val remoteItem = RemoteItem(
            remoteId = "mal:16498", kind = TrackKind.ANIME, ids = TrackingIds(mal = 16498),
            title = "Show", bucket = "mal:16498"
        )
        val source = Provider(
            TrackingService.MAL,
            TrackerCapabilities(setOf(TrackKind.ANIME), status = true, resume = false)
        ).apply { snapshot = RemoteSnapshot(TrackingService.MAL, listOf(remoteItem), 1L) }
        val store = MemoryStore()
        val library = ProgressPort(listOf(localEntry))
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.MAL), importService = null,
            animeMode = AnimeTrackingMode.MAL
        )
        val intent = TrackingIntent.Watch(
            titleKey = titleKey, kind = Kind.ANIME, title = "Show", source = SourceId.ANIWORLD,
            season = 1, number = 1, episodeKey = "ep1", eventId = "w1", at = 100L
        )
        assertTrue(store.enqueue("p", TrackingSelection.plan(config), intent))
        val report = manager(config, store, listOf(source), library).sync("p")
        assertTrue(source.pushed.isEmpty())
        assertTrue(store.pending("p", TrackingService.MAL).isEmpty())
        assertEquals(OutboxState.FAILED, store.outbox.single().state)
        val malReport = report.services.first { it.service == "MAL" }
        assertFalse(malReport.ok)
        assertTrue(malReport.failed > 0)
    }

    @Test fun failedPushDoesNotCommitLocalChangeToBaseline() = runBlocking {
        val localEntry = entry(finished = true)
        val titleKey = titleUrl(localEntry.url)
        val store = MemoryStore()
        val source = Provider(TrackingService.SIMKL).apply {
            pushError = TrackingApiException(500, null, "down")
            snapshot = RemoteSnapshot(
                TrackingService.SIMKL,
                listOf(RemoteItem(
                    remoteId = "simkl:1", kind = TrackKind.SHOW,
                    ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show"
                )),
                1L
            )
        }
        val library = ProgressPort(listOf(localEntry))
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val m = manager(config, store, listOf(source), library)
        m.sync("p")
        assertTrue(MediaKey(1, 1) !in store.baseline("p", titleKey, TrackingService.SIMKL, "title").watched)
        assertTrue(store.outbox.any { it.state == OutboxState.PENDING })
        store.updateOutbox(store.outbox.single().id, OutboxState.PENDING, 0L, null)
        source.pushError = null
        m.sync("p")
        assertTrue(source.pushed.any { it is PushCommand.Watched })
        assertTrue(MediaKey(1, 1) in store.baseline("p", titleKey, TrackingService.SIMKL, "title").watched)
        assertTrue(store.outbox.any { it.state == OutboxState.SENT })
    }

    @Test fun manualBindingStartsSyncAutomatically() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Show", 2020, kind, source, null, ExternalIds(),
                    MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
                )
        }
        val store = MemoryStore()
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL)
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        lateinit var m: TrackingManager
        var syncJob: Job? = null
        var savedService: TrackingService? = null
        var savedKey: String? = null
        m = manager(config, store, listOf(source), library, lookup, onBindingSaved = { profile, service, key ->
            savedService = service
            savedKey = key
            syncJob = launch { m.sync(profile) }
        })
        val intent = TrackingIntent.Watch(
            titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, url, "w1", 100L
        )
        assertTrue(store.enqueue("p", singlePlan(TrackingService.SIMKL), intent))
        m.sync("p")
        assertEquals(OutboxState.NEEDS_BINDING, store.outbox.single().state)
        val remote = RemoteItem(
            remoteId = "simkl:5", kind = TrackKind.SHOW,
            ids = TrackingIds(tmdb = 5), title = "Show"
        )
        assertTrue(m.bindManually("p", TrackingService.SIMKL, titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, remote))
        assertEquals(TrackingService.SIMKL, savedService)
        assertEquals(titleKey, savedKey)
        assertNotNull(syncJob)
        syncJob?.join()
        assertNotNull(source.pushed.filterIsInstance<PushCommand.Watched>().singleOrNull())
        assertEquals(OutboxState.SENT, store.outbox.single().state)
    }

    @Test fun needsBindingIsRetriedAfterManualBinding() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val lookup = object : Lookup() {
            override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId) =
                TitleMetadata(
                    titleUrl, "Show", 2020, kind, source, null, ExternalIds(),
                    MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
                )
        }
        val store = MemoryStore()
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL)
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val m = manager(config, store, listOf(source), library, lookup)
        val intent = TrackingIntent.Watch(
            titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, url, "w1", 100L
        )
        assertTrue(store.enqueue("p", singlePlan(TrackingService.SIMKL), intent))
        m.sync("p")
        assertEquals(OutboxState.NEEDS_BINDING, store.outbox.single().state)
        assertTrue(store.pending("p", TrackingService.SIMKL).isNotEmpty())
        assertTrue(source.pushed.isEmpty())
        val remote = RemoteItem(
            remoteId = "simkl:5", kind = TrackKind.SHOW,
            ids = TrackingIds(tmdb = 5), title = "Show"
        )
        assertTrue(m.bindManually("p", TrackingService.SIMKL, titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, remote))
        m.sync("p")
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().singleOrNull()
        assertNotNull(watched)
        assertEquals(5, watched!!.ref.ids.tmdb)
        assertEquals(OutboxState.SENT, store.outbox.single().state)
    }

    @Test fun importedResumeStaysStableAndRemoteClearConsumesIt() = runBlocking {
        val localEntry = entry(positionMs = 1_000L, durationMs = 100_000L)
        val titleKey = titleUrl(localEntry.url)
        val item = RemoteItem(
            remoteId = "simkl:1", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22), title = "Show",
            resume = listOf(RemoteResume(MediaKey(1, 1), 40, 1L)), bucket = "title"
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(item), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(localEntry))
        val m = manager(TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL), store, listOf(source), library)
        val first = m.sync("p")
        assertEquals(40, store.resumePercent("p", localEntry.url))
        assertEquals(1, first.services.single().imported)
        assertTrue(MediaKey(1, 1) in store.baseline("p", titleKey, TrackingService.SIMKL, "title").resume)
        val second = m.sync("p")
        assertEquals(0, second.services.single().imported)
        assertTrue(library.removed.isEmpty())
        source.snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(item.copy(resume = emptyList())), 2L)
        m.sync("p")
        assertNull(store.resumePercent("p", localEntry.url))
        assertTrue(store.baseline("p", titleKey, TrackingService.SIMKL, "title").resume.isEmpty())
        assertTrue(localEntry.key in library.removed)
    }

    @Test fun manualBindingPushesLocalProgressWhenSnapshotHasNoItem() = runBlocking {
        val localEntry = entry(finished = true)
        val titleKey = titleUrl(localEntry.url)
        val store = MemoryStore()
        val library = ProgressPort(listOf(localEntry))
        val source = Provider(TrackingService.SIMKL)
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val m = manager(config, store, listOf(source), library)
        val remote = RemoteItem(
            remoteId = "simkl:7", kind = TrackKind.SHOW,
            ids = TrackingIds(tmdb = 7), title = "Show"
        )
        assertTrue(m.bindManually("p", TrackingService.SIMKL, titleKey, Kind.SERIES, "Show", SourceId.ANIWORLD, remote))
        m.sync("p")
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().singleOrNull()
        assertNotNull(watched)
        assertEquals(7, watched!!.ref.ids.tmdb)
        assertEquals(OutboxState.SENT, store.outbox.single().state)
    }

    @Test fun manualRebindReplacesPreviousBindingForSameServiceAndTitle() = runBlocking {
        val url = "/anime/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val store = MemoryStore()
        val library = ProgressPort(emptyList())
        val source = Provider(TrackingService.SIMKL)
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "mal:16498", remoteId = "simkl:16498", manual = true,
                numbering = "ANIME_ABSOLUTE", title = "Show", updatedAt = 1L
            )
        )
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.SIMKL), importService = null,
            animeMode = AnimeTrackingMode.SIMKL_MDBLIST
        )
        val m = manager(config, store, listOf(source), library)
        val remote = RemoteItem(
            remoteId = "simkl:2", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 2), title = "Show", bucket = "mal:2"
        )
        assertTrue(m.bindManually("p", TrackingService.SIMKL, titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, remote))
        val remaining = store.bindings.filter {
            it.service == TrackingService.SIMKL && it.titleKey == titleKey
        }
        assertEquals(listOf("mal:2"), remaining.map { it.bucket })
        assertEquals(2, remaining.single().remoteIds?.mal)
    }

    @Test fun manualRebindSurvivesSyncAndPushesToNewBucket() = runBlocking {
        val url = "/anime/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val oldItem = RemoteItem(
            remoteId = "simkl:16498", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 16498), title = "Show", bucket = "mal:16498"
        )
        val newItem = RemoteItem(
            remoteId = "simkl:2", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 2), title = "Show", bucket = "mal:2"
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(oldItem), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(entry(key = "ep1", finished = true, kind = Kind.ANIME, url = url)))
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.SIMKL), importService = null,
            animeMode = AnimeTrackingMode.SIMKL_MDBLIST
        )
        val m = manager(config, store, listOf(source), library)
        m.sync("p")
        assertTrue(store.bindings.any { it.bucket == "mal:16498" })
        assertTrue(m.bindManually("p", TrackingService.SIMKL, titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, newItem))
        source.pushed.clear()
        source.snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(oldItem, newItem), 2L)
        m.sync("p")
        val remaining = store.bindings.filter {
            it.service == TrackingService.SIMKL && it.titleKey == titleKey
        }
        assertEquals(listOf("mal:2"), remaining.map { it.bucket })
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().singleOrNull()
        assertNotNull(watched)
        assertEquals("mal:2", watched!!.ref.bucket)
        assertEquals(2, watched.ref.ids.mal)
    }

    @Test fun manualAnimeBindingFromSimklSearchUsesSnapshotItem() = runBlocking {
        val url = "/anime/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val localEntry = entry(key = "ep1", finished = false, kind = Kind.ANIME, url = url)
        val snapshotItem = RemoteItem(
            remoteId = "simkl:anime:439744", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 16498, simkl = 439744), title = "Show",
            bucket = "mal:16498", watched = setOf(MediaKey(null, 1)),
            watchedAt = mapOf(MediaKey(null, 1) to 500L)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(snapshotItem), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(localEntry))
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.SIMKL), importService = null,
            animeMode = AnimeTrackingMode.SIMKL_MDBLIST
        )
        val m = manager(config, store, listOf(source), library)
        val picked = RemoteItem(
            remoteId = "simkl:anime:439744", kind = TrackKind.ANIME,
            ids = TrackingIds(simkl = 439744, tmdb = 1), title = "Show", bucket = "simkl:439744"
        )
        assertTrue(m.bindManually("p", TrackingService.SIMKL, titleKey, Kind.ANIME, "Show", SourceId.ANIWORLD, picked))
        val report = m.sync("p")
        assertEquals(0, report.services.single().unassigned)
        assertTrue(library.saved.any { it.key == localEntry.key && it.finished })
    }

    @Test fun resolveConflictChooseLocalUsesBindingWithoutLocalProgressEntry() = runBlocking {
        val url = "/show/staffel-1/episode-1"
        val titleKey = titleUrl(url)
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "title", remoteId = "simkl:1", manual = true,
                numbering = "STANDARD", title = "Show", updatedAt = 1L,
                kind = Kind.SERIES, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.SHOW, remoteIds = TrackingIds(imdb = "tt1", tmdb = 1, tvdb = 22)
            )
        )
        val id = store.saveConflict(
            "p",
            TrackingConflict(
                id = 0, service = TrackingService.SIMKL, titleKey = titleKey, bucket = "title",
                mediaKey = MediaKey(1, 1), field = "WATCHED",
                localValue = "false", remoteValue = "true"
            )
        )
        val library = ProgressPort(emptyList())
        val m = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(Provider(TrackingService.SIMKL)), library
        )
        m.resolveConflict("p", id, chooseLocal = true)
        val queued = store.pending("p", TrackingService.SIMKL).single().intent
        assertTrue(queued is TrackingIntent.Unwatch)
        assertNotNull(store.conflicts.first { it.id == id }.resolvedAt)
    }

    @Test fun resolveConflictDoesNothingWhenTrackingOffOrServiceDisallowed() = runBlocking {
        val localEntry = entry(finished = false, positionMs = 50_000L, durationMs = 100_000L)
        val conflictTitle = titleUrl(localEntry.url)
        fun conflict(service: TrackingService) = TrackingConflict(
            id = 0, service = service, titleKey = conflictTitle, bucket = "title",
            mediaKey = MediaKey(1, 1), field = "RESUME", localValue = "50", remoteValue = "70"
        )

        val offStore = MemoryStore()
        val offId = offStore.saveConflict("p", conflict(TrackingService.SIMKL))
        val offLibrary = ProgressPort(listOf(localEntry))
        manager(
            TrackingConfig(enabled = false, connected = setOf(TrackingService.SIMKL), importService = TrackingService.SIMKL),
            offStore, listOf(Provider(TrackingService.SIMKL)), offLibrary
        ).resolveConflict("p", offId, chooseLocal = true)
        assertTrue(offStore.pending("p", TrackingService.SIMKL).isEmpty())
        assertNull(offStore.conflicts.first { it.id == offId }.resolvedAt)

        val activeStore = MemoryStore()
        val activeId = activeStore.saveConflict("p", conflict(TrackingService.MDBLIST))
        val activeLibrary = ProgressPort(listOf(localEntry))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            activeStore, listOf(Provider(TrackingService.SIMKL)), activeLibrary
        ).resolveConflict("p", activeId, chooseLocal = true)
        assertTrue(activeStore.outbox.isEmpty())
        assertNull(activeStore.conflicts.first { it.id == activeId }.resolvedAt)
    }

    @Test fun syncsForTheSameProfileRunOneAfterAnother() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val store = MemoryStore()
        val library = ProgressPort(listOf(entry()))
        val m = manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library
        )
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        source.onPull = {
            if (calls.incrementAndGet() == 1) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
        }
        val first = async(Dispatchers.Default) { m.sync("p") }
        firstStarted.await()
        val second = async(Dispatchers.Default) { m.sync("p") }
        val finishedEarly = withTimeoutOrNull(300) { second.join() }
        assertNull(finishedEarly)
        assertEquals(1, source.pulled.size)
        releaseFirst.complete(Unit)
        first.await()
        second.await()
        assertEquals(2, calls.get())
    }

    @Test fun syncsForDifferentProfilesRunAtTheSameTime() = runBlocking {
        val source = Provider(TrackingService.SIMKL)
        val config = TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL)
        val store = MemoryStore()
        val library = ProgressPort(listOf(entry()))
        val m = TrackingManager(
            configForProfile = { config }, store = store,
            providers = mapOf(TrackingService.SIMKL to source),
            auth = TrackingAuthManager(Tokens(), emptyMap(), now = { 0L }),
            resolver = TrackingResolver(Lookup()), libraryPort = library,
            now = { 1_000L }, newId = { "id" }
        )
        val blockingStarted = CompletableDeferred<Unit>()
        val releaseBlocking = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        source.onPull = {
            if (calls.incrementAndGet() == 1) {
                blockingStarted.complete(Unit)
                releaseBlocking.await()
            }
        }
        val first = async(Dispatchers.Default) { m.sync("a") }
        blockingStarted.await()
        val second = async(Dispatchers.Default) { m.sync("b") }
        val secondDone = withTimeoutOrNull(2000) { second.await() }
        assertNotNull(secondDone)
        assertEquals(2, source.pulled.size)
        releaseBlocking.complete(Unit)
        first.await()
        assertEquals(2, calls.get())
    }

    @Test fun simklBlackCloverSyncWithImdbOnlyMetadataBindsAndPushesSplitEntry() = runBlocking {
        val url1 = "/anime/black-clover/staffel-5/episode-1"
        val url2 = "/anime/black-clover/staffel-5/episode-2"
        val titleKey = titleUrl(url1)
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(
                TrackingService.SIMKL,
                listOf(blackCloverBaseItem(), blackCloverSplitItem()), 1L
            )
        }
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "mal:34572", remoteId = "simkl:anime:644079", manual = false,
                numbering = "ANIME_ABSOLUTE", title = "Black Clover", updatedAt = 1L,
                kind = Kind.ANIME, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.ANIME,
                remoteIds = TrackingIds(mal = 34572, simkl = 644079)
            )
        )
        val library = ProgressPort(listOf(
            entry(
                key = "ep1", season = 5, number = 1, finished = true,
                kind = Kind.ANIME, url = url1
            ),
            entry(
                key = "ep2", season = 5, number = 2, finished = true,
                kind = Kind.ANIME, url = url2
            )
        ))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, blackCloverImdbOnlyLookup()
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("mal:34572", "mal:61967"), bindings.map { it.bucket }.toSet())
        assertEquals(
            "simkl:anime:2829490",
            bindings.first { it.bucket == "mal:61967" }.remoteId
        )
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
        assertEquals(
            setOf(MediaKey(null, 1), MediaKey(null, 2)),
            watched.map { it.key }.toSet()
        )
        assertTrue(watched.all { it.ref.bucket == "mal:61967" && it.ref.ids.mal == 61967 })
        assertFalse(source.pushed.any {
            it is PushCommand.Watched && it.ref.bucket == "mal:34572"
        })
    }

    @Test fun simklBlackCloverSyncPushesSplitMappingWhenSplitItemIsMissingFromSnapshot() = runBlocking {
        val url1 = "/anime/black-clover/staffel-5/episode-1"
        val url2 = "/anime/black-clover/staffel-5/episode-2"
        val titleKey = titleUrl(url1)
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(
                TrackingService.SIMKL, listOf(blackCloverBaseItem()), 1L
            )
        }
        val store = MemoryStore()
        store.putBinding(
            TrackingBinding(
                profile = "p", titleKey = titleKey, service = TrackingService.SIMKL,
                bucket = "mal:34572", remoteId = "simkl:anime:644079", manual = false,
                numbering = "ANIME_ABSOLUTE", title = "Black Clover", updatedAt = 1L,
                kind = Kind.ANIME, source = SourceId.ANIWORLD,
                remoteKind = TrackKind.ANIME,
                remoteIds = TrackingIds(mal = 34572, simkl = 644079)
            )
        )
        val library = ProgressPort(listOf(
            entry(
                key = "ep1", season = 5, number = 1, finished = true,
                kind = Kind.ANIME, url = url1
            ),
            entry(
                key = "ep2", season = 5, number = 2, finished = true,
                kind = Kind.ANIME, url = url2
            )
        ))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), library, blackCloverImdbOnlyLookup()
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.SIMKL }
        assertEquals(setOf("mal:34572", "mal:61967"), bindings.map { it.bucket }.toSet())
        val split = bindings.first { it.bucket == "mal:61967" }
        assertEquals("mal:61967", split.remoteId)
        assertEquals(61967, split.remoteIds?.mal)
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
        assertEquals(
            setOf(MediaKey(null, 1), MediaKey(null, 2)),
            watched.map { it.key }.toSet()
        )
        assertTrue(watched.all { it.ref.bucket == "mal:61967" && it.ref.ids.mal == 61967 })
        assertFalse(source.pushed.any {
            it is PushCommand.Watched && it.ref.bucket == "mal:34572"
        })
    }

    @Test fun simklOutboxPushForSplitSeriesWithDifferentImdbUsesSeasonEntry() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Show", 2020, kind, source, "tt99",
                ExternalIds(imdb = "tt99"),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
        val base = RemoteItem(
            remoteId = "simkl:show:100", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, simkl = 100),
            title = "Split Show", year = 2020, coveredSeasons = setOf(1, 2)
        )
        val split = RemoteItem(
            remoteId = "simkl:show:101", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt100", tmdb = 10, tvdb = 99, simkl = 101),
            title = "Split Show Season 3", year = 2022, coveredSeasons = setOf(3)
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val url = "/show/split/staffel-3/episode-1"
        val intent = TrackingIntent.Watch(
            titleUrl(url), Kind.SERIES, "Split Show", SourceId.ANIWORLD, 3, 1, url, "w1", 100L
        )
        assertTrue(store.enqueue("p", singlePlan(TrackingService.SIMKL), intent))
        manager(
            TrackingConfig(true, setOf(TrackingService.SIMKL), TrackingService.SIMKL),
            store, listOf(source), ProgressPort(emptyList()), lookup
        ).sync("p")
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(101, watched.ref.ids.simkl)
        assertEquals("tt100", watched.ref.ids.imdb)
        assertEquals(MediaKey(3, 1), watched.key)
        assertFalse(source.pushed.any {
            it is PushCommand.Watched && it.ref.ids.simkl == 100
        })
    }

    @Test fun malSplitAnimeEntriesWithDifferentMalIdsBindAndPushToOwnEntries() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Anime", 2013, kind, source, "tt16498",
                ExternalIds(imdb = "tt16498", tmdb = 1429, tvdb = 267440, mal = 16498),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(
                if (season == 1) 16498 else 25777, number, number, season, number, false
            )
        }
        val base = RemoteItem(
            remoteId = "mal:16498", kind = TrackKind.ANIME, ids = TrackingIds(mal = 16498),
            title = "Split Anime", year = 2013, bucket = "mal:16498"
        )
        val split = RemoteItem(
            remoteId = "mal:25777", kind = TrackKind.ANIME, ids = TrackingIds(mal = 25777),
            title = "Split Anime Season 2", year = 2017, bucket = "mal:25777"
        )
        val source = Provider(
            TrackingService.MAL,
            TrackerCapabilities(setOf(TrackKind.ANIME), status = true, resume = false)
        ).apply {
            snapshot = RemoteSnapshot(TrackingService.MAL, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(
            entry(
                key = "ep1", season = 1, number = 1, finished = true,
                kind = Kind.ANIME, url = "/anime/split/staffel-1/episode-1"
            ),
            entry(
                key = "ep2", season = 2, number = 1, finished = true,
                kind = Kind.ANIME, url = "/anime/split/staffel-2/episode-1"
            )
        ))
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.MAL), importService = null,
            animeMode = AnimeTrackingMode.MAL
        )
        manager(config, store, listOf(source), library, lookup).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.MAL }
        assertEquals(setOf("mal:16498", "mal:25777"), bindings.map { it.bucket }.toSet())
        assertEquals(setOf("mal:16498", "mal:25777"), bindings.map { it.remoteId }.toSet())
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
        assertEquals(
            mapOf(16498 to MediaKey(null, 1), 25777 to MediaKey(null, 1)),
            watched.associate { it.ref.ids.mal to it.key }
        )
        assertTrue(watched.all { it.ref.bucket == "mal:${it.ref.ids.mal}" })
    }

    @Test fun malSplitAnimeEntryMissingFromSnapshotBindsAndPushesToOwnMalId() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(imdb = "tt7441658"),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = if (malId == 34572 && season == 5) {
                MappedMalEpisode(61967, number, 170 + number, season, number, false)
            } else {
                MappedMalEpisode(malId, 170 + number, 170 + number, season, number, false)
            }
        }
        val base = RemoteItem(
            remoteId = "mal:34572", kind = TrackKind.ANIME, ids = TrackingIds(mal = 34572),
            title = "Black Clover", year = 2017, bucket = "mal:34572"
        )
        val source = Provider(
            TrackingService.MAL,
            TrackerCapabilities(setOf(TrackKind.ANIME), status = true, resume = false)
        ).apply {
            snapshot = RemoteSnapshot(TrackingService.MAL, listOf(base), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(
            entry(
                key = "ep5", season = 5, number = 1, finished = true,
                kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-1"
            )
        ))
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.MAL), importService = null,
            animeMode = AnimeTrackingMode.MAL
        )
        manager(config, store, listOf(source), library, lookup).sync("p")
        val split = store.bindings.single {
            it.service == TrackingService.MAL && it.bucket == "mal:61967"
        }
        assertFalse(split.manual)
        assertEquals("mal:61967", split.remoteId)
        assertEquals(61967, split.remoteIds?.mal)
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(61967, watched.ref.ids.mal)
        assertEquals("mal:61967", watched.ref.bucket)
        assertEquals(MediaKey(null, 1), watched.key)
        assertFalse(source.pushed.any {
            it is PushCommand.Watched && it.ref.ids.mal == 34572
        })
    }

    @Test fun malParallelTargetPushesSplitAnimeEntryToOwnMalId() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Anime", 2013, kind, source, "tt16498",
                ExternalIds(imdb = "tt16498", tmdb = 1429, tvdb = 267440, mal = 16498),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ) = MappedMalEpisode(
                if (season == 1) 16498 else 25777, number, number, season, number, false
            )
        }
        val simklItem = RemoteItem(
            remoteId = "simkl:anime:39687", kind = TrackKind.ANIME,
            ids = TrackingIds(mal = 16498, simkl = 39687), title = "Split Anime",
            year = 2013, bucket = "mal:16498"
        )
        val source = Provider(TrackingService.SIMKL).apply {
            snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(simklItem), 1L)
        }
        val malItem = RemoteItem(
            remoteId = "mal:16498", kind = TrackKind.ANIME, ids = TrackingIds(mal = 16498),
            title = "Split Anime", year = 2013, bucket = "mal:16498"
        )
        val target = Provider(
            TrackingService.MAL,
            TrackerCapabilities(setOf(TrackKind.ANIME), status = true, resume = false)
        ).apply {
            snapshot = RemoteSnapshot(TrackingService.MAL, listOf(malItem), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(
            entry(
                key = "ep2", season = 2, number = 1, finished = true,
                kind = Kind.ANIME, url = "/anime/split/staffel-2/episode-1"
            )
        ))
        val config = TrackingConfig(
            enabled = true, connected = setOf(TrackingService.SIMKL, TrackingService.MAL),
            importService = TrackingService.SIMKL, parallelEnabled = true,
            parallelTargets = setOf(TrackingService.MAL)
        )
        manager(config, store, listOf(source, target), library, lookup).sync("p")
        val watched = target.pushed.filterIsInstance<PushCommand.Watched>().single()
        assertEquals(25777, watched.ref.ids.mal)
        assertEquals("mal:25777", watched.ref.bucket)
        assertEquals(MediaKey(null, 1), watched.key)
        assertFalse(target.pushed.any {
            it is PushCommand.Watched && it.ref.ids.mal == 16498
        })
    }

    @Test fun mdbListSplitShowWithDifferentImdbAndSeasonCoveragePushesToRightEntries() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Split Show", 2020, kind, source, "tt99",
                ExternalIds(imdb = "tt99"),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
        }
        val base = RemoteItem(
            remoteId = "mdblist:a", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt99", tmdb = 10, tvdb = 99, mdblist = "a"),
            title = "Split Show", year = 2020, bucket = "title", coveredSeasons = setOf(1, 2)
        )
        val split = RemoteItem(
            remoteId = "mdblist:b", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt100", tmdb = 10, tvdb = 99, mdblist = "b"),
            title = "Split Show Season 3", year = 2022, bucket = "title", coveredSeasons = setOf(3)
        )
        val source = Provider(TrackingService.MDBLIST).apply {
            snapshot = RemoteSnapshot(TrackingService.MDBLIST, listOf(base, split), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(
            entry(
                key = "ep1", season = 1, number = 1, finished = true,
                url = "/show/split/staffel-1/episode-1"
            ),
            entry(
                key = "ep3", season = 3, number = 1, finished = true,
                url = "/show/split/staffel-3/episode-1"
            )
        ))
        manager(
            TrackingConfig(true, setOf(TrackingService.MDBLIST), TrackingService.MDBLIST),
            store, listOf(source), library, lookup
        ).sync("p")
        val bindings = store.bindings.filter { it.service == TrackingService.MDBLIST }
        assertEquals(setOf("mdblist:a", "mdblist:b"), bindings.map { it.remoteId }.toSet())
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
            .associate { it.ref.ids.mdblist to it }
        assertEquals(MediaKey(1, 1), watched.getValue("a").key)
        assertEquals("tt99", watched.getValue("a").ref.ids.imdb)
        assertEquals(MediaKey(3, 1), watched.getValue("b").key)
        assertEquals("tt100", watched.getValue("b").ref.ids.imdb)
    }

    @Test fun mdbListAnimeWithDifferentIdsMapsTvdbSeasonsAndPushesOwnIds() = runBlocking {
        val lookup = object : Lookup() {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ) = TitleMetadata(
                titleUrl, "Black Clover", 2017, kind, source, "tt7441658",
                ExternalIds(imdb = "tt7441658", tmdb = 73223, tvdb = 331753, mal = 34572),
                MetadataStatus.FILLED, MetadataOrigin.MDBLIST, 1L, null, null
            )
            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ) = if (season >= 5) 170 + number else number
            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ) = MappedSkipEpisodes(
                tvdb = if (absolute > 170) ServiceEpisode(2, absolute - 170)
                else ServiceEpisode(1, absolute)
            )
        }
        val remote = RemoteItem(
            remoteId = "mdblist:m", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt7441658", tmdb = 999, tvdb = 331753, mdblist = "m"),
            title = "Black Clover", year = 2017, bucket = "title", coveredSeasons = setOf(1, 2)
        )
        val source = Provider(TrackingService.MDBLIST).apply {
            snapshot = RemoteSnapshot(TrackingService.MDBLIST, listOf(remote), 1L)
        }
        val store = MemoryStore()
        val library = ProgressPort(listOf(
            entry(
                key = "ep1", season = 1, number = 1, finished = true,
                kind = Kind.ANIME, url = "/anime/black-clover/staffel-1/episode-1"
            ),
            entry(
                key = "ep5", season = 5, number = 1, finished = true,
                kind = Kind.ANIME, url = "/anime/black-clover/staffel-5/episode-1"
            )
        ))
        manager(
            TrackingConfig(true, setOf(TrackingService.MDBLIST), TrackingService.MDBLIST),
            store, listOf(source), library, lookup
        ).sync("p")
        val binding = store.bindings.single { it.service == TrackingService.MDBLIST }
        assertEquals("mdblist:m", binding.remoteId)
        val watched = source.pushed.filterIsInstance<PushCommand.Watched>()
        assertEquals(
            setOf(MediaKey(1, 1), MediaKey(2, 1)),
            watched.map { it.key }.toSet()
        )
        assertTrue(watched.all {
            it.ref.ids.mdblist == "m" && it.ref.ids.tvdb == 331753 && it.ref.kind == TrackKind.SHOW
        })
        assertFalse(watched.any { it.key.season == 5 })
    }
}
