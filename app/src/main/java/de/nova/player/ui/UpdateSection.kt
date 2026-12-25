package de.nova.player.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.nova.player.NovaApp
import de.nova.player.core.Errors
import de.nova.player.data.Diagnose
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.update.ReleaseNoteLine
import de.nova.player.update.ReleaseNotes
import de.nova.player.update.UpdateError
import de.nova.player.update.UpdateRelease
import de.nova.player.update.Updater
import de.nova.player.update.Version
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Which step "Erneut versuchen" repeats. */
private enum class Retry { CHECK, DOWNLOAD, INSTALL }

private const val WRONG_SIGNATURE_MESSAGE =
    "Die neue APK passt nicht zu dieser App (anderer Schlüssel oder Paketname). " +
        "Sie lässt sich nicht über diese App installieren."

/** Result of the checks before the system installer opens. */
private sealed interface InstallCheck {
    data object Ok : InstallCheck
    data object WrongSignature : InstallCheck
    data object NotAllowed : InstallCheck
}

/**
 * Checks the APK key and the install permission. The signature check runs on
 * an IO thread; both "no" cases go into the diagnose log.
 */
private suspend fun checkInstall(context: Context, file: File): InstallCheck {
    val matches = withContext(Dispatchers.IO) {
        if (Updater.signaturesMatch(context, file)) true else {
            Diagnose.log(
                "Update",
                "Signatur oder Paketname der APK passt nicht. " +
                    Updater.signatureDetails(context, file)
            )
            false
        }
    }
    if (!matches) return InstallCheck.WrongSignature
    if (!Updater.canInstall(context)) {
        Diagnose.log(
            "Update",
            "Installer nicht gestartet: Apps aus unbekannten Quellen sind nicht erlaubt."
        )
        return InstallCheck.NotAllowed
    }
    return InstallCheck.Ok
}

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data class Available(val release: UpdateRelease) : UpdateUi
    data object UpToDate : UpdateUi
    data class Downloading(val percent: Int) : UpdateUi
    data class Ready(val release: UpdateRelease, val file: File) : UpdateUi
    data class Blocked(val release: UpdateRelease, val file: File) : UpdateUi
    data class Failed(
        val message: String,
        val retry: Retry = Retry.CHECK,
        val release: UpdateRelease? = null,
        val file: File? = null
    ) : UpdateUi
}

