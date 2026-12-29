package de.nova.player.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button as AndroidButton
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import de.nova.player.player.BackgroundPlayback
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import de.nova.player.NovaApp
import de.nova.player.R
import de.nova.player.core.Episode
import de.nova.player.core.Errors
import de.nova.player.core.Hoster
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.core.Stream
import de.nova.player.data.Diagnose
import de.nova.player.data.DownloadLogic
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.data.SubtitleOptions
import de.nova.player.data.TitleDiagnose
import de.nova.player.data.WriteSource
import de.nova.player.metadata.TitleMetadata
import de.nova.player.player.DynamicRangeCompressor
import de.nova.player.player.ExternalPlayer
import de.nova.player.player.ExternalProbe
import de.nova.player.player.PictureInPicture
import de.nova.player.player.PlaybackChoice
import de.nova.player.player.FastHosterAction
import de.nova.player.player.FastHosterDecision
import de.nova.player.player.PlaybackFastStart
import de.nova.player.player.PlaybackRecovery
import de.nova.player.player.PlaybackStartGate
import de.nova.player.player.PlaybackStartTiming
import de.nova.player.player.PlayerResize
import de.nova.player.player.RecoveryAttempt
import de.nova.player.player.playbackBufferEndLine
import de.nova.player.player.playbackBufferStartLine
import de.nova.player.player.playbackErrorLine
import de.nova.player.player.playbackDataSourceFactory
import de.nova.player.player.playbackErrorReason
import de.nova.player.player.recoveryAttemptLine
import de.nova.player.player.recoveryExhaustedLine
import de.nova.player.player.recoveryFailedLine
import de.nova.player.player.recoverySuccessLine
import de.nova.player.player.playbackHeldLine
import de.nova.player.player.playbackPauseLine
import de.nova.player.player.playbackResumeLine
import de.nova.player.player.SkipAction
import de.nova.player.player.SkipController
import de.nova.player.player.SkipSeek
import de.nova.player.player.SkipSettings
import de.nova.player.player.SkipUiState
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.skip.SkipDiagnose
import de.nova.player.skip.SkipQuery
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipType
import de.nova.player.source.ContentSource
import de.nova.player.source.Sources
import de.nova.player.tracking.PlaybackContext
import de.nova.player.tracking.PlaybackStart
import de.nova.player.tracking.TrackingKeys
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingPlaybackReporter
import de.nova.player.tracking.TrackingSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** The episode that plays now. Autoplay changes it without a new screen. */
private data class NowPlaying(
    val url: String,
    val title: String,
    val season: Int,
    val number: Int,
    val offlineUri: String? = null
)

/** How long the phone skip button stays after a skip segment starts. */
private const val PHONE_SKIP_VISIBLE_MS = 6_000L
private const val LOCK_UNLOCK_VISIBLE_MS = 4_000L

private sealed interface PlayState {
    data object Loading : PlayState
    data class Ready(
        val stream: Stream,
        val hoster: String,
        val hosterKey: String = hoster
    ) : PlayState
    data class Fail(
        val message: String,
        val title: String = "Kein Stream gefunden"
    ) : PlayState
}

