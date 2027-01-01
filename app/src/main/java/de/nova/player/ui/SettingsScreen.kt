package de.nova.player.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.nova.player.BuildConfig
import de.nova.player.NovaApp
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.BackupLogic
import de.nova.player.data.ButtonHelpArea
import de.nova.player.data.CheckMode
import de.nova.player.data.ContinueLimit
import de.nova.player.data.Diagnose
import de.nova.player.data.HomeOrder
import de.nova.player.data.LayoutMode
import de.nova.player.data.LibraryStore
import de.nova.player.data.Profiles
import de.nova.player.data.QuickInfoArea
import de.nova.player.data.QuickInfoLogic
import de.nova.player.data.Settings
import de.nova.player.data.SettingsChoices
import de.nova.player.data.SettingsStore
import de.nova.player.data.StorageInfo
import de.nova.player.data.SubtitleOptions
import de.nova.player.data.TrailerPlayback
import de.nova.player.data.WatchlistLabel
import de.nova.player.data.applyBackupToProfile
import de.nova.player.metadata.EmbeddedSecrets
import de.nova.player.metadata.MdbListOAuth
import de.nova.player.metadata.MetadataStore
import de.nova.player.skip.SkipType
import de.nova.player.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The settings are split into a few areas, so only one area is shown at a time. */
private enum class SettingsCategory(val label: String, val hint: String) {
    PLAYBACK(
        "Wiedergabe",
        "Tonspur, Anbieter, Autoplay, Nachtmodus, Untertitel und Downloads."
    ),
    APPEARANCE(
        "Darstellung",
        "Layout, Listenname, Startseite, Weiterschauen und Schnellinfo."
    ),
    SERVICES(
        "Dienste & Netz",
        "Filmquelle, Neue Folgen, DNS, Skip, Metadaten und Tracking."
    ),
    DATA(
        "Daten & Geräte",
        "Profile, Sicherung, Übertragung, Updates und Speicher."
    ),
    INFO(
        "Diagnose & Info",
        "Fehlerprotokoll und Angaben zur App."
    )
}

@Composable
fun SettingsScreen(
    store: SettingsStore,
    library: LibraryStore,
    metadata: MetadataStore,
    onOpenTitle: (String, Kind, SourceId) -> Unit
) {
    val settings by store.flow.collectAsState(initial = Settings())
    val app = LocalContext.current.applicationContext as NovaApp
    val scroll = rememberScrollState()
    // The chosen area stays while the screen is open.
    var category by rememberSaveable { mutableStateOf(SettingsCategory.PLAYBACK.ordinal) }
    val chosen = SettingsCategory.entries.getOrElse(category) { SettingsCategory.PLAYBACK }

    // A new area starts at the top, so the first setting is in view.
    LaunchedEffect(category) { scroll.scrollTo(0) }

    Column(Modifier.fillMaxSize()) {
        ChipFlow(
            labels = SettingsCategory.entries.map { it.label },
            selected = chosen.ordinal,
            onSelect = { category = it },
            hint = { index, _ ->
                SettingsCategory.entries.getOrNull(index)?.hint.orEmpty()
            },
            markSelected = true
        )
        Text(
            text = chosen.hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 2.dp)
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
        ) {
            when (chosen) {
                SettingsCategory.PLAYBACK -> PlaybackSettings(store, settings)
                SettingsCategory.APPEARANCE -> AppearanceSettings(store, settings)
                SettingsCategory.SERVICES ->
                    ServicesSettings(app, store, settings, library, onOpenTitle)
                SettingsCategory.DATA -> DataSettings(store, settings, library)
                SettingsCategory.INFO -> InfoSettings(metadata)
            }
        }
    }
}