/** Update from a GitHub release: check, load the APK and start the installer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateSection(
    store: SettingsStore,
    currentVersion: String
) {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    val isTv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    val settings by store.flow.collectAsState(initial = Settings())
    val lastResult by app.lastUpdateResult.collectAsState()
    var repo by remember(settings.updateRepo) { mutableStateOf(settings.updateRepo) }
    var state by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }
    val busy = state is UpdateUi.Checking || state is UpdateUi.Downloading
    var installChecking by remember { mutableStateOf(false) }

    // The texts change while a check or a download runs. A remote can lose the
    // focus when that happens, so the focus comes back to the button that had it.
    // A short focus loss during a layout change must not erase the memory. Only
    // when the focus stays away for a moment, the user has moved it elsewhere.
    val checkFocus = remember { FocusRequester() }
    val greyFocus = remember { FocusRequester() }
    var lastFocused by remember { mutableStateOf<Int?>(null) }
    var checkHasFocus by remember { mutableStateOf(false) }
    var greyHasFocus by remember { mutableStateOf(false) }
    var clearJob by remember { mutableStateOf<Job?>(null) }

    fun noteFocus(index: Int, focused: Boolean) {
        if (index == 0) checkHasFocus = focused else greyHasFocus = focused
        if (focused) {
            lastFocused = index
            clearJob?.cancel()
            clearJob = null
        } else if (!checkHasFocus && !greyHasFocus && clearJob == null) {
            clearJob = scope.launch {
                delay(250)
                if (!checkHasFocus && !greyHasFocus) lastFocused = null
                clearJob = null
            }
        }
    }

    LaunchedEffect(state) {
        if (!busy) {
            // Two frames wait for the layout with the new buttons.
            withFrameNanos { }
            withFrameNanos { }
            val target = lastFocused
            if (target != null && !busy) {
                runCatching {
                    if (target == 0) checkFocus.requestFocus()
                    else greyFocus.requestFocus()
                }
            }
        }
    }

    fun failText(t: Throwable, fallback: String): String =
        if (t is UpdateError) t.message ?: fallback else Errors.message(t)

    fun installFile(file: File, release: UpdateRelease) {
        if (installChecking) return
        installChecking = true
        scope.launch {
            try {
                when (checkInstall(context, file)) {
                    InstallCheck.WrongSignature -> {
                        state = UpdateUi.Failed(WRONG_SIGNATURE_MESSAGE)
                        return@launch
                    }
                    InstallCheck.NotAllowed -> {
                        state = UpdateUi.Blocked(release, file)
                        return@launch
                    }
                    InstallCheck.Ok -> Unit
                }
                runCatching { Updater.install(context, file) }
                    .onSuccess {
                        state = UpdateUi.Ready(release, file)
                        app.markUpdateInstallStarted(release)
                    }
                    .onFailure { error ->
                        Diagnose.record("Update", error)
                        state = UpdateUi.Failed(
                            error.message ?: "Installer nicht gestartet",
                            Retry.INSTALL,
                            release,
                            file
                        )
                    }
            } finally {
                installChecking = false
            }
        }
    }

    fun load(release: UpdateRelease) {
        if (state is UpdateUi.Downloading || state is UpdateUi.Ready) return
        state = UpdateUi.Downloading(0)
        scope.launch {
            try {
                val file = app.updateApk(release, onProgress = { percent ->
                    state = UpdateUi.Downloading(percent)
                })
                installFile(file, release)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Update", t)
                state = UpdateUi.Failed(
                    failText(t, "Update fehlgeschlagen"),
                    Retry.DOWNLOAD,
                    release
                )
            }
        }
    }

    fun check(thenLoad: Boolean = false) {
        scope.launch {
            state = UpdateUi.Checking
            val clean = repo.trim()
            runCatching { store.setUpdateRepo(clean) }
            try {
                val release = Updater.latest(clean)
                if (Version.isNewer(release.tag, currentVersion)) {
                    // The manual check wins over "Später" and "Überspringen"
                    // from the dialog, so clear those blocks.
                    runCatching { store.clearUpdateBlocks() }
                    state = UpdateUi.Available(release)
                    if (thenLoad) load(release)
                } else {
                    state = UpdateUi.UpToDate
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Update", t)
                state = UpdateUi.Failed(
                    failText(t, "Update-Prüfung fehlgeschlagen"),
                    Retry.CHECK
                )
            }
        }
    }

    SectionTitle("Updates")

    // The grey button is created here in every state, at the same place and
    // from the same call site. Only its text and its action change. So the
    // button never disappears under the remote.
    val grey: Pair<String, () -> Unit> = when (val s = state) {
        UpdateUi.Idle -> "Laden und installieren" to { check(thenLoad = true) }
        UpdateUi.Checking -> "Bitte warten …" to {}
        is UpdateUi.Available -> "Laden und installieren" to { load(s.release) }
        is UpdateUi.Downloading ->
            "Lädt … ${s.percent.toString().padStart(3)} %" to {}
        is UpdateUi.Blocked -> "Installieren" to { installFile(s.file, s.release) }
        is UpdateUi.Ready -> "Installieren" to { installFile(s.file, s.release) }
        UpdateUi.UpToDate -> "Die App ist aktuell" to {}
        is UpdateUi.Failed -> "Erneut versuchen" to {
            when (s.retry) {
                // On a TV this is the only button: check and install at once.
                Retry.CHECK -> check(thenLoad = isTv)
                Retry.DOWNLOAD -> s.release?.let { load(it) }
                Retry.INSTALL ->
                    if (s.release != null && s.file != null) installFile(s.file, s.release)
                    else check(thenLoad = isTv)
            }
        }
    }
    val greyHint = when (state) {
        UpdateUi.Idle -> "Sucht ein Update, lädt es herunter und startet die Installation."
        UpdateUi.Checking -> "Die Suche nach einem Update läuft noch."
        is UpdateUi.Available -> "Lädt das gefundene Update herunter und startet die Installation."
        is UpdateUi.Downloading -> "Das Update wird gerade heruntergeladen."
        is UpdateUi.Blocked -> "Startet die Installation, sobald Android es erlaubt."
        is UpdateUi.Ready -> "Übergibt die Datei an den Installer von Android."
        UpdateUi.UpToDate -> "Es gibt keine neuere Version. Der Knopf tut nichts."
        is UpdateUi.Failed -> "Wiederholt den Schritt, der fehlgeschlagen ist."
    }

    // Three buttons do not fit in one row on a phone, so FlowRow wraps them.
    // A single button is capped at the row width, so its text is cut with "…"
    // instead of running off a narrow screen.
    BoxWithConstraints(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
        val maxButton = maxWidth
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            // On a TV the single "Laden und installieren" button is enough:
            // it checks and installs, so the extra search button is left out.
            if (!isTv) {
                // The button stays enabled while a check runs, so the remote keeps its
                // focus here. A disabled button would drop the focus.
                Button(
                    onClick = { if (!busy) check() },
                    modifier = Modifier
                        .widthIn(max = maxButton)
                        .focusRequester(checkFocus)
                        .onFocusChanged { noteFocus(0, it.isFocused || it.hasFocus) }
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint(
                            "Nach Update suchen",
                            "Prüft, ob eine neue Version der App verfügbar ist."
                        )
                ) {
                    Text(
                        text = if (state is UpdateUi.Checking) "Suche läuft…" else "Nach Update suchen",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            FilledTonalButton(
                onClick = grey.second,
                modifier = Modifier
                    .widthIn(max = maxButton)
                    .focusRequester(greyFocus)
                    .onFocusChanged { noteFocus(1, it.isFocused || it.hasFocus) }
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(grey.first, greyHint)
            ) {
                Text(grey.first, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            if (state is UpdateUi.Blocked) {
                FilledTonalButton(
                    onClick = { Updater.openInstallPermission(context) },
                    modifier = Modifier
                        .widthIn(max = maxButton)
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint(
                            "Zu den Einstellungen",
                            "Öffnet die Android-Einstellungen für die Installation von Apps."
                        )
                ) {
                    Text(
                        "Zu den Einstellungen",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    TvTextField(
        value = repo,
        onValueChange = { repo = it },
        label = "GitHub: name/repo",
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    )

    Text(
        text = "Automatische Prüfung",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    ChipRow(
        labels = listOf("An", "Aus"),
        selected = if (settings.autoUpdateCheck) 0 else 1,
        onSelect = { index ->
            scope.launch { store.setAutoUpdateCheck(index == 0) }
        },
        hint = { index, _ ->
            if (index == 0) "Prüft beim Start, bei Rückkehr in die App und regelmäßig auf neue Versionen."
            else "Prüft nicht von selbst. Der Knopf zum Prüfen der Updates funktioniert weiter."
        }
    )
    Text(
        text = "Bei An prüft die App beim Start, bei Rückkehr in die App und " +
            "regelmäßig. " +
            if (isTv) "Der Knopf prüft immer, auch bei Aus."
            else "Der Knopf oben prüft immer, auch bei Aus.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    if (lastResult.isNotBlank()) {
        Hint("Letzte automatische Prüfung: $lastResult")
    }

    Text(
        text = "Update im Hintergrund laden",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    ChipRow(
        labels = listOf("An", "Aus"),
        selected = if (settings.updatePreload) 0 else 1,
        onSelect = { index ->
            scope.launch { store.setUpdatePreload(index == 0) }
        },
        hint = { index, _ ->
            if (index == 0) "Lädt eine neue Version still im Hintergrund, solange die App offen " +
                "ist und eine Verbindung ohne Datenlimit anliegt."
            else "Lädt Updates nicht im Voraus. Der Update-Dialog lädt sie erst auf Wunsch."
        }
    )
    Text(
        text = "Bei An lädt die App eine neue Version still, solange sie offen ist und " +
            "eine Verbindung ohne Datenlimit anliegt (meist WLAN). Der Update-Dialog " +
            "zeigt dann „Update bereit“ und installiert sofort. Über mobile Daten " +
            "wird nichts geladen.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )

    when (val s = state) {
        is UpdateUi.Downloading -> {
            LinearProgressIndicator(
                progress = { s.percent / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }
        is UpdateUi.Available -> {
            val notes = ReleaseNotes.summaryText(s.release.notes)
            val skipped = settings.skippedVersion == s.release.tag
            Hint(
                buildString {
                    append("Neue Version ${s.release.tag} auf GitHub.")
                    if (skipped) append(" Diese Version wurde übersprungen. Update ist weiter möglich.")
                    if (notes.isNotEmpty()) append("\n").append(notes)
                }
            )
        }
        is UpdateUi.UpToDate -> Hint("Die App ist aktuell.")
        is UpdateUi.Ready -> Hint(
            "Der Installer ist geöffnet. Bestätige dort das Update. " +
                "Danach startet die App in der neuen Version."
        )
        is UpdateUi.Blocked -> Hint(
            "Der Fire TV muss Apps aus unbekannten Quellen erlauben. " +
                "Weg: Einstellungen → My Fire TV → Developer Options → " +
                "Apps from Unknown Sources. Danach hier auf Installieren tippen."
        )
        is UpdateUi.Failed -> Hint(s.message)
        else -> Unit
    }

    // The installed version stays visible in every state and on every layout.
    Text(
        text = "Installiert: $currentVersion",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Text(
        text = "Die App lädt den neuesten Build aus einem GitHub-Release und " +
            "startet den Installer.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 0.dp, bottom = 4.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    )
}

/** Steps of the install dialog that opens when the automatic check finds a release. */
private sealed interface InstallUi {
    data object Idle : InstallUi
    data class Available(val file: File) : InstallUi
    data class Downloading(val percent: Int) : InstallUi
    data class Blocked(val file: File) : InstallUi
    data class Ready(val file: File) : InstallUi
    data class Failed(
        val message: String,
        val retryDownload: Boolean = true,
        val installFile: File? = null
    ) : InstallUi
}

