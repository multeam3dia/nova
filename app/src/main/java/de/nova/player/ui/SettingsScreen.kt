package de.nova.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.update.Updater
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(store: SettingsStore) {
    val settings by store.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SectionTitle("Tonspur")
        Text(
            text = "Die App wählt zuerst eine Spur, die diesen Text enthält. " +
                "Pro Folge wird die erste passende Spur genommen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val tracks = listOf("Deutsch", "Untertitel", "Englisch")
        val trackIndex = tracks.indexOfFirst { it.equals(settings.track, true) }.coerceAtLeast(0)
        ChipRow(tracks, trackIndex, onSelect = {
            scope.launch { store.setTrack(tracks[it]) }
        })

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Anbieter")
        Text(
            text = "Wird bevorzugt, wenn eine Folge mehrere Quellen hat.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        val hosters = listOf("VOE", "Filemoon", "Vidmoly", "Doodstream")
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

        UpdateSection(
            store = store,
            currentVersion = Updater.currentVersion(LocalContext.current)
        )

        Divider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Über die App")
        Text(
            text = "Nova zeigt drei Kataloge: Filme, Serien und Anime. " +
                "Alle Angaben kommen aus öffentlich abrufbaren Seiten. " +
                "Die App speichert nur Fortschritt und Merkliste auf diesem Gerät.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
        )
    }
}
