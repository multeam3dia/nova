package de.nova.player

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.os.SystemClock
import coil.ImageLoader
import coil.ImageLoaderFactory
import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.DnsIssue
import de.nova.player.core.DnsResolver
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.NetworkAvailability
import de.nova.player.core.SourceId
import de.nova.player.data.AtomicFiles
import de.nova.player.data.CoalescingWriter
import de.nova.player.data.ContentCache
import de.nova.player.data.Diagnose
import de.nova.player.data.HomeSnapshot
import de.nova.player.data.LayoutMode
import de.nova.player.data.SearchLogic
import de.nova.player.data.ExternalSimilar
import de.nova.player.data.ExternalTrailer
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodesCheckResult
import de.nova.player.data.NewEpisodesChecker
import de.nova.player.data.NewEpisodesStore
import de.nova.player.data.OfflineDownloads
import de.nova.player.data.SettingsStore
import de.nova.player.data.StorageInfo
import de.nova.player.data.TitleDiagnose
import de.nova.player.data.runLibraryLoad
import de.nova.player.data.db.NovaDatabase
import de.nova.player.data.isTelevision
import de.nova.player.metadata.AgeRatings
import de.nova.player.metadata.AniListClient
import de.nova.player.metadata.AnimeEpisodeMapStore
import de.nova.player.metadata.AnimeEpisodeMapper
import de.nova.player.metadata.ImdbGraphqlClient
import de.nova.player.metadata.RatingsLogic
import de.nova.player.metadata.RatingValue
import de.nova.player.metadata.TitleRatings
import de.nova.player.metadata.EmbeddedSecrets
import de.nova.player.metadata.ImdbSuggestionClient
import de.nova.player.metadata.MdbListAuth
import de.nova.player.metadata.MdbListOAuth
import de.nova.player.metadata.MetadataCorrections
import de.nova.player.metadata.MetadataMatcher
import de.nova.player.metadata.MetadataResolver
import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.MappedSkipEpisodes
import de.nova.player.metadata.MetadataService
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.SkipEpisodeMapStore
import de.nova.player.metadata.SkipEpisodeMapper
import de.nova.player.metadata.TitleMetadata
import de.nova.player.metadata.TmdbClient
import de.nova.player.player.PhonePlayback
import de.nova.player.metadata.completeEpisodeCount
import de.nova.player.metadata.fetchTvdbSeasons
import de.nova.player.skip.AniSkipProvider
import de.nova.player.skip.AnimeSkipProvider
import de.nova.player.skip.IntroDbProvider
import de.nova.player.skip.SkipRepository
import de.nova.player.skip.SkipStore
import de.nova.player.skip.TheIntroDbProvider
import de.nova.player.source.HdFilmePeople
import de.nova.player.source.SeriesAnimeFilter
import de.nova.player.source.SourceDomains
import de.nova.player.source.Sources
import de.nova.player.tracking.LibraryTrackingPort
import de.nova.player.tracking.MalOAuth
import de.nova.player.tracking.MalTracker
import de.nova.player.tracking.MdbListTracker
import de.nova.player.tracking.SettingsTrackingTokenStore
import de.nova.player.tracking.SimklOAuth
import de.nova.player.tracking.SimklTracker
import de.nova.player.tracking.StoredTokens
import de.nova.player.tracking.TokenRefresher
import de.nova.player.tracking.TrackerProvider
import de.nova.player.tracking.TrackingAuthManager
import de.nova.player.tracking.TrackingCoordinator
import de.nova.player.tracking.TrackingErrors
import de.nova.player.tracking.TrackingKeys
import de.nova.player.tracking.TrackingManager
import de.nova.player.tracking.TrackingMediaLookup
import de.nova.player.tracking.TrackingRecorder
import de.nova.player.tracking.TrackingRepository
import de.nova.player.tracking.TrackingResolver
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.update.UpdateCheckResult
import de.nova.player.update.UpdateDecision
import de.nova.player.update.UpdateNetwork
import de.nova.player.update.UpdatePolicy
import de.nova.player.update.UpdateRelease
import de.nova.player.update.UpdateScheduler
import de.nova.player.update.Updater
import de.nova.player.work.NewEpisodesScheduler
import de.nova.player.work.TrackingScheduler
import de.nova.player.work.TrackingWorkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

class NovaApp : Application(), ImageLoaderFactory {

    lateinit var settings: SettingsStore
        private set

    lateinit var cache: ContentCache
        private set

    lateinit var newEpisodes: NewEpisodesStore
        private set

    lateinit var metadata: MetadataStore
        private set

    lateinit var downloads: OfflineDownloads
        private set

    /** Last loaded start page per category, for an offline or slow start. */
    lateinit var homeSnapshot: HomeSnapshot
        private set

    /** Watches the network connection, so Nova can offer the offline mode. */
    val network: NetworkAvailability by lazy { NetworkAvailability(this) }

    /** Media session and notification for phone playback; Fire TV never uses it. */
    val phonePlayback: PhonePlayback by lazy { PhonePlayback(this) }

    val externalSimilar = ExternalSimilar()
    val externalTrailer = ExternalTrailer()

    private val _ratings = MutableStateFlow<Map<String, TitleRatings>>(emptyMap())
    /** Ratings of titles, keyed by title URL, for the title page and the covers. */
    val ratings: StateFlow<Map<String, TitleRatings>> = _ratings.asStateFlow()
    private val ratingJobs = Collections.synchronizedMap(HashMap<String, Job>())

    private lateinit var metadataService: MetadataService
    private lateinit var animeEpisodeMapper: AnimeEpisodeMapper
    private lateinit var skipEpisodeMapper: SkipEpisodeMapper
    lateinit var skipRepository: SkipRepository
        private set
    lateinit var tracking: TrackingCoordinator
        private set
    lateinit var trackingRecorder: TrackingRecorder
        private set
    @Volatile
    private var metadataCorrections = MetadataCorrections()

