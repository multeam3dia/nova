package de.nova.player.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.nova.player.data.BackupLogic
import de.nova.player.data.CheckInterval
import de.nova.player.data.CheckMode
import de.nova.player.data.Diagnose
import de.nova.player.data.LayoutMode
import de.nova.player.data.LibraryStore
import de.nova.player.data.Profiles
import de.nova.player.data.Settings
import de.nova.player.data.SettingsChoices
import de.nova.player.data.SettingsStore
import de.nova.player.data.SubtitleOptions
import de.nova.player.update.UpdateRelease
import de.nova.player.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    store: SettingsStore,
    library: LibraryStore,
    pendingUpdate: UpdateRelease? = null,
    onTakeUpdate: () -> Unit = {}
) {
    val settings by store.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val scroll = rememberScrollState()

    // A press on "Zum Update" in the banner brings its release here. The area
    // shows that release at once and scrolls into view, so the remote does not
    // need to search for it in the long settings list.
    var offered by remember { mutableStateOf<UpdateRelease?>(null) }
    val updateAnchor = remember { BringIntoViewRequester() }
    LaunchedEffect(pendingUpdate) {
        if (pendingUpdate != null) {
            offered = pendingUpdate
            onTakeUpdate()
        }
    }
    LaunchedEffect(offered) {
        if (offered != null) {
            withFrameNanos { }
            runCatching { updateAnchor.bringIntoView() }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
    ) {
        SectionTitle("Tonspur")
        Text(
            text = "Die App wählt zuerst eine Spur, die diesen Text enthält. " +
                "Pro Folge wird die erste passende Spur genommen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val tracks = SettingsChoices.tracks
        val trackIndex = tracks.indexOfFirst { it.equals(settings.track, true) }.coerceAtLeast(0)
        ChipRow(tracks, trackIndex, onSelect = {
            scope.launch { store.setTrack(tracks[it]) }
        })

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Untertitel")
        Text(
            text = "Größe, Kontur, Hintergrund und Position der Untertitel im Player. " +
                "Welche Untertitel es gibt, hängt vom Video ab.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val sizeIndex = SubtitleOptions.sizes
            .indexOfFirst { it.equals(settings.subtitleSize, true) }
            .coerceAtLeast(0)
        ChipRow(SubtitleOptions.sizes, sizeIndex, onSelect = {
            scope.launch { store.setSubtitleSize(SubtitleOptions.sizes[it]) }
        })
        Text(
            text = "Hintergrund: Ein dunkler Kasten hinter dem Text macht ihn besser lesbar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        ChipRow(
            SubtitleOptions.backgrounds,
            if (settings.subtitleBackground) 0 else 1,
            onSelect = { scope.launch { store.setSubtitleBackground(it == 0) } }
        )
        Text(
            text = "Kontur: Eine dunkle Linie um die Buchstaben hält sie auf hellen Szenen lesbar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        ChipRow(
            SubtitleOptions.outlines,
            if (settings.subtitleOutline) 0 else 1,
            onSelect = { scope.launch { store.setSubtitleOutline(it == 0) } }
        )
        Text(
            text = "Position: Unten wie gewohnt oder höher in der Mitte des Bildes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val positionIndex = SubtitleOptions.positions
            .indexOfFirst { it.equals(settings.subtitlePosition, true) }
            .coerceAtLeast(0)
        ChipRow(SubtitleOptions.positions, positionIndex, onSelect = {
            scope.launch { store.setSubtitlePosition(SubtitleOptions.positions[it]) }
        })

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Anbieter")
        Text(
            text = "Wird bevorzugt, wenn eine Folge mehrere Quellen hat.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val hosters = SettingsChoices.hosters
        val hosterIndex = hosters.indexOfFirst { it.equals(settings.hoster, true) }.coerceAtLeast(0)
        ChipRow(hosters, hosterIndex, onSelect = {
            scope.launch { store.setHoster(hosters[it]) }
        })

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Autoplay")
        Text(
            text = "Startet nach dem Ende einer Folge die nächste Folge der gleichen Staffel.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val autoplay = listOf("An", "Aus")
        ChipRow(autoplay, if (settings.autoplayNext) 0 else 1, onSelect = {
            scope.launch { store.setAutoplayNext(it == 0) }
        })

        Text(
            text = "Nächste Staffel: Startet am Ende der letzten Folge einer Staffel " +
                "die nächste Staffel. Bei Aus passiert nichts.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        ChipRow(autoplay, if (settings.autoplayNextSeason) 0 else 1, onSelect = {
            scope.launch { store.setAutoplayNextSeason(it == 0) }
        })

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Nachtmodus")
        Text(
            text = "Hebt leise Stimmen an und senkt laute Actionszenen ab. " +
                "Gilt für die nächste Wiedergabe.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        ChipRow(autoplay, if (settings.nightAudio) 0 else 1, onSelect = {
            scope.launch { store.setNightAudio(it == 0) }
        })

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Neue Folgen")
        Text(
            text = "Prüft die Favoritenliste auf neue Folgen. Beim App-Start wird immer " +
                "einmal geprüft, unabhängig von dieser Einstellung.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val checkModes = CheckMode.entries
        ChipRow(
            labels = checkModes.map { it.label },
            selected = checkModes.indexOf(CheckMode.parse(settings.newEpisodesCheck))
                .coerceAtLeast(0),
            onSelect = { index ->
                val mode = checkModes.getOrNull(index) ?: return@ChipRow
                scope.launch { store.setNewEpisodesCheck(mode.name) }
            }
        )
        if (!LocalIsTv.current) {
            Text(
                text = "Im Hintergrund prüft die App regelmäßig mit " +
                    "Internetverbindung. Das kann auf dem Handy etwas Akku kosten. " +
                    "Mehr Titel in der Favoritenliste brauchen mehr Daten. " +
                    "Ein größerer Abstand spart Akku und Daten.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }
        Text(
            text = "Abstand zwischen zwei Prüfungen: ${settings.newEpisodesHours} Stunden",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp)
        )
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        store.setNewEpisodesHours(settings.newEpisodesHours - 1)
                    }
                },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) {
                Text("−", maxLines = 1, softWrap = false)
            }
            Text(
                text = "${settings.newEpisodesHours} Stunden",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 14.dp)
            )
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        store.setNewEpisodesHours(settings.newEpisodesHours + 1)
                    }
                },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) {
                Text("+", maxLines = 1, softWrap = false)
            }
        }

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Darstellung")
        Text(
            text = "Legt fest, ob die App das TV- oder Handy-Layout nutzt. " +
                "Automatisch erkennt das Gerät. Bei Problemen lässt sich das " +
                "hier von Hand umstellen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val layouts = LayoutMode.entries
        ChipRow(
            labels = layouts.map { it.label },
            selected = layouts.indexOf(LayoutMode.parse(settings.layout)).coerceAtLeast(0),
            onSelect = { index ->
                val layout = layouts.getOrNull(index) ?: return@ChipRow
                scope.launch { store.setLayout(layout.name) }
            }
        )

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Profile")
        Text(
            text = "Jedes Profil hat eine eigene Favoritenliste und einen eigenen Fortschritt. " +
                "Der Umschalter gilt sofort für die ganze App.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val profileIds = settings.profiles
        val profileIndex = profileIds.indexOf(settings.profile).coerceAtLeast(0)
        ChipRow(
            labels = profileIds.map { Profiles.label(it) },
            selected = profileIndex,
            onSelect = { index ->
                val id = profileIds.getOrNull(index) ?: return@ChipRow
                scope.launch { store.setProfile(id) }
            },
            markSelected = true
        )
        var newProfile by rememberSaveable { mutableStateOf("") }
        var profileNote by remember { mutableStateOf<String?>(null) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvTextField(
                value = newProfile,
                onValueChange = { newProfile = it },
                label = "Neues Profil (Name)",
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        val ok = store.addProfile(newProfile)
                        if (ok) {
                            newProfile = ""
                            profileNote = null
                        } else {
                            profileNote = "Name fehlt, ist zu lang, schon vergeben oder die Liste ist voll."
                        }
                    }
                },
                modifier = Modifier
                    .padding(start = 10.dp)
                    .focusRing(RoundedCornerShape(24.dp))
            ) {
                Text("Anlegen", maxLines = 1, softWrap = false)
            }
        }
        profileNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Sicherung")
        Text(
            text = "Erstellt eine Datei mit Favoritenliste und Fortschritt des Profils " +
                "„${Profiles.label(settings.profile)}“ sowie den Einstellungen. Beim " +
                "Einlesen werden die Einträge zusammengeführt: neuere Stände gewinnen, " +
                "ältere bleiben draußen. Einstellungen aus der Datei ersetzen die " +
                "vorhandenen Werte.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val pendingExport = remember { mutableStateOf<String?>(null) }
        var backupNote by remember { mutableStateOf<String?>(null) }
        val exportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(BackupLogic.MIME)
        ) { uri ->
            val text = pendingExport.value
            pendingExport.value = null
            if (uri != null && text != null) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Kein Schreibkanal")
                }.isSuccess
                backupNote = if (ok) "Sicherung gespeichert."
                else "Die Sicherung konnte nicht geschrieben werden."
            }
        }
        val importLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    val text = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)
                                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        }.getOrNull()
                    }
                    val backup = text?.let { BackupLogic.parse(it) }
                    if (backup == null) {
                        backupNote = "Die Datei ist keine gültige Sicherung."
                    } else {
                        val (progress, watchlist) = library.importBackup(backup)
                        val applied = backup.settings?.let { store.applyBackup(it) } ?: 0
                        val settingsNote = if (applied > 0) {
                            " $applied Einstellungen übernommen."
                        } else ""
                        backupNote = "Übernommen: $progress Fortschritte und " +
                            "$watchlist Titel in der Favoritenliste (neuere Stände).$settingsNote"
                    }
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    val now = System.currentTimeMillis()
                    pendingExport.value =
                        library.exportBackup(now, BackupLogic.settingsOf(settings))
                    backupNote = null
                    runCatching { exportLauncher.launch(BackupLogic.fileName(now)) }
                        .onFailure {
                            pendingExport.value = null
                            backupNote = "Dieses Gerät hat keine Dateiauswahl."
                        }
                },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) {
                Text("Sicherung erstellen", maxLines = 1, softWrap = false)
            }
            FilledTonalButton(
                onClick = {
                    backupNote = null
                    runCatching { importLauncher.launch(arrayOf("*/*")) }
                        .onFailure { backupNote = "Dieses Gerät hat keine Dateiauswahl." }
                },
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) {
                Text("Sicherung einlesen", maxLines = 1, softWrap = false)
            }
        }
        backupNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        Divider(Modifier.padding(vertical = 8.dp))

        Column(Modifier.bringIntoViewRequester(updateAnchor)) {
            UpdateSection(
                store = store,
                currentVersion = Updater.currentVersion(LocalContext.current),
                initial = offered
            )
        }

        Divider(Modifier.padding(vertical = 8.dp))

        DiagnoseSection()

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Über die App")
        Text(
            text = "Nova zeigt drei Kataloge: Filme, Serien und Anime. " +
                "Alle Angaben kommen aus öffentlich abrufbaren Seiten. " +
                "Die App speichert nur Fortschritt und Favoritenliste auf diesem Gerät.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
}

