package de.nova.player.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.nova.player.NovaApp
import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Errors
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.ContentCache
import de.nova.player.data.DetailLogGate
import de.nova.player.data.Diagnose
import de.nova.player.data.DownloadChoice
import de.nova.player.data.DownloadEntry
import de.nova.player.data.DownloadLogic
import de.nova.player.data.DownloadState
import de.nova.player.data.DownloadTask
import de.nova.player.data.OfflineDownloads
import de.nova.player.data.OfflineStartLogic
import de.nova.player.data.PublicStorage
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.data.SimilarTitles
import de.nova.player.data.TrailerPlayback
import de.nova.player.data.TitleDiagnose
import de.nova.player.data.TitleInfoLogic
import de.nova.player.data.WatchEntry
import de.nova.player.data.WatchLogic
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.AgeRatings
import de.nova.player.metadata.RatingsLogic
import de.nova.player.source.SeriesAnimeFilter
import de.nova.player.source.Sources
import de.nova.player.source.Trailers
import de.nova.player.tracking.TrackingBinding
import de.nova.player.tracking.TrackingDetailLogic
import de.nova.player.tracking.TrackingKeys
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Wait for the identifier lookup before an external trailer or row is fetched. */
private const val ID_WAIT_MS = 6_000L

/** Download dialog state for one episode of the current season. */
private data class PendingDownload(
    val details: Details,
    val episode: Episode,
    val seasonLabel: String,
    val seasonEpisodes: List<Episode>
)

/** One title or film that the tracking assignment dialog is opened for. */
private data class TrackingBindTarget(
    val service: TrackingService,
    val titleKey: String,
    val kind: Kind,
    val title: String,
    val episodes: List<Episode>
)

