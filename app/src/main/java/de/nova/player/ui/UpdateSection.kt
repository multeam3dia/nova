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
import androidx.compose.material3.OutlinedTextField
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
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.update.UpdateRelease
import de.nova.player.update.Updater
import de.nova.player.update.Version
import kotlinx.coroutines.launch
import java.io.File

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data class Available(val release: UpdateRelease) : UpdateUi
    data object UpToDate : UpdateUi
    data class Downloading(val percent: Int) : UpdateUi
    data class Ready(val release: UpdateRelease, val file: File) : UpdateUi
    data class Blocked(val release: UpdateRelease, val file: File) : UpdateUi
    data class Failed(val message: String) : UpdateUi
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
    val busy = state is UpdateUi.Checking || state is UpdateUi.Downloading

    // The button texts change while a check runs. A remote can lose the focus
    // when that happens, so the focus comes back here when the check is done.
    val checkFocus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        if (restoreFocus && !busy) {
            restoreFocus = false
            if (hadFocus) {
                withFrameNanos { }
                runCatching { checkFocus.requestFocus() }
            }
        }
    }

    fun installFile(file: File, release: UpdateRelease) {
        if (!Updater.signaturesMatch(context, file)) {
            state = UpdateUi.Failed(
                "Die neue APK ist mit einem anderen Schlüssel signiert. " +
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
            .onFailure { state = UpdateUi.Failed(it.message ?: "Installer nicht gestartet") }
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
                state = UpdateUi.Failed(t.message ?: "Update fehlgeschlagen")
            }
        }
    }

    fun check() {
        scope.launch {
            state = UpdateUi.Checking
            restoreFocus = true
            val clean = repo.trim()
            runCatching { store.setUpdateRepo(clean) }
            try {
                val release = Updater.latest(clean)
                state = if (Version.isNewer(release.tag, currentVersion)) {
                    UpdateUi.Available(release)
                } else {
                    UpdateUi.UpToDate
                }
            } catch (t: Throwable) {
                state = UpdateUi.Failed(t.message ?: "Update-Prüfung fehlgeschlagen")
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
                .onFocusChanged { if (it.isFocused) hadFocus = true }
                .focusRing(RoundedCornerShape(24.dp))
        ) {
            Text(
                text = if (state is UpdateUi.Checking) "Suche läuft…" else "Nach Update suchen",
                maxLines = 1,
                softWrap = false
            )
        }
        // One grey button for all states, at the same place and from the same
        // call site. Only the text and the action change. So the button never
        // disappears under the remote and the focus stays on it.
        val action: Pair<String, () -> Unit>? = when (val s = state) {
            is UpdateUi.Available -> "Laden und installieren" to { load(s.release) }
            // A click during the download does nothing, but the button stays
            // enabled so the remote keeps its focus.
            is UpdateUi.Downloading -> "Lädt … ${s.percent} %" to {}
            is UpdateUi.Blocked -> "Installieren" to { installFile(s.file, s.release) }
            is UpdateUi.Ready -> "Installieren" to { installFile(s.file, s.release) }
            is UpdateUi.Failed -> "Erneut versuchen" to { check() }
            else -> null
        }
        if (action != null) {
            FilledTonalButton(
                onClick = action.second,
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text(action.first, maxLines = 1, softWrap = false) }
        }
        if (state is UpdateUi.Blocked) {
            FilledTonalButton(
                onClick = { Updater.openInstallPermission(context) },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Zu den Einstellungen", maxLines = 1, softWrap = false) }
        }
    }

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
        is UpdateUi.Available -> Hint("Neue Version ${s.release.tag} auf GitHub.")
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