@Composable
private fun PlaybackSettings(store: SettingsStore, settings: Settings) {
    val scope = rememberCoroutineScope()

    SectionTitle("Tonspur")
    Text(
        text = "Die gewählte Tonspur hat Vorrang vor dem Anbieter. Gibt es die " +
            "Spur bei keinem Anbieter, fragt die App vor der Wiedergabe.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val tracks = SettingsChoices.tracks
    val trackIndex = tracks.indexOfFirst { it.equals(settings.track, true) }.coerceAtLeast(0)
    ChipRow(tracks, trackIndex, onSelect = {
        scope.launch { store.setTrack(tracks[it]) }
    }, hint = { _, label ->
        "Bevorzugt die Tonspur „$label“. Fehlt sie bei einem Anbieter, " +
            "prüft die App andere Anbieter."
    })

    SettingsDivider()

    SectionTitle("Anbieter")
    Text(
        text = "Wird bevorzugt, wenn mehrere Anbieter die gewählte Tonspur haben. " +
            "Fehlt die Tonspur dort, prüft die App zuerst andere Anbieter.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val hosters = SettingsChoices.hosters
    val hosterIndex = hosters.indexOfFirst { it.equals(settings.hoster, true) }.coerceAtLeast(0)
    ChipRow(hosters, hosterIndex, onSelect = {
        scope.launch { store.setHoster(hosters[it]) }
    }, hint = { _, label ->
        "Bevorzugt $label, wenn mehrere Anbieter die gewählte Tonspur haben. " +
            "Fehlt die Spur dort, prüft die App andere Anbieter."
    })

    SettingsDivider()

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
    }, hint = { index, _ ->
        if (index == 0) "Startet nach dem Ende einer Folge die nächste Folge der gleichen Staffel."
        else "Stoppt am Ende der Folge. Die nächste Folge startet nicht von selbst."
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
    }, hint = { index, _ ->
        if (index == 0) "Startet am Ende der letzten Folge einer Staffel die nächste Staffel."
        else "Stoppt am Ende der letzten Folge einer Staffel. Die nächste Staffel startet nicht von selbst."
    })

    SettingsDivider()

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
    }, hint = { index, _ ->
        if (index == 0) "Hebt leise Stimmen an und senkt laute Actionszenen ab. " +
            "Gilt ab der nächsten Wiedergabe."
        else "Spielt den Ton ohne Anpassung ab."
    })

    SettingsDivider()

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
    }, hint = { _, label ->
        "Setzt die Schriftgröße der Untertitel im Player auf „$label“."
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
        onSelect = { scope.launch { store.setSubtitleBackground(it == 0) } },
        hint = { index, _ ->
            if (index == 0) "Zeigt einen dunklen Kasten hinter dem Untertiteltext. " +
                "Das macht ihn besser lesbar."
            else "Lässt den Kasten hinter dem Untertiteltext weg."
        }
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
        onSelect = { scope.launch { store.setSubtitleOutline(it == 0) } },
        hint = { index, _ ->
            if (index == 0) "Zeichnet eine dunkle Linie um die Buchstaben, damit sie auf " +
                "hellen Szenen lesbar bleiben."
            else "Lässt die dunkle Linie um die Buchstaben weg."
        }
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
    }, hint = { index, _ ->
        if (index == 0) "Zeigt die Untertitel unten am Bildrand."
        else "Hebt die Untertitel höher in die Mitte des Bildes."
    })

    SettingsDivider()

    SectionTitle("Trailer")
    Text(
        text = "Legt fest, wo der Trailer startet. TV und Handy merken sich ihre Wahl " +
            "getrennt. Standard: am TV direkt in Nova, am Handy in YouTube oder im " +
            "Browser. Klappt die Wiedergabe in Nova nicht, öffnet Nova den Trailer in " +
            "YouTube oder im Browser.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val trailerModes = listOf(TrailerPlayback.IN_APP, TrailerPlayback.EXTERNAL)
    val tvDevice = LocalIsTv.current
    val trailerMode = TrailerPlayback.resolve(
        if (tvDevice) settings.trailerPlaybackTv else settings.trailerPlaybackPhone,
        tvDevice
    )
    ChipRow(
        labels = trailerModes.map { it.label },
        selected = trailerModes.indexOf(trailerMode).coerceAtLeast(0),
        onSelect = { index ->
            trailerModes.getOrNull(index)?.let { mode ->
                scope.launch { store.setTrailerPlayback(mode.name, tvDevice) }
            }
        },
        hint = { index, _ ->
            if (index == 0) {
                "Spielt den Trailer direkt in Nova ab. Klappt das nicht, öffnet Nova " +
                    "ihn in YouTube oder im Browser."
            } else {
                "Öffnet den Trailer in YouTube oder im Browser."
            }
        },
        markSelected = true
    )

    SettingsDivider()

    SectionTitle("Downloads")
    Text(
        text = "Direkt-Download (MP4): Lädt HLS-Streams bevorzugt als direkte MP4-Datei. " +
            "Die Auflösung kann schlechter sein. Die Datei ist dann oft kleiner. " +
            "Gibt es keinen passenden MP4-Stream, lädt Nova wie bisher.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val directChoices = listOf("An", "Aus")
    ChipRow(directChoices, if (settings.directDownload) 0 else 1, onSelect = {
        scope.launch { store.setDirectDownload(it == 0) }
    }, hint = { index, _ ->
        if (index == 0) "Lädt HLS-Streams bevorzugt als direkte MP4-Datei. Die Auflösung kann " +
            "schlechter sein, die Datei ist oft kleiner."
        else "Lädt wie bisher. Es wird kein direkter MP4-Download versucht."
    })
}

@Composable
private fun ServicesSettings(
    app: NovaApp,
    store: SettingsStore,
    settings: Settings,
    library: LibraryStore,
    onOpenTitle: (String, Kind, SourceId) -> Unit
) {
    val scope = rememberCoroutineScope()

    SectionTitle("Neue Folgen")
    Text(
        text = "Prüft die ${settings.savedList.label} auf neue Folgen. Beim App-Start wird immer " +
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
        },
        hint = { index, _ ->
            when (checkModes.getOrNull(index)) {
                CheckMode.BACKGROUND ->
                    "Prüft im Hintergrund regelmäßig, auch wenn die App geschlossen ist."
                CheckMode.FOREGROUND -> "Prüft nur, solange die App offen ist."
                else -> "Prüft nicht von selbst. Beim App-Start wird trotzdem einmal geprüft."
            }
        }
    )
    if (!LocalIsTv.current) {
        Text(
            text = "Im Hintergrund prüft die App regelmäßig mit " +
                "Internetverbindung. Das kann auf dem Handy etwas Akku kosten. " +
                "Mehr Titel in der ${settings.savedList.label} brauchen mehr Daten. " +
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
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalButton(
            onClick = {
                scope.launch {
                    store.setNewEpisodesHours(settings.newEpisodesHours - 1)
                }
            },
            modifier = Modifier
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint("Weniger Stunden", "Prüft öfter. Das kostet mehr Akku und Daten.")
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
            modifier = Modifier
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint("Mehr Stunden", "Prüft seltener. Das spart Akku und Daten.")
        ) {
            Text("+", maxLines = 1, softWrap = false)
        }
    }

    SettingsDivider()

    SectionTitle("Filmquelle")
    Text(
        text = "Die zusätzliche Filmquelle wird für die Filmsuche und die Personensuche genutzt. " +
            "Sie bringt mehr Filme und Personen. Ausgeschaltet nutzt Nova nur die erste " +
            "Filmquelle. Das kann die Suche beschleunigen und spart Daten, besonders auf " +
            "schwachen Geräten oder langsamen Verbindungen. Standard: An.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Zusätzliche Filmquelle",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.extraMovieSource,
            onCheckedChange = { scope.launch { store.setExtraMovieSource(it) } },
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Zusätzliche Filmquelle",
                    if (settings.extraMovieSource) {
                        "Schaltet die zusätzliche Filmquelle aus. Nova durchsucht dann nur die " +
                            "erste Filmquelle. Das kann die Suche beschleunigen."
                    } else {
                        "Schaltet die zusätzliche Filmquelle ein. Nova durchsucht dann Filme " +
                            "aus zwei Filmquellen. Das bringt mehr Treffer und Personen."
                    }
                )
        )
    }

    SettingsDivider()

    DnsSettingsSection(store, settings)

    SettingsDivider()

    SkipSettingsSection(store, settings)

    SettingsDivider()

    MetadataSettings(store, settings)

    SettingsDivider()

    DiscoverSettings(store, settings)

    SettingsDivider()

    TrackingSettings(app, store, library, settings, onOpenTitle)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettings(store: SettingsStore, settings: Settings) {
    val scope = rememberCoroutineScope()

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
        },
        hint = { index, _ ->
            when (layouts.getOrNull(index)) {
                LayoutMode.AUTO -> "Erkennt selbst, ob dieses Gerät ein TV oder Handy ist."
                LayoutMode.TV -> "Nutzt das TV-Layout mit Fokusrahmen für die Fernbedienung."
                else -> "Nutzt das Handy-Layout mit Fingertipp ohne Fokusrahmen."
            }
        }
    )

    Text(
        text = "Name der gespeicherten Titel: „Merkliste“ oder „Favoritenliste“. " +
            "Die Wahl gilt sofort in der ganzen App, auch für Knöpfe und Hinweise.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val listNames = WatchlistLabel.entries
    ChipRow(
        labels = listNames.map { it.label },
        selected = listNames.indexOf(settings.savedList).coerceAtLeast(0),
        onSelect = { index ->
            val name = listNames.getOrNull(index) ?: return@ChipRow
            scope.launch { store.setSavedListName(name.name) }
        },
        hint = { index, _ ->
            when (listNames.getOrNull(index)) {
                WatchlistLabel.MERKLISTE ->
                    "Nennt die Liste überall „Merkliste“ und den Knopf „Merken“."
                else ->
                    "Nennt die Liste überall „Favoritenliste“ und den Knopf „Favoriten“."
            }
        },
        markSelected = true
    )

    SettingsDivider()

    SectionTitle("Startseite")
    Text(
        text = "Legt die Reihenfolge der Hauptkategorien und der Bereiche auf der " +
            "Startseite fest. Der erste Eintrag wird beim Öffnen der Startseite " +
            "geöffnet. Die Reihenfolge der Hauptkategorien gilt auch für die Filter " +
            "in „Meine Liste“. Die Startseite zeigt sie sofort in dieser Reihenfolge.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    OrderEditor(
        title = "Hauptkategorien",
        order = settings.kindOrder,
        label = { HomeOrder.kindLabel(it) },
        onMove = { next -> scope.launch { store.setKindOrder(next) } }
    )
    OrderEditor(
        title = "Bereiche",
        order = settings.sectionOrder,
        label = { HomeOrder.sectionLabel(it) },
        onMove = { next -> scope.launch { store.setSectionOrder(next) } }
    )

    SettingsDivider()

    SectionTitle("Weiterschauen")
    Text(
        text = "Legt fest, wie viele Titel in „Weiterschauen“ erscheinen. " +
            "In „Meine Liste“ wandern Titel, die über das Limit hinausgehen, " +
            "in die ${settings.savedList.label}. Auf der Startseite begrenzt " +
            "das Limit nur die Reihe bei „Beliebt“.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    val continueChoices = ContinueLimit.choices
    Text(
        text = "Meine Liste: höchstens ${settings.continueLimitList} Titel",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp)
    )
    ChipRow(
        labels = continueChoices.map { it.toString() },
        selected = continueChoices.indexOf(settings.continueLimitList).coerceAtLeast(0),
        onSelect = { index ->
            val value = continueChoices.getOrNull(index) ?: return@ChipRow
            scope.launch { store.setContinueLimitList(value) }
        },
        hint = { _, label ->
            "Zeigt höchstens $label Titel in „Weiterschauen“ in Meine Liste. " +
                "Weitere Titel wandern in die ${settings.savedList.label}."
        },
        markSelected = true
    )
    Text(
        text = "Beliebt: höchstens ${settings.continueLimitPopular} Titel",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)
    )
    ChipRow(
        labels = continueChoices.map { it.toString() },
        selected = continueChoices.indexOf(settings.continueLimitPopular).coerceAtLeast(0),
        onSelect = { index ->
            val value = continueChoices.getOrNull(index) ?: return@ChipRow
            scope.launch { store.setContinueLimitPopular(value) }
        },
        hint = { _, label ->
            "Zeigt höchstens $label Titel in der Weiterschauen-Reihe auf der " +
                "Startseite bei Beliebt."
        },
        markSelected = true
    )

    SettingsDivider()

    SectionTitle("Schnellinfo")
    Text(
        text = "In Titellisten öffnet sich die Schnellinfo mit vollem Titel, Beschreibung " +
            "und Besetzung. Sie erscheint von selbst, wenn ein Titel lange den Fokus hat, " +
            "beim langen Drücken und mit der Menü-Taste der Fernbedienung.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Text(
        text = "Wartezeit bis zur Schnellinfo: " +
            QuickInfoLogic.delayLabel(settings.quickInfoDelaySeconds),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp)
    )
    val delayChoices = QuickInfoLogic.delayChoices
    val delayIndex = delayChoices.indexOf(settings.quickInfoDelaySeconds)
        .let { if (it < 0) delayChoices.indexOf(QuickInfoLogic.DEFAULT_DELAY_SECONDS) else it }
        .coerceAtLeast(0)
    ChipRow(
        labels = delayChoices.map { QuickInfoLogic.delayLabel(it) },
        selected = delayIndex,
        onSelect = { index ->
            val seconds = delayChoices.getOrNull(index) ?: return@ChipRow
            scope.launch { store.setQuickInfoDelaySeconds(seconds) }
        },
        hint = { _, label ->
            "Legt fest, wie lange ein Titel oder Knopf den Fokus haben muss, " +
                "bis die Schnellinfo nach $label erscheint."
        },
        markSelected = true
    )
    Text(
        text = "Bereiche, in denen die Schnellinfo nach der Wartezeit von selbst erscheint. " +
            "Langer Druck und Menü-Taste gehen überall.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 2.dp)
    )
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (area in QuickInfoArea.entries) {
            val chosen = area.name in settings.quickInfoAreas
            FilterChip(
                selected = chosen,
                onClick = {
                    val next = if (chosen) settings.quickInfoAreas - area.name
                    else settings.quickInfoAreas + area.name
                    scope.launch { store.setQuickInfoAreas(next) }
                },
                label = { Text(area.label) },
                modifier = Modifier
                    .focusRing(CircleShape)
                    .buttonHint(
                        area.label,
                        if (chosen) "Hier erscheint die Schnellinfo nicht mehr von selbst nach der Wartezeit. Langer Druck und Menü-Taste gehen weiter."
                        else "Die Schnellinfo erscheint hier nach der Wartezeit von selbst. Langer Druck und Menü-Taste gehen überall."
                    )
            )
        }
    }
    Text(
        text = "Knopfbeschreibungen: Bereiche, in denen Knöpfe die kurze Beschreibung " +
            "nach der Wartezeit der Schnellinfo von selbst zeigen. Beim langen Drücken " +
            "und mit der Menü-Taste erscheint sie überall.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp)
    )
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (area in ButtonHelpArea.entries) {
            val chosen = area.name in settings.buttonHelpAreas
            FilterChip(
                selected = chosen,
                onClick = {
                    val next = if (chosen) settings.buttonHelpAreas - area.name
                    else settings.buttonHelpAreas + area.name
                    scope.launch { store.setButtonHelpAreas(next) }
                },
                label = { Text(area.label) },
                modifier = Modifier
                    .focusRing(CircleShape)
                    .buttonHint(
                        area.label,
                        if (chosen) "In „${area.label}“ erscheint die Beschreibung nicht mehr von selbst nach der Wartezeit. Langer Druck und Menü-Taste gehen weiter."
                        else "In „${area.label}“ erscheint die Beschreibung nach der Wartezeit der Schnellinfo von selbst. Langer Druck und Menü-Taste gehen überall."
                    )
            )
        }
    }
}

