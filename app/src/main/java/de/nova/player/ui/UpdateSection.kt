package de.nova.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.nova.player.NovaApp
import de.nova.player.core.Errors
import de.nova.player.data.Diagnose
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.update.UpdateError
import de.nova.player.update.UpdateRelease
import de.nova.player.update.Updater
import de.nova.player.update.Version
import kotlinx.coroutines.launch
import java.io.File

/** Which step "Erneut versuchen" repeats. */
private enum class Retry { CHECK, DOWNLOAD, INSTALL }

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
fun UpdateSection(store: SettingsStore, currentVersion: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by store.flow.collectAsState(initial = Settings())
    var repo by remember(settings.updateRepo) { mutableStateOf(settings.updateRepo) }
    var state by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }
    var note by remember { mutableStateOf<String?>(null) }
    val busy = state is UpdateUi.Checking || state is UpdateUi.Downloading

    // The texts change while a check or a download runs. A remote can lose the
    // focus when that happens, so the focus comes back to the button that had it.
    val checkFocus = remember { FocusRequester() }
    val greyFocus = remember { FocusRequester() }
    var checkHadFocus by remember { mutableStateOf(false) }
    var greyHadFocus by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        if (!busy) {
            withFrameNanos { }
            if (checkHadFocus) runCatching { checkFocus.requestFocus() }
            else if (greyHadFocus) runCatching { greyFocus.requestFocus() }
        }
    }

    fun failText(t: Throwable, fallback: String): String =
        if (t is UpdateError) t.message ?: fallback else Errors.message(t)

    fun installFile(file: File, release: UpdateRelease) {
        if (!Updater.signaturesMatch(context, file)) {
            Diagnose.log("Update", "Signatur oder Paketname der APK passt nicht")
            state = UpdateUi.Failed(
                "Die neue APK passt nicht zu dieser App (anderer Schlüssel oder Paketname). " +
                    "Sie lässt sich nicht über diese App installieren."
            )
            return
        }
        if (!Updater.canInstall(context)) {
            state = UpdateUi.Blocked(release, file)
            return
        }
        runCatching { Updater.install(context, file) }
            .onSuccess { state = UpdateUi.Ready(release, file) }
            .onFailure { error ->
                Diagnose.record("Update", error)
                state = UpdateUi.Failed(
                    error.message ?: "Installer nicht gestartet",
                    Retry.INSTALL,
                    release,
                    file
                )
            }
    }

    fun load(release: UpdateRelease) {
        scope.launch {
            state = UpdateUi.Downloading(0)
            try {
                val file = Updater.download(context, release) { percent ->
                    state = UpdateUi.Downloading(percent)
                }
                installFile(file, release)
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
            note = null
            val clean = repo.trim()
            runCatching { store.setUpdateRepo(clean) }
            try {
                val release = Updater.latest(clean)
                if (Version.isNewer(release.tag, currentVersion)) {
                    state = UpdateUi.Available(release)
                    if (thenLoad) load(release)
                } else {
                    state = UpdateUi.UpToDate
                }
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

    Text(
        text = "Installiert: $currentVersion. Die App lädt den neuesten Build aus " +
            "einem GitHub-Release und startet den Installer.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    )

    TvTextField(
        value = repo,
        onValueChange = { repo = it },
        label = "GitHub: name/repo",
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    )

    // The grey button is created here in every state, at the same place and
    // from the same call site. Only its text and its action change. So the
    // button never disappears under the remote.
    val grey: Pair<String, () -> Unit> = when (val s = state) {
        UpdateUi.Idle -> "Laden und installieren" to { check(thenLoad = true) }
        UpdateUi.Checking -> "Suche läuft…" to {}
        is UpdateUi.Available -> "Laden und installieren" to { load(s.release) }
        is UpdateUi.Downloading -> "Lädt … ${s.percent} %" to {}
        is UpdateUi.Blocked -> "Installieren" to { installFile(s.file, s.release) }
        is UpdateUi.Ready -> "Installieren" to { installFile(s.file, s.release) }
        UpdateUi.UpToDate -> "Die App ist aktuell" to {}
        is UpdateUi.Failed -> "Erneut versuchen" to {
            when (s.retry) {
                Retry.CHECK -> check()
                Retry.DOWNLOAD -> s.release?.let { load(it) }
                Retry.INSTALL ->
                    if (s.release != null && s.file != null) installFile(s.file, s.release)
                    else check()
            }
        }
    }

    // Three buttons do not fit in one row on a phone, so FlowRow wraps them.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        // The button stays enabled while a check runs, so the remote keeps its
        // focus here. A disabled button would drop the focus.
        Button(
            onClick = { if (!busy) check() },
            modifier = Modifier
                .focusRequester(checkFocus)
                .onFocusChanged { checkHadFocus = it.isFocused }
                .focusRing(RoundedCornerShape(24.dp))
        ) {
            Text(
                text = if (state is UpdateUi.Checking) "Suche läuft…" else "Nach Update suchen",
                maxLines = 1,
                softWrap = false
            )
        }
        FilledTonalButton(
            onClick = grey.second,
            modifier = Modifier
                .focusRequester(greyFocus)
                .onFocusChanged { greyHadFocus = it.isFocused }
                .focusRing(RoundedCornerShape(24.dp))
        ) {
            Text(grey.first, maxLines = 1, softWrap = false)
        }
        if (state is UpdateUi.Blocked) {
            FilledTonalButton(
                onClick = { Updater.openInstallPermission(context) },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Zu den Einstellungen", maxLines = 1, softWrap = false) }
        }
        val available = state as? UpdateUi.Available
        if (available != null) {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        store.setUpdateSnoozeUntil(System.currentTimeMillis() + NovaApp.DAY_MS)
                        note = "24 Stunden kein Hinweis auf dieses Update."
                    }
                },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Später (24 h)", maxLines = 1, softWrap = false) }
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        store.setSkippedVersion(available.release.tag)
                        note = "Version ${available.release.tag} wird nicht mehr vorgeschlagen."
                    }
                },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Version überspringen", maxLines = 1, softWrap = false) }
        }
    }

    note?.let { Hint(it) }

    when (val s = state) {
        is UpdateUi.Downloading -> {
            LinearProgressIndicator(
                progress = { s.percent / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            )
            Hint("Lädt … ${s.percent} %")
        }
        is UpdateUi.Available -> {
            val notes = s.release.notes.trim()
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
