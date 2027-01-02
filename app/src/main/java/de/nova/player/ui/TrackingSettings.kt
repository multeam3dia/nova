package de.nova.player.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.nova.player.NovaApp
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.LibraryStore
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.metadata.MdbListOAuth
import de.nova.player.tracking.AnimeTrackingMode
import de.nova.player.tracking.SimklOAuth
import de.nova.player.tracking.TrackingConflict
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
    settings: Settings,
    onOpenTitle: (String, Kind, SourceId) -> Unit
) {
    val scope = rememberCoroutineScope()

    SectionTitle("Tracking")
    TrackingSwitchRow(
        label = "Tracking",
        checked = settings.trackingEnabled,
        hint = if (settings.trackingEnabled) {
            "Schaltet das Tracking aus. Offene Meldungen bleiben auf dem Gerät."
        } else {
            "Schaltet das Tracking ein. Erst verbundene Dienste bekommen danach Daten."
        },
        onChange = { scope.launch { store.setTrackingEnabled(it) } }
    )
    if (!settings.trackingEnabled) {
        TrackingHint(
            "Tracking ist aus. Es werden keine Daten an Dienste gesendet oder von dort gelesen. " +
                "Offene Meldungen bleiben gespeichert."
        )
        return
    }
    TrackingSettingsOn(app, store, settings, onOpenTitle)
}