@Composable
fun DetailScreen(
    url: String,
    kindName: String,
    sourceName: String,
    library: LibraryStore,
    settingsStore: SettingsStore,
    cache: ContentCache,
    downloads: OfflineDownloads,
    metadata: MetadataStore? = null,
    offline: Boolean = false,
    posterFallback: String? = null,
    onSeen: (String) -> Unit = {},
    onBack: () -> Unit,
    onPlay: (Details, Episode) -> Unit,
    onPlayOffline: (DownloadEntry) -> Unit = {},
    onOpenTitle: (Card) -> Unit = {}
) {
    val kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.ANIME)
    val initialSource = runCatching { SourceId.valueOf(sourceName) }.getOrNull()
        ?.let { Sources.byId(it) } ?: Sources.of(kind)
    var activeUrl by remember(url) { mutableStateOf(url) }
    var activeSource by remember(url) { mutableStateOf(initialSource) }
    fun normalize(d: Details): Details = if (d.kind == kind) d else d.copy(kind = kind)
    suspend fun metaFor(d: Details) = withContext(Dispatchers.IO) {
        metadata?.get(d.url) ?: metadata?.get(activeUrl)
    }
    suspend fun detailsLine(d: Details, cached: Boolean): String =
        TitleDiagnose.detailsLine(d, kind, activeSource.id, cached, metaFor(d))
    suspend fun episodesLine(d: Details, season: Season, list: List<Episode>, cached: Boolean): String =
        TitleDiagnose.episodesLine(d, kind, activeSource.id, season, list, cached, metaFor(d))
    var details by remember(url) { mutableStateOf<Load<Details>>(Load.Loading) }
    var episodes by remember(url) { mutableStateOf<Load<List<Episode>>>(Load.Idle) }
    var similar by remember(url) { mutableStateOf<List<Card>>(emptyList()) }
    var trailerBusy by remember(url) { mutableStateOf(false) }
    // On TV the trailer plays in Nova; on a phone it opens in another app.
    var trailerPlayer by remember(url) { mutableStateOf<String?>(null) }
    // Null until the details are there, so the app never starts on "Filme".
    var seasonIndex by remember(url) { mutableStateOf<Int?>(null) }
    var attempt by remember(url) { mutableStateOf(0) }
    var episodeAttempt by remember(url) { mutableStateOf(0) }
    // Kept across the player route, so coming back does not log the same lines again.
    val logGate = rememberSaveable(
        url,
        saver = mapSaver(
            save = { gate ->
                mapOf(
                    "details" to (gate.detailsUrl ?: ""),
                    "seasons" to ArrayList(gate.savedSeasons())
                )
            },
            restore = { saved ->
                DetailLogGate(
                    (saved["details"] as? String)?.takeIf { it.isNotBlank() },
                    (saved["seasons"] as? List<*>)?.filterIsInstance<String>().orEmpty()
                )
            }
        )
    ) { DetailLogGate() }
    // The chosen block of a long season list, the row that takes the focus
    // after a watched row disappears, and the focus back on the controls.
    var pickedBlock by remember(url, seasonIndex) { mutableStateOf<Int?>(null) }
    var restoreEpisode by remember(url) { mutableStateOf<String?>(null) }
    var controlsFocus by remember(url) { mutableStateOf(0) }
    // The chosen season chip takes the focus on TV when the screen opens.
    var seasonFocus by remember(url) { mutableStateOf(0) }
    var seasonFocusDone by remember(url) { mutableStateOf(false) }
    // Loading earlier seasons for "Bis hierher" can take a moment.
    var markBusy by remember(url) { mutableStateOf(false) }
    var markNote by remember(url) { mutableStateOf<String?>(null) }
    var markGood by remember(url) { mutableStateOf(false) }
    fun showNote(text: String, good: Boolean = false) {
        markNote = text
        markGood = good
    }
    val progress by library.progress.collectAsState()
    val trackingWatchlist by library.watchlist.collectAsState()
    val progressLoaded by library.progressLoaded.collectAsState()
    val settings by settingsStore.flow.collectAsState(initial = Settings())
    val isTv = LocalIsTv.current
    val trailerMode = TrailerPlayback.resolve(
        if (isTv) settings.trailerPlaybackTv else settings.trailerPlaybackPhone,
        isTv
    )
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    val ratingsState = app.ratings.collectAsState()
    fun openExternalTrailer(link: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
    fun openTrailer(link: String) {
        if (trailerMode == TrailerPlayback.IN_APP) {
            trailerPlayer = link
            return
        }
        if (!openExternalTrailer(link)) showNote("Keine App für Trailer gefunden.")
    }
    suspend fun resolveIdsFor(d: Details): ExternalIds? = try {
        withTimeoutOrNull(ID_WAIT_MS) {
            app.resolveMetadata(kind, d.url, d.title, activeSource.id)
        }?.ids
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        null
    }
    val profile = settings.profile
    val trackingPlan = if (settings.trackingEnabled) {
        TrackingSelection.plan(settings.trackingConfig())
    } else TrackingPlan()
    val trackingServices = if (settings.trackingEnabled && trackingPlan.active) {
        TrackingDetailLogic.services(trackingPlan, kind)
    } else emptySet()
    // A title outside the library stays quiet: no "Nicht zugeordnet" and no
    // "Zuordnen" button unless it has progress or is on the watchlist.
    val inTrackingLibrary = remember(activeUrl, progress, trackingWatchlist, activeSource.id) {
        trackingWatchlist.containsKey(activeUrl) || progress.values.any { entry ->
            val entrySource = runCatching { SourceId.valueOf(entry.source) }.getOrNull()
                ?: return@any false
            runCatching {
                Sources.byId(entrySource).titleUrl(entry.url) == activeUrl
            }.getOrDefault(false)
        }
    }
    val bindings by remember(settings.trackingEnabled, profile) {
        if (settings.trackingEnabled) app.tracking.bindingFlow(profile)
        else flowOf(emptyList<TrackingBinding>())
    }.collectAsState(initial = emptyList())
    val bindingSync by app.tracking.bindingSync.collectAsState()
    var trackingVersion by remember(profile, settings.trackingEnabled) { mutableStateOf(0) }
    // One live check per opened detail page. Season changes reuse its result.
    var trackingRefreshed by remember(activeUrl, profile, settings.trackingEnabled) {
        mutableStateOf(false)
    }
    var trackingTarget by remember(profile, settings.trackingEnabled) {
        mutableStateOf<TrackingBindTarget?>(null)
    }
    LaunchedEffect(activeUrl) { trackingTarget = null }
    LaunchedEffect(settings.trackingEnabled, trackingPlan.active, trackingServices) {
        if (!settings.trackingEnabled || !trackingPlan.active || trackingServices.isEmpty()) {
            trackingTarget = null
        }
    }
    val savedDownloads by downloads.entries.collectAsState()
    val downloadTasks by downloads.tasks.collectAsState()
    var downloadDialog by remember(url) { mutableStateOf<PendingDownload?>(null) }
    var dialogDirectDownload by remember(url) { mutableStateOf<Boolean?>(null) }
    var pendingPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingPermission
        pendingPermission = null
        if (granted) action?.invoke()
        else showNote("Speicherberechtigung fehlt.")
    }
    var pendingAfterNotification by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        val action = pendingAfterNotification
        pendingAfterNotification = null
        action?.invoke()
    }
    fun startDownload(action: () -> Unit) {
        fun begin() {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                pendingAfterNotification = action
                notificationLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } else {
                action()
            }
        }
        if (PublicStorage.hasPermission(context)) {
            begin()
        } else {
            pendingPermission = { begin() }
            permissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    // Opening the title counts as seen, so it leaves the "Neue Folgen" list.
    LaunchedEffect(url) { onSeen(url) }

    LaunchedEffect(url, attempt, offline) {
        if (!offline && attempt == 0 && kind == Kind.ANIME && activeSource.id == SourceId.SERIENSTREAM) {
            val redirect = SeriesAnimeFilter.resolveDoubtfulOnOpen(url)
            if (redirect != null) {
                activeUrl = redirect
                activeSource = Sources.byId(SourceId.ANIWORLD)
                onSeen(redirect)
            }
        }
        val loadUrl = activeUrl
        val cached = withContext(Dispatchers.IO) {
            if (offline) OfflineStartLogic.offlineDetails(cache, loadUrl)
            else cache.details(loadUrl)
        }
        if (cached != null) {
            val normalized = normalize(cached)
            if (normalized != cached) {
                withContext(Dispatchers.IO) { cache.putDetails(loadUrl, normalized) }
            }
            details = Load.Ok(normalized)
            if (logGate.takeDetails(loadUrl)) {
                Diagnose.log("Details", detailsLine(normalized, cached = true))
            }
            return@LaunchedEffect
        }
        if (offline) {
            details = Load.Fail(OfflineStartLogic.DETAIL_MISSING_NOTICE)
            return@LaunchedEffect
        }
        details = Load.Loading
        details = try {
            val fetched = normalize(activeSource.details(loadUrl))
            withContext(Dispatchers.IO) { cache.putDetails(loadUrl, fetched) }
            if (logGate.takeDetails(loadUrl)) {
                Diagnose.log("Details", detailsLine(fetched, cached = false))
            }
            Load.Ok(fetched)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Details",
                "Art=${kind.name}, Quelle=${activeSource.id.name}, " +
                    "Titel-Slug=${TitleDiagnose.slug(activeUrl)}",
                t
            )
            Load.Fail(Errors.message(t))
        }
    }

    val loaded = (details as? Load.Ok)?.value
    val loadedEpisodes = (episodes as? Load.Ok)?.value
    // Ratings load when the title opens, so the info is complete right away.
    LaunchedEffect(loaded?.url, activeSource.id, offline) {
        val d = loaded ?: return@LaunchedEffect
        if (!offline) app.ensureRatings(kind, d, activeSource.id)
    }
    // Similar titles from the same catalog, only while online and with a loaded title.
    LaunchedEffect(
        loaded?.url,
        loaded?.genres,
        offline,
        activeSource.id,
        settings.externalRecommendationsEnabled,
        settings.extraMovieSource
    ) {
        val d = loaded
        if (d == null || offline) {
            similar = emptyList()
            return@LaunchedEffect
        }
        suspend fun loadLocal(): List<Card> = try {
            SimilarTitles.load(activeSource, d)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Ähnliche",
                "Art=${kind.name}, Quelle=${activeSource.id.name}, " +
                    "Titel-Slug=${TitleDiagnose.slug(activeUrl)}",
                t
            )
            emptyList()
        }
        suspend fun loadExternal(): List<Card> = try {
            val storedIds = metaFor(d)?.ids
            app.externalSimilar.load(
                kind = kind,
                details = d,
                ids = storedIds,
                resolveIds = { resolveIdsFor(d) },
                tmdb = app.tmdbClient(),
                extraMovieSource = settings.extraMovieSource,
                trace = { Diagnose.log("Ähnliche", it) }
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Ähnliche",
                "Art=${kind.name}, Quelle=${activeSource.id.name}, " +
                    "Titel-Slug=${TitleDiagnose.slug(activeUrl)}",
                t
            )
            emptyList()
        }
        if (!settings.externalRecommendationsEnabled) {
            similar = loadLocal()
            return@LaunchedEffect
        }
        coroutineScope {
            var externalWon = false
            val localJob = launch {
                val local = loadLocal()
                if (!externalWon) similar = local
            }
            val externalJob = launch {
                val external = loadExternal()
                if (external.isNotEmpty()) {
                    externalWon = true
                    similar = external
                }
            }
            localJob.join()
            externalJob.join()
        }
    }
    LaunchedEffect(
        activeUrl,
        kind,
        loadedEpisodes,
        settings.trackingEnabled,
        trackingPlan.active,
        trackingVersion,
        profile
    ) {
        if (!settings.trackingEnabled || !trackingPlan.active) return@LaunchedEffect
        val d = loaded ?: return@LaunchedEffect
        val list = loadedEpisodes ?: return@LaunchedEffect
        val changed = app.tracking.applyRemoteToEpisodes(
            profile = profile,
            titleKey = activeUrl,
            kind = kind,
            title = d.title,
            source = activeSource.id,
            episodes = list,
            refreshRemote = !trackingRefreshed
        )
        trackingRefreshed = true
        if (changed > 0) trackingVersion++
    }
    // The newest unfinished episode or film of this title.
    val resume = loaded?.let { d -> WatchLogic.resumeEntry(d, progress) }

    LaunchedEffect(seasonIndex) {
        markNote = null
        restoreEpisode = null
    }
    // An error note goes away by itself so it does not cover the list forever.
    LaunchedEffect(markNote) {
        if (markNote != null) {
            delay(5000)
            markNote = null
            markGood = false
        }
    }
    LaunchedEffect(bindingSync, activeUrl, profile) {
        val state = bindingSync ?: return@LaunchedEffect
        val belongs = state.titleKey == activeUrl || TrackingKeys.isFilmOf(state.titleKey, activeUrl)
        if (state.profile != profile || !belongs) return@LaunchedEffect
        val note = TrackingDetailLogic.bindingSyncNote(state) ?: return@LaunchedEffect
        showNote(note.text, good = !note.failed)
        if (!state.running) app.tracking.clearBindingSync(state.id)
    }

    // Start on the season of the episode to continue. Without a resume, the
    // largest season with a finished episode wins, else season 1. Wait for the
    // stored progress, so the screen never opens on season 1 by mistake.
    LaunchedEffect(loaded?.url, progressLoaded) {
        val d = loaded ?: return@LaunchedEffect
        if (seasonIndex != null || !progressLoaded) return@LaunchedEffect
        seasonIndex = WatchLogic.startSeasonIndex(d, progress)
    }

    LaunchedEffect(loaded?.url, seasonIndex, episodeAttempt, offline) {
        val d = loaded ?: return@LaunchedEffect
        val index = seasonIndex ?: return@LaunchedEffect
        val season = d.seasons.getOrNull(index) ?: return@LaunchedEffect
        val cached = withContext(Dispatchers.IO) {
            if (offline) OfflineStartLogic.offlineEpisodes(cache, season.url)
            else cache.episodes(season.url)
        }
        if (cached != null) {
            episodes = Load.Ok(cached)
            if (logGate.takeEpisodes(season.url)) {
                Diagnose.log("Folgen", episodesLine(d, season, cached, cached = true))
            }
            return@LaunchedEffect
        }
        if (offline) {
            episodes = Load.Fail(OfflineStartLogic.EPISODES_MISSING_NOTICE)
            return@LaunchedEffect
        }
        episodes = Load.Loading
        episodes = try {
            val fetched = activeSource.episodes(season.url)
            withContext(Dispatchers.IO) { cache.putEpisodes(season.url, fetched) }
            if (logGate.takeEpisodes(season.url)) {
                Diagnose.log("Folgen", episodesLine(d, season, fetched, cached = false))
            }
            Load.Ok(fetched)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record(
                "Folgen",
                "Titel=${TitleDiagnose.quoted(d.title)}, Art=${kind.name}, " +
                    "Quelle=${activeSource.id.name}, Quell-IMDb=${d.imdbId ?: "keine"}, " +
                    "Staffel=${season.label}",
                t
            )
            Load.Fail(Errors.message(t))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.buttonHint("Zurück", "Schließt diese Ansicht und kehrt zur vorherigen zurück.")
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
            }
            Text(
                text = when (kind) {
                    Kind.MOVIE -> "Film"
                    Kind.SERIES -> "Serie"
                    Kind.ANIME -> "Anime"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        when (val s = details) {
            Load.Idle, Load.Loading -> LoadingBox()
            is Load.Fail -> if (offline) ErrorBox(s.message) else ErrorBox(s.message) { attempt++ }
            is Load.Ok -> {
                val d = s.value
                val ratingEntry by remember(d.url, d.rating, d.ageRating, ratingsState) {
                    derivedStateOf {
                        RatingsLogic.withSource(
                            ratingsState.value[d.url],
                            d.url,
                            d.rating,
                            d.ageRating
                        )
                    }
                }
                val ratingLine = listOf(
                    RatingsLogic.detailLine(
                        ratingEntry,
                        settings.externalMetadataEnabled,
                        kind
                    ),
                    AgeRatings.detailLine(ratingEntry, settings.externalMetadataEnabled)
                ).filter { it.isNotBlank() }.joinToString(" · ")
                val listState = rememberLazyListState()
                // A focus jump up from the episodes scrolls right to the top,
                // so the cover is fully visible again, not only the first button.
                val toTop: () -> Unit = {
                    if (listState.firstVisibleItemIndex > 0 ||
                        listState.firstVisibleItemScrollOffset > 0
                    ) {
                        scope.launch { listState.scrollToItem(0) }
                    }
                }
                // When marking leaves no episode row, the controls must be in
                // the list again before they can take the focus.
                LaunchedEffect(controlsFocus) {
                    if (controlsFocus > 0) {
                        val controlsIndex = if (!d.single && d.seasons.isNotEmpty()) 2 else 1
                        try {
                            listState.animateScrollToItem(controlsIndex)
                        } catch (t: CancellationException) {
                            throw t
                        } catch (_: Throwable) {
                            // A scroll that cannot run must not break the screen.
                        }
                    }
                }
                // On TV the chosen season takes the focus when the screen opens.
                // When the season row is below the visible part, scroll to it first.
                val chosenSeason = seasonIndex
                LaunchedEffect(d.url, isTv, chosenSeason) {
                    if (!isTv || chosenSeason == null || d.single || d.seasons.isEmpty() ||
                        seasonFocusDone
                    ) return@LaunchedEffect
                    withFrameNanos { }
                    val visible = listState.layoutInfo.visibleItemsInfo
                        .any { it.key == "seasons" }
                    if (!visible) {
                        try {
                            listState.scrollToItem(1)
                        } catch (t: CancellationException) {
                            throw t
                        } catch (_: Throwable) {
                            // Without the scroll the chip can still take the focus.
                        }
                        withFrameNanos { }
                    }
                    seasonFocusDone = true
                    seasonFocus++
                }
                val episodeList = loadedEpisodes.orEmpty()
                val isFilmList = kind != Kind.MOVIE && episodeList.isNotEmpty() &&
                    episodeList.all { it.season <= 0 && it.number > 0 }
                val trackingChips: (@Composable () -> Unit)? =
                    if (settings.trackingEnabled && trackingPlan.active &&
                        trackingServices.isNotEmpty() && !isFilmList
                    ) {
                        val list = episodeList
                        val watchedCount = list.count { progress[it.url]?.finished == true }
                        val total = loadedEpisodes?.count { it.number > 0 }?.takeIf { it > 0 }
                        val chips: (@Composable () -> Unit) = {
                            TrackingChipRow(
                                services = trackingServices,
                                watched = trackingServices.associateWith { watchedCount },
                                total = total,
                                titleKey = activeUrl,
                                bindings = bindings,
                                onBind = { service ->
                                    trackingTarget = TrackingBindTarget(
                                        service = service,
                                        titleKey = activeUrl,
                                        kind = kind,
                                        title = d.title,
                                        episodes = list
                                    )
                                },
                                showUnbound = inTrackingLibrary,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        chips
                    } else null
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    item(key = "header", contentType = "header") {
                        Header(
                            d = d,
                            ratingLine = ratingLine,
                            posterFallback = posterFallback,
                            library = library,
                            resume = resume,
                            onPlay = onPlay,
                            onFocus = toTop,
                            downloadEntry = savedDownloads[d.url],
                            downloadTask = downloadTasks.firstOrNull { it.request.key == d.url },
                            onDownload = {
                                startDownload {
                                    val movie = Episode(d.title, d.url, 1, 0, true)
                                    downloads.enqueue(
                                        listOf(DownloadLogic.request(d, movie, ""))
                                    )
                                }
                            },
                            onPlayOffline = onPlayOffline,
                            trailerUrl = if (offline) null else d.trailerUrl,
                            externalTrailer = !offline && settings.externalTrailersEnabled,
                            trailerBusy = trailerBusy,
                            onTrailer = {
                                val local = d.trailerUrl?.takeIf { it.isNotBlank() }
                                // A source video wins. A source page is read first:
                                // only when it yields no video does an external trailer
                                // replace the page link.
                                if (local != null && Trailers.isVideo(local)) {
                                    openTrailer(local)
                                } else if (!offline && !trailerBusy) {
                                    scope.launch {
                                        trailerBusy = true
                                        try {
                                            var failed = false
                                            fun recordFailure(t: Throwable) {
                                                failed = true
                                                Diagnose.record(
                                                    "Trailer",
                                                    "Art=${kind.name}, Quelle=${activeSource.id.name}, " +
                                                        "Titel-Slug=${TitleDiagnose.slug(activeUrl)}",
                                                    t
                                                )
                                            }
                                            val link = app.externalTrailer.pickTrailer(
                                                local = local,
                                                externalEnabled = settings.externalTrailersEnabled,
                                                offline = offline,
                                                extractLocal = { page ->
                                                    try {
                                                        Trailers.resolve(page, referer = activeUrl)
                                                    } catch (c: CancellationException) {
                                                        throw c
                                                    } catch (t: Throwable) {
                                                        recordFailure(t)
                                                        throw t
                                                    }
                                                },
                                                loadExternal = {
                                                    try {
                                                        val storedIds = metaFor(d)?.ids
                                                        app.externalTrailer.load(
                                                            kind = kind,
                                                            details = d,
                                                            ids = storedIds,
                                                            resolveIds = { resolveIdsFor(d) },
                                                            tmdb = app.tmdbClient()
                                                        )
                                                    } catch (c: CancellationException) {
                                                        throw c
                                                    } catch (t: Throwable) {
                                                        recordFailure(t)
                                                        null
                                                    }
                                                }
                                            )
                                            when {
                                                link != null -> openTrailer(link)
                                                failed -> showNote("Trailer konnte nicht geladen werden.")
                                                else -> showNote("Kein Trailer gefunden.")
                                            }
                                        } finally {
                                            trailerBusy = false
                                        }
                                    }
                                } else if (local != null) {
                                    openTrailer(local)
                                }
                            },
                            trackingChips = trackingChips
                        )
                    }
                    if (!d.single && d.seasons.isNotEmpty()) {
                        item(key = "seasons", contentType = "seasons") {
                            if (chosenSeason == null) {
                                Spacer(Modifier.height(48.dp))
                            } else {
                                ChipFlow(
                                    labels = d.seasons.map { it.label },
                                    selected = chosenSeason,
                                    onSelect = { index ->
                                        // A second press on the same season reloads the
                                        // list after an error.
                                        if (index == chosenSeason) episodeAttempt++
                                        else {
                                            seasonIndex = index
                                            episodeAttempt = 0
                                        }
                                    },
                                    hint = { _, label ->
                                        "Wechselt zu $label und lädt deren Folgen."
                                    },
                                    focusSelected = isTv,
                                    focusTrigger = seasonFocus
                                )
                            }
                        }
                    }
                    when (val e = episodes) {
                        Load.Idle, Load.Loading -> item(
                            key = "episodes-loading",
                            contentType = "episodes-loading"
                        ) { InlineSpinner() }
                        is Load.Fail -> item(
                            key = "episodes-error",
                            contentType = "episodes-error"
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = e.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!offline) {
                                    Row(modifier = Modifier.padding(top = 6.dp)) {
                                        FilledTonalButton(
                                            onClick = { episodeAttempt++ },
                                            modifier = Modifier
                                                .focusRing(RoundedCornerShape(24.dp))
                                                .buttonHint(
                                                    "Nochmal versuchen",
                                                    "Lädt die Folgenliste der Staffel noch einmal."
                                                )
                                        ) { Text("Nochmal versuchen") }
                                    }
                                }
                            }
                        }
                        is Load.Ok -> {
                            val list = e.value
                            val blocks = LibraryLogic.episodeBlocks(list)
                            val defaultBlock = LibraryLogic.blockIndexFor(list, progress)
                            val activeBlock = (pickedBlock ?: defaultBlock)
                                .coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
                            val block = blocks.getOrNull(activeBlock)
                            val inBlock = if (block != null && !d.single) {
                                list.subList(block.start, block.end)
                            } else list
                            val seasonAllWatched = LibraryLogic.allWatched(list, progress)
                            val shown = when {
                                d.single -> list
                                settings.hideWatched -> LibraryLogic.unwatched(inBlock, progress)
                                else -> inBlock
                            }
                            // When a watched row leaves the list, the next row in
                            // the block takes the focus. If none is left, the
                            // controls take it.
                            val focusAfterRemoval: (Episode, List<Episode>) -> Unit = { target, removed ->
                                if (!d.single && settings.hideWatched) {
                                    val index = shown.indexOfFirst { it.url == target.url }
                                    val next = shown.drop(index + 1)
                                        .firstOrNull { candidate ->
                                            removed.none { it.url == candidate.url }
                                        }
                                    if (next != null) {
                                        restoreEpisode = next.url
                                    } else {
                                        controlsFocus += 1
                                    }
                                }
                            }
                            val markWatched: (Episode) -> Unit = { episode ->
                                if (!markBusy) {
                                    markNote = null
                                    val entry = progress[episode.url]
                                    if (entry?.finished == true) {
                                        library.removeProgress(episode.url)
                                    } else {
                                        focusAfterRemoval(episode, listOf(episode))
                                        scope.launch {
                                            library.saveProgress(
                                                WatchLogic.watchedEntries(
                                                    d, listOf(episode), library.progress.value,
                                                    System.currentTimeMillis()
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            val markUpTo: (Episode) -> Unit = { target ->
                                if (!markBusy) {
                                    markBusy = true
                                    markNote = null
                                    scope.launch {
                                        try {
                                            val earlier = WatchLogic.earlierEpisodes(
                                                d.seasons, seasonIndex ?: 0, cache
                                            ) { seasonUrl -> activeSource.episodes(seasonUrl) }
                                            if (earlier == null) {
                                                showNote(
                                                    "Frühere Staffeln konnten nicht " +
                                                        "geladen werden. Bitte nochmal versuchen."
                                                )
                                            } else {
                                                val upToCurrent =
                                                    LibraryLogic.episodesUpTo(list, target)
                                                val all = earlier + upToCurrent
                                                val current = library.progress.value
                                                if (LibraryLogic.allWatched(all, current)) {
                                                    library.removeProgress(all.map { it.url })
                                                } else {
                                                    focusAfterRemoval(target, upToCurrent)
                                                    library.saveProgress(
                                                        WatchLogic.watchedEntries(
                                                            d, all, current,
                                                            System.currentTimeMillis()
                                                        )
                                                    )
                                                }
                                            }
                                        } finally {
                                            markBusy = false
                                        }
                                    }
                                }
                            }
                            val toggleSeason: () -> Unit = {
                                if (!markBusy) {
                                    markNote = null
                                    if (seasonAllWatched) {
                                        library.removeProgress(list.map { it.url })
                                    } else {
                                        scope.launch {
                                            library.saveProgress(
                                                WatchLogic.watchedEntries(
                                                    d, list, library.progress.value,
                                                    System.currentTimeMillis()
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            if (!d.single && list.isNotEmpty()) {
                                val watched = LibraryLogic.watchedCount(list, progress)
                                val next = LibraryLogic.nextUnwatched(list, progress)
                                item(key = "episode-controls", contentType = "episode-controls") {
                                    EpisodeControls(
                                        watched = watched,
                                        total = list.size,
                                        next = next,
                                        hideWatched = settings.hideWatched,
                                        allWatched = seasonAllWatched,
                                        focusTrigger = controlsFocus,
                                        onToggleHide = {
                                            scope.launch {
                                                settingsStore.setHideWatched(!settings.hideWatched)
                                            }
                                        },
                                        onToggleSeason = toggleSeason,
                                        onPlay = { onPlay(d, it) }
                                    )
                                }
                                if (blocks.size > 1) {
                                    item(key = "episode-blocks", contentType = "episode-blocks") {
                                        ChipRow(
                                            labels = blocks.map { it.label },
                                            selected = activeBlock,
                                            onSelect = {
                                                pickedBlock = it
                                                restoreEpisode = null
                                            },
                                            hint = { _, label ->
                                                "Blendet die übrigen Folgen aus und zeigt nur den Abschnitt „$label“."
                                            },
                                            markSelected = true
                                        )
                                    }
                                }
                            }
                            if (!d.single && list.isNotEmpty() && shown.isEmpty()) {
                                item(key = "all-watched", contentType = "all-watched") {
                                    Text(
                                        text = if (seasonAllWatched) "Alle Folgen gesehen."
                                        else "In diesem Bereich sind alle Folgen gesehen.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                            items(shown, key = { it.url }, contentType = { "episode" }) { episode ->
                                val entry = progress[episode.url]
                                val embeddedFilm = kind != Kind.MOVIE &&
                                    episode.season <= 0 && episode.number > 0
                                val filmKind = TrackingKeys.filmKind(kind)
                                val filmTitleKey = TrackingKeys.filmKey(activeUrl, episode.number)
                                val filmServices = if (isFilmList) {
                                    TrackingDetailLogic.services(trackingPlan, filmKind)
                                } else emptySet()
                                val showFilmTracking = isFilmList && embeddedFilm &&
                                    settings.trackingEnabled && trackingPlan.active &&
                                    filmServices.isNotEmpty()
                                val filmBound = showFilmTracking && filmServices.any { service ->
                                    TrackingDetailLogic.bound(service, filmTitleKey, bindings)
                                }
                                EpisodeRow(
                                    episode = episode,
                                    progress = entry?.takeIf { !it.finished }
                                        ?.percent?.takeIf { it > 0f },
                                    watched = entry?.finished == true,
                                    showUpTo = !d.single,
                                    restoreFocus = restoreEpisode == episode.url,
                                    onRestored = { restoreEpisode = null },
                                    downloaded = savedDownloads.containsKey(episode.url),
                                    downloadTask = downloadTasks.firstOrNull {
                                        it.request.key == episode.url
                                    },
                                    showTracking = showFilmTracking,
                                    trackingBound = filmBound,
                                    onTracking = {
                                        val service = filmServices.firstOrNull { candidate ->
                                            !TrackingDetailLogic.bound(candidate, filmTitleKey, bindings)
                                        } ?: filmServices.firstOrNull()
                                        if (service != null) {
                                            trackingTarget = TrackingBindTarget(
                                                service = service,
                                                titleKey = filmTitleKey,
                                                kind = filmKind,
                                                title = episode.title.ifBlank { d.title },
                                                episodes = listOf(episode)
                                            )
                                        }
                                    },
                                    onClick = { onPlay(d, episode) },
                                    onToggleWatched = { markWatched(episode) },
                                    onWatchUpTo = { markUpTo(episode) },
                                    onDownload = {
                                        if (d.single) {
                                            val movie = Episode(d.title, d.url, 1, 0, true)
                                            startDownload {
                                                downloads.enqueue(
                                                    listOf(DownloadLogic.request(d, movie, ""))
                                                )
                                            }
                                        } else {
                                            dialogDirectDownload = null
                                            downloadDialog = PendingDownload(
                                                details = d,
                                                episode = episode,
                                                seasonLabel = d.seasons.getOrNull(seasonIndex ?: 0)
                                                    ?.label.orEmpty(),
                                                seasonEpisodes = list
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                    if (similar.isNotEmpty()) {
                        item(key = "similar", contentType = "similar") {
                            SimilarTitlesRow(cards = similar, onOpen = onOpenTitle)
                        }
                    }
                    item(key = "bottom-space", contentType = "bottom-space") {
                        Spacer(Modifier.height(24.dp))
                    }
                    }
                    // Busy and error notes stay visible at any scroll position.
                    if (markBusy || trailerBusy || markNote != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(16.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = when {
                                    markBusy -> "Wird markiert …"
                                    trailerBusy -> "Trailer wird gesucht …"
                                    else -> markNote.orEmpty()
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = when {
                                    markBusy || trailerBusy -> MaterialTheme.colorScheme.onSurfaceVariant
                                    markGood -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    trailerPlayer?.let { link ->
        TvTrailerPlayer(
            link = link,
            onClose = { trailerPlayer = null },
            onFallback = {
                trailerPlayer = null
                val opened = openExternalTrailer(link)
                showNote(
                    if (opened) "Trailer wird in YouTube oder im Browser geöffnet."
                    else "Keine App für Trailer gefunden."
                )
            }
        )
    }

    downloadDialog?.let { pending ->
        val seasonLabel = pending.seasonLabel.ifBlank {
            DownloadLogic.seasonFolder(pending.episode.season, pending.seasonLabel)
        }
        DownloadChoiceDialog(
            title = pending.details.title,
            episodeLabel = DownloadLogic.episodeLine(
                pending.episode.season,
                pending.episode.number,
                pending.episode.title
            ),
            singleCount = 1,
            restCount = DownloadLogic.selectEpisodes(
                DownloadChoice.REST_OF_SEASON,
                pending.seasonEpisodes,
                pending.episode
            ).size,
            seasonCount = pending.seasonEpisodes.size,
            seasonLabel = seasonLabel,
            directDownload = dialogDirectDownload ?: settings.directDownload,
            onDirectDownloadChange = { enabled ->
                dialogDirectDownload = enabled
                scope.launch { settingsStore.setDirectDownload(enabled) }
            },
            onPick = { choice ->
                val targets = DownloadLogic.selectEpisodes(
                    choice,
                    pending.seasonEpisodes,
                    pending.episode
                )
                val direct = dialogDirectDownload ?: settings.directDownload
                downloadDialog = null
                startDownload {
                    downloads.enqueueDirect(
                        DownloadLogic.requests(
                            pending.details,
                            targets,
                            pending.seasonLabel,
                            savedDownloads.keys
                        ),
                        direct
                    )
                }
            },
            onDismiss = { downloadDialog = null }
        )
    }

    val selectedTracking = trackingTarget
    val selectedServices = selectedTracking?.let {
        TrackingDetailLogic.services(trackingPlan, it.kind)
    }.orEmpty()
    if (settings.trackingEnabled && trackingPlan.active &&
        selectedTracking != null && selectedTracking.service in selectedServices
    ) {
        TrackingBindDialog(
            profile = profile,
            kind = selectedTracking.kind,
            titleKey = selectedTracking.titleKey,
            title = selectedTracking.title,
            source = activeSource.id,
            services = selectedServices,
            initialService = selectedTracking.service,
            episodes = selectedTracking.episodes,
            trackingEnabled = settings.trackingEnabled,
            film = TrackingKeys.isFilmKey(selectedTracking.titleKey),
            onDismiss = { trackingTarget = null },
            onBound = { boundEpisodes ->
                scope.launch {
                    if (!settings.trackingEnabled) return@launch
                    try {
                        val changed = app.tracking.applyRemoteToEpisodes(
                            profile = profile,
                            titleKey = selectedTracking.titleKey,
                            kind = selectedTracking.kind,
                            title = selectedTracking.title,
                            source = activeSource.id,
                            episodes = boundEpisodes
                        )
                        if (changed > 0) trackingVersion++
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        showNote("Abgleich fehlgeschlagen.")
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(
    d: Details,
    ratingLine: String = "",
    posterFallback: String?,
    library: LibraryStore,
    resume: ProgressEntry?,
    onPlay: (Details, Episode) -> Unit,
    onFocus: () -> Unit = {},
    downloadEntry: DownloadEntry? = null,
    downloadTask: DownloadTask? = null,
    onDownload: () -> Unit = {},
    onPlayOffline: (DownloadEntry) -> Unit = {},
    trailerUrl: String? = null,
    onTrailer: () -> Unit = {},
    externalTrailer: Boolean = false,
    trailerBusy: Boolean = false,
    trackingChips: (@Composable () -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    // The watchlist is a flow, so the button changes colour right away.
    val watchlist by library.watchlist.collectAsState()
    val saved = watchlist.containsKey(d.url)
    val listName = LocalAppSettings.current.savedList
    val detailPoster = d.poster?.takeIf { it.isNotBlank() }
    val fallback = posterFallback?.takeIf { it.isNotBlank() }
    var broken by remember(detailPoster) { mutableStateOf(false) }
    val description = d.description?.trim()?.takeIf { it.isNotBlank() }
    var descriptionExpanded by remember(d.url, description) { mutableStateOf(false) }
    var descriptionOverflow by remember(d.url, description) { mutableStateOf(false) }
    // A cover that does not load falls back to the picture from the search list.
    val poster = if (broken) fallback else detailPoster ?: fallback
    // The favorite keeps the shown cover, including the fallback.
    val savedPoster = poster

    Column(
        Modifier
            .onFocusChanged { if (it.hasFocus) onFocus() }
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row {
            Box(
                modifier = Modifier
                    .width(110.dp)
                    .height(165.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (poster != null) {
                    AsyncImage(
                        model = poster,
                        contentDescription = d.title,
                        contentScale = ContentScale.Crop,
                        onError = { broken = true },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(Modifier.padding(start = 14.dp)) {
                Text(
                    text = d.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                val meta = listOfNotNull(
                    d.year,
                    d.rating?.takeIf {
                        ratingLine.isBlank() ||
                            (RatingsLogic.parseSource(it) == null &&
                                AgeRatings.fromSource(it) == null)
                    },
                    d.extra
                )
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (ratingLine.isNotBlank()) {
                    Text(
                        text = ratingLine,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                if (d.genres.isNotEmpty()) {
                    Text(
                        text = d.genres.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                trackingChips?.invoke()
                if (resume != null) {
                    Row(modifier = Modifier.padding(top = 10.dp)) {
                        FilledTonalButton(
                            modifier = Modifier
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint(
                                    resumeLabel(d, resume),
                                    "Öffnet den Player und setzt die Wiedergabe an der letzten Stelle fort."
                                ),
                            onClick = {
                                onPlay(
                                    d,
                                    Episode(
                                        title = resume.title,
                                        url = resume.url,
                                        number = resume.number,
                                        season = resume.season,
                                        isMovie = d.single
                                    )
                                )
                            }
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(resumeLabel(d, resume), maxLines = 1, softWrap = false)
                        }
                    }
                }
                // A narrow phone cannot fit both buttons side by side. The row
                // wraps, so no button text is cut off.
                FlowRow(
                    modifier = Modifier.padding(top = if (resume != null) 8.dp else 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (d.single) {
                        FilledTonalButton(
                            modifier = Modifier
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint("Ansehen", "Öffnet den Player und startet den Film."),
                            onClick = { onPlay(d, Episode(d.title, d.url, 1, 0, true)) }
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Ansehen", maxLines = 1, softWrap = false)
                        }
                    }
                    // A plain icon button is hard to hit with a remote, so this is a
                    // full button with a label next to the play button.
                    val toggle: () -> Unit = {
                        scope.launch {
                            library.toggleWatch(d.url) {
                                WatchEntry(
                                    url = d.url,
                                    title = d.title,
                                    poster = savedPoster,
                                    source = d.source.name,
                                    kind = d.kind.name,
                                    addedAt = System.currentTimeMillis()
                                )
                            }
                        }
                    }
                    val shape = RoundedCornerShape(24.dp)
                    // One button, only its colours and its label change. Two
                    // different buttons would drop the focus of the remote
                    // every time the user presses it.
                    FilledTonalButton(
                        onClick = toggle,
                        colors = if (saved) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        } else ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier
                            .focusRing(shape)
                            .buttonHint(
                                if (saved) listName.savedButton else listName.button,
                                if (saved) "Entfernt den Titel aus deiner ${listName.label}. " +
                                    "Der Fortschritt bleibt erhalten."
                                else "Merkt den Titel in deiner ${listName.label}. " +
                                    "Er erscheint dann in „Meine Liste“."
                            )
                    ) {
                        Icon(
                            if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (saved) listName.savedButton else listName.button,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (!trailerUrl.isNullOrBlank() || externalTrailer) {
                        FilledTonalButton(
                            onClick = { if (!trailerBusy) onTrailer() },
                            modifier = Modifier
                                .focusRing(shape)
                                .buttonHint(
                                    "Trailer",
                                    if (!trailerUrl.isNullOrBlank() &&
                                        Trailers.isVideo(trailerUrl)
                                    ) {
                                        "Öffnet den Trailer in einer anderen App."
                                    } else {
                                        "Sucht den Trailer und öffnet ihn in einer anderen App."
                                    }
                                )
                        ) {
                            Icon(Icons.Default.Movie, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Trailer", maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (d.single) {
                    val shape = RoundedCornerShape(24.dp)
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Row {
                            val active = downloadTask?.state is DownloadState.Running ||
                                downloadTask?.state is DownloadState.Queued ||
                                downloadTask?.state is DownloadState.Paused
                            // One button only, so the remote keeps the focus while the
                            // state changes from "Herunterladen" to progress to "Offline abspielen".
                            FilledTonalButton(
                                onClick = {
                                    when {
                                        downloadEntry != null -> onPlayOffline(downloadEntry)
                                        active -> Unit
                                        else -> onDownload()
                                    }
                                },
                                modifier = Modifier
                                    .focusRing(shape)
                                    .buttonHint(
                                        if (downloadEntry != null) "Offline abspielen"
                                        else "Herunterladen",
                                        if (downloadEntry != null) "Spielt die gespeicherte Datei ohne Internet ab."
                                        else "Lädt den Film auf dieses Gerät. Fertige Dateien lassen sich offline abspielen."
                                    )
                            ) {
                                Icon(
                                    if (downloadEntry != null) Icons.Default.PlayArrow
                                    else Icons.Default.Download,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        downloadEntry != null -> "Offline abspielen"
                                        downloadTask != null ->
                                            DownloadLogic.progressText(downloadTask.state)
                                        else -> "Herunterladen"
                                    },
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        val downloadState = downloadTask?.state
                        val downloadPercent = when (downloadState) {
                            is DownloadState.Running -> downloadState.percent
                            is DownloadState.Paused -> downloadState.percent
                            else -> null
                        }
                        val showDownloadBar = downloadState is DownloadState.Running ||
                            downloadState is DownloadState.Paused
                        if (showDownloadBar &&
                            (downloadPercent != null || downloadState is DownloadState.Running)
                        ) {
                            if (downloadPercent != null) {
                                LinearProgressIndicator(
                                    progress = { downloadPercent / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .height(4.dp),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .height(4.dp),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        val downloadSize = downloadState?.let {
                            DownloadLogic.sizeText(it)
                        }
                        if (downloadSize != null) {
                            Text(
                                text = downloadSize,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }
        }
        if (description != null) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 6,
                overflow = if (descriptionExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                onTextLayout = { result ->
                    if (!descriptionExpanded) descriptionOverflow = result.hasVisualOverflow
                },
                modifier = Modifier.padding(top = 12.dp)
            )
            if (descriptionOverflow || descriptionExpanded) {
                val descriptionToggle = if (descriptionExpanded) "Weniger anzeigen" else "Mehr anzeigen"
                Text(
                    text = descriptionToggle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .focusRing(RoundedCornerShape(8.dp))
                        .clickable { descriptionExpanded = !descriptionExpanded }
                        .buttonHint(
                            descriptionToggle,
                            if (descriptionExpanded) "Klappt die Beschreibung wieder zusammen."
                            else "Zeigt die vollständige Beschreibung."
                        )
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                )
            }
        }
        val cast = TitleInfoLogic.cast(d)
        if (cast.isNotBlank()) {
            Text(
                text = "Besetzung",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 12.dp)
            )
            Text(
                text = cast,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        val directors = TitleInfoLogic.directors(d)
        if (directors.isNotBlank()) {
            Text(
                text = "Regie",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 12.dp)
            )
            Text(
                text = directors,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun SimilarTitlesRow(cards: List<Card>, onOpen: (Card) -> Unit) {
    val isTv = LocalIsTv.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Text(
            text = "Ähnliche Titel",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = if (isTv) 8.dp else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(cards, key = { it.url }, contentType = { "similar" }) { card ->
                PosterCard(
                    card = card,
                    onClick = { onOpen(card) },
                    modifier = Modifier.width(if (isTv) 132.dp else 108.dp)
                )
            }
        }
    }
}

@Composable
private fun EpisodeControls(
    watched: Int,
    total: Int,
    next: Episode?,
    hideWatched: Boolean,
    allWatched: Boolean,
    focusTrigger: Int = 0,
    onToggleHide: () -> Unit,
    onToggleSeason: () -> Unit,
    onPlay: (Episode) -> Unit
) {
    val buttonFocus = remember { FocusRequester() }
    LaunchedEffect(focusTrigger) {
        if (focusTrigger > 0) {
            withFrameNanos { }
            runCatching { buttonFocus.requestFocus() }
        }
    }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$watched von $total gesehen",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = hideWatched,
                onClick = onToggleHide,
                label = { Text("Gesehene ausblenden") },
                modifier = Modifier
                    .focusRing(CircleShape)
                                            .buttonHint(
                            "Gesehene ausblenden",
                            if (hideWatched) "Zeigt gesehene Folgen wieder in der Liste an."
                            else "Blendet gesehene Folgen aus der Liste aus. Der Fortschritt bleibt."
                        )
            )
        }
        if (next != null) {
            val label = if (next.number > 0) "Nächste Folge (E${next.number})"
            else "Nächste Folge"
            Row(modifier = Modifier.padding(top = 6.dp)) {
                FilledTonalButton(
                    onClick = { onPlay(next) },
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint(label, "Öffnet den Player und startet die nächste ungesehene Folge.")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(label, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(modifier = Modifier.padding(top = 6.dp)) {
            val seasonLabel = if (allWatched) "Staffel als ungesehen"
            else "Staffel als gesehen"
            FilledTonalButton(
                onClick = onToggleSeason,
                modifier = Modifier
                    .focusRequester(buttonFocus)
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        seasonLabel,
                        if (allWatched) "Setzt alle Folgen dieser Staffel wieder auf ungesehen."
                        else "Setzt alle Folgen dieser Staffel auf gesehen."
                    )
            ) {
                Icon(
                    if (allWatched) Icons.Filled.CheckCircle else Icons.Filled.DoneAll,
                    contentDescription = null
                )
                Spacer(Modifier.width(6.dp))
                Text(seasonLabel)
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: Episode,
    progress: Float?,
    watched: Boolean = false,
    showUpTo: Boolean = true,
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    downloaded: Boolean = false,
    downloadTask: DownloadTask? = null,
    showTracking: Boolean = false,
    trackingBound: Boolean = false,
    onClick: () -> Unit,
    onToggleWatched: () -> Unit,
    onWatchUpTo: () -> Unit,
    onTracking: () -> Unit = {},
    onDownload: () -> Unit = {}
) {
    val rowFocus = remember { FocusRequester() }
    val watchFocus = remember { FocusRequester() }
    val upToFocus = remember { FocusRequester() }
    val downloadFocus = remember { FocusRequester() }
    val trackingFocus = remember { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            runCatching { rowFocus.requestFocus() }
            onRestored()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .focusRing(RoundedCornerShape(8.dp))
                    .focusRequester(rowFocus)
                    .focusProperties { right = watchFocus }
                    .clickable(onClick = onClick)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (episode.isMovie || (episode.season <= 0 && episode.number > 0)) "Film"
                    else "E${episode.number}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(46.dp)
                )
                Text(
                    text = episode.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            // Two separate targets for the remote: watched on/off and all
            // episodes up to this one.
            IconButton(
                onClick = onToggleWatched,
                modifier = Modifier
                    .focusRing(CircleShape)
                    .focusRequester(watchFocus)
                    .focusProperties {
                        left = rowFocus
                        right = if (showUpTo) upToFocus else downloadFocus
                    }
                    .buttonHint(
                        if (watched) "Als ungesehen markieren" else "Als gesehen markieren",
                        if (watched) "Nimmt die Folge aus dem Gesehen-Stand zurück."
                        else "Setzt die Folge auf gesehen. Sie zählt dann zum Fortschritt."
                    )
            ) {
                Icon(
                    if (watched) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                    contentDescription = if (watched) "Als ungesehen markieren"
                    else "Als gesehen markieren",
                    tint = if (watched) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
            }
            if (showUpTo) {
                IconButton(
                    onClick = onWatchUpTo,
                    modifier = Modifier
                        .focusRing(CircleShape)
                        .focusRequester(upToFocus)
                        .focusProperties {
                            left = watchFocus
                            right = downloadFocus
                        }
                        .buttonHint(
                            "Bis hierher gesehen",
                            "Setzt diese und alle früheren Folgen auf gesehen."
                        )
                ) {
                    Icon(
                        Icons.Filled.DoneAll,
                        contentDescription = "Bis hierher gesehen",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            val paused = downloadTask?.state is DownloadState.Paused
            val running = downloadTask?.state is DownloadState.Running ||
                downloadTask?.state is DownloadState.Queued || paused
            val failed = downloadTask?.state is DownloadState.Failed
            IconButton(
                onClick = onDownload,
                modifier = Modifier
                    .focusRing(CircleShape)
                    .focusRequester(downloadFocus)
                    .focusProperties {
                        left = if (showUpTo) upToFocus else watchFocus
                        if (showTracking) right = trackingFocus
                    }
                    .buttonHint(
                        when {
                            downloaded -> "Offline gespeichert"
                            paused -> "Download pausiert"
                            running -> "Download läuft"
                            failed -> "Download fehlgeschlagen"
                            else -> "Folge herunterladen"
                        },
                        when {
                            downloaded -> "Spielt die gespeicherte Folge offline ab."
                            paused -> "Setzt den pausierten Download fort."
                            running -> "Der Download läuft gerade."
                            failed -> "Startet den Download der Folge noch einmal."
                            else -> "Speichert die Folge auf diesem Gerät. Danach läuft sie auch ohne Internet."
                        }
                    )
            ) {
                Icon(
                    if (downloaded) Icons.Filled.DownloadDone else Icons.Filled.Download,
                    contentDescription = when {
                        downloaded -> "Offline gespeichert"
                        paused -> "Download pausiert"
                        running -> "Download läuft"
                        failed -> "Download fehlgeschlagen"
                        else -> "Folge herunterladen"
                    },
                    tint = when {
                        downloaded || running -> MaterialTheme.colorScheme.primary
                        failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(28.dp)
                )
            }
            if (showTracking) {
                IconButton(
                    onClick = onTracking,
                    modifier = Modifier
                        .focusRing(CircleShape)
                        .focusRequester(trackingFocus)
                        .focusProperties { left = downloadFocus }
                        .buttonHint(
                            if (trackingBound) "Tracking geändert" else "Tracking zuordnen",
                            "Öffnet die Zuordnung dieses Films zu den Tracking-Diensten."
                        )
                ) {
                    Icon(
                        Icons.Filled.Link,
                        contentDescription = if (trackingBound) "Tracking geändert"
                        else "Tracking zuordnen",
                        tint = if (trackingBound) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
        val downloadState = downloadTask?.state
        if (downloadState != null) {
            val downloadFailed = downloadState is DownloadState.Failed
            Text(
                text = DownloadLogic.progressText(downloadState),
                style = MaterialTheme.typography.labelSmall,
                color = if (downloadFailed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp)
            )
            val sizeLine = DownloadLogic.sizeText(downloadState)
            if (sizeLine != null) {
                Text(
                    text = sizeLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 1.dp)
                )
            }
            val percent = when (downloadState) {
                is DownloadState.Running -> downloadState.percent
                is DownloadState.Paused -> downloadState.percent
                else -> null
            }
            val showBar = downloadState is DownloadState.Running ||
                downloadState is DownloadState.Paused
            if (showBar && (percent != null || downloadState is DownloadState.Running)) {
                if (percent != null) {
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 4.dp)
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 4.dp)
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 6.dp)
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * The season of the last watched episode, else season 1. "Filme" never wins:
 * the user picks the films by hand.
 */
private fun resumeLabel(d: Details, entry: ProgressEntry): String {
    if (d.single) return "Weiterspielen"
    val parts = listOfNotNull(
        entry.season.takeIf { it > 0 }?.let { "S$it" },
        entry.number.takeIf { it > 0 }?.let { "E$it" }
    )
    return if (parts.isEmpty()) "Weiterspielen" else "Weiterspielen (${parts.joinToString(" · ")})"
}