/** Values that change while the film runs, kept apart from the screen state. */
private class PlaybackProgress {
    var positionMs by mutableStateOf(0L)
    var durationMs by mutableStateOf(0L)
    var skipUi by mutableStateOf(SkipUiState(false, null, "", null, false, false))
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    pageUrl: String,
    kindName: String,
    sourceName: String,
    title: String,
    showTitle: String,
    poster: String?,
    season: Int,
    number: Int,
    offlineUri: String? = null,
    library: LibraryStore,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    // Null until the stored settings are there. The player waits for them, so
    // the night mode and subtitle values never start with defaults.
    val prefsState by app.settings.flow.collectAsState(initial = null)
    val prefs = prefsState ?: Settings()
    val progressLoaded by library.progressLoaded.collectAsState()
    val skipServicesEnabled = prefs.skipServicesEnabled
    val metadataServicesEnabled = prefs.metadataServicesEnabled
    val kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.ANIME)
    val source = runCatching { SourceId.valueOf(sourceName) }.getOrNull()
        ?.let { Sources.byId(it) } ?: Sources.of(kind)
    val scope = rememberCoroutineScope()
    var now by remember(pageUrl) {
        mutableStateOf(NowPlaying(pageUrl, title, season, number, offlineUri))
    }
    val trackingPlan = if (prefs.trackingEnabled) TrackingSelection.plan(prefs.trackingConfig()) else TrackingPlan()
    var remotePercent by remember(now.url) { mutableStateOf<Int?>(null) }
    var resumeConsumed by remember(now.url) { mutableStateOf(false) }
    var lifecyclePauseReported by remember(now.url) { mutableStateOf(false) }
    val reporter = remember(prefs.profile, now.url) {
        TrackingPlaybackReporter(prefs.profile, app.trackingRecorder)
    }
    fun playbackContextFor(play: NowPlaying): PlaybackContext {
        val baseKey = runCatching { Sources.byId(source.id).titleUrl(play.url) }
            .getOrDefault(play.url)
        val embeddedFilm = kind != Kind.MOVIE && play.season <= 0 && play.number > 0
        return PlaybackContext(
            titleKey = TrackingKeys.titleKey(baseKey, kind, play.season, play.number),
            kind = if (embeddedFilm) TrackingKeys.filmKind(kind) else kind,
            title = if (embeddedFilm) {
                play.title.ifBlank { showTitle }
            } else {
                showTitle.ifBlank { play.title }
            },
            source = source.id,
            season = play.season,
            number = play.number,
            episodeKey = play.url
        )
    }
    LaunchedEffect(now.url, trackingPlan.active, prefs.profile) {
        remotePercent = if (trackingPlan.active) {
            app.tracking.resumePercent(prefs.profile, now.url)
        } else null
    }
    fun titleContext(play: NowPlaying = now): String =
        TitleDiagnose.titlePart(
            showTitle.ifBlank { play.title },
            null,
            kind,
            source.id,
            if (kind == Kind.MOVIE) null else play.season,
            play.number
        ) + "; Anime-Herkunft: ${TitleDiagnose.animeOrigin(kind, source.id)}"
    var advancing by remember { mutableStateOf(false) }
    var state by remember(pageUrl) { mutableStateOf<PlayState>(PlayState.Loading) }
    var attempt by remember(pageUrl) { mutableStateOf(0) }
    // Automatic resume after a playback error: one same-stream reload, then
    // each remaining provider once, always from the last position.
    val recovery = remember(now.url) { PlaybackRecovery() }
    var recoveryPending by remember(now.url) { mutableStateOf<RecoveryAttempt?>(null) }
    var recoveryStartMs by remember(now.url) { mutableStateOf<Long?>(null) }
    var playbackReloadToken by remember(now.url) { mutableStateOf(0) }
    var recovering by remember(now.url) { mutableStateOf(false) }
    // The small back button and the title show at the start and after a key
    // press, and they stay while the film is paused.
    var chrome by remember { mutableStateOf(true) }
    var paused by remember { mutableStateOf(false) }
    // Lock hides the controls and lets no tap open them on a phone.
    var controlsLocked by remember(now.url) { mutableStateOf(false) }
    // The unlock button hides after a short time and returns on a tap.
    var lockHintTick by remember(now.url) { mutableIntStateOf(0) }
    var lockUnlockVisible by remember(now.url) { mutableStateOf(false) }
    // Set while another player is being opened, so Nova does not enter PiP.
    var externalHandoff by remember { mutableStateOf(false) }
    var externalChecking by remember { mutableStateOf(false) }
    // The next episode offer shows in the last 30 seconds and stays on the end screen.
    var nextOfferTarget by remember(now.url) { mutableStateOf<NowPlaying?>(null) }
    var nextOfferDismissed by remember(now.url) { mutableStateOf(false) }
    var playbackEnded by remember(now.url) { mutableStateOf(false) }
    var playerFocusRequest by remember { mutableStateOf(0) }
    var playbackStarted by remember(now.url) { mutableStateOf(false) }
    // The local fallback needs no duration and no service. In service mode the
    // list stays null until the provider chain has answered.
    var skipStamps by remember(now.url, skipServicesEnabled) {
        mutableStateOf<List<SkipStamp>?>(if (skipServicesEnabled) null else emptyList())
    }
    val playback = remember(now.url) { PlaybackProgress() }
    var playerHoster by remember(now.url) { mutableStateOf("") }
    var playerTrack by remember(now.url) { mutableStateOf("") }
    var playerFailures by remember(now.url) { mutableStateOf(emptyList<String>()) }
    var playerFallback by remember(now.url) { mutableStateOf(false) }
    // Start time of the current playback attempt, for the time to the first picture.
    var attemptStartedAtMs by remember(now.url) { mutableStateOf(0L) }
    // The provider stored as fast for this title before the current start.
    var rememberedFastHoster by remember(now.url) { mutableStateOf("") }
    // True when the remembered provider was offered but another one started,
    // so the remembered one failed or lost the parallel check.
    var rememberedFastTried by remember(now.url) { mutableStateOf(false) }
    var skipSeek by remember(now.url) { mutableStateOf<SkipSeek?>(null) }
    var seekId by remember { mutableStateOf(0) }
    var hasNextEpisode by remember(now.url) { mutableStateOf(false) }
    var hasNextButtonEpisode by remember(now.url) { mutableStateOf(false) }
    val skipSettings = remember(
        prefs.skipServicesEnabled,
        prefs.skipAutoEnabled,
        prefs.skipAutoCountdownSeconds,
        prefs.skipAutoTypes
    ) {
        SkipSettings(
            autoEnabled = prefs.skipServicesEnabled && prefs.skipAutoEnabled,
            countdownSeconds = prefs.skipAutoCountdownSeconds,
            autoTypes = prefs.skipAutoTypes.mapNotNull { name ->
                SkipType.entries.firstOrNull { it.name == name }
            }.toSet()
        )
    }
    val skipController = remember(now.url, skipSettings) { SkipController(skipSettings) }
    // If the user agreed to play another option after the selected track was
    // missing, keep that choice for this playback only. A new episode starts
    // with the selected track again.
    var fallbackChosen by rememberSaveable(now.url) { mutableStateOf(false) }
    var trackMissing by remember(now.url) { mutableStateOf<String?>(null) }
    // The aspect ratio chosen with the player button. Null until the stored one is known.
    val isTv = LocalIsTv.current
    var aspectName by rememberSaveable { mutableStateOf<String?>(null) }
    val storedAspect = PlayerResize.parse(aspectName ?: prefs.playerResize)
    // A TV uses the SurfaceView and therefore only the three resize modes.
    val aspect = if (isTv && storedAspect !in PlayerResize.tvModes) PlayerResize.FIT
    else storedAspect
    val aspectModes = if (isTv) PlayerResize.tvModes else PlayerResize.entries

    // The phone skip button goes away after a few seconds, like on the TV.
    // A tap on the player brings it back together with the controls.
    var phoneSkipWindow by remember(now.url) { mutableStateOf(false) }
    val phoneSkipKeyState = remember(now.url, isTv) {
        derivedStateOf {
            if (!isTv && playback.skipUi.visible) playback.skipUi.stamp ?: "fallback" else null
        }
    }
    val phoneSkipKey: Any? = phoneSkipKeyState.value
    LaunchedEffect(phoneSkipKey) {
        if (phoneSkipKey == null) {
            phoneSkipWindow = false
            return@LaunchedEffect
        }
        phoneSkipWindow = true
        delay(PHONE_SKIP_VISIBLE_MS)
        phoneSkipWindow = false
    }

    // A pause always brings the title back, and it stays while the film is paused.
    LaunchedEffect(paused) {
        if (paused) chrome = true
    }

    LaunchedEffect(chrome, paused) {
        if (chrome && !paused) {
            delay(4000)
            chrome = false
        }
    }

    // The unlock button shows after locking and after each tap, then it hides
    // again like the controls in Streamflix.
    LaunchedEffect(controlsLocked, lockHintTick) {
        if (!controlsLocked) {
            lockUnlockVisible = false
            return@LaunchedEffect
        }
        lockUnlockVisible = true
        delay(LOCK_UNLOCK_VISIBLE_MS)
        lockUnlockVisible = false
    }

    // A film is longer than the screen timeout of a TV. On the phone the
    // system bars hide while the player is open, so the video uses the whole
    // screen and the status bar is gone.
    val activity = context as? android.app.Activity
    DisposableEffect(activity, isTv) {
        val window = activity?.window
        val previousOrientation = activity?.requestedOrientation
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (activity != null && window != null && !isTv) {
            // The phone player follows the sensor, even when auto-rotate is off
            // in the system settings. Leaving the player restores the activity.
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (window != null && !isTv) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
            if (activity != null && !isTv && previousOrientation != null) {
                activity.requestedOrientation = previousOrientation
            }
        }
    }

    // Resets the memory, drops the stored entry and logs why it was dropped.
    fun forgetRememberedHoster(titleKey: String, play: NowPlaying, reason: String) {
        val forgotten = rememberedFastHoster
        if (forgotten.isBlank()) return
        rememberedFastHoster = ""
        rememberedFastTried = false
        app.settings.removeFastHoster(titleKey)
        Diagnose.log(
            "Player",
            "${titleContext(play)}; Gemerkter Anbieter entfernt: Hoster=$forgotten, Grund=$reason"
        )
    }

    LaunchedEffect(now.url, attempt) {
        state = PlayState.Loading
        recovering = false
        recoveryPending = null
        attemptStartedAtMs = android.os.SystemClock.elapsedRealtime()
        rememberedFastHoster = ""
        rememberedFastTried = false
        // A manual retry after a playback error continues at the last position.
        recoveryStartMs = playback.positionMs.takeIf { it > 0L }
        // Never start before the stored position is loaded.
        library.progressLoaded.first { it }
        val localUri = now.offlineUri
        if (localUri != null) {
            playerHoster = "Offline"
            playerTrack = ""
            state = PlayState.Ready(
                Stream(localUri, null, emptyMap()),
                "Offline",
                "offline"
            )
            return@LaunchedEffect
        }
        val settings = app.settings.flow.first()
        state = try {
            val hosters = source.hosters(now.url)
            if (hosters.isEmpty()) {
                Diagnose.log("Player", "${titleContext()}; keine Hoster auf der Seite")
                PlayState.Fail("Kein Anbieter auf dieser Seite.")
            } else {
                val titleKey = source.titleUrl(now.url)
                val fastHoster = app.settings.fastHoster(titleKey)
                rememberedFastHoster = fastHoster
                val failures = ArrayList<String>()
                val failedHosters = mutableSetOf<String>()
                val candidates = if (fallbackChosen) {
                    PlaybackChoice.fallbackHosters(hosters, settings.hoster, fastHoster)
                } else {
                    // The selected track comes first. Other hosters are checked
                    // before the preferred hoster with a different track.
                    PlaybackChoice.trackHosters(
                        hosters,
                        settings.track,
                        settings.hoster,
                        fastHoster
                    )
                }
                Diagnose.log(
                    "Player",
                    "${titleContext()}; " + TitleDiagnose.hosterChoiceLine(
                        hosters,
                        candidates,
                        settings.hoster,
                        settings.track,
                        fallbackChosen,
                        fastHoster
                    )
                )
                // Check all providers at the same time; the first usable stream wins.
                val outcome = PlaybackFastStart.check(candidates) { hoster ->
                    source.resolve(hoster, now.url)
                }
                outcome.failures.forEach { failure ->
                    failedHosters.add(PlaybackRecovery.hosterKey(failure.hoster))
                    failures.add(
                        "${failure.hoster.name}: ${failure.error.javaClass.simpleName}: " +
                            failure.error.message.orEmpty()
                    )
                }
                val last = outcome.failures.lastOrNull()?.error
                val ready = outcome.start?.let { started ->
                    val hoster = started.hoster
                    recovery.startFresh(PlaybackRecovery.hosterKey(hoster), failedHosters)
                    rememberedFastTried = !hoster.name.equals(fastHoster, ignoreCase = true) &&
                        FastHosterDecision.offeredForTrack(
                            candidates,
                            fastHoster,
                            settings.track
                        )
                    playerHoster = hoster.name
                    playerTrack = hoster.trackLabel.ifBlank { settings.track }
                    playerFailures = failures
                    playerFallback = fallbackChosen
                    Diagnose.log(
                        "Player",
                        "${titleContext()}; " + TitleDiagnose.hosterReadyLine(
                            hoster.name,
                            hoster.trackLabel,
                            settings.hoster,
                            settings.track,
                            fallbackChosen,
                            failures
                        )
                    )
                    PlayState.Ready(
                        started.stream,
                        hoster.name,
                        PlaybackRecovery.hosterKey(hoster)
                    )
                }
                if (ready == null &&
                    FastHosterDecision.decideWithoutStart(
                        rememberedHoster = rememberedFastHoster,
                        rememberedTried = FastHosterDecision.offeredForTrack(
                            candidates,
                            fastHoster,
                            settings.track
                        )
                    ) == FastHosterAction.FORGET
                ) {
                    // No provider started and the remembered one was offered
                    // for the selected track, so it failed to resolve.
                    forgetRememberedHoster(
                        titleKey = titleKey,
                        play = now,
                        reason = "kein Anbieter gestartet"
                    )
                }
                if (ready == null && !fallbackChosen) {
                    Diagnose.log(
                        "Player",
                        "${titleContext()}; Spur=${TitleDiagnose.quoted(settings.track)} " +
                            "nicht verfügbar; Fehlversuche=${failures.joinToString("; ").ifEmpty { "keine" }}"
                    )
                    last?.let { Diagnose.record("Player", titleContext(), it) }
                    trackMissing = settings.track
                    // Waiting for the user is no loading: the phone may sleep.
                    if (!isTv) app.phonePlayback.setNextLoading(false)
                    return@LaunchedEffect
                }
                ready ?: last?.let { error ->
                    Diagnose.record(
                        "Player",
                        "${titleContext()}; Fehlversuche=${failures.joinToString("; ").ifEmpty { "keine" }}",
                        error
                    )
                    PlayState.Fail(Errors.message(error))
                } ?: run {
                    Diagnose.log("Player", "${titleContext()}; kein Stream gefunden")
                    PlayState.Fail("Kein Stream gefunden.")
                }
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record("Player", titleContext(), t)
            PlayState.Fail(Errors.message(t))
        }
    }

    // Remember where the user stopped. A finished episode starts again from zero.
    // The stored progress is read once it has loaded, not on every recomposition.
    var startProgress by remember(now.url) { mutableStateOf<ProgressEntry?>(null) }
    var startLoaded by remember(now.url) { mutableStateOf(false) }
    LaunchedEffect(now.url, progressLoaded) {
        if (!progressLoaded) return@LaunchedEffect
        startProgress = library.progress.value[now.url]
        startLoaded = true
    }
    val resumeMs = startProgress
        ?.takeIf { it.positionMs >= LibraryLogic.MIN_PROGRESS_MS && !it.finished }
        ?.positionMs ?: 0L

    LaunchedEffect(now.url, playbackStarted) {
        if (playbackStarted && trackingPlan.active) {
            TrackingEventSink.report { reporter.started(playbackContextFor(now)) }
        }
    }

    LaunchedEffect(now.url, trackingPlan.active) {
        if (!trackingPlan.active || resumeConsumed) return@LaunchedEffect
        snapshotFlow { playback.positionMs > LibraryLogic.MIN_PROGRESS_MS }
            .filter { it }
            .first()
        resumeConsumed = true
        app.tracking.consumeResume(prefs.profile, now.url)
    }

    var pipCheck by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, now.url, trackingPlan.active, reporter) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // In PiP the activity is paused, not stopped, so ON_PAUSE alone
                // is no pause. A real pause comes from ON_STOP or from the player.
                Lifecycle.Event.ON_STOP -> {
                    // A locked phone keeps playing, so this is not a pause.
                    if (!BackgroundPlayback.continuesOnStop(context, isTv) &&
                        trackingPlan.active && playbackStarted && !playbackEnded &&
                        playback.durationMs > 0L && !lifecyclePauseReported &&
                        !PipSession.inPip
                    ) {
                        lifecyclePauseReported = true
                        val context = playbackContextFor(now)
                        val position = playback.positionMs
                        val duration = playback.durationMs
                        TrackingEventSink.report { reporter.paused(context, position, duration) }
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    lifecyclePauseReported = false
                    externalHandoff = false
                    // The PiP permission may have changed in the system settings.
                    pipCheck += 1
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Picture-in-picture on phones. When the user leaves the app during
    // playback, the video keeps running in the small window. A TV has no PiP,
    // so nothing here runs there and the player stays as it is.
    val inPip = PipSession.inPip
    val pipSupported = remember(context, isTv, pipCheck) {
        context.pictureInPictureAvailable(isTv)
    }
    var pipWidth by remember(now.url) { mutableIntStateOf(0) }
    var pipHeight by remember(now.url) { mutableIntStateOf(0) }
    val pipAspect = PictureInPicture.aspectRatio(pipWidth, pipHeight)
    val pipPlaying = state is PlayState.Ready && prefsState != null && startLoaded &&
        trackMissing == null && !paused && !playbackEnded && !externalHandoff
    LaunchedEffect(activity, pipSupported, pipPlaying, pipAspect) {
        PipSession.enterOnLeave = pipSupported && pipPlaying
        PipSession.aspectRatio = pipAspect
        if (pipSupported) {
            activity?.updatePictureInPictureParams(pipAspect, autoEnter = pipPlaying)
        }
    }
    DisposableEffect(activity, pipSupported) {
        onDispose {
            // Leaving the player turns the automatic small window off.
            PipSession.clearPlayer()
            if (pipSupported) {
                activity?.updatePictureInPictureParams(
                    PictureInPicture.DEFAULT_ASPECT_RATIO,
                    autoEnter = false
                )
            }
        }
    }
    // Coming back from the small window shows the title and buttons again.
    LaunchedEffect(inPip) {
        if (!inPip) chrome = true
    }

    // Phones show the playing title and cover in the media notification and on
    // the lock screen. Leaving the player ends the background playback.
    LaunchedEffect(isTv, now.url, now.title, showTitle, poster) {
        if (!isTv) {
            val text = BackgroundPlayback.notificationText(showTitle, now.title)
            app.phonePlayback.updateMedia(text.first, text.second, poster)
        }
    }
    DisposableEffect(isTv) {
        if (isTv) return@DisposableEffect onDispose {}
        onDispose { app.phonePlayback.stop() }
    }
    LaunchedEffect(isTv, state is PlayState.Fail) {
        if (!isTv && state is PlayState.Fail) app.phonePlayback.stop()
    }
    // While the missing-track question waits, the phone may sleep. Starting
    // the episode again wakes the CPU until the new player is ready.
    LaunchedEffect(isTv, trackMissing) {
        if (!isTv) app.phonePlayback.setWaitingForTrack(trackMissing != null)
    }
    // Android 13+ shows the media notification and lock-screen controls only
    // with notification permission. Ask once when the phone player opens.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(isTv) {
        if (!isTv && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun saveProgress(play: NowPlaying, position: Long, duration: Long, force: Boolean) {
        // A player that leaves before it starts must not overwrite a stored
        // position or a "watched" marker with zero.
        if (position <= 0L) return
        val entry = ProgressEntry(
            key = play.url,
            title = play.title,
            showTitle = showTitle,
            url = play.url,
            source = source.id.name,
            kind = kind.name,
            poster = poster,
            season = play.season,
            number = play.number,
            positionMs = position,
            durationMs = duration,
            updatedAt = System.currentTimeMillis()
        )
        ProgressSink.save(library, entry, force)
    }

    fun startNextEpisode(automatic: Boolean = false) {
        if (advancing) return
        advancing = true
        scope.launch {
            var moved = false
            // Keep the CPU awake from the end of this episode until the next
            // player binds, even when the next episode takes long to load.
            if (!isTv) app.phonePlayback.setNextLoading(true)
            try {
                val current = now
                val settings = if (automatic) app.settings.flow.first() else null
                if (automatic && settings?.autoplayNext != true) {
                    Diagnose.log("Autoplay", "${titleContext(current)}; Autoplay aus")
                    return@launch
                }
                if (automatic && nextOfferDismissed) return@launch
                if (current.offlineUri != null) {
                    val nextOffline = DownloadLogic.nextOffline(
                        app.downloads.entries.value.values,
                        current.url
                    )
                    if (nextOffline != null) {
                        Diagnose.log(
                            if (automatic) "Autoplay" else "Skip",
                            "${titleContext(current)}; Wechsel zur nächsten Offline-Folge: " +
                                "${TitleDiagnose.quoted(nextOffline.title)} " +
                                "(S${nextOffline.season}/E${nextOffline.number})"
                        )
                        now = NowPlaying(
                            nextOffline.pageUrl,
                            nextOffline.title,
                            nextOffline.season,
                            nextOffline.number,
                            nextOffline.localUri
                        )
                        chrome = true
                        moved = nextOffline.pageUrl != current.url
                    } else {
                        Diagnose.log(
                            "Skip",
                            "${titleContext(current)}; keine nächste Offline-Folge gefunden"
                        )
                    }
                    return@launch
                }
                val next = nextEpisode(source, current.url, current.number)
                    ?: if (!automatic || settings?.autoplayNextSeason == true) {
                        nextSeasonEpisode(source, current.url, current.season)
                    } else null
                if (next != null) {
                    Diagnose.log(
                        if (automatic) "Autoplay" else "Skip",
                        "${titleContext(current)}; Wechsel zur nächsten Folge: " +
                            "${TitleDiagnose.quoted(next.title)} (S${next.season}/E${next.number})"
                    )
                    now = NowPlaying(next.url, next.title, next.season, next.number)
                    chrome = true
                    moved = next.url != current.url
                } else {
                    Diagnose.log(
                        "Skip",
                        "${titleContext(current)}; keine nächste Folge gefunden"
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Skip", "${titleContext()}; Aktion=Nächste Folge", t)
            } finally {
                advancing = false
                // A real end (no next episode, autoplay off or an error) lets
                // the phone sleep again. When a next episode was selected, the
                // flag stays until its player binds or the player is left.
                if (!isTv && !moved) app.phonePlayback.setNextLoading(false)
            }
        }
    }

    fun performSkip(action: SkipAction, reason: String) {
        when (action) {
            SkipAction.None -> Unit
            is SkipAction.SeekTo -> {
                Diagnose.log(
                    "Skip",
                    "${titleContext()}; Aktion=Sprung auf ${action.positionMs} ms, Grund=$reason"
                )
                seekId += 1
                skipSeek = SkipSeek(seekId, action.positionMs)
            }
            SkipAction.NextEpisode -> {
                Diagnose.log(
                    "Skip",
                    "${titleContext()}; Aktion=Nächste Folge, Grund=$reason"
                )
                startNextEpisode()
            }
        }
    }

    LaunchedEffect(skipController, skipStamps) {
        skipStamps?.let { skipController.setStamps(it, fallback = it.isEmpty()) }
    }

    LaunchedEffect(
        now.url,
        playbackStarted,
        skipServicesEnabled,
        metadataServicesEnabled
    ) {
        if (!playbackStarted) return@LaunchedEffect
        snapshotFlow { playback.durationMs > 0L }.filter { it }.first()
        if (now.offlineUri != null) {
            skipStamps = emptyList()
            Diagnose.log("Skip", "${titleContext()}; Offline-Wiedergabe, keine Dienste")
            return@LaunchedEffect
        }
        val knownDuration = playback.durationMs
        var diagMeta: TitleMetadata? = null
        var diagMapped: de.nova.player.metadata.MappedMalEpisode? = null
        var diagAbsolute: Int? = null
        var diagTmdb: ServiceEpisode? = null
        var diagTvdb: ServiceEpisode? = null
        fun logPlayer(meta: TitleMetadata?) {
            Diagnose.log(
                "Player",
                TitleDiagnose.playerLine(
                    meta?.title ?: showTitle.ifBlank { now.title },
                    meta?.year,
                    kind,
                    source.id,
                    if (kind == Kind.MOVIE) null else now.season,
                    now.number,
                    playerHoster,
                    playerTrack,
                    playerFallback,
                    playerFailures,
                    meta
                )
            )
        }
        fun skipContext() = SkipDiagnose.Context(
            title = diagMeta?.title ?: showTitle,
            year = diagMeta?.year,
            kind = kind,
            source = source.id,
            season = if (kind == Kind.MOVIE) null else now.season,
            episode = now.number,
            absoluteEpisode = diagAbsolute,
            durationMs = knownDuration,
            meta = diagMeta,
            mapped = diagMapped,
            tmdb = diagTmdb,
            tvdb = diagTvdb
        )
        val mode = if (skipServicesEnabled) "Dienste" else "lokal"
        Diagnose.log(
            "Skip",
            if (skipServicesEnabled) {
                "${titleContext()}; Modus=$mode; Einstellungen: " +
                    "Auto=${if (skipSettings.autoEnabled) "ja" else "nein"}, " +
                    "Countdown=${skipSettings.countdownSeconds} s, " +
                    "Typen=[${skipSettings.autoTypes.joinToString(",") { it.name }.ifEmpty { "keine" }}]"
            } else {
                "${titleContext()}; Modus=$mode; einfacher Knopf ohne externe Dienste"
            }
        )
        if (!metadataServicesEnabled) {
            logPlayer(null)
            Diagnose.log("Skip", "${titleContext()}; Modus=$mode; keine Dienste, keine Metadaten")
            skipStamps = emptyList()
            return@LaunchedEffect
        }
        skipStamps = try {
            withTimeoutOrNull(20_000) {
                val meta = app.resolveMetadata(kind, now.url, showTitle, source.id)
                diagMeta = meta
                Diagnose.log(
                    "Metadaten",
                    TitleDiagnose.metadataLine(
                        meta,
                        showTitle,
                        null,
                        kind,
                        source.id,
                        if (kind == Kind.MOVIE) null else now.season,
                        now.number
                    )
                )
                logPlayer(meta)
                if (!skipServicesEnabled) {
                    Diagnose.log("Skip", "${titleContext()}; Modus=$mode; keine Skip-Dienste")
                    return@withTimeoutOrNull emptyList<SkipStamp>()
                }
                val titleUrl = source.titleUrl(now.url)
                val mapped = app.mapMalEpisode(
                    kind = kind,
                    pageUrl = now.url,
                    season = now.season,
                    number = now.number,
                    source = source.id,
                    malId = meta?.ids?.mal,
                    titleUrl = titleUrl
                )
                diagMapped = mapped
                val absolute = mapped?.absoluteEpisode
                    ?: app.absoluteEpisodeForSkip(kind, now.url, now.season, now.number, source.id)
                diagAbsolute = absolute
                // Only anime can differ from the service's season order. Regular
                // series and films keep their source season and episode.
                val serviceMap = if (kind != Kind.ANIME || absolute == null) null else {
                    app.mapSkipEpisodes(absolute, meta?.ids?.tmdb, meta?.ids?.tvdb)
                }
                diagTmdb = serviceMap?.tmdb
                diagTvdb = serviceMap?.tvdb
                val query = SkipQuery(
                    titleKey = titleUrl,
                    title = meta?.title ?: showTitle,
                    year = meta?.year,
                    kind = kind,
                    season = if (kind == Kind.MOVIE) null else now.season,
                    episode = now.number,
                    absoluteEpisode = absolute,
                    durationMs = knownDuration,
                    imdbId = meta?.ids?.imdb,
                    tmdbId = meta?.ids?.tmdb,
                    malId = mapped?.malId ?: meta?.ids?.mal,
                    malEpisode = mapped?.episode,
                    tmdbSeason = diagTmdb?.season,
                    tmdbEpisode = diagTmdb?.episode,
                    tvdbSeason = diagTvdb?.season,
                    tvdbEpisode = diagTvdb?.episode
                )
                val result = app.skipRepository.load(query)
                Diagnose.log("Skip", SkipDiagnose.line(skipContext(), result))
                result.stamps
            } ?: run {
                logPlayer(diagMeta)
                if (skipServicesEnabled) {
                    Diagnose.log("Skip", SkipDiagnose.timeoutLine(skipContext()))
                } else {
                    Diagnose.log("Metadaten", "${titleContext()}; Zeitüberschreitung nach 20 s")
                }
                emptyList()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            logPlayer(diagMeta)
            if (skipServicesEnabled) {
                Diagnose.record("Skip", "${titleContext()}; Dauer=${knownDuration / 1000} s", t)
            } else {
                Diagnose.record("Metadaten", titleContext(), t)
            }
            emptyList()
        }
    }

    LaunchedEffect(now.url, playbackStarted, prefs.autoplayNextSeason) {
        if (!playbackStarted) return@LaunchedEffect
        if (now.offlineUri != null) {
            val next = DownloadLogic.nextOffline(app.downloads.entries.value.values, now.url)
            val sameSeason = next != null && next.season == now.season
            hasNextButtonEpisode = next != null
            hasNextEpisode = canAutoContinue(
                autoplayNext = true,
                hasSameSeasonNext = sameSeason,
                hasNextSeasonNext = next != null && !sameSeason,
                autoplayNextSeason = prefs.autoplayNextSeason
            )
            nextOfferTarget = next?.let {
                NowPlaying(it.pageUrl, it.title, it.season, it.number, it.localUri)
            }
            return@LaunchedEffect
        }
        try {
            val next = nextEpisode(source, now.url, now.number)
            val nextSeason = if (next == null) nextSeasonEpisode(source, now.url, now.season) else null
            hasNextButtonEpisode = next != null || nextSeason != null
            hasNextEpisode = canAutoContinue(
                autoplayNext = true,
                hasSameSeasonNext = next != null,
                hasNextSeasonNext = nextSeason != null,
                autoplayNextSeason = prefs.autoplayNextSeason
            )
            nextOfferTarget = (next ?: nextSeason)?.let {
                NowPlaying(it.url, it.title, it.season, it.number)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Diagnose.record("Autoplay", "${titleContext()}; nächste Folge prüfen", t)
            hasNextButtonEpisode = false
            hasNextEpisode = false
            nextOfferTarget = null
        }
    }

    val nextOfferVisibleState = remember(now.url) {
        derivedStateOf {
            nextOfferTarget != null &&
                !PipSession.inPip &&
                !advancing &&
                !controlsLocked &&
                shouldShowNextEpisodeOffer(
                    durationMs = playback.durationMs,
                    positionMs = playback.positionMs,
                    hasNext = true,
                    dismissed = nextOfferDismissed,
                    ended = playbackEnded
                )
        }
    }
    val nextCountdownState = remember(now.url, prefs.autoplayNext) {
        derivedStateOf {
            if (prefs.autoplayNext && hasNextEpisode) {
                nextEpisodeCountdownSeconds(playback.durationMs, playback.positionMs, playbackEnded)
            } else null
        }
    }
    val tvSkipActiveState = remember(now.url, isTv) {
        derivedStateOf {
            isTv && playback.skipUi.visible && !nextOfferVisibleState.value &&
                trackMissing == null
        }
    }
    val phoneSkipVisibleState = remember(now.url, isTv) {
        derivedStateOf {
            !controlsLocked && !nextOfferVisibleState.value && playback.skipUi.visible &&
                !isTv && (phoneSkipWindow || chrome)
        }
    }

    fun handlePlaybackError(
        error: androidx.media3.common.PlaybackException,
        errorPositionMs: Long
    ) {
        if (recovering) return
        val ready = state as? PlayState.Ready ?: return
        val reason = playbackErrorReason(error)
        val lastPosition = errorPositionMs.coerceAtLeast(0L)
        val current = now
        val activeHoster = ready.hoster
        val activeTrack = playerTrack.ifBlank { "Standard" }
        playback.positionMs = lastPosition
        if (lastPosition > 0L) {
            saveProgress(current, lastPosition, playback.durationMs, true)
        }
        if (current.offlineUri != null) {
            Diagnose.log(
                "Player",
                "${titleContext(current)}; Offline-Wiedergabe fehlgeschlagen, Grund=$reason"
            )
            state = PlayState.Fail(
                "Die Offline-Datei konnte nicht abgespielt werden.",
                "Wiedergabe fehlgeschlagen"
            )
            return
        }
        recoveryPending?.let { pending ->
            Diagnose.log(
                "Player",
                "${titleContext(current)}; ${recoveryFailedLine(pending, reason)}"
            )
            recoveryPending = null
        }
        if (recovery.takeSameStreamRetry()) {
            val recoveryAttempt = recovery.recordAttempt(
                PlaybackRecovery.SAME_STREAM,
                activeHoster,
                activeTrack,
                lastPosition,
                reason
            )
            Diagnose.log(
                "Player",
                "${titleContext(current)}; ${recoveryAttemptLine(recoveryAttempt)}"
            )
            recoveryPending = recoveryAttempt
            recoveryStartMs = lastPosition
            attemptStartedAtMs = android.os.SystemClock.elapsedRealtime()
            playbackReloadToken += 1
            return
        }
        recovering = true
        attemptStartedAtMs = android.os.SystemClock.elapsedRealtime()
        scope.launch {
            try {
                val settings = app.settings.flow.first()
                if (now.url != current.url) return@launch
                state = PlayState.Loading
                val hosters = try {
                    source.hosters(current.url)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Diagnose.record("Player", titleContext(current), t)
                    Diagnose.log(
                        "Player",
                        "${titleContext(current)}; Automatische Wiederaufnahme beendet: " +
                            "Anbieterliste konnte nicht geladen werden, " +
                            "Grund=Anbieterliste nicht abrufbar, Position=$lastPosition ms"
                    )
                    if (now.url == current.url) {
                        state = PlayState.Fail(
                            "Die Anbieterliste konnte nicht geladen werden.",
                            "Wiedergabe fehlgeschlagen"
                        )
                    }
                    return@launch
                }
                if (now.url != current.url) return@launch
                val candidates = if (fallbackChosen) {
                    PlaybackChoice.fallbackHosters(hosters, settings.hoster)
                } else {
                    PlaybackChoice.recoveryHosters(hosters, settings.track, settings.hoster)
                }
                var nextReady: PlayState.Ready? = null
                while (true) {
                    if (now.url != current.url) return@launch
                    val next = recovery.nextHoster(candidates) ?: break
                    val nextKey = PlaybackRecovery.hosterKey(next)
                    val recoveryAttempt = recovery.recordAttempt(
                        PlaybackRecovery.NEXT_PROVIDER,
                        next.name,
                        next.trackLabel.ifBlank { activeTrack },
                        lastPosition,
                        reason
                    )
                    Diagnose.log(
                        "Player",
                        "${titleContext(current)}; ${recoveryAttemptLine(recoveryAttempt)}"
                    )
                    try {
                        val stream = source.resolve(next, current.url)
                        if (now.url != current.url) return@launch
                        recovery.startProvider(nextKey)
                        playerHoster = next.name
                        playerTrack = next.trackLabel.ifBlank { settings.track }
                        recoveryPending = recoveryAttempt
                        nextReady = PlayState.Ready(stream, next.name, nextKey)
                        break
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Diagnose.record("Player", titleContext(current), t)
                        Diagnose.log(
                            "Player",
                            "${titleContext(current)}; " +
                                recoveryFailedLine(
                                    recoveryAttempt,
                                    "Anbieter konnte nicht geladen werden"
                                )
                        )
                    }
                }
                if (now.url != current.url) return@launch
                val readyNext = nextReady
                if (readyNext == null) {
                    Diagnose.log(
                        "Player",
                        "${titleContext(current)}; ${recoveryExhaustedLine(reason, activeTrack)}"
                    )
                    if (FastHosterDecision.decideWithoutStart(
                            rememberedHoster = rememberedFastHoster,
                            rememberedTried = FastHosterDecision.offeredForTrack(
                                candidates,
                                rememberedFastHoster,
                                settings.track
                            )
                        ) == FastHosterAction.FORGET
                    ) {
                        // Recovery failed at every provider and the remembered
                        // one was offered for the selected track.
                        forgetRememberedHoster(
                            titleKey = source.titleUrl(current.url),
                            play = current,
                            reason = "Wiederaufnahme ohne Start"
                        )
                    }
                    state = PlayState.Fail(
                        "Kein weiterer Anbieter hat funktioniert.",
                        "Wiedergabe fehlgeschlagen"
                    )
                } else {
                    recoveryStartMs = lastPosition
                    playbackReloadToken += 1
                    state = readyNext
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Player", titleContext(current), t)
                Diagnose.log(
                    "Player",
                    "${titleContext(current)}; Automatische Wiederaufnahme beendet: " +
                        "Grund=Unerwarteter Fehler bei der Wiederaufnahme, Position=$lastPosition ms"
                )
                if (now.url == current.url) {
                    state = PlayState.Fail(
                        "Die Wiederaufnahme hat nicht funktioniert.",
                        "Wiedergabe fehlgeschlagen"
                    )
                }
            } finally {
                recovering = false
            }
        }
    }

    // The remote back key leaves the player. In the small window the system
    // handles back, so the player does not close by accident.
    BackHandler(enabled = !inPip) { onBack() }

    val externalActionLock = remember { AtomicBoolean(false) }
    fun beginHandoff() {
        // Turn PiP off right away; Android 12+ reads this before the chooser
        // takes the foreground.
        externalHandoff = true
        PipSession.enterOnLeave = false
        activity?.updatePictureInPictureParams(pipAspect, autoEnter = false)
    }
    fun cancelHandoff() {
        externalHandoff = false
        val pipAllowed = pipSupported && pipPlaying &&
            state is PlayState.Ready && startLoaded && trackMissing == null &&
            !paused && !playbackEnded
        PipSession.enterOnLeave = pipAllowed
        activity?.updatePictureInPictureParams(pipAspect, autoEnter = pipAllowed)
    }
    fun playExternally(
        play: NowPlaying,
        stream: Stream,
        positionMs: Long,
        pausePlayback: () -> Unit
    ) {
        if (!externalActionLock.compareAndSet(false, true)) return
        externalChecking = true
        scope.launch {
            try {
                val probe = ExternalPlayer.probe(stream.url)
                if (probe != ExternalProbe.OK) {
                    Toast.makeText(context, ExternalPlayer.hint(probe), Toast.LENGTH_LONG).show()
                    Diagnose.log(
                        "Player",
                        "${titleContext(play)}; Abspielen mit: ${ExternalPlayer.diagnose(probe)}"
                    )
                    return@launch
                }
                val externalTitle = ExternalPlayer.title(
                    showTitle,
                    play.title,
                    kind,
                    play.season,
                    play.number
                )
                beginHandoff()
                val opened = ExternalPlayer.launch(context, stream, externalTitle, positionMs)
                if (opened) {
                    pausePlayback()
                    Diagnose.log(
                        "Player",
                        "${titleContext(play)}; Abspielen mit geöffnet, Position=$positionMs ms"
                    )
                } else {
                    cancelHandoff()
                    Toast.makeText(context, ExternalPlayer.HINT_NO_PLAYER, Toast.LENGTH_SHORT).show()
                }
            } finally {
                externalChecking = false
                externalActionLock.set(false)
            }
        }
    }

    fun shareStream(
        play: NowPlaying,
        stream: Stream,
        pausePlayback: () -> Unit
    ) {
        if (!ExternalPlayer.hasShareTarget(context)) {
            Toast.makeText(context, ExternalPlayer.HINT_NO_SHARE, Toast.LENGTH_LONG).show()
            return
        }
        if (!externalActionLock.compareAndSet(false, true)) return
        externalChecking = true
        scope.launch {
            try {
                val probe = ExternalPlayer.probe(stream.url)
                if (probe != ExternalProbe.OK) {
                    Toast.makeText(context, ExternalPlayer.hint(probe), Toast.LENGTH_LONG).show()
                    Diagnose.log(
                        "Player",
                        "${titleContext(play)}; Teilen: ${ExternalPlayer.diagnose(probe)}"
                    )
                    return@launch
                }
                val shareTitle = ExternalPlayer.title(
                    showTitle,
                    play.title,
                    kind,
                    play.season,
                    play.number
                )
                beginHandoff()
                val opened = ExternalPlayer.share(context, stream, shareTitle)
                if (opened) {
                    pausePlayback()
                    Diagnose.log("Player", "${titleContext(play)}; Teilen geöffnet")
                } else {
                    cancelHandoff()
                    Toast.makeText(context, ExternalPlayer.HINT_NO_SHARE, Toast.LENGTH_SHORT).show()
                }
            } finally {
                externalChecking = false
                externalActionLock.set(false)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Any key brings the small back button back.
            .onPreviewKeyEvent {
                chrome = true
                false
            }
    ) {
        val current = state
        if (current is PlayState.Ready && prefsState != null && startLoaded) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                // Each episode gets its own player view and its own snapshot.
                // A late callback then never saves an old position under the
                // URL of the episode that already plays.
                key(now.url, playbackReloadToken) {
                    val active = now
                    val chosenStart = PlaybackStart.choose(startProgress, remotePercent)
                    val remoteStart = chosenStart as? PlaybackStart.Percent
                    val startPercent = remoteStart?.percent?.takeIf { recoveryStartMs == null }
                    val startAt = if (startPercent != null) 0L else recoveryStartMs ?: resumeMs
                    VideoSurface(
                        stream = current.stream,
                        startMs = startAt,
                        startedAtMs = attemptStartedAtMs,
                        startPercent = startPercent,
                        onPlayingChanged = { isPlaying, buffering ->
                            // Buffering is not a pause; the controls and the skip
                            // button still hide after their timeout.
                            paused = !isPlaying && !buffering
                            if (!isPlaying) skipController.onPause()
                            if (trackingPlan.active && playbackStarted && !playbackEnded &&
                                !isPlaying && !buffering && playback.durationMs > 0 &&
                                playback.positionMs > 0
                            ) {
                                val context = playbackContextFor(active)
                                val position = playback.positionMs
                                val duration = playback.durationMs
                                TrackingEventSink.report { reporter.paused(context, position, duration) }
                            }
                        },
                        onPlaybackStarted = { timing ->
                            // After the first picture: a fast start replaces the
                            // remembered provider. A slow start drops the entry when
                            // the remembered provider started or was offered and
                            // failed or lost the parallel check.
                            val action = FastHosterDecision.decide(
                                startedHoster = playerHoster,
                                rememberedHoster = rememberedFastHoster,
                                rememberedTried = rememberedFastTried,
                                sameTrack = PlaybackChoice.matchesTrack(
                                    prefs.track,
                                    Hoster(playerHoster, playerTrack, "")
                                ),
                                fallback = playerFallback,
                                offline = active.offlineUri != null,
                                timing = timing
                            )
                            val titleKey = source.titleUrl(active.url)
                            val rememberFast = action == FastHosterAction.REMEMBER
                            val forgetFast = action == FastHosterAction.FORGET
                            if (rememberFast) {
                                rememberedFastHoster = playerHoster
                                rememberedFastTried = false
                                app.settings.recordFastHoster(titleKey, playerHoster)
                            } else if (forgetFast) {
                                forgetRememberedHoster(
                                    titleKey = titleKey,
                                    play = active,
                                    reason = "langsamer Start oder langer Puffer"
                                )
                            }
                            Diagnose.log(
                                "Player",
                                "${titleContext(active)}; " +
                                    TitleDiagnose.firstPictureLine(
                                        playerHoster,
                                        timing,
                                        rememberFast,
                                        forgetFast
                                    )
                            )
                            if (metadataServicesEnabled && active.offlineUri == null) {
                                app.ensureMetadata(kind, active.url, showTitle, source.id)
                            }
                            recoveryPending?.let { pending ->
                                Diagnose.log(
                                    "Player",
                                    "${titleContext(active)}; ${recoverySuccessLine(pending)}"
                                )
                                recoveryPending = null
                            }
                            Diagnose.log(
                                "Player",
                                "${titleContext(active)}; Wiedergabe gestartet, " +
                                    "Start=$startAt ms, Hoster=${playerHoster.ifBlank { "unbekannt" }}, " +
                                    "Spur=${TitleDiagnose.quoted(playerTrack.ifBlank { "Standard" })}"
                            )
                            playbackStarted = true
                        },
                        onPlaybackEvent = { event ->
                            Diagnose.log(
                                "Player",
                                "${titleContext(active)}; " +
                                    "Hoster=${playerHoster.ifBlank { "unbekannt" }}; $event"
                            )
                        },
                        onPlaybackError = { error, position ->
                            handlePlaybackError(error, position)
                        },
                        // The player view owns the keys of the remote, so it reports
                        // every key press, seek and shown controller to Compose.
                        onUserInteraction = {
                            chrome = true
                            skipController.onUserInteraction()
                        },
                        onPosition = { position, duration ->
                            playback.positionMs = position
                            playback.durationMs = duration
                            if (duration > 0L && position < duration - 1_000L) playbackEnded = false
                            playback.skipUi = skipController.onPosition(position, duration, hasNextEpisode)
                            skipController.consumeAutoAction()?.let { performSkip(it, "automatisch") }
                        },
                        onSeek = { position -> skipController.onSeek(position) },
                        skipSeek = skipSeek,
                        subtitleSizeSp = SubtitleOptions.sizeSp(prefs.subtitleSize),
                        subtitleBackground = prefs.subtitleBackground,
                        subtitleOutline = prefs.subtitleOutline,
                        subtitleBottomPadding = SubtitleOptions.bottomPadding(prefs.subtitlePosition),
                        nightAudio = prefs.nightAudio,
                        resize = aspect,
                        onCycleResize = {
                            val next = aspect.next(aspectModes)
                            aspectName = next.name
                            Toast.makeText(context, next.label, Toast.LENGTH_SHORT).show()
                            scope.launch { app.settings.setPlayerResize(next.name) }
                        },
                        externalAvailable = active.offlineUri == null &&
                            !DownloadLogic.isLocalUri(current.stream.url),
                        onExternalPlayer = { positionMs, pausePlayback ->
                            playExternally(active, current.stream, positionMs, pausePlayback)
                        },
                        onShare = { pausePlayback ->
                            shareStream(active, current.stream, pausePlayback)
                        },
                        onProgress = { position, duration ->
                            saveProgress(active, position, duration, false)
                        },
                        onProgressFinal = { position, duration ->
                            saveProgress(active, position, duration, true)
                            if (trackingPlan.active && playbackStarted && !playbackEnded && duration > 0) {
                                val context = playbackContextFor(active)
                                TrackingEventSink.report { reporter.paused(context, position, duration) }
                            }
                        },
                        onVideoSize = { width, height ->
                            pipWidth = width
                            pipHeight = height
                        },
                        hasNextEpisode = hasNextButtonEpisode,
                        onNextEpisode = { startNextEpisode() },
                        locked = controlsLocked,
                        inPip = inPip,
                        onLock = {
                            controlsLocked = true
                            chrome = false
                        },
                        skipVisible = { tvSkipActiveState.value },
                        skipLabel = {
                            val skip = playback.skipUi
                            skip.label + (skip.countdownSeconds?.let { " ($it)" } ?: "")
                        },
                        onSkip = { performSkip(skipController.onSkipPressed(), "Knopf") },
                        onEnded = { position, duration ->
                            playback.positionMs = position
                            playback.durationMs = duration
                            playbackEnded = true
                            saveProgress(active, position, duration, true)
                            if (trackingPlan.active) {
                                val context = playbackContextFor(active)
                                TrackingEventSink.report { reporter.stopped(context, position, duration) }
                            }
                            Diagnose.log(
                                "Player",
                                "${titleContext(active)}; Wiedergabe beendet, " +
                                    "Position=${position} ms, Dauer=${duration} ms"
                            )
                            // Autoplay starts the next episode now. The offer was
                            // already visible during the last 30 seconds.
                            if (!nextOfferDismissed) {
                                startNextEpisode(automatic = true)
                            } else {
                                Diagnose.log(
                                    "Autoplay",
                                    "${titleContext(active)}; nächste Folge ausgeblendet"
                                )
                            }
                        },
                        focusRequest = playerFocusRequest
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                // The small window shows only the video, never text or buttons.
                if (!inPip) {
                    when (current) {
                        PlayState.Loading -> PlayerLoading("Stream wird vorbereitet …")
                        is PlayState.Fail -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = current.title,
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = current.message,
                                color = Color.White.copy(alpha = 0.7f),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                            TextButton(
                                onClick = { attempt++ },
                                modifier = Modifier.buttonHint(
                                    if (now.offlineUri != null) "Erneut versuchen"
                                    else "Andere Quelle versuchen",
                                    "Startet die Wiedergabe erneut. Klappt es nicht, probiert Nova eine andere Quelle."
                                )
                            ) {
                                Text(
                                    if (now.offlineUri != null) "Erneut versuchen"
                                    else "Andere Quelle versuchen"
                                )
                            }
                        }
                        // Ready, but the stored settings are still on their way.
                        else -> PlayerLoading("Wird vorbereitet …")
                    }
                }
            }
        }

        // The selected track is nowhere usable: ask before another option plays.
        // In the small window the question waits until the user opens it again.
        val missingTrack = trackMissing
        if (missingTrack != null && !inPip) {
            TrackUnavailableDialog(
                track = missingTrack,
                onPlayAnyway = {
                    fallbackChosen = true
                    trackMissing = null
                    attempt++
                },
                onCancel = {
                    trackMissing = null
                    onBack()
                }
            )
        }

        // The next episode offer. It appears in the last 30 seconds and stays
        // on the end screen, like in Streamflix. The small window shows no panel.
        if (!inPip) {
            NextEpisodeOffer(
                visible = nextOfferVisibleState,
                seconds = nextCountdownState,
                target = nextOfferTarget,
                canFocus = nextEpisodePanelCanTakeFocus(isTv, playbackEnded),
                onStart = { startNextEpisode() },
                onCancel = {
                    nextOfferDismissed = true
                    // The player had the focus before the panel took it.
                    playerFocusRequest += 1
                },
                onReturnToControls = { playerFocusRequest += 1 },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // While locked, a tap shows the unlock button again and nothing else.
        if (!isTv && controlsLocked && !inPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(now.url) {
                        detectTapGestures { lockHintTick += 1 }
                    }
            )
        }

        // The unlock button hides after a short time.
        if (!isTv && controlsLocked && !inPip && lockUnlockVisible) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp)
            ) {
                IconButton(
                    onClick = {
                        controlsLocked = false
                        chrome = true
                    },
                    modifier = Modifier.buttonHint(
                        "Steuerung entsperren",
                        "Macht die Player-Steuerung wieder sichtbar und bedienbar."
                    )
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lock_open),
                        contentDescription = "Steuerung entsperren",
                        tint = Color.White
                    )
                }
            }
        }

        // Title bar and skip button share one top row, so the button can
        // never be covered by the title on a phone in portrait.
        val phoneSkipVisible = phoneSkipVisibleState.value
        if (!inPip && !controlsLocked && (chrome || phoneSkipVisible)) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                // The title bar takes the free space left of the skip button.
                // When the button is gone, it can use the whole width.
                Box(modifier = Modifier.weight(1f)) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = chrome,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        Row(
                            modifier = Modifier
                                .background(
                                    Color.Black.copy(alpha = 0.45f),
                                    RoundedCornerShape(24.dp)
                                )
                                .padding(end = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isTv) {
                                // The remote must never land on this bar. The back key is
                                // handled by BackHandler, so the icon needs no focus.
                                Icon(
                                    Icons.Default.ArrowBack,
                                    contentDescription = "Zurück",
                                    tint = Color.White,
                                    modifier = Modifier.padding(12.dp)
                                )
                            } else {
                                IconButton(
                                    onClick = onBack,
                                    modifier = Modifier.buttonHint(
                                        "Zurück",
                                        "Beendet die Wiedergabe und geht zurück."
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.ArrowBack,
                                        contentDescription = "Zurück",
                                        tint = Color.White
                                    )
                                }
                            }
                            val headline = showTitle.ifBlank { now.title }
                            val second = now.title.takeIf { it.isNotBlank() && it != headline }
                            if (headline.isNotBlank()) {
                                Column(Modifier.padding(start = 2.dp)) {
                                    Text(
                                        text = headline,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (second != null) {
                                        Text(
                                            text = second,
                                            color = Color.White.copy(alpha = 0.8f),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // On TV the skip button lives inside the native controls, like
                // Streamflix and Cloudstream. Compose does not draw over the player.
                if (phoneSkipVisible) {
                    PhoneSkipButton(
                        playback = playback,
                        onSkip = { performSkip(skipController.onSkipPressed(), "Knopf") }
                    )
                }
            }
        }
        if (!inPip && externalChecking) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                PlayerLoading("Link wird geprüft …")
            }
        }
    }
}

@Composable
private fun PhoneSkipButton(playback: PlaybackProgress, onSkip: () -> Unit) {
    val skip = playback.skipUi
    val maxSkipWidth = (LocalConfiguration.current.screenWidthDp * 0.45f)
        .coerceAtLeast(120f).dp
    FilledTonalButton(
        onClick = onSkip,
        modifier = Modifier
            .widthIn(max = maxSkipWidth)
            .buttonHint(
                skip.label,
                "Springt zum nächsten Abschnitt oder startet die nächste Folge."
            )
    ) {
        Text(
            text = skip.label + (skip.countdownSeconds?.let { " ($it)" } ?: ""),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackUnavailableDialog(
    track: String,
    onPlayAnyway: () -> Unit,
    onCancel: () -> Unit
) {
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { primaryFocus.requestFocus() }
    }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val maxDialogWidth = minOf(480.dp, maxWidth * 0.92f)
            val maxDialogHeight = (maxHeight * 0.88f).coerceAtLeast(180.dp)
            val maxButtonWidth = (maxDialogWidth - 40.dp).coerceAtLeast(0.dp)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = maxDialogWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxDialogHeight)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Text(
                        text = "Tonspur nicht verfügbar",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Die gewählte Tonspur „$track“ ist bei keinem Anbieter " +
                            "verfügbar. Möchtest du dennoch mit einer anderen Option abspielen? " +
                            "Die Wahl gilt bis zum Ende der aktuellen Wiedergabe.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(top = 12.dp)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        Button(
                            onClick = onPlayAnyway,
                            modifier = Modifier
                                .widthIn(max = maxButtonWidth)
                                .focusRequester(primaryFocus)
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint(
                                    "Trotzdem abspielen",
                                    "Startet mit einer anderen verfügbaren Tonspur. " +
                                        "Die Wahl gilt bis zum Ende der Wiedergabe."
                                )
                        ) {
                            Text(
                                "Trotzdem abspielen",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .widthIn(max = maxButtonWidth)
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint(
                                    "Abbrechen",
                                    "Bricht die Wiedergabe ab und geht zurück."
                                )
                        ) {
                            Text(
                                "Abbrechen",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerLoading(text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text(
            text = text,
            color = Color.White,
            modifier = Modifier.padding(top = 12.dp)
        )
    }
}

@Composable
private fun NextEpisodeOffer(
    visible: State<Boolean>,
    seconds: State<Int?>,
    target: NowPlaying?,
    canFocus: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onReturnToControls: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (visible.value && target != null) {
        NextEpisodePanel(
            title = target.title,
            seconds = seconds.value,
            onStart = onStart,
            onCancel = onCancel,
            canFocus = canFocus,
            onReturnToControls = onReturnToControls,
            modifier = modifier
        )
    }
}

@Composable
private fun NextEpisodePanel(
    title: String,
    seconds: Int?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    canFocus: Boolean = true,
    onReturnToControls: () -> Unit = {}
) {
    val isTv = LocalIsTv.current
    val startFocus = remember { FocusRequester() }
    // On TV the card is only a preview in the last 30 seconds. It takes focus
    // once at the end, and D-pad up/down always lead back to the TV controls.
    LaunchedEffect(isTv, canFocus) {
        if (isTv && canFocus) {
            withFrameNanos { }
            runCatching { startFocus.requestFocus() }
        }
    }
    val panelModifier = if (isTv) {
        modifier.onPreviewKeyEvent { event ->
            if (canFocus && event.type == KeyEventType.KeyDown &&
                (event.key == Key.DirectionUp || event.key == Key.DirectionDown)
            ) {
                onReturnToControls()
                true
            } else {
                false
            }
        }
    } else modifier
    Column(
        modifier = panelModifier
            .padding(20.dp)
            .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (seconds != null) "Nächste Folge in $seconds s" else "Nächste Folge bereit",
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelLarge
        )
        Text(
            text = title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp)
        )
        Row(modifier = Modifier.padding(top = 10.dp)) {
            FilledTonalButton(
                onClick = onStart,
                modifier = Modifier
                    .focusRequester(startFocus)
                    .focusProperties { this.canFocus = canFocus }
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint("Jetzt starten", "Beendet die aktuelle Folge und startet sofort die nächste.")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Jetzt starten")
            }
            Spacer(Modifier.width(12.dp))
            FilledTonalButton(
                onClick = onCancel,
                modifier = Modifier
                    .focusProperties { this.canFocus = canFocus }
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint("Abbrechen", "Blendet den Hinweis auf die nächste Folge aus.")
            ) {
                Text("Abbrechen")
            }
        }
    }
}

/**
 * Tracking reports from player callbacks must finish even when the player
 * screen is left, so they use an app-owned scope like [ProgressSink].
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal object TrackingEventSink {
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() +
            kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1) +
            kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
                runCatching { de.nova.player.data.Diagnose.record("Tracking", t) }
            }
    )

    fun report(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }
}

/**
 * The progress callback fires from the player thread, so it is handed to a
 * coroutine that is owned by the app instead of a dying screen.
 */
internal object ProgressSink {
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    private const val MAX_SAVED_POSITIONS = 256
    private const val SAVE_STALE_MS = 60_000L
    private val lastSave = HashMap<String, Long>()

    fun save(library: LibraryStore, entry: ProgressEntry, force: Boolean = false) {
        val now = System.currentTimeMillis()
        synchronized(lastSave) {
            // The throttle counts per episode. Switching episodes keeps both
            // the last position of the old one and the first of the new one.
            if (!force && now - (lastSave[entry.key] ?: 0L) < 4000L) return
            if (lastSave.size >= MAX_SAVED_POSITIONS && entry.key !in lastSave) {
                lastSave.entries.removeAll { now - it.value > SAVE_STALE_MS }
                if (lastSave.size >= MAX_SAVED_POSITIONS) {
                    lastSave.entries.minByOrNull { it.value }?.let { lastSave.remove(it.key) }
                }
            }
            lastSave[entry.key] = now
        }
        scope.launch { library.saveProgress(entry, WriteSource.PLAYBACK) }
    }
}

/** The next episode of the same season, else the first episode of the next season. */
internal suspend fun followingEpisode(
    source: ContentSource,
    pageUrl: String,
    season: Int,
    number: Int
): Episode? = nextEpisode(source, pageUrl, number)
    ?: nextSeasonEpisode(source, pageUrl, season)

/** The next episode of the same season, or null at the end of the season. */
internal suspend fun nextEpisode(source: ContentSource, pageUrl: String, number: Int): Episode? {
    val seasonUrl = pageUrl.substringBeforeLast("/episode-", "")
    if (seasonUrl.isBlank()) return null
    val season = Regex("""/staffel-(\d+)""").find(seasonUrl)?.groupValues?.get(1)?.toIntOrNull()
    return source.episodes(seasonUrl)
        .filter { season == null || it.season == season }
        .filter { it.number > number }
        .minByOrNull { it.number }
}

/** The first episode of the next season, or null when there is no next season. */
internal suspend fun nextSeasonEpisode(source: ContentSource, pageUrl: String, season: Int): Episode? {
    if (season <= 0) return null
    val seasonUrl = pageUrl.substringBeforeLast("/episode-", "")
    val showUrl = seasonUrl.substringBeforeLast("/staffel-", "")
    if (showUrl.isBlank() || showUrl == seasonUrl) return null
    val nextSeason = source.details(showUrl).seasons
        .mapNotNull { s -> s.number?.takeIf { it > season }?.let { it to s } }
        .minByOrNull { it.first }
        ?.second ?: return null
    return source.episodes(nextSeason.url)
        .filter { it.season == nextSeason.number }
        .minByOrNull { it.number }
}

/** True when [focused] is [view] itself or one of its children. */
private fun isFocusInside(view: View, focused: View? = view.rootView.findFocus()): Boolean {
    var node: View? = focused
    while (node != null) {
        if (node === view) return true
        node = node.parent as? View
    }
    return false
}

@UnstableApi
@Composable
private fun VideoSurface(
    stream: Stream,
    startMs: Long,
    startedAtMs: Long = 0L,
    startPercent: Int? = null,
    onProgress: (Long, Long) -> Unit,
    /** Last report before the player closes. Not throttled. */
    onProgressFinal: (Long, Long) -> Unit = onProgress,
    onPlaybackEvent: (String) -> Unit = {},
    onPlaybackError: (androidx.media3.common.PlaybackException, Long) -> Unit = { _, _ -> },
    onPosition: (Long, Long) -> Unit = { _, _ -> },
    onSeek: (Long) -> Unit = {},
    skipSeek: SkipSeek? = null,
    onPlayingChanged: (isPlaying: Boolean, buffering: Boolean) -> Unit = { _, _ -> },
    onPlaybackStarted: (PlaybackStartTiming) -> Unit = {},
    onUserInteraction: () -> Unit = {},
    onEnded: (Long, Long) -> Unit = { _, _ -> },
    /** Size of the subtitles in sp. */
    subtitleSizeSp: Float = 24f,
    /** A dark box behind the subtitles makes them easier to read. */
    subtitleBackground: Boolean = true,
    /** A dark line around the letters keeps them readable on bright scenes. */
    subtitleOutline: Boolean = true,
    /** Bottom padding fraction: a small gap or lifted toward the middle. */
    subtitleBottomPadding: Float = 0.08f,
    /** Night mode makes dialog louder and loud action quieter. */
    nightAudio: Boolean = false,
    /** Aspect ratio of the video surface. */
    resize: PlayerResize = PlayerResize.FIT,
    /** The aspect ratio button in the player controls was pressed. */
    onCycleResize: () -> Unit = {},
    /** Opens the resolved stream in another player; the second lambda pauses Nova. */
    onExternalPlayer: (Long, () -> Unit) -> Unit = { _, _ -> },
    /** Shares the resolved stream link; the lambda pauses Nova after opening the sheet. */
    onShare: (() -> Unit) -> Unit = {},
    /** False for offline files: only a stream link can go to another player or be shared. */
    externalAvailable: Boolean = true,
    /** Shows whether the next-episode button can jump to a following episode. */
    hasNextEpisode: Boolean = false,
    onNextEpisode: () -> Unit = {},
    /** On a phone, the lock hides the controls and ignores taps. */
    locked: Boolean = false,
    onLock: () -> Unit = {},
    /** The skip action shown inside the TV controls. */
    skipVisible: () -> Boolean = { false },
    skipLabel: () -> String = { "" },
    onSkip: () -> Unit = {},
    /** A new value takes the focus back to the player controls, e.g. after a cancel. */
    focusRequest: Int = 0,
    /** Size of the video, used for the aspect ratio of the small window. */
    onVideoSize: (Int, Int) -> Unit = { _, _ -> },
    /** Hides all controls and buttons in the picture-in-picture window. */
    inPip: Boolean = false
) {
    val context = LocalContext.current
    val isTv = LocalIsTv.current
    val shareTarget = remember(context) { ExternalPlayer.hasShareTarget(context) }
    val skipVisibleNow = isTv && skipVisible()
    val skipLabelNow = if (skipVisibleNow) skipLabel() else ""
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val quietShow = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    fun focusPlaybackControls() {
        val view = playerView ?: return
        val playPause = view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)
        if (playPause != null && playPause.isShown) playPause.requestFocus()
        else view.requestFocus()
    }

    // A programmatic show must not count as a user interaction, otherwise the
    // skip countdown would cancel itself when the controls appear.
    fun showControlsQuietly() {
        val view = playerView ?: return
        quietShow.set(true)
        view.showController()
        view.post { quietShow.set(false) }
    }

    var wasLocked by remember { mutableStateOf(false) }
    LaunchedEffect(locked) {
        if (wasLocked && !locked) {
            showControlsQuietly()
        }
        wasLocked = locked
    }

    // After the controls hide, the remote focus returns to the player itself.
    // A Compose panel or dialog keeps its own focus, so it is not stolen.
    fun requestPlayerFocus(view: PlayerView) {
        view.post {
            val focused = view.rootView.findFocus()
            if (focused != null && !isFocusInside(view, focused)) return@post
            view.requestFocus()
        }
    }

    // If focus is lost while no panel or dialog holds it, take it back to the
    // player. This keeps D-pad keys on the PlayerView, so controls open again.
    DisposableEffect(playerView, isTv) {
        val view = playerView
        if (view == null || !isTv) return@DisposableEffect onDispose {}
        val listener = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            if (isFocusInside(view, newFocus)) return@OnGlobalFocusChangeListener
            if (newFocus != null) return@OnGlobalFocusChangeListener
            requestPlayerFocus(view)
        }
        view.viewTreeObserver.addOnGlobalFocusChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnGlobalFocusChangeListener(listener) }
    }
    val player = remember(stream) {
        val dataSource: DataSource.Factory = if (DownloadLogic.isLocalUri(stream.url)) {
            DefaultDataSource.Factory(context)
        } else {
            playbackDataSourceFactory(stream)
        }
        val renderers = if (nightAudio) {
            object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ): AudioSink = DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(DynamicRangeCompressor()))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }
        } else {
            DefaultRenderersFactory(context)
        }
        ExoPlayer.Builder(context)
            .setRenderersFactory(renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSource))
            // Pauses on calls and other apps; stops when headphones are unplugged.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                val item = MediaItem.Builder()
                    .setUri(stream.url)
                    .apply {
                        if (stream.url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
                    }
                    .build()
                setMediaItem(item)
                if (startMs > 0) seekTo(startMs)
                prepare()
                playWhenReady = true
            }
    }

    // Phones steer this player from the notification, the lock screen and
    // headset buttons through the shared media session. A TV never binds.
    val latestOnNext = rememberUpdatedState(onNextEpisode)
    DisposableEffect(player, isTv) {
        if (isTv) return@DisposableEffect onDispose {}
        val playback = (context.applicationContext as NovaApp).phonePlayback
        playback.bind(player, hasNextEpisode, { latestOnNext.value() })
        onDispose { playback.unbind(player) }
    }
    LaunchedEffect(isTv, hasNextEpisode) {
        if (!isTv) {
            (context.applicationContext as NovaApp).phonePlayback
                .setNextAvailable(hasNextEpisode)
        }
    }

    // In PiP the activity is only paused, not stopped, so the video keeps
    // running there. When the user leaves with the screen on, the phone
    // pauses here; while the screen is locked or off, the sound keeps playing.
    // A TV pauses on stop as before.
    val playerLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(playerLifecycleOwner, player, isTv) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP &&
                !BackgroundPlayback.continuesOnStop(context, isTv)
            ) {
                player.pause()
            }
        }
        playerLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { playerLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(player, stream, startPercent) {
        if (startPercent == null) return@LaunchedEffect
        while ((player.playbackState != Player.STATE_READY || player.duration <= 0L) &&
            player.playbackState != Player.STATE_ENDED &&
            player.currentPosition < 1_000L
        ) {
            delay(50)
        }
        if (player.playbackState != Player.STATE_READY) return@LaunchedEffect
        val targetMs = PlaybackStart.remoteSeekMs(player.duration, startPercent, player.currentPosition)
            ?: return@LaunchedEffect
        player.seekTo(targetMs)
    }

    val gate = remember(stream) { PlaybackStartGate() }

    DisposableEffect(stream) {
        fun reportPlayingState() {
            val buffering = player.playWhenReady &&
                player.playbackState == Player.STATE_BUFFERING
            onPlayingChanged(player.isPlaying, buffering)
        }
        fun nowMs(): Long = android.os.SystemClock.elapsedRealtime()
        fun positionMs(): Long = player.currentPosition.coerceAtLeast(0L)
        fun durationMs(): Long = player.duration.coerceAtLeast(0L)
        val listener = object : Player.Listener {
            private var lastPlayWhenReady = player.playWhenReady
            private var buffering = player.playbackState == Player.STATE_BUFFERING
            private var bufferStartedAtMs: Long? = if (buffering) nowMs() else null
            // Buffering time until the first picture, for the fast provider choice.
            private var bufferedUntilStartMs = 0L

            init {
                onVideoSize(player.videoSize.width, player.videoSize.height)
                if (buffering) {
                    onPlaybackEvent(
                        playbackBufferStartLine(
                            positionMs(),
                            durationMs(),
                            player.playWhenReady,
                            player.playbackState
                        )
                    )
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                reportPlayingState()
                if (!isPlaying && player.playWhenReady &&
                    player.playbackState == Player.STATE_READY
                ) {
                    onPlaybackEvent(
                        playbackHeldLine(
                            player.playbackSuppressionReason,
                            positionMs(),
                            durationMs(),
                            player.playbackState
                        )
                    )
                }
                if (gate.onPlayingChanged(isPlaying)) {
                    onPlaybackStarted(
                        PlaybackStartTiming.between(
                            startedAtMs,
                            nowMs(),
                            bufferedUntilStartMs
                        )
                    )
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                onVideoSize(videoSize.width, videoSize.height)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                reportPlayingState()
                if (playWhenReady != lastPlayWhenReady) {
                    if (playWhenReady) {
                        onPlaybackEvent(
                            playbackResumeLine(
                                reason,
                                positionMs(),
                                durationMs(),
                                player.playbackState
                            )
                        )
                    } else if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                        onPlaybackEvent(
                            playbackPauseLine(
                                reason,
                                positionMs(),
                                durationMs(),
                                player.playbackState
                            )
                        )
                    }
                    lastPlayWhenReady = playWhenReady
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY ||
                    playbackState == Player.STATE_BUFFERING
                ) {
                    reportPlayingState()
                }
                if (playbackState == Player.STATE_BUFFERING) {
                    if (!buffering) {
                        buffering = true
                        bufferStartedAtMs = nowMs()
                        onPlaybackEvent(
                            playbackBufferStartLine(
                                positionMs(),
                                durationMs(),
                                player.playWhenReady,
                                playbackState
                            )
                        )
                    }
                } else if (buffering) {
                    val since = bufferStartedAtMs
                    val bufferedMs = if (since != null) (nowMs() - since).coerceAtLeast(0L) else 0L
                    buffering = false
                    bufferStartedAtMs = null
                    bufferedUntilStartMs += bufferedMs
                    onPlaybackEvent(
                        playbackBufferEndLine(
                            positionMs(),
                            durationMs(),
                            player.playWhenReady,
                            playbackState,
                            bufferedMs
                        )
                    )
                }
                if (playbackState == Player.STATE_ENDED) {
                    onEnded(player.currentPosition, player.duration.coerceAtLeast(0))
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val since = bufferStartedAtMs
                val bufferedMs = if (buffering && since != null) {
                    (nowMs() - since).coerceAtLeast(0L)
                } else null
                val errorPosition = positionMs()
                onPlaybackEvent(
                    playbackErrorLine(
                        error,
                        errorPosition,
                        durationMs(),
                        player.playbackState,
                        player.playWhenReady,
                        bufferedMs
                    )
                )
                buffering = false
                bufferStartedAtMs = null
                onPlaybackError(error, errorPosition)
            }
        }
        player.addListener(listener)
        onDispose {
            onProgressFinal(player.currentPosition, player.duration.coerceAtLeast(0))
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        var ticks = 0
        while (true) {
            delay(500)
            val duration = player.duration.coerceAtLeast(0)
            onPosition(player.currentPosition, duration)
            ticks++
            if (ticks >= 10 && duration > 0) {
                ticks = 0
                onProgress(player.currentPosition, duration)
            }
        }
    }

    LaunchedEffect(player, skipSeek) {
        val seek = skipSeek ?: return@LaunchedEffect
        val duration = player.duration.coerceAtLeast(0)
        val target = if (duration > 0) minOf(seek.positionMs, duration) else seek.positionMs
        player.seekTo(target)
        onSeek(target)
    }

    LaunchedEffect(focusRequest, inPip) {
        if (focusRequest > 0 && !inPip) {
            withFrameNanos { }
            showControlsQuietly()
            withFrameNanos { }
            runCatching { focusPlaybackControls() }
        }
    }

    // The skip action lives inside the native controls on TV. Showing them
    // must not steal the focus while the user is already on a control.
    LaunchedEffect(isTv, skipVisibleNow) {
        if (isTv && skipVisibleNow) {
            withFrameNanos { }
            showControlsQuietly()
            withFrameNanos { }
            val view = playerView
            val focused = view?.rootView?.findFocus()
            if (view != null && (focused == null || focused === view || !isFocusInside(view, focused))) {
                runCatching { focusPlaybackControls() }
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            // The phone uses TextureView, so the stretch modes are visible too.
            // The TV keeps the SurfaceView, like Streamflix.
            val layout = if (isTv) R.layout.view_nova_player_tv else R.layout.view_nova_player
            (LayoutInflater.from(ctx).inflate(layout, null) as PlayerView).apply {
                playerView = this
                setPlayer(null)
                useController = true
                controllerShowTimeoutMs = 5000
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                // The controller shows up on pause, seek and key press.
                var lastVisibility = View.GONE
                setControllerVisibilityListener(
                    object : PlayerView.ControllerVisibilityListener {
                        override fun onVisibilityChanged(visibility: Int) {
                            // Media3 reports every UX state change with the same
                            // view visibility. Only GONE <-> VISIBLE matters here.
                            if (visibility == lastVisibility) return
                            lastVisibility = visibility
                            if (visibility == View.VISIBLE) {
                                if (!quietShow.getAndSet(false)) onUserInteraction()
                            } else {
                                quietShow.set(false)
                                if (isTv) playerView?.let { requestPlayerFocus(it) }
                            }
                        }
                    }
                )
                setOnKeyListener { _, _, _ ->
                    onUserInteraction()
                    false
                }
                // The remote needs the focus for play, pause, seeking and
                // media keys, also while the controls are hidden.
                if (isTv) {
                    isFocusable = true
                    isFocusableInTouchMode = true
                }
                requestFocus()
                post {
                    if (isTv) {
                        showControlsQuietly()
                        focusPlaybackControls()
                    }
                }
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { view ->
            view.player = player
            view.resizeMode = resize.resizeMode
            val controllerEnabled = !locked && !inPip
            if (view.useController != controllerEnabled) view.useController = controllerEnabled
            if (!controllerEnabled) view.hideController()
            view.findViewById<View>(R.id.btn_lock)?.apply {
                visibility = if (isTv) View.GONE else View.VISIBLE
                setOnClickListener { if (!locked) onLock() }
            }
            view.findViewById<ImageButton>(R.id.btn_next_episode)?.apply {
                isEnabled = hasNextEpisode
                alpha = if (hasNextEpisode) 1f else 0.35f
                setOnClickListener { if (hasNextEpisode) onNextEpisode() }
            }
            // The skip button sits between fast-forward and next episode in
            // the center row. Left/right reaches it without crossing the time
            // bar, so the remote never seeks by accident on the way there.
            val ffwd = view.findViewById<View>(androidx.media3.ui.R.id.exo_ffwd)
            val next = view.findViewById<View>(R.id.btn_next_episode)
            val skip = view.findViewById<AndroidButton>(R.id.btn_skip)
            ffwd?.nextFocusRightId = if (skipVisibleNow) R.id.btn_skip else R.id.btn_next_episode
            next?.nextFocusLeftId = if (skipVisibleNow) R.id.btn_skip else androidx.media3.ui.R.id.exo_ffwd
            next?.nextFocusRightId = View.NO_ID
            skip?.apply {
                val hadFocus = isFocused
                text = skipLabelNow
                contentDescription = skipLabelNow
                visibility = if (skipVisibleNow) View.VISIBLE else View.GONE
                setOnClickListener { onSkip() }
                nextFocusLeftId = androidx.media3.ui.R.id.exo_ffwd
                nextFocusRightId = if (hasNextEpisode) R.id.btn_next_episode else View.NO_ID
                if (!skipVisibleNow && hadFocus) {
                    view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.requestFocus()
                }
            }
            view.videoSurfaceView?.let { surface ->
                surface.scaleX = resize.scaleX
                surface.scaleY = resize.scaleY
            }
            view.findViewById<ImageButton>(R.id.btn_aspect_ratio)?.setOnClickListener {
                onCycleResize()
            }
            view.findViewById<ImageButton>(R.id.btn_external_player)?.apply {
                visibility = if (externalAvailable) View.VISIBLE else View.GONE
                setOnClickListener {
                    if (externalAvailable) {
                        onExternalPlayer(player.currentPosition.coerceAtLeast(0L)) {
                            player.pause()
                        }
                    }
                }
            }
            view.findViewById<ImageButton>(R.id.btn_share)?.apply {
                visibility = if (externalAvailable && shareTarget) View.VISIBLE else View.GONE
                setOnClickListener {
                    if (externalAvailable && shareTarget) {
                        onShare { player.pause() }
                    }
                }
            }
            view.subtitleView?.apply {
                setApplyEmbeddedFontSizes(false)
                setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subtitleSizeSp)
                setStyle(
                    CaptionStyleCompat(
                        AndroidColor.WHITE,
                        if (subtitleBackground) AndroidColor.argb(150, 0, 0, 0)
                        else AndroidColor.TRANSPARENT,
                        AndroidColor.TRANSPARENT,
                        if (subtitleOutline) CaptionStyleCompat.EDGE_TYPE_OUTLINE
                        else CaptionStyleCompat.EDGE_TYPE_NONE,
                        if (subtitleOutline) AndroidColor.BLACK else AndroidColor.TRANSPARENT,
                        null
                    )
                )
                setBottomPaddingFraction(subtitleBottomPadding)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