/**
 * Shown when the automatic update check finds a newer release. It loads the APK
 * and starts the installer right away, without a detour through the settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateDialog(
    release: UpdateRelease,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onInstallStarted: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    val scope = rememberCoroutineScope()
    var state by remember(release.tag) { mutableStateOf<InstallUi>(InstallUi.Idle) }
    val busy = state is InstallUi.Downloading
    var installChecking by remember(release.tag) { mutableStateOf(false) }
    val primaryFocus = remember { FocusRequester() }
    val summary = remember(release.tag, release.notes) { ReleaseNotes.summary(release.notes) }
    val preloadedTag by app.preloadedUpdate.collectAsState()

    // An APK that was loaded in the background opens the installer at once.
    // The preload state wakes this check when the download finishes while the
    // dialog is already open.
    LaunchedEffect(release.tag, preloadedTag) {
        if (state is InstallUi.Idle) {
            val cached = withContext(Dispatchers.IO) { Updater.cachedApk(context, release) }
            if (cached != null && state is InstallUi.Idle) state = InstallUi.Available(cached)
        }
    }

    fun failText(t: Throwable, fallback: String): String =
        if (t is UpdateError) t.message ?: fallback else Errors.message(t)

    fun start(file: File) {
        if (installChecking) return
        installChecking = true
        scope.launch {
            try {
                when (checkInstall(context, file)) {
                    InstallCheck.WrongSignature -> {
                        state = InstallUi.Failed(
                            WRONG_SIGNATURE_MESSAGE,
                            retryDownload = false
                        )
                        return@launch
                    }
                    InstallCheck.NotAllowed -> {
                        state = InstallUi.Blocked(file)
                        return@launch
                    }
                    InstallCheck.Ok -> Unit
                }
                // Start the installer before the dialog closes, like the update in
                // Streamflix. The dialog closes right after the installer is open.
                runCatching { Updater.install(context, file) }
                    .onSuccess { onInstallStarted() }
                    .onFailure { error ->
                        Diagnose.record("Update", error)
                        state = InstallUi.Failed(
                            error.message ?: "Installer nicht gestartet",
                            retryDownload = false,
                            installFile = file
                        )
                    }
            } finally {
                installChecking = false
            }
        }
    }

    fun load() {
        if (state is InstallUi.Downloading || state is InstallUi.Ready) return
        state = InstallUi.Downloading(0)
        scope.launch {
            try {
                val file = app.updateApk(release, onProgress = { percent ->
                    state = InstallUi.Downloading(percent)
                })
                start(file)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Update", t)
                state = InstallUi.Failed(failText(t, "Update fehlgeschlagen"))
            }
        }
    }

    // The remote needs a target when the dialog opens and when the buttons
    // change after a status message.
    LaunchedEffect(state) {
        if (!busy) {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { primaryFocus.requestFocus() }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onLater() },
        // Own width and height limits, so the dialog fits small screens and TV
        // screens alike and never runs past the screen edge.
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // The content stays smaller than the screen, so a tap outside still
        // closes the dialog and the window is centred on every screen size.
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val maxDialogWidth = minOf(520.dp, maxWidth * 0.92f)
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
                        text = "Neue Version ${release.tag} ist da.",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    // The summary and the status scroll when the screen is
                    // short. The title and the buttons stay in view, so a
                    // remote always has a target.
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (summary.isNotEmpty()) {
                            ReleaseSummary(
                                lines = summary,
                                modifier = Modifier.padding(top = 14.dp)
                            )
                        }
                        when (val s = state) {
                            InstallUi.Idle -> Unit
                            is InstallUi.Available -> DialogHint(
                                "Update bereit. Installieren öffnet direkt den Installer."
                            )
                            is InstallUi.Downloading -> {
                                Text(
                                    text = "Update wird geladen … ${s.percent} %",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 12.dp)
                                )
                                LinearProgressIndicator(
                                    progress = { s.percent / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                )
                            }
                            is InstallUi.Blocked -> DialogHint(
                                "Der Fire TV muss Apps aus unbekannten Quellen erlauben. " +
                                    "Weg: Einstellungen → My Fire TV → Developer Options → " +
                                    "Apps from Unknown Sources. Danach hier auf Installieren tippen."
                            )
                            is InstallUi.Ready -> DialogHint(
                                "Der Installer ist geöffnet. Bestätige dort das Update. " +
                                    "Danach startet die App in der neuen Version."
                            )
                            is InstallUi.Failed -> DialogHint(s.message)
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        when (val s = state) {
                            InstallUi.Idle -> {
                                Button(
                                    onClick = { load() },
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRequester(primaryFocus)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Jetzt installieren",
                                            "Lädt das Update herunter und startet die Installation."
                                        )
                                ) {
                                    Text(
                                        "Jetzt installieren",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onLater,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                        "Später",
                                        "Blendet den Hinweis aus. In 24 Stunden fragt Nova wieder nach dem Update."
                                    )
                                ) {
                                    Text(
                                        "Später",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onSkip,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Überspringen",
                                            "Überspringt diese Version. Sie wird nicht wieder angeboten."
                                        )
                                ) {
                                    Text(
                                        "Überspringen",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            is InstallUi.Available -> {
                                Button(
                                    onClick = { start(s.file) },
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRequester(primaryFocus)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Installieren",
                                            "Startet die Installation der heruntergeladenen Datei."
                                        )
                                ) {
                                    Text(
                                        "Installieren",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onLater,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                        "Später",
                                        "Blendet den Hinweis aus. In 24 Stunden fragt Nova wieder nach dem Update."
                                    )
                                ) {
                                    Text(
                                        "Später",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onSkip,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Überspringen",
                                            "Überspringt diese Version. Sie wird nicht wieder angeboten."
                                        )
                                ) {
                                    Text(
                                        "Überspringen",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            is InstallUi.Downloading -> {
                                // Stays enabled, so the remote keeps its focus.
                                FilledTonalButton(
                                    onClick = {},
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint("Bitte warten", "Das Update wird noch heruntergeladen.")
                                ) {
                                    Text(
                                        "Bitte warten …",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            is InstallUi.Blocked -> {
                                Button(
                                    onClick = { start(s.file) },
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRequester(primaryFocus)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Installieren",
                                            "Startet die Installation der heruntergeladenen Datei."
                                        )
                                ) {
                                    Text(
                                        "Installieren",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { Updater.openInstallPermission(context) },
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Zu den Einstellungen",
                                            "Öffnet die Android-Einstellungen, damit Nova Updates installieren darf."
                                        )
                                ) {
                                    Text(
                                        "Zu den Einstellungen",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onLater,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                        "Später",
                                        "Blendet den Hinweis aus. In 24 Stunden fragt Nova wieder nach dem Update."
                                    )
                                ) {
                                    Text(
                                        "Später",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            is InstallUi.Ready -> {
                                Button(
                                    onClick = onLater,
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRequester(primaryFocus)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            "Schließen",
                                            "Schließt den Dialog. Der Installer führt die Installation weiter."
                                        )
                                ) {
                                    Text(
                                        "Schließen",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            is InstallUi.Failed -> {
                                val canRetry = s.retryDownload || s.installFile != null
                                Button(
                                    onClick = {
                                        when {
                                            s.installFile != null -> start(s.installFile)
                                            s.retryDownload -> load()
                                            else -> onLater()
                                        }
                                    },
                                    modifier = Modifier
                                        .widthIn(max = maxButtonWidth)
                                        .focusRequester(primaryFocus)
                                        .focusRing(RoundedCornerShape(24.dp))
                                        .buttonHint(
                                            if (canRetry) "Erneut versuchen" else "Schließen",
                                            if (canRetry) "Wiederholt den Schritt, der fehlgeschlagen ist."
                                            else "Schließt den Dialog. Das Update wird nicht installiert."
                                        )
                                ) {
                                    Text(
                                        if (canRetry) "Erneut versuchen" else "Schließen",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (canRetry) {
                                    FilledTonalButton(
                                        onClick = onLater,
                                        modifier = Modifier
                                            .widthIn(max = maxButtonWidth)
                                            .focusRing(RoundedCornerShape(24.dp))
                                            .buttonHint(
                                                "Später",
                                                "Blendet den Hinweis aus. In 24 Stunden fragt Nova wieder nach dem Update."
                                            )
                                    ) {
                                        Text(
                                            "Später",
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
        }
    }
}

@Composable
private fun ReleaseSummary(lines: List<ReleaseNoteLine>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Neuerungen",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            lines.forEach { line ->
                if (line.bullet) {
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Text(
                            text = line.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun DialogHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
    )
}