@Composable
private fun OrderEditor(
    title: String,
    order: List<String>,
    label: (String) -> String,
    onMove: (List<String>) -> Unit
) {
    Text(
        text = title,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    order.forEachIndexed { index, entry ->
        // A stable key keeps the focus on the moved entry, so a remote can
        // press "Hoch" or "Runter" again without losing the entry. Edge
        // buttons stay enabled and ignore a move that would leave the list.
        key(entry) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label(entry),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        val next = HomeOrder.move(order, index, -1)
                        if (next != order) onMove(next)
                    },
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint("Hoch", "Tauscht diesen Eintrag mit dem darüber. Die Startseite folgt sofort.")
                ) {
                    Text("Hoch", maxLines = 1, softWrap = false)
                }
                FilledTonalButton(
                    onClick = {
                        val next = HomeOrder.move(order, index, 1)
                        if (next != order) onMove(next)
                    },
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint("Runter", "Tauscht diesen Eintrag mit dem darunter. Die Startseite folgt sofort.")
                ) {
                    Text("Runter", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun DnsSettingsSection(store: SettingsStore, settings: Settings) {
    val scope = rememberCoroutineScope()

    SectionTitle("DNS")
    Text(
        text = "Bei DNS-Sperren können die Quellen nicht laden. Mit DNS über HTTPS " +
            "fragt Nova einen anderen DNS-Server. Die Einstellung gilt sofort für die App.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    DnsControls(
        provider = settings.dnsProvider,
        onProviderSelected = { provider ->
            scope.launch { store.setDnsProvider(provider) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkipSettingsSection(store: SettingsStore, settings: Settings) {
    val scope = rememberCoroutineScope()
    val skipTypes = listOf(
        SkipType.INTRO to "Intro",
        SkipType.RECAP to "Rückblick",
        SkipType.OPENING to "Opening",
        SkipType.ENDING to "Abspann",
        SkipType.CREDITS to "Credits",
        SkipType.PREVIEW to "Vorschau",
        SkipType.MIXED_OPENING to "Mixed Opening",
        SkipType.MIXED_ENDING to "Mixed Ending"
    )

    SectionTitle("Skip")
    Text(
        text = "Standard ist der lokale Knopf: einmal pro Folge zwischen 3 und 120 Sekunden, " +
            "springt 85 Sekunden nach vorn. Er braucht keine externen Dienste und löst keine " +
            "Metadaten-Abfrage aus.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Skip-Dienste verwenden (extern)",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.skipServicesEnabled,
            onCheckedChange = { scope.launch { store.setSkipServicesEnabled(it) } },
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Skip-Dienste verwenden",
                    if (settings.skipServicesEnabled) {
                        "Schaltet die externen Skip-Dienste aus. Danach gilt wieder nur der lokale Knopf."
                    } else {
                        "Holt Skip-Zeiten von AniSkip, TheIntroDB, IntroDB und optional AnimeSkip. " +
                            "Dafür werden Metadaten-Abfragen ausgeführt."
                    }
                )
        )
    }
    if (settings.skipServicesEnabled) {
        Text(
            text = "An: Zeiten von AniSkip, TheIntroDB, IntroDB und optional AnimeSkip holen. " +
                "Dafür werden Metadaten-Abfragen ausgeführt. Ohne Treffer erscheint der lokale " +
                "Knopf. Auto-Skip gilt nur für echte Zeiten.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Automatisch überspringen",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = settings.skipAutoEnabled,
                onCheckedChange = { scope.launch { store.setSkipAutoEnabled(it) } },
                modifier = Modifier
                    .focusRing(CircleShape)
                    .buttonHint(
                        "Automatisch überspringen",
                        if (settings.skipAutoEnabled) {
                            "Schaltet das automatische Überspringen aus. Der Skip-Knopf bleibt."
                        } else {
                            "Überspringt erkannte Abschnitte nach dem Countdown von selbst. " +
                                "Der generische Knopf wird nie automatisch übersprungen."
                        }
                    )
            )
        }
        Text(
            text = "Countdown in Sekunden (0–10)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        var countdownText by remember(settings.skipAutoCountdownSeconds) {
            mutableStateOf(settings.skipAutoCountdownSeconds.toString())
        }
        FieldWithButton(
            field = {
                TvTextField(
                    value = countdownText,
                    onValueChange = { text -> countdownText = text.filter { it.isDigit() }.take(2) },
                    label = "Countdown (Sekunden)",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            button = {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            store.setSkipAutoCountdownSeconds(countdownText.toIntOrNull() ?: 5)
                        }
                    },
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint(
                            "Countdown speichern",
                            "Übernimmt die Sekunden bis zum automatischen Überspringen."
                        )
                ) {
                    Text("Speichern", maxLines = 1, softWrap = false)
                }
            }
        )
        Text(
            text = "Typen, die automatisch übersprungen werden dürfen",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for ((type, label) in skipTypes) {
                val chosen = type.name in settings.skipAutoTypes
                FilterChip(
                    selected = chosen,
                    onClick = {
                        val next = if (chosen) settings.skipAutoTypes - type.name
                        else settings.skipAutoTypes + type.name
                        scope.launch { store.setSkipAutoTypes(next) }
                    },
                    label = { Text(label) },
                    modifier = Modifier
                        .focusRing(CircleShape)
                        .buttonHint(
                            label,
                            if (chosen) {
                                "Dieser Typ wird nicht mehr automatisch übersprungen. Der Skip-Knopf bleibt."
                            } else {
                                "Erlaubt das automatische Überspringen dieses Typs, wenn ein Countdown läuft."
                            }
                        )
                )
            }
        }
        Text(
            text = "Ohne Auswahl wird nichts automatisch übersprungen. " +
                "Der generische Knopf überspringt nie automatisch.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )

        SettingsDivider()

        Text(
            text = "Optional. Ohne Client-ID ist AnimeSkip aus. Client-ID unter " +
                "anime-skip.com/account/api-clients erstellen. Bleibt auf diesem Gerät und " +
                "nicht in der Sicherung.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        var clientText by remember(settings.animeSkipClientId) {
            mutableStateOf(settings.animeSkipClientId)
        }
        var clientNote by remember { mutableStateOf<String?>(null) }
        FieldWithButton(
            field = {
                TvTextField(
                    value = clientText,
                    onValueChange = { clientText = it },
                    label = "AnimeSkip Client-ID (optional)",
                    secret = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            button = {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            store.setAnimeSkipClientId(clientText)
                            clientNote = if (clientText.isBlank()) "AnimeSkip aus." else "Gespeichert."
                        }
                    },
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint(
                            "AnimeSkip speichern",
                            "Speichert die Client-ID für AnimeSkip. Leer schaltet AnimeSkip aus."
                        )
                ) {
                    Text("Speichern", maxLines = 1, softWrap = false)
                }
            }
        )
        clientNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }
    } else {
        Text(
            text = "Im lokalen Modus sind Auto-Skip-Typen und AnimeSkip aus. " +
                "Metadaten werden nur abgefragt, wenn du sie unter „Metadaten“ einschaltest.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun DiscoverSettings(store: SettingsStore, settings: Settings) {
    val scope = rememberCoroutineScope()

    SectionTitle("Empfehlungen und Trailer")
    Text(
        text = "Ähnliche Titel kommen standardmäßig aus der Genre-Zeile der Quelle. " +
            "Eingeschaltet lädt Nova sie von externer Quelle: für Filme TMDB, " +
            "für Serien IMDb (Rückfall TMDB) und für Anime AniList. Sie erscheinen nur, wenn " +
            "sie im Bestand sind. Ausgeschaltet nutzt Nova die Genre-Vorschläge der Quelle. " +
            "Trailer kommen standardmäßig von der Titelseite; eingeschaltet sucht Nova " +
            "externe Trailer erst beim Klick auf den Knopf, wenn die Titelseite keinen " +
            "direkten Trailer liefert.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Externe Empfehlungen",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.externalRecommendationsEnabled,
            onCheckedChange = { scope.launch { store.setExternalRecommendationsEnabled(it) } },
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Externe Empfehlungen",
                    if (settings.externalRecommendationsEnabled) {
                        "Schaltet die externen Empfehlungen aus. Nova nutzt wieder die " +
                            "Genre-Vorschläge der Quelle."
                    } else {
                        "Schaltet die externen Empfehlungen ein. Lädt ähnliche Titel von " +
                            "TMDB, IMDb oder AniList. Nur Titel aus dem Bestand werden angezeigt."
                    }
                )
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Externe Trailer",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.externalTrailersEnabled,
            onCheckedChange = { scope.launch { store.setExternalTrailersEnabled(it) } },
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Externe Trailer",
                    if (settings.externalTrailersEnabled) {
                        "Schaltet die externen Trailer aus. Nova zeigt nur Trailer von der Titelseite."
                    } else {
                        "Schaltet die externen Trailer ein. Sucht Trailer erst beim Klick auf den " +
                            "Trailer-Knopf, wenn die Quelle keinen direkten Trailer liefert."
                    }
                )
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetadataSettings(store: SettingsStore, settings: Settings) {
    val scope = rememberCoroutineScope()
    var tmdbText by remember(settings.tmdbToken) { mutableStateOf(settings.tmdbToken) }
    var keyText by remember(settings.mdbListKey) { mutableStateOf(settings.mdbListKey) }
    var keyNote by remember { mutableStateOf<String?>(null) }
    var oauthBusy by remember { mutableStateOf(false) }
    var oauthNote by remember { mutableStateOf<String?>(null) }
    var oauthJob by remember { mutableStateOf<Job?>(null) }
    // The poll keeps running while the code is entered in the browser.
    DisposableEffect(Unit) {
        onDispose {
            oauthJob?.cancel()
            oauthJob = null
        }
    }

    SectionTitle("Metadaten")
    Text(
        text = "Aus (Standard): keine externen Wertungen, Altersfreigaben oder " +
            "Personensuchen bei TMDB, MDBList oder IMDb. Es gelten nur die Angaben der " +
            "Quelle. Beim Öffnen eines zweifelhaften Anime-Titels prüft Nova einmalig " +
            "Kitsu und springt bei einer Dublette zur passenden Seite. An: Beim " +
            "Abspielen und beim Öffnen der Infoseite werden Kennungen und Metadaten " +
            "extern abgefragt. Eine Wertung oder Altersfreigabe kommt nur von außen, " +
            "wenn die Quelle keine eigene liefert. Angezeigt wird jede Wertung gleich " +
            "als ★ x,x und jede Altersfreigabe einheitlich als kurze Angabe (z. B. FSK 12). " +
            "Sind Skip-Dienste oder Tracking an, werden die dafür nötigen Kennungen " +
            "automatisch abgefragt; Wertungen, Altersfreigaben und Personensuche bleiben " +
            "dann aus, solange dieser Schalter aus ist.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Externe Metadaten verwenden",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.externalMetadataEnabled,
            onCheckedChange = { scope.launch { store.setExternalMetadataEnabled(it) } },
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Externe Metadaten verwenden",
                    when {
                        settings.skipServicesEnabled && !settings.externalMetadataEnabled ->
                            "Skip-Dienste holen nur die nötigen Kennungen. Schaltet zusätzlich " +
                                "externe Wertungen, Altersfreigaben und die Personensuche ein."
                        settings.externalMetadataEnabled ->
                            "Schaltet die externen Abfragen für Wertungen, Altersfreigaben und " +
                                "Personensuche ab. Danach gelten nur die Angaben der Quelle."
                        else ->
                            "Fragt Kennungen und Metadaten bei TMDB, MDBList, IMDb und AniList ab. " +
                                "Eine Wertung kommt nur von außen, wenn die Quelle keine eigene hat. " +
                                "Das passiert beim Abspielen und beim Öffnen der Infoseite."
                    }
                )
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Wertungen in Kacheln laden",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.ratingsInTilesEnabled,
            onCheckedChange = { scope.launch { store.setRatingsInTilesEnabled(it) } },
            enabled = settings.externalMetadataEnabled || settings.ratingsInTilesEnabled,
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Wertungen in Kacheln laden",
                    when {
                        !settings.externalMetadataEnabled && !settings.ratingsInTilesEnabled ->
                            "Braucht externe Metadaten. Schalte zuerst „Externe Metadaten verwenden“ ein."
                        settings.ratingsInTilesEnabled ->
                            "Schaltet das Laden der Wertungen in Kacheln aus. Wertungen erscheinen " +
                                "dann erst beim Öffnen eines Titels."
                        else ->
                            "Schaltet das Laden der Wertungen in Kacheln ein. Nova lädt Wertungen " +
                                "dann schon beim Anzeigen der Kacheln. Standardmäßig aus."
                    }
                )
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Altersfreigaben in Kacheln laden",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = settings.ageRatingsInTilesEnabled,
            onCheckedChange = { scope.launch { store.setAgeRatingsInTilesEnabled(it) } },
            enabled = settings.externalMetadataEnabled || settings.ageRatingsInTilesEnabled,
            modifier = Modifier
                .focusRing(CircleShape)
                .buttonHint(
                    "Altersfreigaben in Kacheln laden",
                    when {
                        !settings.externalMetadataEnabled && !settings.ageRatingsInTilesEnabled ->
                            "Braucht externe Metadaten. Schalte zuerst „Externe Metadaten verwenden“ ein."
                        settings.ageRatingsInTilesEnabled ->
                            "Schaltet das Laden der Altersfreigaben in Kacheln aus. Sie erscheinen " +
                                "dann erst beim Öffnen eines Titels."
                        else ->
                            "Schaltet das Laden der Altersfreigaben in Kacheln ein. Nova lädt sie " +
                                "dann schon beim Anzeigen der Kacheln. Standardmäßig aus."
                    }
                )
        )
    }
    if (settings.metadataServicesEnabled) {
    Text(
        text = "TMDB ist bereits eingebaut. Ein eigener Token überschreibt ihn. " +
            "Mit Token liefert TMDB IMDb- und TVDB-IDs sowie die Episodenzahl.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    FieldWithButton(
        field = {
            TvTextField(
                value = tmdbText,
                onValueChange = { tmdbText = it },
                label = "Eigener TMDB API Read Access Token (optional)",
                secret = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        button = {
            FilledTonalButton(
                onClick = { scope.launch { store.setTmdbToken(tmdbText) } },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "TMDB-Token speichern",
                        "Speichert deinen eigenen TMDB-Token. Leer nutzt den eingebauten Token."
                    )
            ) {
                Text("Speichern", maxLines = 1, softWrap = false)
            }
        }
    )

    SettingsDivider()

    val status = when {
        settings.mdbListAccessToken.isNotBlank() -> "MDBList: OAuth verbunden"
        settings.mdbListKey.isNotBlank() -> "MDBList: eigener API-Schlüssel gesetzt"
        EmbeddedSecrets.mdbListKey.isNotBlank() -> "MDBList: eingebauter API-Schlüssel aktiv"
        else -> "MDBList: nicht verbunden"
    }
    Text(
        text = status,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    if (BuildConfig.MDBLIST_CLIENT_ID.isBlank()) {
        Text(
            text = "OAuth nicht verfügbar: Client-ID fehlt.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
    if (BuildConfig.MDBLIST_CLIENT_ID.isNotBlank() || settings.mdbListAccessToken.isNotBlank()) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (BuildConfig.MDBLIST_CLIENT_ID.isNotBlank()) {
            FilledTonalButton(
                onClick = {
                    if (!oauthBusy) {
                        oauthBusy = true
                        oauthNote = null
                        oauthJob = scope.launch {
                            try {
                                val oauth = MdbListOAuth(BuildConfig.MDBLIST_CLIENT_ID)
                                val code = oauth.start()
                                val target = code.verificationUriComplete ?: code.verificationUri
                                oauthNote = "Öffne $target und gib den Code ${code.userCode} ein."
                                var interval = code.interval
                                val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
                                while (true) {
                                    delay(interval * 1000L)
                                    if (System.currentTimeMillis() > deadline) {
                                        oauthNote = "Code abgelaufen."
                                        break
                                    }
                                    when (val result = oauth.poll(code.deviceCode, interval)) {
                                        is MdbListOAuth.PollResult.Pending -> interval = result.interval
                                        is MdbListOAuth.PollResult.Approved -> {
                                            store.setMdbListTokens(
                                                result.tokens.accessToken,
                                                result.tokens.refreshToken,
                                                result.tokens.expiresAt
                                            )
                                            oauthNote = "Verbunden."
                                            break
                                        }
                                        MdbListOAuth.PollResult.Denied -> {
                                            oauthNote = "Abgebrochen."
                                            break
                                        }
                                        MdbListOAuth.PollResult.Expired -> {
                                            oauthNote = "Code abgelaufen."
                                            break
                                        }
                                    }
                                }
                            } catch (c: CancellationException) {
                                throw c
                            } catch (t: Throwable) {
                                oauthNote = "Anmeldung fehlgeschlagen."
                            } finally {
                                oauthBusy = false
                                oauthJob = null
                            }
                        }
                    }
                },
                enabled = !oauthBusy,
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Mit MDBList anmelden",
                        "Öffnet die Anmeldung bei MDBList. Der Code erscheint darunter."
                    )
            ) {
                Text("Mit MDBList anmelden", maxLines = 1, softWrap = false)
            }
            }
            if (settings.mdbListAccessToken.isNotBlank()) {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            val token = settings.mdbListAccessToken
                            store.clearMdbListTokens()
                            if (token.isNotBlank() && BuildConfig.MDBLIST_CLIENT_ID.isNotBlank()) {
                                try {
                                    MdbListOAuth(BuildConfig.MDBLIST_CLIENT_ID).revoke(token)
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (_: Throwable) {
                                }
                            }
                            oauthNote = "Abgemeldet."
                        }
                    },
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint("Abmelden", "Entfernt die MDBList-Anmeldung von diesem Gerät.")
                ) {
                    Text("Abmelden", maxLines = 1, softWrap = false)
                }
            }
        }
    }
    oauthNote?.let { note ->
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }

    SettingsDivider()

    Text(
        text = "Ein MDBList API-Schlüssel ist bereits eingebaut. Ein eigener Schlüssel oder OAuth " +
            "überschreibt ihn. OAuth ist der empfohlene Weg, wenn du ihn nutzen willst. Ohne " +
            "MDBList können MAL-IDs fehlen (wichtig für AniSkip, falls Skip-Dienste an sind). " +
            "Eigene Tokens und Schlüssel bleiben auf diesem Gerät und sind nicht in der Sicherung.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    FieldWithButton(
        field = {
            TvTextField(
                value = keyText,
                onValueChange = { keyText = it },
                label = "Eigener MDBList API-Schlüssel (optional)",
                secret = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        button = {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        store.setMdbListKey(keyText)
                        keyNote = if (keyText.isBlank()) "Schlüssel entfernt." else "Gespeichert."
                    }
                },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "MDBList-Schlüssel speichern",
                        "Speichert deinen eigenen MDBList-Schlüssel. Leer entfernt ihn."
                    )
            ) {
                Text("Speichern", maxLines = 1, softWrap = false)
            }
        }
    )
    keyNote?.let { note ->
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataSettings(store: SettingsStore, settings: Settings, library: LibraryStore) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    SectionTitle("Profile")
    Text(
        text = "Jedes Profil hat eine eigene ${settings.savedList.label} und einen eigenen Fortschritt. " +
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
        hint = { _, label ->
            "Wechselt zum Profil „$label“. ${settings.savedList.label} und Fortschritt " +
                "gelten dann für dieses Profil."
        },
        markSelected = true
    )
    var newProfile by rememberSaveable { mutableStateOf("") }
    var profileNote by remember { mutableStateOf<String?>(null) }
    FieldWithButton(
        field = {
            TvTextField(
                value = newProfile,
                onValueChange = { newProfile = it },
                label = "Neues Profil (Name)",
                modifier = Modifier.fillMaxWidth()
            )
        },
        button = {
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
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint("Anlegen", "Erstellt ein neues Profil und wechselt direkt dahin.")
            ) {
                Text("Anlegen", maxLines = 1, softWrap = false)
            }
        }
    )
    profileNote?.let { note ->
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }

    SettingsDivider()

    SectionTitle("Sicherung")
    Text(
        text = "Erstellt eine Datei mit ${settings.savedList.label} und Fortschritt des Profils " +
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
    val backupIsTv = LocalIsTv.current
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupLogic.MIME)
    ) { uri ->
        val text = pendingExport.value
        pendingExport.value = null
        if (uri != null && text != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(text.toByteArray(Charsets.UTF_8))
                        } ?: error("Kein Schreibkanal")
                    }.isSuccess
                }
                backupNote = if (ok) "Sicherung gespeichert."
                else "Die Sicherung konnte nicht geschrieben werden."
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val read = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val text = BackupLogic.readLimited(input)
                            (text == null) to text?.let { BackupLogic.parse(it) }
                        }
                    }.getOrNull()
                }
                val tooLarge = read?.first == true
                val backup = read?.second
                if (tooLarge) {
                    backupNote = "Die Datei ist zu groß für eine Sicherung."
                } else if (backup == null) {
                    backupNote = "Die Datei ist keine gültige Sicherung."
                } else {
                    backupNote = try {
                        applyBackupToProfile(library, store, backup)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        "Die Sicherung konnte nicht übernommen werden."
                    }
                }
            }
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        FilledTonalButton(
            onClick = {
                backupNote = null
                scope.launch {
                    val now = System.currentTimeMillis()
                    val text = withContext(Dispatchers.IO) {
                        runCatching {
                            library.exportBackup(
                                now,
                                BackupLogic.settingsOf(settings, backupIsTv)
                            )
                        }.getOrNull()
                    }
                    if (text == null) {
                        backupNote = "Die Sicherung konnte nicht erstellt werden."
                        return@launch
                    }
                    pendingExport.value = text
                    runCatching { exportLauncher.launch(BackupLogic.fileName(now)) }
                        .onFailure {
                            pendingExport.value = null
                            backupNote = "Dieses Gerät hat keine Dateiauswahl."
                        }
                }
            },
            modifier = Modifier
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint(
                    "Sicherung erstellen",
                    "Speichert ${settings.savedList.label}, Fortschritt und Einstellungen in einer Datei."
                )
        ) {
            Text("Sicherung erstellen", maxLines = 1, softWrap = false)
        }
        FilledTonalButton(
            onClick = {
                backupNote = null
                runCatching { importLauncher.launch(arrayOf("*/*")) }
                    .onFailure { backupNote = "Dieses Gerät hat keine Dateiauswahl." }
            },
            modifier = Modifier
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint(
                    "Sicherung einlesen",
                    "Führt eine Sicherungsdatei mit den vorhandenen Daten zusammen."
                )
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

    PairSection(store, settings, library)

    SettingsDivider()

    UpdateSection(
        store = store,
        currentVersion = Updater.currentVersion(context)
    )

    SettingsDivider()

    StorageSection()
}