    private val libraries = mutableMapOf<String, LibraryStore>()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t ->
            if (t !is CancellationException) {
                runCatching { Diagnose.record("App", "Hintergrundfehler", t) }
            }
        }
    )
    private val updateDownloadLock = Mutex()
    @Volatile
    private var preloadJob: Job? = null
    @Volatile
    private var updatePreloadAllowed = true

    private val _pendingUpdate = MutableStateFlow<UpdateRelease?>(null)
    /** A newer release that the app found at start, unless it is skipped or snoozed. */
    val pendingUpdate: StateFlow<UpdateRelease?> = _pendingUpdate.asStateFlow()

    private val _preloadedUpdate = MutableStateFlow<String?>(null)
    /** Tag of the release whose APK was loaded quietly in the background. */
    val preloadedUpdate: StateFlow<String?> = _preloadedUpdate.asStateFlow()

    private val _lastUpdateResult = MutableStateFlow("")
    /** Last automatic check result with time, shown under Updates. */
    val lastUpdateResult: StateFlow<String> = _lastUpdateResult.asStateFlow()

    // One writer thread keeps the files in order. Quick saves of the same
    // file are bundled, so only the newest state is written.
    private val fileWriter = CoalescingWriter { name, text ->
        runCatching { AtomicFiles.write(File(filesDir, name), text) }
    }
    private val checkLock = Mutex()
    private val updateLock = Mutex()
    private val mdbAuthLock = Mutex()
    @Volatile
    private var installQuietUntil = 0L
    private lateinit var updateScheduler: UpdateScheduler
    private val startChecked = Collections.synchronizedSet(HashSet<String>())

    /** Runs [block] and drops an error, but never swallows cancellation. */
    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        null
    }

    override fun onCreate() {
        super.onCreate()
        Diagnose.init(this)
        logStartInfo()
        Net.onTrace = { Diagnose.log("Netz", it) }
        DnsResolver.onTrace = { Diagnose.log("DNS", it) }
        SourceDomains.onTrace = { Diagnose.log("Domain", it) }
        settings = SettingsStore(this)
        val cacheFile = File(filesDir, "content_cache.json")
        cache = ContentCache(
            read = {
                runCatching {
                    if (cacheFile.exists()) cacheFile.readText() else null
                }.getOrNull()
            },
            write = { text -> fileWriter.submit("content_cache.json", text) }
        )
        downloads = OfflineDownloads(this, settings, cache)
        val homeFile = File(filesDir, "home_cache.json")
        homeSnapshot = HomeSnapshot(
            read = {
                runCatching {
                    if (homeFile.exists()) homeFile.readText() else null
                }.getOrNull()
            },
            write = { text -> fileWriter.submit("home_cache.json", text) }
        )
        network.start()
        scope.launch { homeSnapshot.warm() }
        scope.launch {
            _lastUpdateResult.value = quietly { settings.updateLastResult() }.orEmpty()
        }
        val newFile = File(filesDir, "new_episodes.json")
        newEpisodes = NewEpisodesStore(
            read = {
                runCatching {
                    if (newFile.exists()) newFile.readText() else null
                }.getOrNull()
            },
            write = { text -> fileWriter.submit("new_episodes.json", text) }
        )
        val animeMapFile = File(filesDir, "anime_episode_map.json")
        animeEpisodeMapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore(
                read = {
                    runCatching {
                        if (animeMapFile.exists()) animeMapFile.readText() else null
                    }.getOrNull()
                },
                write = { text -> fileWriter.submit("anime_episode_map.json", text) }
            ),
            loadDetails = { source, url ->
                val cached = withContext(Dispatchers.IO) { cache.details(url) }
                if (cached != null) {
                    cached
                } else try {
                    val fetched = Sources.byId(source).details(url)
                    withContext(Dispatchers.IO) { cache.putDetails(url, fetched) }
                    fetched
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Diagnose.record("Anime-Folgen", t)
                    withContext(Dispatchers.IO) { cache.savedDetails(url) }
                }
            },
            loadEpisodes = { source, url ->
                val cached = withContext(Dispatchers.IO) { cache.episodes(url) }
                if (cached != null) {
                    cached
                } else try {
                    val list = Sources.byId(source).episodes(url)
                    if (list.isNotEmpty()) {
                        withContext(Dispatchers.IO) { cache.putEpisodes(url, list) }
                    }
                    list
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Diagnose.record("Anime-Folgen", t)
                    withContext(Dispatchers.IO) { cache.savedEpisodes(url) }
                }
            },
            onError = { Diagnose.record("Anime-Folgen", it) },
            trace = { Diagnose.log("Folgen", it) }
        )
        val skipMapFile = File(filesDir, "skip_episode_map.json")
        skipEpisodeMapper = SkipEpisodeMapper(
            store = SkipEpisodeMapStore(
                read = {
                    runCatching {
                        if (skipMapFile.exists()) skipMapFile.readText() else null
                    }.getOrNull()
                },
                write = { text -> fileWriter.submit("skip_episode_map.json", text) }
            ),
            fetchTmdb = { id ->
                val token = settings.flow.first().tmdbToken.ifBlank { EmbeddedSecrets.tmdbToken }
                TmdbClient(token).seasonCounts(id)
            },
            fetchTvdb = { id -> fetchTvdbSeasons(id) },
            onError = { Diagnose.record("Skip-Mapping", it) }
        )
        val metadataFile = File(filesDir, "metadata.json")
        metadata = MetadataStore(
            read = {
                runCatching {
                    if (metadataFile.exists()) metadataFile.readText() else null
                }.getOrNull()
            },
            write = { text -> fileWriter.submit("metadata.json", text) },
            trace = { Diagnose.log("Metadaten", it) }
        )
        scope.launch { _ratings.value = metadata.allRatings() }
        // Saved IMDb IDs help the anime comparison without extra requests.
        SeriesAnimeFilter.cachedImdb = { url ->
            cache.savedDetails(url)?.imdbId?.takeIf { MetadataMatcher.isValidImdb(it) }
                ?: metadata.imdbId(url)?.takeIf { MetadataMatcher.isValidImdb(it) }
        }
        SeriesAnimeFilter.saveDetails = { details -> cache.putDetails(details.url, details) }
        val animeIndexFile = File(filesDir, "series_anime_index.json")
        SeriesAnimeFilter.indexRead = {
            runCatching {
                if (animeIndexFile.exists()) animeIndexFile.readText() else null
            }.getOrNull()
        }
        SeriesAnimeFilter.indexWrite = { text ->
            fileWriter.submit("series_anime_index.json", text)
        }
        SeriesAnimeFilter.onTrace = { Diagnose.log("Anime-Filter", it) }
        HdFilmePeople.install(
            settings = settings.flow,
            embeddedToken = EmbeddedSecrets.tmdbToken,
            trace = { Diagnose.log("Filmquelle 2", it) }
        )
        // Search results with people from external metadata must not stay after
        // the external metadata switch changes.
        scope.launch {
            settings.flow
                .map { it.externalMetadataEnabled }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    SearchLogic.clearCache()
                    tileRatingAttempted.clear()
                }
        }
        // Only the DNS provider is set at start. The catalog domains and the
        // anime list load on first use, so the start stays light.
        scope.launch {
            quietly { DnsResolver.setProvider(settings.flow.first().dnsProvider) }
        }
        val correctionsFile = File(filesDir, "metadata_corrections.json")
        val correctionsReady = scope.async {
            val assetText = runCatching {
                assets.open("metadata/corrections.json").bufferedReader().use { it.readText() }
            }.getOrNull()
            val cachedCorrections = runCatching {
                if (correctionsFile.exists()) correctionsFile.readText() else null
            }.getOrNull()
            metadataCorrections = MetadataCorrections.load(assetText, cachedCorrections)
            assetText
        }
        scope.launch {
            val assetText = correctionsReady.await()
            // Remote corrections belong to the optional metadata services.
            // Wait until metadata is really enabled, then load them once.
            settings.flow
                .map { it.metadataServicesEnabled }
                .distinctUntilChanged()
                .filter { it }
                .first()
            val repo = quietly { settings.flow.first().updateRepo }.orEmpty()
            if (repo.isNotBlank()) {
                val remote = quietly {
                    Net.text(
                        "https://raw.githubusercontent.com/${repo.trim().trim('/')}/main/" +
                            "app/src/main/assets/metadata/corrections.json"
                    )
                }
                if (remote != null && MetadataCorrections.parse(remote) != null) {
                    val merged = MetadataCorrections.load(assetText, remote)
                    fileWriter.submit("metadata_corrections.json", remote)
                    metadataCorrections = merged
                }
            }
        }
        metadataService = MetadataService(
            scope = scope,
            store = metadata,
            corrections = {
                correctionsReady.await()
                metadataCorrections
            },
            loadDetails = { kind, source, titleUrl ->
                val cached = cache.savedDetails(titleUrl)
                if (cached == null || (kind != Kind.MOVIE && cached.imdbId == null)) {
                    val slug = TitleDiagnose.slug(titleUrl)
                    val started = System.currentTimeMillis()
                    Diagnose.log(
                        "Metadaten",
                        "Details laden (Netz) Titel-Slug=$slug, Quelle=$source: Start"
                    )
                    try {
                        val fetched = Sources.byId(source).details(titleUrl)
                        val fresh = if (fetched.kind == kind) fetched else fetched.copy(kind = kind)
                        cache.putDetails(titleUrl, fresh)
                        Diagnose.log(
                            "Metadaten",
                            "Details laden (Netz) Titel-Slug=$slug, Quelle=$source: fertig in " +
                                "${System.currentTimeMillis() - started} ms, " +
                                "Quell-IMDb=${fresh.imdbId ?: "keine"}"
                        )
                        fresh
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Diagnose.record(
                            "Metadaten",
                            "Details laden (Netz) Titel-Slug=$slug, Art=$kind, Quelle=$source " +
                                "nach ${System.currentTimeMillis() - started} ms",
                            t
                        )
                        cached
                    }
                } else cached
            },
            tmdbToken = {
                settings.flow.first().tmdbToken.ifBlank { EmbeddedSecrets.tmdbToken }
            },
            mdbAuth = { mdbListAuth() },
            mdbConfigured = { mdbListConfigured() },
            trace = { Diagnose.log("Metadaten", it) },
            newResolver = { tmdb, mdb, corrections ->
                MetadataResolver(
                    imdb = ImdbSuggestionClient(),
                    mdb = mdb,
                    corrections = corrections,
                    store = metadata,
                    tmdb = tmdb,
                    onError = { Diagnose.record("Metadaten", it) },
                    trace = { Diagnose.log("Metadaten", it) },
                    episodeCount = { key ->
                        completeEpisodeCount(cache.savedDetails(key)) { cache.savedEpisodes(it) }
                    }
                )
            }
        )
        val skipFile = File(filesDir, "skip.json")
        val skipStore = SkipStore(
            read = {
                runCatching {
                    if (skipFile.exists()) skipFile.readText() else null
                }.getOrNull()
            },
            write = { text -> fileWriter.submit("skip.json", text) }
        )
        skipRepository = SkipRepository(
            providers = listOf(
                AniSkipProvider(),
                TheIntroDbProvider(),
                IntroDbProvider(),
                AnimeSkipProvider { settings.flow.first().animeSkipClientId }
            ),
            store = skipStore,
            onError = { provider, t ->
                Diagnose.log(
                    "Skip",
                    "Provider=$provider: ${t.javaClass.simpleName}: ${t.message.orEmpty()}"
                )
            }
        )
        val trackingStore = TrackingRepository(NovaDatabase.get(this))
        val trackingAuthStore = SettingsTrackingTokenStore(settings)
        val trackingLookup = object : TrackingMediaLookup {
            override suspend fun metadata(
                kind: Kind,
                titleUrl: String,
                title: String,
                source: SourceId
            ): TitleMetadata? = if (TrackingKeys.isFilmKey(titleUrl)) {
                metadataService.resolveByTitle(kind, titleUrl, title, source)
            } else {
                metadataService.resolve(kind, titleUrl, title, source)
            }

            override suspend fun malEpisode(
                titleUrl: String,
                source: SourceId,
                malId: Int,
                season: Int,
                number: Int
            ): MappedMalEpisode? = animeEpisodeMapper.map(titleUrl, source, malId, season, number)

            override suspend fun absoluteEpisode(
                titleUrl: String,
                source: SourceId,
                season: Int,
                number: Int
            ): Int? = animeEpisodeMapper.absoluteEpisode(titleUrl, source, season, number)

            override suspend fun skipEpisodes(
                absolute: Int,
                tmdbId: Int?,
                tvdbId: Int?
            ): MappedSkipEpisodes? {
                if (absolute <= 0 || (tmdbId == null && tvdbId == null)) return null
                return skipEpisodeMapper.map(absolute, tmdbId, tvdbId)
            }
        }
        val simklOAuth = BuildConfig.SIMKL_CLIENT_ID.takeIf { it.isNotBlank() }?.let {
            SimklOAuth(it, appVersion = BuildConfig.VERSION_NAME)
        }
        val trackingMdbListOAuth = BuildConfig.MDBLIST_CLIENT_ID.takeIf { it.isNotBlank() }?.let {
            MdbListOAuth(it)
        }
        val malOAuth = BuildConfig.MAL_CLIENT_ID.takeIf { it.isNotBlank() }?.let {
            MalOAuth(it, BuildConfig.MAL_REDIRECT_URI)
        }
        val tokenRefreshers = mutableMapOf<TrackingService, TokenRefresher>()
        simklOAuth?.let { oauth ->
            tokenRefreshers[TrackingService.SIMKL] = object : TokenRefresher {
                override suspend fun refresh(refreshToken: String): StoredTokens {
                    val tokens = oauth.refresh(refreshToken)
                    return StoredTokens(tokens.accessToken, tokens.refreshToken, tokens.expiresAt)
                }
            }
        }
        trackingMdbListOAuth?.let { oauth ->
            tokenRefreshers[TrackingService.MDBLIST] = object : TokenRefresher {
                override suspend fun refresh(refreshToken: String): StoredTokens {
                    val tokens = oauth.refresh(refreshToken)
                    return StoredTokens(tokens.accessToken, tokens.refreshToken, tokens.expiresAt)
                }
            }
        }
        malOAuth?.let { oauth ->
            tokenRefreshers[TrackingService.MAL] = object : TokenRefresher {
                override suspend fun refresh(refreshToken: String): StoredTokens =
                    oauth.refresh(refreshToken)
                        ?: throw IllegalStateException("MAL-Anmeldung fehlgeschlagen")
            }
        }
        val trackingProviders = mutableMapOf<TrackingService, TrackerProvider>(
            TrackingService.MDBLIST to MdbListTracker(BuildConfig.VERSION_NAME)
        )
        if (BuildConfig.SIMKL_CLIENT_ID.isNotBlank()) {
            trackingProviders[TrackingService.SIMKL] = SimklTracker(
                BuildConfig.SIMKL_CLIENT_ID,
                appVersion = BuildConfig.VERSION_NAME
            )
        }
        if (BuildConfig.MAL_CLIENT_ID.isNotBlank()) {
            trackingProviders[TrackingService.MAL] = MalTracker()
        }
        val trackingManager = TrackingManager(
            configForProfile = { settings.trackingConfigFor(it) },
            store = trackingStore,
            providers = trackingProviders,
            auth = TrackingAuthManager(trackingAuthStore, tokenRefreshers),
            resolver = TrackingResolver(trackingLookup),
            libraryPort = LibraryTrackingPort(::libraryFor),
            onBindingSaved = { boundProfile, boundService, boundTitleKey ->
                scope.launch {
                    suspend fun openRows(): Int = try {
                        trackingStore.needsBinding(boundProfile).first().count {
                            it.service == boundService && it.intent.titleKey == boundTitleKey
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        0
                    }
                    val openBefore = openRows()
                    val syncId = tracking.startBindingSync(
                        boundProfile, boundService, boundTitleKey, openBefore
                    )
                    try {
                        val report = tracking.sync(boundProfile)
                        tracking.finishBindingSync(
                            syncId, boundProfile, boundService, boundTitleKey,
                            openBefore, openRows(), report, null
                        )
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        tracking.finishBindingSync(
                            syncId, boundProfile, boundService, boundTitleKey,
                            openBefore, openBefore, null,
                            TrackingErrors.publicMessage(boundService, t)
                        )
                    }
                    // The detail page consumes the result at once. Drop an old
                    // result when the screen is already closed.
                    scope.launch {
                        delay(10_000)
                        tracking.clearBindingSync(syncId)
                    }
                }
            }
        )
        tracking = TrackingCoordinator(
            settings = settings,
            store = trackingStore,
            manager = trackingManager,
            authStore = trackingAuthStore,
            providers = trackingProviders,
            simklOAuth = simklOAuth,
            mdbListOAuth = trackingMdbListOAuth,
            malOAuth = malOAuth,
            applyScheduler = {
                val current = settings.flow.first()
                quietly {
                    TrackingScheduler.sync(
                        this@NovaApp,
                        current.profiles.map { settings.trackingConfigFor(it) }
                    )
                }
            }
        )
        trackingRecorder = TrackingRecorder(
            planForProfile = { settings.trackingConfigFor(it).let(TrackingSelection::plan) },
            playbackProgressForProfile = { settings.trackingPlaybackProgressFor(it) },
            enqueue = { p, plan, intent -> trackingStore.enqueue(p, plan, intent) },
            onQueued = { queuedProfile ->
                scope.launch {
                    val cfg = settings.trackingConfigFor(queuedProfile)
                    if (TrackingWorkPolicy.shouldSync(
                            cfg.enabled,
                            cfg.autoSync,
                            TrackingSelection.plan(cfg)
                        )
                    ) {
                        TrackingScheduler.requestSync(this@NovaApp)
                    }
                }
            }
        )
        scope.launch {
            settings.flow
                .map { emitted ->
                    emitted.profiles.map { profile ->
                        if (profile == emitted.profile) emitted.trackingConfig()
                        else settings.trackingConfigFor(profile)
                    }
                }
                .distinctUntilChanged()
                .collect { configs ->
                    quietly {
                        TrackingScheduler.sync(this@NovaApp, configs)
                    }
                }
        }
        // When the network returns, sync tracking at once, not only after the
        // delayed one-time job or the six-hour periodic run.
        scope.launch {
            var seen = 0L
            network.reconnects.collect { count ->
                if (count <= seen) return@collect
                seen = count
                syncTrackingOnReconnect()
            }
        }
        scope.launch {
            runLibraryLoad({ libraryFor(LibraryStore.DEFAULT_PROFILE).load() }) { t ->
                Diagnose.record("Altdatei", t)
            }
        }
        // Titles beyond the limit of "Weiterschauen" in "Meine Liste" move to
        // the saved list. Watches the stored settings, so the first run uses
        // the stored profile and limit, also while no screen is open.
        scope.launch {
            settings.flow
                .map { it.profile to it.continueLimitList }
                .distinctUntilChanged()
                .collectLatest { (profile, limit) ->
                    val library = libraryFor(profile)
                    library.progress.collect { library.enforceContinueLimit(limit) }
                }
        }
        // Update APKs from an earlier run are not needed anymore.
        scope.launch { quietly { StorageInfo.clearOldUpdates(this@NovaApp) } }
        // The background service follows the setting at once.
        scope.launch {
            settings.flow
                .map { it.newEpisodesCheck to it.newEpisodesHours }
                .distinctUntilChanged()
                .collect { (mode, hours) ->
                    quietly { NewEpisodesScheduler.sync(this@NovaApp, mode, hours) }
                }
        }
        // The timer runs in the app process, so a paused screen or the TV
        // screen saver does not stop the periodic update checks.
        updateScheduler = UpdateScheduler(
            scope = scope,
            check = { checkUpdate() },
            isTv = { tvLayout() },
            enabled = { autoUpdateEnabled() },
            now = { SystemClock.elapsedRealtime() },
            wallNow = { System.currentTimeMillis() },
            lastAttemptAt = { settings.lastAutoUpdateCheck() },
            markAttempt = { time -> settings.setLastAutoUpdateCheck(time) }
        )
        updateScheduler.start()
        // Switching the automatic check on in the settings asks for a check now.
        scope.launch {
            settings.flow
                .map { it.autoUpdateCheck }
                .distinctUntilChanged()
                .drop(1)
                .collect { updateScheduler.wake() }
        }
        // Switching the background preload off stops a running download.
        scope.launch {
            settings.flow
                .map { it.updatePreload }
                .distinctUntilChanged()
                .collect { enabled ->
                    updatePreloadAllowed = enabled
                    if (!enabled) {
                        preloadJob?.cancel()
                        preloadJob = null
                    }
                }
        }
        // A DNS change applies at once, also when it comes from a backup.
        scope.launch {
            settings.flow
                .map { it.dnsProvider }
                .distinctUntilChanged()
                .collect { id ->
                    DnsResolver.setProvider(id)
                    DnsIssue.onProviderChanged()
                }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Write waiting rating changes before Android may stop the process.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && ::metadata.isInitialized) {
            scope.launch { metadata.flush() }
        }
    }

    private suspend fun syncTrackingOnReconnect() {
        val current = quietly { settings.flow.first() } ?: return
        TrackingWorkPolicy.syncActiveProfiles(
            profiles = current.profiles,
            configFor = { profile -> settings.trackingConfigFor(profile) },
            sync = { profile -> tracking.sync(profile) }
        )
        // The direct sync replaced the waiting one-time job.
        quietly { TrackingScheduler.cancelPendingSync(this@NovaApp) }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Net.client }
        .build()

    /**
     * Checks GitHub for a newer release. The automatic scheduler calls this
     * at app start and then regularly while the app process lives. A skipped
     * version and "Später" stay quiet. The manual check in the settings always
     * works and does not use this path.
     */
    suspend fun checkUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        updateLock.withLock {
            val current = Updater.currentVersion(this@NovaApp)
            // A "Später" or skipped version from an older app version must not
            // hide the next update forever.
            quietly { settings.prepareUpdateVersion(current) }
            val prefs = try {
                settings.flow.first()
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Update-Hinweis", t)
                noteUpdate("Fehler beim Lesen der Einstellungen")
                return@withLock UpdateCheckResult.FAILED
            }
            if (System.currentTimeMillis() < installQuietUntil) {
                noteUpdate("Installation wurde gestartet")
                return@withLock UpdateCheckResult.SKIPPED
            }
            val start = UpdateDecision.beforeCheck(
                autoEnabled = prefs.autoUpdateCheck,
                hasPending = _pendingUpdate.value != null,
                snoozeUntil = prefs.updateSnoozeUntil,
                now = System.currentTimeMillis()
            )
            when (start) {
                UpdateDecision.Start.DISABLED -> return@withLock UpdateCheckResult.SKIPPED
                UpdateDecision.Start.PENDING -> {
                    noteUpdate("Hinweis wird bereits angezeigt")
                    return@withLock UpdateCheckResult.SKIPPED
                }
                UpdateDecision.Start.SNOOZED -> {
                    noteUpdate("Pause bis ${formatUpdateTime(prefs.updateSnoozeUntil)}")
                    return@withLock UpdateCheckResult.SKIPPED
                }
                UpdateDecision.Start.CHECK -> Unit
            }
            try {
                val release = Updater.latest(prefs.updateRepo)
                when (UpdateDecision.afterFetch(release.tag, current, prefs.skippedVersion)) {
                    UpdateDecision.Result.UP_TO_DATE -> {
                        noteUpdate("Aktuell (installiert $current, neueste ${release.tag})")
                        return@withLock UpdateCheckResult.CHECKED
                    }
                    UpdateDecision.Result.SKIPPED_VERSION -> {
                        noteUpdate("Version ${release.tag} übersprungen")
                        return@withLock UpdateCheckResult.CHECKED
                    }
                    UpdateDecision.Result.SHOW -> Unit
                }
                // The switch may be turned off while GitHub is answering.
                val now = quietly { settings.flow.first() }
                if (now != null && !now.autoUpdateCheck) {
                    noteUpdate("Automatische Prüfung ausgeschaltet")
                    return@withLock UpdateCheckResult.SKIPPED
                }
                // An installation can start while GitHub is answering, for
                // example from the settings. Then no dialog may pop up.
                if (System.currentTimeMillis() < installQuietUntil) {
                    noteUpdate("Installation wurde gestartet")
                    return@withLock UpdateCheckResult.SKIPPED
                }
                _pendingUpdate.value = release
                noteUpdate("Neue Version ${release.tag} gefunden (installiert $current)")
                maybePreloadUpdate(release)
                UpdateCheckResult.CHECKED
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Update-Hinweis", t)
                noteUpdate("Fehler: ${t.message ?: t.javaClass.simpleName}")
                UpdateCheckResult.FAILED
            }
        }
    }

    /** Writes the result of one automatic check to the log and the settings. */
    private suspend fun noteUpdate(text: String) {
        Diagnose.log("Update-Hinweis", text)
        val line = formatUpdateTime(System.currentTimeMillis()) + " " + text
        _lastUpdateResult.value = line
        quietly { settings.setUpdateLastResult(line) }
    }

    private suspend fun autoUpdateEnabled(): Boolean =
        quietly { settings.flow.first().autoUpdateCheck } ?: true

    /** A return to the app or a layout change asks for a check soon. */
    fun checkUpdateOnForeground() {
        updateScheduler.wake()
    }

    /** TV layout: device detection plus the manual layout setting. */
    private suspend fun tvLayout(): Boolean {
        val detected = isTelevision()
        val layout = quietly { settings.flow.first().layout }
        return LayoutMode.usesTv(layout, detected)
    }

    /**
     * The user chose to install [release] and the installer is starting. The
     * dialog closes and automatic checks stay quiet for a while. So a return
     * from the installer does not show the dialog again and cut it off.
     */
    /**
     * Loads the APK for [release] once. The settings and the update dialog both
     * call this, so they share one download and one file per release.
     */
    suspend fun updateApk(
        release: UpdateRelease,
        onProgress: (Int) -> Unit,
        keepGoing: (() -> Boolean)? = null
    ): File =
        updateDownloadLock.withLock {
            withContext(Dispatchers.IO) {
                val existing = Updater.cachedApk(this@NovaApp, release)
                if (existing != null) {
                    onProgress(100)
                    return@withContext existing
                }
                Updater.download(this@NovaApp, release, onProgress, keepGoing)
            }
        }

    /**
     * Loads the APK of a found update quietly in the background, so a later
     * tap on "Installieren" opens the installer at once. Runs only when the
     * setting is on and the connection is not metered. Errors stay quiet.
     */
    private fun maybePreloadUpdate(release: UpdateRelease) {
        if (!updatePreloadAllowed || preloadJob?.isActive == true) return
        preloadJob = scope.launch {
            val prefs = quietly { settings.flow.first() } ?: return@launch
            if (!updatePreloadAllowed ||
                !UpdatePolicy.shouldPreload(prefs.updatePreload, UpdateNetwork.isUnmetered(this@NovaApp))
            ) {
                return@launch
            }
            if (Updater.cachedApk(this@NovaApp, release) != null) return@launch
            try {
                // Stop when the switch is turned off, the connection becomes
                // metered or is lost.
                updateApk(release, {}) {
                    updatePreloadAllowed && UpdateNetwork.isUnmetered(this@NovaApp)
                }
                _preloadedUpdate.value = release.tag
                Diagnose.log("Update-Hinweis", "Update ${release.tag} im Hintergrund geladen")
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.log(
                    "Update-Hinweis",
                    "Vorladen fehlgeschlagen: ${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun markUpdateInstallStarted(release: UpdateRelease) {
        val until = System.currentTimeMillis() + UpdatePolicy.INSTALL_QUIET_MS
        installQuietUntil = until
        _pendingUpdate.value = null
        Diagnose.log("Update-Hinweis", "Installation gestartet: ${release.tag}")
        scope.launch {
            val existing = quietly { settings.flow.first().updateSnoozeUntil } ?: 0L
            quietly { settings.setUpdateSnoozeUntil(maxOf(existing, until)) }
            noteUpdate("Installation gestartet (${release.tag})")
        }
    }

    /** "Später" hides the hint for 24 hours, "Überspringen" hides this version. */
    fun dismissUpdate(skip: Boolean) {
        val release = _pendingUpdate.value ?: return
        _pendingUpdate.value = null
        scope.launch {
            if (skip) {
                preloadJob?.cancel()
                preloadJob = null
                settings.setSkippedVersion(release.tag)
                Diagnose.log("Update-Hinweis", "Im Dialog übersprungen: ${release.tag}")
            } else {
                settings.setUpdateSnoozeUntil(System.currentTimeMillis() + DAY_MS)
                Diagnose.log("Update-Hinweis", "Im Dialog auf Später geklickt (24 h)")
            }
        }
    }

    /** True when an MDBList key or token is stored, without any network call. */
    private suspend fun mdbListConfigured(): Boolean {
        val prefs = quietly { settings.flow.first() } ?: return false
        return prefs.mdbListAccessToken.isNotBlank() ||
            prefs.mdbListRefreshToken.isNotBlank() ||
            prefs.mdbListKey.isNotBlank() ||
            EmbeddedSecrets.mdbListKey.isNotBlank()
    }

    /** OAuth access token, refreshed token or API key for MDBList. */
    suspend fun mdbListAuth(): MdbListAuth? = mdbAuthLock.withLock {
        val prefs = try {
            settings.flow.first()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record("Metadaten", "MDBList-Zugang: Einstellungen lesen", t)
            return@withLock null
        }
        val now = System.currentTimeMillis()
        val access = prefs.mdbListAccessToken
        if (access.isNotBlank() && (prefs.mdbListExpiresAt == 0L || now < prefs.mdbListExpiresAt - 60_000L)) {
            return@withLock MdbListAuth.Bearer(access)
        }
        val refresh = prefs.mdbListRefreshToken
        val clientId = BuildConfig.MDBLIST_CLIENT_ID
        if (refresh.isNotBlank() && clientId.isNotBlank()) {
            try {
                val tokens = MdbListOAuth(clientId).refresh(refresh)
                settings.setMdbListTokens(tokens.accessToken, tokens.refreshToken, tokens.expiresAt)
                return@withLock MdbListAuth.Bearer(tokens.accessToken)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Metadaten", "MDBList-Zugang: Token erneuern", t)
            }
        }
        if (prefs.mdbListKey.isNotBlank()) return@withLock MdbListAuth.ApiKey(prefs.mdbListKey)
        val embedded = EmbeddedSecrets.mdbListKey
        if (embedded.isNotBlank()) return@withLock MdbListAuth.ApiKey(embedded)
        null
    }

    /** Starts metadata lookup in the background when playback really begins. */
    fun ensureMetadata(
        kind: Kind,
        pageUrl: String,
        title: String,
        source: SourceId = Sources.of(kind).id
    ) {
        metadataService.ensure(kind, pageUrl, title, source)
    }

    suspend fun resolveMetadata(
        kind: Kind,
        pageUrl: String,
        title: String,
        source: SourceId = Sources.of(kind).id
    ): TitleMetadata? = metadataService.resolve(kind, pageUrl, title, source)

    /**
     * Starts the rating lookup for one title and shows stored values right away.
     * With metadata off, only the rating of the source itself is used.
     */
    fun ensureRatings(
        kind: Kind,
        details: Details,
        source: SourceId = details.source,
        fromTile: Boolean = false
    ): Job? {
        val key = details.url
        val sourceScore = RatingsLogic.parseSource(details.rating)
        val sourceAge = AgeRatings.fromSource(details.ageRating)
            ?: AgeRatings.fromSource(details.rating)
        fun withSourceValues(base: TitleRatings, score: Double?, age: String?): TitleRatings {
            val withScore = if (score != null && base.source != score) {
                base.copy(source = score)
            } else base
            return if (age != null && withScore.sourceAge != age) {
                withScore.copy(sourceAge = age)
            } else withScore
        }
        val stored = metadata.getRatings(key)
        val immediate = withSourceValues(
            stored ?: TitleRatings(key = key),
            sourceScore,
            sourceAge
        )
        publishRating(immediate)
        synchronized(ratingJobs) {
            ratingJobs[key]?.let { return it }
            val job = scope.launch {
                try {
                    val prefs = settings.flow.first()
                    val now = System.currentTimeMillis()
                    val old = metadata.getRatings(key)
                    fun logRating(text: String) = Diagnose.log(
                        "Wertung",
                        "Titel-Slug=${TitleDiagnose.slug(key)}, Art=$kind, $text"
                    )
                    if (!prefs.externalMetadataEnabled) {
                        val value = if (old == null) {
                            TitleRatings(
                                key = key,
                                source = sourceScore,
                                sourceAge = sourceAge,
                                updatedAt = now
                            )
                        } else withSourceValues(old, sourceScore, sourceAge)
                        if (value != old) metadata.putRatings(value)
                        publishRating(value)
                        logRating(
                            "Metadaten aus, nur Quelle: Wertung=" +
                                (sourceScore?.let { RatingsLogic.formatScore(it) } ?: "keine") +
                                ", Altersfreigabe=" + (sourceAge ?: "keine")
                        )
                        return@launch
                    }
                    val needRating = sourceScore == null
                    val needAge = sourceAge == null
                    if (!needRating && !needAge) {
                        // Our source has a rating and an age rating, so no external value is needed.
                        val value = if (old == null) {
                            TitleRatings(
                                key = key,
                                source = sourceScore,
                                sourceAge = sourceAge,
                                updatedAt = now
                            )
                        } else withSourceValues(old, sourceScore, sourceAge)
                        if (value != old) metadata.putRatings(value)
                        publishRating(value)
                        logRating(
                            "Quelle hat Wertung und Altersfreigabe " +
                                "(${RatingsLogic.formatScore(sourceScore ?: 0.0)}, $sourceAge), " +
                                "keine externe Abfrage"
                        )
                        return@launch
                    }
                    val record = metadata.get(key)
                    val imdbTitleChecked = record?.evidence?.any {
                        it == "imdb_title_missing" || it == "imdb_title_lookup"
                    } == true
                    val knownImdbId = (details.imdbId ?: record?.ids?.imdb)
                        ?.takeIf { MetadataMatcher.isValidImdb(it) }
                    val ageFresh = old != null && old.ageCheckedAt > 0 &&
                        now - old.ageCheckedAt in 0 until RatingsLogic.TTL_MS
                    val ageLookup = needAge && !ageFresh
                    val ratingReady = !needRating ||
                        (old != null && RatingsLogic.hasExternal(old))
                    val ageReady = !needAge || AgeRatings.hasExternal(old) || ageFresh
                    if (old != null && ratingReady && ageReady &&
                        now - old.updatedAt in 0 until RatingsLogic.TTL_MS &&
                        (kind == Kind.ANIME || old.imdb != null || imdbTitleChecked ||
                            knownImdbId != null)
                    ) {
                        val value = old.copy(source = sourceScore, sourceAge = sourceAge)
                        if (value != old) metadata.putRatings(value)
                        publishRating(value)
                        logRating(
                            "Gespeicherte Werte verwendet: " +
                                externalRatingLog(value, kind)
                        )
                        return@launch
                    }
                    var imdbId = knownImdbId
                    var tmdbId = details.tmdbId ?: record?.ids?.tmdb
                    var malId = record?.ids?.mal
                    val needsResolve = record == null ||
                        (kind == Kind.ANIME && malId == null) ||
                        (kind != Kind.ANIME && imdbId == null)
                    if (needsResolve) {
                        val resolved = try {
                            metadataService.resolve(kind, key, details.title, source)?.ids
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            Diagnose.log(
                                "Wertung",
                                "Kennungen fehlgeschlagen: ${t.javaClass.simpleName}"
                            )
                            null
                        }
                        if (resolved != null) {
                            if (imdbId == null) {
                                imdbId = resolved.imdb?.takeIf { MetadataMatcher.isValidImdb(it) }
                            }
                            if (tmdbId == null) tmdbId = resolved.tmdb
                            if (malId == null) malId = resolved.mal
                        }
                    }
                    if (!fromTile) {
                        logRating(
                            "Externe Abfrage nötig, IDs: IMDb=${imdbId ?: "keine"}, " +
                                "TMDB=${tmdbId ?: "keine"}, MAL=${malId ?: "keine"}"
                        )
                    }
                    suspend fun <T> fetch(label: String, block: suspend () -> T?): T? = try {
                        block()
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Diagnose.log(
                            "Wertung",
                            "Anbieter $label fehlgeschlagen: ${t.javaClass.simpleName}"
                        )
                        null
                    }
                    // Ask only the next provider in display order, until the needed values are found.
                    val imdbKey = imdbId
                    val malKey = malId
                    val tmdbKey = tmdbId
                    val tmdbToken = prefs.tmdbToken.ifBlank { EmbeddedSecrets.tmdbToken }.trim()
                    val providers = RatingsLogic.providerOrder(
                        kind = kind,
                        hasImdbId = imdbKey != null,
                        hasMalId = malKey != null,
                        hasTmdbId = tmdbKey != null && tmdbToken.isNotEmpty()
                    )
                    val asked = HashSet<String>()
                    var ageCheckSucceeded = false
                    var imdbRating: RatingValue? = null
                    var imdbAge: String? = null
                    var anilist: Int? = null
                    var tmdbRating: RatingValue? = null
                    var tmdbAge: String? = null
                    for (provider in providers) {
                        val ratingDone = !needRating || anilist != null ||
                            imdbRating != null || tmdbRating != null
                        val ageDone = !ageLookup || imdbAge != null || tmdbAge != null
                        if (ratingDone && ageDone) break
                        // AniList has no age rating, so it cannot fill that gap.
                        if (provider == RatingsLogic.Provider.ANILIST && ratingDone) continue
                        asked.add(provider.label)
                        when (provider) {
                            RatingsLogic.Provider.ANILIST -> malKey?.let { id ->
                                anilist = fetch(provider.label) { AniListClient().rating(id) }
                            }
                            RatingsLogic.Provider.IMDB -> imdbKey?.let { id ->
                                val found = fetch(provider.label) {
                                    ImdbGraphqlClient().ratingAndAge(id)
                                }
                                if (found != null) {
                                    ageCheckSucceeded = true
                                    imdbRating = found.rating
                                    imdbAge = found.age
                                }
                            }
                            RatingsLogic.Provider.TMDB -> tmdbKey?.let { id ->
                                val tmdbKind = if (kind == Kind.MOVIE || details.single) Kind.MOVIE
                                else Kind.SERIES
                                val tmdb = TmdbClient(tmdbToken)
                                val found = fetch(provider.label) {
                                    tmdb.ratingAndAge(id, tmdbKind)
                                }
                                if (found != null) {
                                    ageCheckSucceeded = true
                                    tmdbRating = found.rating
                                    tmdbAge = found.age
                                }
                            }
                        }
                    }
                    val updated = TitleRatings(
                        key = key,
                        imdb = imdbRating ?: old?.imdb,
                        tmdb = tmdbRating ?: old?.tmdb,
                        anilist = anilist ?: old?.anilist,
                        source = sourceScore,
                        updatedAt = now,
                        sourceAge = sourceAge,
                        imdbAge = imdbAge ?: old?.imdbAge,
                        tmdbAge = tmdbAge ?: old?.tmdbAge,
                        ageCheckedAt = if (ageLookup && ageCheckSucceeded) now
                        else old?.ageCheckedAt ?: 0
                    )
                    if (updated != old) metadata.putRatings(updated)
                    publishRating(updated)
                    logRating(
                        "Externe Werte: " + externalRatingLog(updated, kind, asked)
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Diagnose.log("Wertung", "Fehler: ${t.javaClass.simpleName}")
                } finally {
                    synchronized(ratingJobs) { ratingJobs.remove(key) }
                }
            }
            ratingJobs[key] = job
            return job
        }
    }

    private fun publishRating(value: TitleRatings) {
        _ratings.update { current ->
            if (current[value.key] == value) current else current + (value.key to value)
        }
    }

    /** Log text for the external values that were found. */
    private fun externalRatingLog(
        ratings: TitleRatings,
        kind: Kind,
        asked: Set<String>? = null
    ): String {
        fun entry(label: String, text: String): String =
            if (asked != null && label !in asked) "$label=nicht gefragt" else "$label=$text"
        val imdbValue = ratings.imdb?.takeIf { RatingsLogic.validScore(it.value) }
        val imdb = imdbValue?.let { "${RatingsLogic.formatScore(it.value)} (${it.count ?: 0})" }
            ?: "keine"
        val tmdbValue = ratings.tmdb?.takeIf { RatingsLogic.validScore(it.value) }
        val tmdb = tmdbValue?.let { "${RatingsLogic.formatScore(it.value)} (${it.count ?: 0})" }
            ?: "keine"
        val anilistValue = ratings.anilist?.takeIf { RatingsLogic.validAniList(it) }
        val anilist = anilistValue?.let { RatingsLogic.formatScore(it / 10.0) } ?: "keine"
        val shown = RatingsLogic.detailLine(ratings, metadataEnabled = true, kind = kind)
            .ifBlank { "keine" }
        val ageShown = AgeRatings.display(ratings, metadataEnabled = true) ?: "keine"
        return "${entry("IMDb", imdb)}, ${entry("TMDB", tmdb)}, " +
            "${entry("AniList", anilist)}, Anzeige=$shown, Altersfreigabe=$ageShown"
    }

    private val tileRatingAttempted = Collections.synchronizedSet(HashSet<String>())
    private val tileRatingGate = Semaphore(2)

    /** Loads a rating for a cover tile, only while the setting is on. */
    fun ensureTileRating(card: Card) {
        if (!tileRatingAttempted.add(card.url)) return
        scope.launch {
            try {
                tileRatingGate.withPermit {
                    val prefs = settings.flow.first()
                    if (!prefs.externalMetadataEnabled ||
                        (!prefs.ratingsInTilesEnabled && !prefs.ageRatingsInTilesEnabled)
                    ) {
                        tileRatingAttempted.remove(card.url)
                        return@withPermit
                    }
                    val cached = withContext(Dispatchers.IO) { cache.details(card.url) }
                    val details = cached ?: try {
                        val fetched = Sources.byId(card.source).details(card.url)
                        val normalized = if (fetched.kind == card.kind) fetched
                        else fetched.copy(kind = card.kind)
                        withContext(Dispatchers.IO) { cache.putDetails(card.url, normalized) }
                        normalized
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        tileRatingAttempted.remove(card.url)
                        Diagnose.log(
                            "Wertung",
                            "Kachel Titel-Slug=${TitleDiagnose.slug(card.url)}: " +
                                "Details fehlgeschlagen (${t.javaClass.simpleName})"
                        )
                        null
                    }
                    if (details != null) {
                        // Hold the gate for the whole lookup, so only two tiles run at once.
                        ensureRatings(card.kind, details, card.source, fromTile = true)?.join()
                    } else {
                        tileRatingAttempted.remove(card.url)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                tileRatingAttempted.remove(card.url)
                Diagnose.log("Wertung", "Kachel: Fehler (${t.javaClass.simpleName})")
            }
        }
    }

    /** TMDB client with the saved token or the built-in token, or null when no token exists. */
    suspend fun tmdbClient(): TmdbClient? {
        val token = settings.flow.first().tmdbToken.ifBlank { EmbeddedSecrets.tmdbToken }.trim()
        return if (token.isEmpty()) null else TmdbClient(token)
    }

    /**
     * Maps an anime episode of a source season to its MAL entry and episode number.
     * Returns null for films, specials and when the mapping is not available.
     */
    suspend fun mapMalEpisode(
        kind: Kind,
        pageUrl: String,
        season: Int,
        number: Int,
        source: SourceId,
        malId: Int?,
        titleUrl: String? = null
    ): MappedMalEpisode? {
        if (kind != Kind.ANIME || malId == null) return null
        val key = titleUrl ?: runCatching { Sources.byId(source).titleUrl(pageUrl) }.getOrNull()
            ?: return null
        return try {
            animeEpisodeMapper.map(key, source, malId, season, number)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Anime-Folgen",
                "MAL=$malId, Staffel=$season, Folge=$number, Quelle=$source",
                t
            )
            null
        }
    }

    /** Absolute episode from the source season counts, even when no MAL ID is known. */
    suspend fun absoluteEpisodeForSkip(
        kind: Kind,
        pageUrl: String,
        season: Int,
        number: Int,
        source: SourceId = Sources.of(kind).id
    ): Int? = withContext(Dispatchers.IO) {
        if (kind != Kind.ANIME) {
            return@withContext appAbsoluteEpisodeFallback(kind, pageUrl, season, number, source)
        }
        val titleUrl = runCatching { Sources.byId(source).titleUrl(pageUrl) }.getOrNull()
            ?: return@withContext null
        try {
            animeEpisodeMapper.absoluteEpisode(titleUrl, source, season, number)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Anime-Folgen",
                "Quelle=$source, Staffel=$season, Folge=$number",
                t
            )
            null
        }
    }

    private fun appAbsoluteEpisodeFallback(
        kind: Kind,
        pageUrl: String,
        season: Int,
        number: Int,
        source: SourceId
    ): Int? = absoluteEpisode(kind, pageUrl, season, number, source)

    /** Maps an absolute episode to the TMDB and TVDB orders used by TheIntroDB and IntroDB. */
    suspend fun mapSkipEpisodes(
        absoluteEpisode: Int?,
        tmdbId: Int?,
        tvdbId: Int?
    ): MappedSkipEpisodes? {
        if (absoluteEpisode == null || absoluteEpisode <= 0) return null
        if (tmdbId == null && tvdbId == null) return null
        return try {
            skipEpisodeMapper.map(absoluteEpisode, tmdbId, tvdbId)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Skip-Mapping",
                "absolut=$absoluteEpisode, TMDB=$tmdbId, TVDB=$tvdbId",
                t
            )
            null
        }
    }

    /** Absolute episode number across earlier seasons when cached episode lists exist. */
    fun absoluteEpisode(
        kind: Kind,
        pageUrl: String,
        season: Int,
        number: Int,
        source: SourceId = Sources.of(kind).id
    ): Int {
        if (kind == Kind.MOVIE) return number
        val titleUrl = runCatching { Sources.byId(source).titleUrl(pageUrl) }.getOrNull()
            ?: return number
        val details = cache.savedDetails(titleUrl) ?: return number
        var before = 0
        for (s in details.seasons) {
            val n = s.number ?: continue
            if (n < season) {
                before += cache.episodes(s.url)?.size ?: cache.savedEpisodes(s.url)?.size ?: 0
            }
        }
        return before + number
    }

    /** One store per profile. Each profile has its own watchlist and progress. */
    fun libraryFor(profile: String): LibraryStore = synchronized(libraries) {
        libraries.getOrPut(profile) {
            LibraryStore(
                this,
                profile,
                onChange = { change ->
                    scope.launch { trackingRecorder.onLibraryChange(profile, change) }
                }
            )
        }
    }

    /** True once per profile and app start, for the check at app start. */
    fun markStartChecked(profile: String): Boolean = startChecked.add(profile)

    /** Removes a title from the new-episode list without blocking the caller. */
    fun removeNewEpisode(profile: String, url: String) {
        scope.launch { newEpisodes.remove(profile, url) }
    }

    /** Time of the last new-episode check, read off the main thread. */
    suspend fun lastNewEpisodeCheck(profile: String): Long? =
        withContext(Dispatchers.IO) { newEpisodes.lastCheckAt(profile) }

    /**
     * Checks the watchlist of [profile] for new episodes. Only one check runs
     * at a time, because the background service and the app can both ask.
     */
    suspend fun runCheck(profile: String): NewEpisodesCheckResult = withContext(Dispatchers.IO) {
        checkLock.withLock {
            val library = libraryFor(profile)
            // Without a loaded watchlist prune would delete all entries. Skip the
            // check and do not set the time of the last check.
            if (!library.loaded.value) return@withLock NewEpisodesCheckResult(skipped = true)
            val watchlist = library.watchlist.value.values
            val result = NewEpisodesChecker.check(
                profile = profile,
                watchlist = watchlist,
                cache = cache,
                store = newEpisodes,
                fetchDetails = { _: Kind, source: SourceId, url: String ->
                    Sources.byId(source).details(url)
                },
                fetchEpisodes = { _: Kind, source: SourceId, url: String ->
                    Sources.byId(source).episodes(url)
                }
            )
            // A failed title must not hold back the check time. Otherwise the
            // foreground loop would start another full check at once.
            newEpisodes.setLastCheckAt(profile, System.currentTimeMillis())
            if (!result.ok) {
                Diagnose.log("Neue Folgen", "Prüfung unvollständig: ${result.failed} Titel fehlgeschlagen")
            }
            result
        }
    }

    private fun logStartInfo() {
        Diagnose.log("Start", startLine())
    }

    private fun startLine(): String = runCatching {
        val version = Updater.currentVersion(this)
        val device = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val metrics = resources.displayMetrics
        "Version=$version, Gerät=$device, Android=${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}), TV=${if (isTelevision()) "ja" else "nein"}, " +
            "Bildschirm=${metrics.widthPixels}x${metrics.heightPixels} " +
            "@${String.format(Locale.US, "%.2f", metrics.density)}x"
    }.getOrDefault("Version unbekannt")

    companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}

private fun formatUpdateTime(time: Long): String =
    SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY).format(Date(time))
