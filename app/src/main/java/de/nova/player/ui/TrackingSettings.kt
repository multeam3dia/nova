package de.nova.player.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.nova.player.NovaApp
import de.nova.player.data.LibraryStore
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.metadata.MdbListOAuth
import de.nova.player.tracking.AnimeTrackingMode
import de.nova.player.tracking.SimklOAuth
import de.nova.player.tracking.TrackingConflict
import de.nova.player.tracking.TrackingErrors
import de.nova.player.tracking.TrackingSelection
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingSettingsLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Suppress("UNUSED_PARAMETER")
@Composable
fun TrackingSettings(
    app: NovaApp,
    store: SettingsStore,
    library: LibraryStore,
    settings: Settings
) {
    val scope = rememberCoroutineScope()

    SectionTitle("Tracking")
    TrackingSwitchRow(
        label = "Tracking",
        checked = settings.trackingEnabled,
        onChange = { scope.launch { store.setTrackingEnabled(it) } }
    )
    if (!settings.trackingEnabled) {
        TrackingHint(
            "Tracking ist aus. Es werden keine Daten an Dienste gesendet oder von dort gelesen. " +
                "Offene Meldungen bleiben gespeichert."
        )
        return
    }
    TrackingSettingsOn(app, store, settings)
}

@Composable
private fun TrackingSettingsOn(
    app: NovaApp,
    store: SettingsStore,
    settings: Settings
) {
    val profile = settings.profile
    val scope = rememberCoroutineScope()
    val connected = settings.trackingConnectedServices
    val pending by app.tracking.pendingCount(profile).collectAsState(initial = 0)
    val conflicts by app.tracking.conflicts(profile).collectAsState(initial = emptyList())
    val reports by app.tracking.reports(profile).collectAsState(initial = emptyList())

    var syncing by remember(profile) { mutableStateOf(false) }
    var syncNote by remember(profile) { mutableStateOf<String?>(null) }

    TrackingDivider()
    SimklAccountCard(app, profile, settings)
    TrackingDivider()
    MdbListAccountCard(app, profile, settings)
    TrackingDivider()
    MalAccountCard(app, profile, settings)

    TrackingDivider()
    SectionTitle("Importquelle Simkl/MDBList")
    val importChoices = TrackingSettingsLogic.importServices(connected)
    val storedImport = parseImportService(settings.trackingImportService)
    val effectiveImport = when {
        importChoices.size == 1 -> importChoices.single()
        importChoices.size > 1 -> storedImport?.takeIf { it in importChoices }
        else -> null
    }
    when {
        importChoices.isEmpty() -> TrackingHint("Kein Dienst verbunden.")
        else -> {
            TrackingChipRow(
                labels = importChoices.map { serviceLabel(it) },
                selected = { index -> importChoices.getOrNull(index) == effectiveImport },
                onSelect = { index ->
                    val service = importChoices.getOrNull(index) ?: return@TrackingChipRow
                    if (importChoices.size > 1) {
                        scope.launch { store.setTrackingImportService(service.name) }
                    }
                }
            )
            if (importChoices.size > 1 && storedImport !in importChoices) {
                TrackingHint("Bitte eine Importquelle wählen.")
            }
        }
    }

    TrackingDivider()
    SectionTitle("Anime")
    val animeMode = parseAnimeMode(settings.trackingAnimeMode)
    val malConnected = TrackingService.MAL in connected
    TrackingChipRow(
        labels = listOf("Über MAL", "Über Simkl/MDBList"),
        selected = { index ->
            if (index == 0) animeMode == AnimeTrackingMode.MAL
            else animeMode == AnimeTrackingMode.SIMKL_MDBLIST
        },
        enabled = { index -> index != 0 || malConnected },
        onSelect = { index ->
            scope.launch {
                store.setTrackingAnimeMode(
                    if (index == 0) AnimeTrackingMode.MAL.name else AnimeTrackingMode.SIMKL_MDBLIST.name
                )
            }
        }
    )

    TrackingDivider()
    SectionTitle("Abgleich")
    TrackingSwitchRow(
        label = "Parallel an weitere Dienste senden",
        checked = settings.trackingParallelEnabled,
        onChange = { scope.launch { store.setTrackingParallelEnabled(it) } }
    )
    if (settings.trackingParallelEnabled) {
        val targetServices = listOf(
            TrackingService.SIMKL,
            TrackingService.MDBLIST,
            TrackingService.MAL
        ).filter { it in connected }
        if (targetServices.isEmpty()) {
            TrackingHint("Kein Dienst verbunden.")
        } else {
            val selectedTargets = parseParallelTargets(settings.trackingParallelTargets)
            TrackingChipRow(
                labels = targetServices.map {
                    if (it == TrackingService.MAL) "MAL (nur Anime)" else serviceLabel(it)
                },
                selected = { index -> targetServices.getOrNull(index) in selectedTargets },
                onSelect = { index ->
                    val service = targetServices.getOrNull(index) ?: return@TrackingChipRow
                    val next = if (service in selectedTargets) {
                        selectedTargets - service
                    } else {
                        selectedTargets + service
                    }
                    scope.launch {
                        store.setTrackingParallelTargets(next.joinToString(",") { it.name })
                    }
                }
            )
        }
    }
    TrackingSwitchRow(
        label = "Automatisch abgleichen",
        checked = settings.trackingAutoSync,
        onChange = { scope.launch { store.setTrackingAutoSync(it) } }
    )
    TrackingSwitchRow(
        label = "Pausenstände übertragen",
        checked = settings.trackingPlaybackProgress,
        onChange = { scope.launch { store.setTrackingPlaybackProgress(it) } }
    )
    TrackingHint("MAL hat keinen Pausenstand.")

    val plan = TrackingSelection.plan(settings.trackingConfig())
    FilledTonalButton(
        onClick = {
            if (!settings.trackingEnabled || !plan.active) {
                syncNote = "Kein Dienst verbunden."
            } else if (!syncing) {
                syncing = true
                syncNote = null
                scope.launch {
                    try {
                        val report = app.tracking.syncNow(profile)
                        val lines = TrackingSettingsLogic.reportLines(report.services) +
                            report.services.mapNotNull { serviceReport ->
                                serviceReport.error?.takeIf { it.isNotBlank() }?.let { error ->
                                    TrackingErrors.publicMessage(serviceReport.service, error)
                                }
                            }
                        syncNote = if (lines.isEmpty()) "Abgleich abgeschlossen."
                        else lines.joinToString("\n")
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        syncNote = "Abgleich fehlgeschlagen."
                    } finally {
                        syncing = false
                    }
                }
            }
        },
        enabled = !syncing,
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .focusRing(RoundedCornerShape(24.dp))
    ) { Text("Jetzt abgleichen", maxLines = 1, softWrap = false) }
    if (syncing) TrackingHint("Abgleich läuft …")
    syncNote?.let { TrackingHint(it) }

    TrackingDivider()
    SectionTitle("Status")
    TrackingHint("Offene Meldungen: $pending")
    conflicts.forEach { conflict ->
        ConflictRow(conflict) { chooseLocal ->
            scope.launch { app.tracking.resolveConflict(profile, conflict.id, chooseLocal) }
        }
    }
    TrackingSettingsLogic.reportLines(reports).forEach { TrackingHint(it) }
    reports.forEach { report ->
        report.error?.takeIf { it.isNotBlank() }?.let { error ->
            TrackingHint(TrackingErrors.publicMessage(report.service, error))
        }
    }

    TrackingDivider()
    TrackingHint("Zugangsdaten bleiben auf diesem Gerät und sind nicht in der Sicherung.")
}