@Composable
private fun InfoSettings(metadata: MetadataStore) {
    val listLabel = LocalAppSettings.current.savedList.label
    DiagnoseSection(metadata)

    SettingsDivider()

    SectionTitle("Über die App")
    Text(
        text = "Nova zeigt drei Kataloge: Filme, Serien und Anime. " +
            "Alle Angaben kommen aus öffentlich abrufbaren Seiten. " +
            "Die App speichert nur Fortschritt und $listLabel auf diesem Gerät.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
    )
}

/** A thin line between two settings sections. */
@Composable
private fun SettingsDivider() {
    Divider(Modifier.padding(vertical = 8.dp))
}

/**
 * Shows how much space the app uses. The button removes covers and old update
 * files, but keeps favorites, progress and settings.
 */
@Composable
private fun StorageSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listLabel = LocalAppSettings.current.savedList.label
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val usage by produceState<StorageInfo.Usage?>(initialValue = null, version) {
        value = withContext(Dispatchers.IO) { runCatching { StorageInfo.usage(context) }.getOrNull() }
    }

    SectionTitle("Speicher")
    val used = usage
    Text(
        text = when {
            used == null -> "Speicher wird berechnet …"
            else -> "App-Daten: ${StorageInfo.formatBytes(used.dataBytes)}, " +
                "Cache: ${StorageInfo.formatBytes(used.cacheBytes)}. " +
                "Frei: ${StorageInfo.formatBytes(used.freeBytes)}."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    Text(
        text = "Cache leeren entfernt geladene Cover und alte Update-Dateien. " +
            "$listLabel, Fortschritt und Einstellungen bleiben.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    FilledTonalButton(
        onClick = {
            if (!busy) {
                busy = true
                scope.launch {
                    runCatching { StorageInfo.clearCache(context) }.fold(
                        onSuccess = { freed ->
                            note = "Cache geleert: ${StorageInfo.formatBytes(freed)} frei."
                        },
                        onFailure = { note = "Cache konnte nicht geleert werden." }
                    )
                    busy = false
                    version += 1
                }
            }
        },
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .focusRing(RoundedCornerShape(24.dp))
            .buttonHint(
                "Cache leeren",
                "Entfernt geladene Cover und alte Update-Dateien. $listLabel und Fortschritt bleiben."
            )
    ) { Text("Cache leeren", maxLines = 1, softWrap = false) }
    note?.let { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
}

/**
 * Shows a text field and its save button side by side when there is room.
 * On a narrow phone in portrait the field keeps the full width and the
 * button moves below it, like the other rows in the settings.
 */
@Composable
private fun FieldWithButton(
    field: @Composable () -> Unit,
    button: @Composable () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        if (maxWidth < 420.dp) {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth()) { field() }
                Box(Modifier.padding(top = 8.dp)) { button() }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { field() }
                Box(Modifier.padding(start = 10.dp)) { button() }
            }
        }
    }
}