@Composable
private fun TrackingSettingsOn(
    app: NovaApp,
    store: SettingsStore,
    settings: Settings,
    onOpenTitle: (String, Kind, SourceId) -> Unit
) {
    val profile = settings.profile
    val scope = rememberCoroutineScope()
    val connected = settings.trackingConnectedServices
    val pending by app.tracking.pendingCount(profile).collectAsState(initial = 0)
    val missingBindings by app.tracking.needsBinding(profile).collectAsState(initial = emptyList())
    val conflicts by app.tracking.conflicts(profile).collectAsState(initial = emptyList())
    val bindings by app.tracking.bindingFlow(profile).collectAsState(initial = emptyList())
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
                hint = { index, label ->
                    val service = importChoices.getOrNull(index)
                    if (service == effectiveImport) {
                        "Dieser Dienst liefert Einträge und Fortschritt für den Abgleich."
                    } else {
                        "Legt fest, dass $label die Importquelle wird. Einträge und Fortschritt kommen dann von dort."
                    }
                },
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
        hint = { index, _ ->
            when {
                index == 0 && !malConnected ->
                    "Braucht ein verbundenes MAL-Konto. Erst dann lassen sich Anime über MAL zählen."
                index == 0 ->
                    "Zählt Anime über MAL. Andere Dienste bekommen Anime-Fortschritte nur, " +
                        "wenn paralleles Senden an ist."
                else ->
                    "Zählt Anime über Simkl und MDBList. MAL bekommt Anime-Fortschritte nur, " +
                        "wenn paralleles Senden an ist."
            }
        },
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
        hint = if (settings.trackingParallelEnabled) {
            "Schaltet das zusätzliche Senden an weitere Dienste aus."
        } else {
            "Sendet Fortschritt zusätzlich an weitere verbundene Dienste, nicht nur an den Importdienst."
        },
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
                hint = { index, label ->
                    val service = targetServices.getOrNull(index)
                    if (service in selectedTargets) {
                        "Nimmt $label aus den zusätzlichen Zielen. Fortschritt geht nicht mehr dorthin."
                    } else {
                        "Sendet Fortschritt zusätzlich an $label."
                    }
                },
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
        hint = if (settings.trackingAutoSync) {
            "Gleicht nicht mehr von selbst ab. Nur „Jetzt abgleichen“ sendet dann Änderungen."
        } else {
            "Gleicht Änderungen von selbst mit den verbundenen Diensten ab, sobald sie entstehen."
        },
        onChange = { scope.launch { store.setTrackingAutoSync(it) } }
    )
    TrackingSwitchRow(
        label = "Pausenstände übertragen",
        checked = settings.trackingPlaybackProgress,
        hint = if (settings.trackingPlaybackProgress) {
            "Überträgt keinen Wiedergabestand mehr. Nur gesehene Folgen zählen dann."
        } else {
            "Überträgt den Wiedergabestand beim Pausieren an die Dienste. MAL speichert keinen Pausenstand."
        },
        onChange = { scope.launch { store.setTrackingPlaybackProgress(it) } }
    )
    TrackingHint("MAL hat keinen Pausenstand.")

    val syncConfig = settings.trackingConfig()
    val plan = TrackingSelection.plan(syncConfig)
    var lastConnected by remember(profile) { mutableStateOf(connected) }
    val startSync: () -> Unit = {
        val blocked = TrackingSettingsLogic.syncBlockedMessage(syncConfig, plan)
        if (blocked != null) {
            syncNote = blocked
        } else if (!syncing) {
            syncing = true
            syncNote = null
            scope.launch {
                try {
                    val report = app.tracking.syncNow(profile)
                    val lines = TrackingSettingsLogic.reportMessages(report.services)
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
    }
    LaunchedEffect(connected) {
        val added = connected - lastConnected
        lastConnected = connected
        if (added.isNotEmpty() && syncConfig.autoSync) startSync()
    }
    FilledTonalButton(
        onClick = startSync,
        enabled = !syncing,
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .focusRing(RoundedCornerShape(24.dp))
            .buttonHint(
                "Jetzt abgleichen",
                "Gleicht ${settings.savedList.label} und Fortschritt sofort mit den verbundenen Diensten ab."
            )
    ) { Text("Jetzt abgleichen", maxLines = 1, softWrap = false) }
    if (syncing) TrackingHint("Abgleich läuft …")
    syncNote?.let { TrackingHint(it) }

    TrackingDivider()
    SectionTitle("Status")
    val openConflicts = conflicts.filter { it.resolvedAt == null }
    TrackingHint("Offene Meldungen: $pending")
    TrackingHint(TrackingSettingsLogic.pendingStatus(pending, openConflicts.size, missingBindings.size))
    if (missingBindings.isNotEmpty()) {
        val countLabel = if (missingBindings.size == 1) "1 Meldung" else "${missingBindings.size} Meldungen"
        TrackingHint("Fehlende Zuordnung ($countLabel):")
        TrackingSettingsLogic.missingBindingTitles(missingBindings).forEach { item ->
            MissingBindingRow(
                text = item.line,
                onClick = { onOpenTitle(item.titleKey, item.kind, item.source) }
            )
        }
    }
    if (openConflicts.isNotEmpty()) {
        val countLabel = if (openConflicts.size == 1) "1 Konflikt" else "${openConflicts.size} Konflikte"
        TrackingHint("Konflikte ($countLabel) – bitte einen Stand wählen:")
        openConflicts.forEach { conflict ->
            val titleInfo = TrackingSettingsLogic.conflictTitleInfo(conflict, bindings)
            val titleKind = titleInfo.kind
            val titleSource = titleInfo.source
            ConflictRow(
                conflict = conflict,
                title = titleInfo.title,
                onOpenTitle = if (titleKind != null && titleSource != null) {
                    {
                        onOpenTitle(conflict.titleKey, titleKind, titleSource)
                    }
                } else null,
                onResolve = { chooseLocal ->
                    scope.launch { app.tracking.resolveConflict(profile, conflict.id, chooseLocal) }
                }
            )
        }
    }
    TrackingSettingsLogic.reportMessages(reports).forEach { TrackingHint(it) }

    TrackingDivider()
    TrackingHint("Zugangsdaten bleiben auf diesem Gerät und sind nicht in der Sicherung.")
}

@Composable
private fun SimklAccountCard(
    app: NovaApp,
    profile: String,
    settings: Settings
) {
    val connected = TrackingService.SIMKL in settings.trackingConnectedServices
    val configured = app.tracking.deviceLoginConfigured(TrackingService.SIMKL)
    AccountHeader(
        service = TrackingService.SIMKL,
        status = TrackingSettingsLogic.accountStatus(TrackingService.SIMKL, connected, configured)
    )
    DeviceCodeConnect(
        profile = profile,
        connected = connected,
        configured = configured,
        label = "Simkl",
        start = {
            app.tracking.startSimklDevice()?.let {
                DevicePrompt(
                    deviceCode = it.deviceCode,
                    userCode = it.userCode,
                    verificationUri = it.verificationUri,
                    verificationUriComplete = it.verificationUriComplete,
                    interval = it.interval
                )
            }
        },
        poll = { code, wait ->
            when (val result = app.tracking.pollSimkl(code, wait)) {
                is SimklOAuth.PollResult.Pending -> DevicePoll.Pending(result.interval)
                is SimklOAuth.PollResult.Approved -> {
                    app.tracking.saveSimklTokens(profile, result.tokens)
                    DevicePoll.Approved
                }
                SimklOAuth.PollResult.Denied, SimklOAuth.PollResult.Expired, null -> DevicePoll.Failed
            }
        },
        onDisconnect = { app.tracking.disconnect(profile, TrackingService.SIMKL) }
    )
}

@Composable
private fun MdbListAccountCard(
    app: NovaApp,
    profile: String,
    settings: Settings
) {
    val scope = rememberCoroutineScope()
    val connected = TrackingService.MDBLIST in settings.trackingConnectedServices
    val configured = app.tracking.deviceLoginConfigured(TrackingService.MDBLIST)
    val metadataOAuth = settings.mdbListAccessToken.isNotBlank() ||
        settings.mdbListRefreshToken.isNotBlank()
    val trackingOAuth = settings.trackingMdbListAccessToken.isNotBlank() ||
        settings.trackingMdbListRefreshToken.isNotBlank()
    var copyNote by remember(profile) { mutableStateOf<String?>(null) }
    var key by remember(profile) { mutableStateOf("") }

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
                    copyNote = if (app.tracking.copyMdbListOAuth(profile)) null
                    else "Keine Metadaten-Anmeldung vorhanden."
                }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint(
                    "MDBList-OAuth übernehmen",
                    "Nutzt die bestehende MDBList-Anmeldung der Metadaten auch für das Tracking."
                )
        ) { Text("Eigenes MDBList-OAuth für Tracking übernehmen") }
        copyNote?.let { TrackingHint(it) }
    }
    DeviceCodeConnect(
        profile = profile,
        connected = connected,
        configured = configured,
        label = "MDBList",
        start = {
            app.tracking.startMdbListDevice()?.let {
                DevicePrompt(
                    deviceCode = it.deviceCode,
                    userCode = it.userCode,
                    verificationUri = it.verificationUri,
                    verificationUriComplete = it.verificationUriComplete,
                    interval = it.interval
                )
            }
        },
        poll = { code, wait ->
            when (val result = app.tracking.pollMdbList(code, wait)) {
                is MdbListOAuth.PollResult.Pending -> DevicePoll.Pending(result.interval)
                is MdbListOAuth.PollResult.Approved -> {
                    app.tracking.saveMdbListTokens(profile, result.tokens)
                    DevicePoll.Approved
                }
                MdbListOAuth.PollResult.Denied, MdbListOAuth.PollResult.Expired, null -> DevicePoll.Failed
            }
        },
        onDisconnect = { app.tracking.disconnect(profile, TrackingService.MDBLIST) }
    )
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
            .buttonHint(
                "Schlüssel speichern",
                "Speichert deinen eigenen MDBList-Schlüssel für das Tracking."
            )
    ) { Text("Schlüssel speichern", maxLines = 1, softWrap = false) }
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
                .buttonHint(
                    "Mit MAL verbinden",
                    "Startet die Anmeldung bei MAL und zeigt den Link dazu an."
                )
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
                .buttonHint(
                    "Abschließen",
                    "Übernimmt die eingefügte MAL-URL oder den Code und beendet die Anmeldung."
                )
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
                .buttonHint(
                    "MAL abmelden",
                    "Trennt MAL von diesem Profil. Es werden keine Daten mehr an MAL gesendet."
                )
        ) { Text("Abmelden", maxLines = 1, softWrap = false) }
    }
    note?.let { TrackingHint(it) }
}