/**
 * Shows the last errors of the app and lets the user share or clear them.
 * Links and tokens are hidden before an entry is stored.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnoseSection() {
    val context = LocalContext.current
    var version by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    val dump = remember(version) { Diagnose.dump() }

    SectionTitle("Diagnose")
    Text(
        text = "Fehlerprotokoll der letzten Zeit. Links und Zugangsdaten werden ausgeblendet. " +
            "Ein Absturz wird beim nächsten Start angezeigt.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        FilledTonalButton(
            onClick = {
                val text = Diagnose.dump().ifBlank { "Kein Protokoll vorhanden." }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Nova Protokoll")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                val pick = Intent.createChooser(send, "Protokoll teilen")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                note = runCatching { context.startActivity(pick) }.fold(
                    onSuccess = { "Protokoll zum Teilen geöffnet." },
                    onFailure = { "Teilen geht auf diesem Gerät nicht." }
                )
            },
            modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
        ) { Text("Protokoll teilen", maxLines = 1, softWrap = false) }
        FilledTonalButton(
            onClick = {
                Diagnose.clear()
                version += 1
                note = "Protokoll geleert."
            },
            modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
        ) { Text("Protokoll leeren", maxLines = 1, softWrap = false) }
    }
    note?.let { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
    if (dump.isBlank()) {
        Text(
            text = "Kein Protokoll vorhanden.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    } else {
        Text(
            text = wrapLog(dump.lines().takeLast(40).joinToString("\n")),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
}

/**
 * Adds hidden break points inside very long words. A narrow screen can then
 * wrap log lines instead of cutting off their end.
 */
private fun wrapLog(text: String): String {
    val longWord = Regex("""\S{41,}""")
    return longWord.replace(text) { match ->
        match.value.chunked(40).joinToString("\u200B")
    }
}