/**
 * Shows the last errors of the app and lets the user share or clear them.
 * Links and tokens are hidden before an entry is stored.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnoseSection(metadata: MetadataStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    val dump by produceState(initialValue = "", key1 = version) {
        value = withContext(Dispatchers.IO) { Diagnose.dump() }
    }
    val hasReport by produceState(initialValue = false, key1 = version) {
        value = withContext(Dispatchers.IO) {
            runCatching { metadata.reports().isNotEmpty() }.getOrDefault(false)
        }
    }

    SectionTitle("Diagnose")
    Text(
        text = "Fehlerprotokoll der letzten Zeit. Quellennamen werden durch neutrale " +
            "Bezeichnungen ersetzt. Links und Zugangsdaten werden ausgeblendet. " +
            "Ein Absturz wird beim nächsten Start angezeigt.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        FilledTonalButton(
            onClick = {
                scope.launch {
                    val text = withContext(Dispatchers.IO) { Diagnose.dump() }
                        .ifBlank { "Kein Protokoll vorhanden." }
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
                }
            },
            modifier = Modifier
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint(
                    "Protokoll teilen",
                    "Öffnet das Fehlerprotokoll zum Teilen. Quellennamen sind neutral, Links und Zugangsdaten sind ausgeblendet."
                )
        ) { Text("Protokoll teilen", maxLines = 1, softWrap = false) }
        FilledTonalButton(
            onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { Diagnose.clear() }
                    version += 1
                    note = "Protokoll geleert."
                }
            },
            modifier = Modifier
                .focusRing(RoundedCornerShape(24.dp))
                .buttonHint("Protokoll leeren", "Löscht das Fehlerprotokoll auf diesem Gerät.")
        ) { Text("Protokoll leeren", maxLines = 1, softWrap = false) }
        if (hasReport) {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        val text = withContext(Dispatchers.IO) {
                            runCatching { metadata.reportText() }.getOrNull()
                        }
                        if (text == null) {
                            note = "Der Metadaten-Bericht konnte nicht gelesen werden."
                            return@launch
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Nova Metadaten-Bericht")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        val pick = Intent.createChooser(send, "Metadaten-Bericht teilen")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        note = runCatching { context.startActivity(pick) }.fold(
                            onSuccess = { "Metadaten-Bericht zum Teilen geöffnet." },
                            onFailure = { "Teilen geht auf diesem Gerät nicht." }
                        )
                    }
                },
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Metadaten-Bericht teilen",
                        "Öffnet den Bericht zur Zuordnung der Metadaten zum Teilen."
                    )
            ) { Text("Metadaten-Bericht teilen", maxLines = 1, softWrap = false) }
        }
    }
    note?.let { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
    Text(
        text = "Der Metadaten-Bericht enthält Titel, Jahre, Kennungen, Coverage-Stufe, " +
            "Abstand, Belege und den Quell-Schlüssel mit neutralem Quellnamen, aber keine " +
            "Tokens oder API-Schlüssel. Er wird nur geteilt, wenn du ihn sendest.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    )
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