private data class DevicePrompt(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String?,
    val interval: Int
)

private sealed interface DevicePoll {
    data class Pending(val interval: Int) : DevicePoll
    data object Approved : DevicePoll
    data object Failed : DevicePoll
}

@Composable
private fun DeviceCodeConnect(
    profile: String,
    connected: Boolean,
    configured: Boolean,
    label: String,
    start: suspend () -> DevicePrompt?,
    poll: suspend (String, Int) -> DevicePoll,
    onDisconnect: suspend () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var device by remember(profile) { mutableStateOf<DevicePrompt?>(null) }
    var note by remember(profile) { mutableStateOf<String?>(null) }
    var pollJob by remember(profile) { mutableStateOf<Job?>(null) }
    var starting by remember(profile) { mutableStateOf(false) }
    // The poll keeps running while the code is entered in the browser.
    DisposableEffect(profile) {
        onDispose {
            pollJob?.cancel()
            pollJob = null
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
        device = null
    }

    LaunchedEffect(connected) {
        if (connected) stopPolling()
    }

    if (!connected && device == null) {
        FilledTonalButton(
            onClick = {
                if (starting) return@FilledTonalButton
                if (!configured) {
                    note = "Client-ID fehlt"
                    return@FilledTonalButton
                }
                starting = true
                note = null
                scope.launch {
                    try {
                        val started = start()
                        if (started == null) {
                            note = "Anmeldung fehlgeschlagen."
                            return@launch
                        }
                        device = started
                        runCatching {
                            val uri = started.verificationUriComplete ?: started.verificationUri
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                        }
                        pollJob?.cancel()
                        pollJob = scope.launch {
                            try {
                                var wait = started.interval.coerceAtLeast(1)
                                while (true) {
                                    delay(wait * 1000L)
                                    when (val result = poll(started.deviceCode, wait)) {
                                        is DevicePoll.Pending -> {
                                            wait = result.interval.coerceAtLeast(1)
                                        }
                                        DevicePoll.Approved -> {
                                            note = null
                                            device = null
                                            pollJob = null
                                            break
                                        }
                                        DevicePoll.Failed -> {
                                            note = "Anmeldung nicht abgeschlossen."
                                            device = null
                                            pollJob = null
                                            break
                                        }
                                    }
                                }
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Throwable) {
                                note = "Anmeldung nicht abgeschlossen."
                                device = null
                                pollJob = null
                            }
                        }
                    } finally {
                        starting = false
                    }
                }
            },
            enabled = !starting,
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint(
                    "Mit $label verbinden",
                    "Startet die Anmeldung bei $label und öffnet die Seite mit dem Code."
                )
        ) { Text("Mit $label verbinden", maxLines = 1, softWrap = false) }
    }
    if (!connected) {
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
                    .buttonHint("Abbrechen", "Beendet die laufende Anmeldung.")
            ) { Text("Abbrechen", maxLines = 1, softWrap = false) }
        }
    }
    note?.let { TrackingHint(it) }
    if (connected) {
        FilledTonalButton(
            onClick = {
                stopPolling()
                scope.launch { onDisconnect() }
            },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint("Abmelden", "Entfernt die Anmeldung von diesem Gerät.")
        ) { Text("Abmelden", maxLines = 1, softWrap = false) }
    }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConflictRow(
    conflict: TrackingConflict,
    title: String,
    onOpenTitle: (() -> Unit)?,
    onResolve: (Boolean) -> Unit
) {
    val service = serviceLabel(conflict.service)
    val field = TrackingSettingsLogic.conflictFieldLabel(conflict.field)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = "$service · $field",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        if (onOpenTitle != null) {
            TextButton(
                onClick = onOpenTitle,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRing(RoundedCornerShape(8.dp))
                    .buttonHint(
                        "Titel öffnen",
                        "Öffnet die Detailseite dieses Titels."
                    )
            ) {
                Text(
                    text = "Titel: $title",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            Text(
                text = "Titel: $title",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = "Betrifft: " +
                TrackingSettingsLogic.conflictTargetLabel(conflict.mediaKey, conflict.field),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Auf diesem Gerät: " +
                TrackingSettingsLogic.conflictValueLabel(conflict.field, conflict.localValue),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Bei $service: " +
                TrackingSettingsLogic.conflictValueLabel(conflict.field, conflict.remoteValue),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalButton(
                onClick = { onResolve(true) },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Auf Gerät behalten",
                        "Behält den Stand auf diesem Gerät und überschreibt den Stand bei $service."
                    )
            ) { Text("Auf Gerät behalten", maxLines = 1, softWrap = false) }
            FilledTonalButton(
                onClick = { onResolve(false) },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Von $service übernehmen",
                        "Übernimmt den Stand von $service auf dieses Gerät."
                    )
            ) { Text("Von $service übernehmen", maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun TrackingSwitchRow(
    label: String,
    checked: Boolean,
    hint: String,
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
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(label, hint)
        )
    }
}

@Composable
private fun TrackingChipRow(
    labels: List<String>,
    selected: (Int) -> Boolean,
    enabled: (Int) -> Boolean = { true },
    hint: (Int, String) -> String,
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
                modifier = Modifier
                    .focusRing(CircleShape)
                    .buttonHint(label, hint(index, label))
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
private fun MissingBindingRow(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .focusRing(RoundedCornerShape(8.dp))
            .buttonHint(
                "Titel öffnen",
                "Öffnet die Detailseite dieses Titels. Dort lässt sich die Zuordnung setzen."
            )
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth()
        )
    }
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