@Composable
private fun SimklAccountCard(
    app: NovaApp,
    profile: String,
    settings: Settings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connected = TrackingService.SIMKL in settings.trackingConnectedServices
    val configured = app.tracking.serviceConfigured(TrackingService.SIMKL)
    var device by remember(profile) { mutableStateOf<SimklOAuth.DeviceCode?>(null) }
    var note by remember(profile) { mutableStateOf<String?>(null) }
    var pollJob by remember(profile) { mutableStateOf<Job?>(null) }
    var starting by remember(profile) { mutableStateOf(false) }

    DisposableEffect(profile) {
        onDispose { pollJob?.cancel() }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
        device = null
    }

    AccountHeader(
        service = TrackingService.SIMKL,
        status = TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, connected, configured)
    )
    if (!connected && device == null) {
        FilledTonalButton(
            onClick = {
                if (!TrackingSettingsLogic.connectEnabled(device != null, starting)) {
                    return@FilledTonalButton
                }
                starting = true
                note = null
                scope.launch {
                    try {
                        val started = app.tracking.startSimklDevice()
                        if (started == null) {
                            note = "Client-ID fehlt"
                            return@launch
                        }
                        device = started
                        runCatching {
                            val uri = started.verificationUriComplete ?: started.verificationUri
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                        }
                        pollJob?.cancel()
                        pollJob = scope.launch {
                            var wait = started.interval.coerceAtLeast(1)
                            while (true) {
                                delay(wait * 1000L)
                                when (val result = app.tracking.pollSimkl(started.deviceCode, wait)) {
                                    is SimklOAuth.PollResult.Pending -> {
                                        wait = result.interval.coerceAtLeast(1)
                                    }
                                    is SimklOAuth.PollResult.Approved -> {
                                        app.tracking.saveSimklTokens(profile, result.tokens)
                                        device = null
                                        note = null
                                        pollJob = null
                                        break
                                    }
                                    SimklOAuth.PollResult.Denied, SimklOAuth.PollResult.Expired -> {
                                        note = "Anmeldung nicht abgeschlossen."
                                        device = null
                                        pollJob = null
                                        break
                                    }
                                    null -> {
                                        note = "Anmeldung nicht abgeschlossen."
                                        device = null
                                        pollJob = null
                                        break
                                    }
                                }
                            }
                        }
                    } finally {
                        starting = false
                    }
                }
            },
            enabled = TrackingSettingsLogic.connectEnabled(device != null, starting),
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Mit Simkl verbinden", maxLines = 1, softWrap = false) }
    }
    device?.let { code ->
        val uri = code.verificationUriComplete ?: code.verificationUri
        TrackingHint("Browser öffnen und Code eingeben:")
        SelectionContainer {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                Text(uri, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = code.userCode,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        FilledTonalButton(
            onClick = { stopPolling() },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Abbrechen", maxLines = 1, softWrap = false) }
    }
    if (connected) {
        FilledTonalButton(
            onClick = {
                stopPolling()
                scope.launch { app.tracking.disconnect(profile, TrackingService.SIMKL) }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Abmelden", maxLines = 1, softWrap = false) }
    }
    note?.let { TrackingHint(it) }
}

@Composable
private fun MdbListAccountCard(
    app: NovaApp,
    profile: String,
    settings: Settings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connected = TrackingService.MDBLIST in settings.trackingConnectedServices
    val configured = app.tracking.serviceConfigured(TrackingService.MDBLIST)
    val metadataOAuth = settings.mdbListAccessToken.isNotBlank() ||
        settings.mdbListRefreshToken.isNotBlank()
    val trackingOAuth = settings.trackingMdbListAccessToken.isNotBlank() ||
        settings.trackingMdbListRefreshToken.isNotBlank()
    var device by remember(profile) { mutableStateOf<MdbListOAuth.DeviceCode?>(null) }
    var note by remember(profile) { mutableStateOf<String?>(null) }
    var key by remember(profile) { mutableStateOf("") }
    var pollJob by remember(profile) { mutableStateOf<Job?>(null) }
    var starting by remember(profile) { mutableStateOf(false) }

    DisposableEffect(profile) {
        onDispose { pollJob?.cancel() }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
        device = null
    }

    AccountHeader(
        service = TrackingService.MDBLIST,
        status = TrackingSettingsLogic.accountStatus(TrackingService.MDBLIST, connected, configured)
    )
    TrackingHint(
        "Tracking braucht dein eigenes MDBList-Konto. Der eingebaute Schlüssel wird dafür nicht verwendet."
    )
    if (metadataOAuth && !trackingOAuth) {
        FilledTonalButton(
            onClick = {
                scope.launch {
                    val ok = app.tracking.copyMdbListOAuth(profile)
                    if (!ok) note = "Keine Metadaten-Anmeldung vorhanden."
                }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Eigenes MDBList-OAuth für Tracking übernehmen") }
    }
    if (!connected && device == null) {
        FilledTonalButton(
            onClick = {
                if (!TrackingSettingsLogic.connectEnabled(device != null, starting)) {
                    return@FilledTonalButton
                }
                starting = true
                note = null
                scope.launch {
                    try {
                        val started = app.tracking.startMdbListDevice()
                        if (started == null) {
                            note = "Client-ID fehlt"
                            return@launch
                        }
                        device = started
                        runCatching {
                            val uri = started.verificationUriComplete ?: started.verificationUri
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                        }
                        pollJob?.cancel()
                        pollJob = scope.launch {
                            var wait = started.interval.coerceAtLeast(1)
                            while (true) {
                                delay(wait * 1000L)
                                when (val result = app.tracking.pollMdbList(started.deviceCode, wait)) {
                                    is MdbListOAuth.PollResult.Pending -> {
                                        wait = result.interval.coerceAtLeast(1)
                                    }
                                    is MdbListOAuth.PollResult.Approved -> {
                                        app.tracking.saveMdbListTokens(profile, result.tokens)
                                        device = null
                                        note = null
                                        pollJob = null
                                        break
                                    }
                                    MdbListOAuth.PollResult.Denied,
                                    MdbListOAuth.PollResult.Expired -> {
                                        note = "Anmeldung nicht abgeschlossen."
                                        device = null
                                        pollJob = null
                                        break
                                    }
                                    null -> {
                                        note = "Anmeldung nicht abgeschlossen."
                                        device = null
                                        pollJob = null
                                        break
                                    }
                                }
                            }
                        }
                    } finally {
                        starting = false
                    }
                }
            },
            enabled = TrackingSettingsLogic.connectEnabled(device != null, starting),
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Mit MDBList verbinden", maxLines = 1, softWrap = false) }
    }
    device?.let { code ->
        val uri = code.verificationUriComplete ?: code.verificationUri
        TrackingHint("Browser öffnen und Code eingeben:")
        SelectionContainer {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                Text(uri, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = code.userCode,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        FilledTonalButton(
            onClick = { stopPolling() },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Abbrechen", maxLines = 1, softWrap = false) }
    }
    TvTextField(
        value = key,
        onValueChange = { key = it },
        label = "Eigener MDBList-Schlüssel",
        secret = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    )
    FilledTonalButton(
        onClick = {
            scope.launch {
                app.tracking.saveMdbListKey(profile, key)
                key = ""
            }
        },
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .focusRing(RoundedCornerShape(24.dp))
    ) { Text("Schlüssel speichern", maxLines = 1, softWrap = false) }
    if (connected) {
        FilledTonalButton(
            onClick = {
                stopPolling()
                scope.launch { app.tracking.disconnect(profile, TrackingService.MDBLIST) }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Abmelden", maxLines = 1, softWrap = false) }
    }
    note?.let { TrackingHint(it) }
}

@Composable
private fun MalAccountCard(
    app: NovaApp,
    profile: String,
    settings: Settings
) {
    val scope = rememberCoroutineScope()
    val connected = TrackingService.MAL in settings.trackingConnectedServices
    val configured = app.tracking.serviceConfigured(TrackingService.MAL)
    var authUrl by remember(profile) { mutableStateOf<String?>(null) }
    var pasted by remember(profile) { mutableStateOf("") }
    var note by remember(profile) { mutableStateOf<String?>(null) }

    AccountHeader(
        service = TrackingService.MAL,
        status = TrackingSettingsLogic.accountStatus(TrackingService.MAL, connected, configured)
    )
    TrackingHint("MAL kann keinen Pausenstand speichern und hat keinen Gerätecode.")
    if (!connected) {
        FilledTonalButton(
            onClick = {
                note = null
                scope.launch {
                    val request = app.tracking.startMalAuth(profile)
                    if (request == null) {
                        note = "Client-ID fehlt"
                    } else {
                        authUrl = request.url
                        pasted = ""
                    }
                }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Mit MAL verbinden", maxLines = 1, softWrap = false) }
    }
    authUrl?.let { url ->
        SelectionContainer {
            Text(
                text = url,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }
        TvTextField(
            value = pasted,
            onValueChange = { pasted = it },
            label = "Redirect-URL oder Code einfügen",
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
        )
        FilledTonalButton(
            onClick = {
                if (pasted.isBlank()) {
                    note = "Anmeldung nicht abgeschlossen."
                } else {
                    scope.launch {
                        val ok = app.tracking.completeMalAuth(profile, pasted)
                        if (ok) {
                            authUrl = null
                            pasted = ""
                            note = null
                        } else {
                            note = "Anmeldung nicht abgeschlossen."
                        }
                    }
                }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Abschließen", maxLines = 1, softWrap = false) }
    }
    if (connected) {
        FilledTonalButton(
            onClick = {
                authUrl = null
                pasted = ""
                scope.launch { app.tracking.disconnect(profile, TrackingService.MAL) }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
        ) { Text("Abmelden", maxLines = 1, softWrap = false) }
    }
    note?.let { TrackingHint(it) }
}

@Composable
private fun AccountHeader(service: TrackingService, status: String) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        Text(
            text = serviceLabel(service),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

@Composable
private fun ConflictRow(conflict: TrackingConflict, onResolve: (Boolean) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = "${serviceLabel(conflict.service)} · ${conflict.field}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Schlüssel: ${conflict.mediaKey?.wire() ?: "Status"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Lokal: ${conflict.localValue}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Remote: ${conflict.remoteValue}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = { onResolve(true) },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Lokal", maxLines = 1, softWrap = false) }
            FilledTonalButton(
                onClick = { onResolve(false) },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Remote", maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun TrackingSwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = Modifier.focusRing(CircleShape)
        )
    }
}

@Composable
private fun TrackingChipRow(
    labels: List<String>,
    selected: (Int) -> Boolean,
    enabled: (Int) -> Boolean = { true },
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEachIndexed { index, label ->
            FilterChip(
                selected = selected(index),
                onClick = { onSelect(index) },
                enabled = enabled(index),
                label = { Text(label) },
                modifier = Modifier.focusRing(CircleShape)
            )
        }
    }
}

@Composable
private fun TrackingHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
}

@Composable
private fun TrackingDivider() {
    Divider(Modifier.padding(vertical = 8.dp))
}

private fun serviceLabel(service: TrackingService): String = when (service) {
    TrackingService.SIMKL -> "Simkl"
    TrackingService.MDBLIST -> "MDBList"
    TrackingService.MAL -> "MAL"
}

private fun parseImportService(raw: String): TrackingService? =
    raw.trim().takeIf { it == TrackingService.SIMKL.name || it == TrackingService.MDBLIST.name }
        ?.let { TrackingService.valueOf(it) }

private fun parseAnimeMode(raw: String): AnimeTrackingMode =
    AnimeTrackingMode.entries.firstOrNull { it.name == raw.trim() }
        ?: AnimeTrackingMode.SIMKL_MDBLIST

private fun parseParallelTargets(raw: String): Set<TrackingService> =
    raw.split(",")
        .map { it.trim() }
        .mapNotNull { name -> TrackingService.entries.firstOrNull { it.name == name } }
        .toSet()
