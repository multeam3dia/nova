package de.nova.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.nova.player.data.BackupLogic
import de.nova.player.data.Diagnose
import de.nova.player.data.applyBackupToProfile
import de.nova.player.data.LibraryStore
import de.nova.player.data.Profiles
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.pair.PairClient
import de.nova.player.pair.PairHost
import de.nova.player.pair.PairProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Moves watchlist, progress and settings to the other device in the same WLAN,
 * without an account or a server. The TV waits with a one-time code, the phone
 * finds it by the UDP beacon and uploads the normal backup.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PairSection(store: SettingsStore, settings: Settings, library: LibraryStore) {
    val isTv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    val listLabel = settings.savedList.label
    var busy by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var host by remember { mutableStateOf<PairHost?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            job = null
            host?.stop()
            host = null
        }
    }

    SectionTitle("Übertragung")
    Text(
        text = "Überträgt $listLabel, Fortschritt und Einstellungen des Profils " +
            "„${Profiles.label(settings.profile)}“ im gleichen WLAN auf ein anderes Gerät mit Nova. " +
            "Zugangsdaten und Schlüssel bleiben auf diesem Gerät.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Text(
        text = if (isTv) {
            "Am Handy „Ans TV senden“ wählen. Der Code gilt nur für diese Übertragung."
        } else {
            "Am TV zuerst „Vom Handy empfangen“ starten."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val shownCode = code
    if (shownCode != null) {
        Text(
            text = "Code: $shownCode",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        if (isTv) {
            FilledTonalButton(
                onClick = {
                    if (busy) return@FilledTonalButton
                    val pairCode = PairProtocol.newCode()
                    code = pairCode
                    busy = true
                    status = "Warte auf Handy im gleichen WLAN …"
                    Diagnose.log("Übertragung", "TV wartet auf Handy")
                    val created = PairHost(
                        code = pairCode,
                        onImport = { backup -> applyBackupToProfile(library, store, backup) },
                        onDone = { message, ok ->
                            Diagnose.log(
                                "Übertragung",
                                if (ok) "TV hat Daten übernommen" else "TV: $message"
                            )
                            scope.launch {
                                busy = false
                                code = null
                                host = null
                                status = message
                            }
                        }
                    )
                    host = created
                    job = scope.launch {
                        try {
                            created.serve()
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            Diagnose.record("Übertragung", t)
                            busy = false
                            code = null
                            host = null
                            status = "Übertragung fehlgeschlagen."
                        }
                    }
                },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Vom Handy empfangen",
                        "Zeigt einen Code an und wartet auf $listLabel, Fortschritt und Einstellungen vom Handy."
                    )
            ) {
                Text(if (busy) "Warte auf Handy …" else "Vom Handy empfangen", maxLines = 1, softWrap = false)
            }
        } else {
            FilledTonalButton(
                onClick = {
                    if (busy) return@FilledTonalButton
                    busy = true
                    status = "Suche TV im WLAN …"
                    val bundle = library.exportBackup(
                        System.currentTimeMillis(),
                        BackupLogic.settingsOf(settings)
                    )
                    job = scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            val running = coroutineContext[Job]
                            PairClient.send(
                                bundle = bundle,
                                onStatus = { text ->
                                    scope.launch { if (busy) status = text }
                                },
                                cancelled = { running?.isActive != true }
                            )
                        }
                        busy = false
                        status = when (result) {
                            PairClient.Result.Sent ->
                                "Fertig. Der TV hat die Daten übernommen."
                            is PairClient.Result.Failed -> result.message
                        }
                        Diagnose.log(
                            "Übertragung",
                            when (result) {
                                PairClient.Result.Sent -> "Handy hat an TV gesendet"
                                is PairClient.Result.Failed -> "Handy: ${result.message}"
                            }
                        )
                    }
                },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Ans TV senden",
                        "Sucht den TV im gleichen WLAN und sendet $listLabel, Fortschritt und Einstellungen."
                    )
            ) {
                Text(if (busy) "Suche TV …" else "Ans TV senden", maxLines = 1, softWrap = false)
            }
        }
        if (busy) {
            FilledTonalButton(
                onClick = {
                    job?.cancel()
                    job = null
                    host?.stop()
                    host = null
                    code = null
                    busy = false
                    status = "Abgebrochen."
                },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint("Abbrechen", "Beendet die Übertragung und schließt den Code.")
            ) {
                Text("Abbrechen", maxLines = 1, softWrap = false)
            }
        }
    }
    status?.let { note ->
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
}
