package de.nova.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.PopularRow
import de.nova.player.core.SourceId
import de.nova.player.data.Diagnose
import de.nova.player.data.DownloadEntry
import de.nova.player.data.HomeOrder
import de.nova.player.data.HomeSnapshot
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.OfflineDownloads
import de.nova.player.data.OfflineStartLogic
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Offers the offline mode at an offline or slow start. The dialog stays away
 * while an update, DNS or player screen is in front.
 */
@Composable
fun OfflineStartDialog(
    online: Boolean,
    failed: Boolean,
    onOffline: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(OfflineStartLogic.dialogTitle(online, failed)) },
        text = { Text(OfflineStartLogic.dialogText()) },
        confirmButton = {
            Button(
                onClick = onOffline,
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Offline-Modus",
                        "Öffnet den Offline-Modus mit Weiterschauen, Merkliste, Downloads und dem letzten Stand."
                    )
            ) { Text("Offline-Modus") }
        },
        dismissButton = {
            FilledTonalButton(
                onClick = onDismiss,
                modifier = Modifier
                    .focusRing(RoundedCornerShape(24.dp))
                    .buttonHint(
                        "Später",
                        "Schließt den Dialog. Die Startseite versucht es weiter."
                    )
            ) { Text("Später") }
        }
    )
}

/**
 * Offline mode: shows what is already on the device. Weiterschauen, watchlist,
 * downloads and the last saved start page stay usable without a network. Once
 * a connection is there, the saved start page is refreshed in the background.
 */
@Composable
fun OfflineStartScreen(
    library: LibraryStore,
    downloads: OfflineDownloads,
    settingsStore: SettingsStore,
    snapshot: HomeSnapshot,
    online: Boolean,
    onBack: () -> Unit,
    onOpenTitle: (String, Kind, SourceId) -> Unit,
    onPlayEpisode: (ProgressEntry) -> Unit,
    onPlayOffline: (DownloadEntry) -> Unit,
    onOpenCard: (Card) -> Unit
) {
    val progress by library.progress.collectAsState()
    val watchlist by library.watchlist.collectAsState()
    val savedDownloads by downloads.entries.collectAsState()
    val downloadTasks by downloads.tasks.collectAsState()
    val settings by settingsStore.flow.collectAsState(initial = Settings())
    val listLabel = settings.savedList.label
    val orderedKinds = remember(settings.kindOrder) { HomeOrder.orderedKinds(settings.kindOrder) }

    val continueList = remember(progress) { LibraryLogic.started(progress) }
    val watchList = remember(watchlist) { LibraryLogic.watchlist(watchlist, null) }

    // Reading the version makes a background refresh visible on this screen.
    var snapshotVersion by remember { mutableStateOf(0) }
    var refreshAttempt by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshDone by remember { mutableStateOf(false) }
    var refreshFailed by remember { mutableStateOf(false) }

    // The saved state is read off the main thread, like the detail cache.
    val snapshotData by produceState(
        initialValue = SnapshotView(),
        snapshotVersion,
        orderedKinds
    ) {
        value = withContext(Dispatchers.IO) {
            val kind = OfflineStartLogic.preferredSnapshotKind(snapshot.kinds(), orderedKinds)
            val cards = kind?.let { snapshot.rows(it) }.orEmpty()
                .flatMap { it.cards }
                .distinctBy { it.url }
                .take(30)
            SnapshotView(kind, cards)
        }
    }
    val snapshotKind = snapshotData.kind
    val snapshotCards = snapshotData.cards

    // Refresh the saved start pages as soon as a connection is there.
    LaunchedEffect(online, refreshAttempt) {
        if (!online) {
            refreshDone = false
            refreshFailed = false
            return@LaunchedEffect
        }
        refreshing = true
        refreshDone = false
        refreshFailed = false
        val savedKinds = withContext(Dispatchers.IO) { snapshot.kinds() }
        val preferred = OfflineStartLogic.preferredSnapshotKind(savedKinds, orderedKinds)
            ?: orderedKinds.firstOrNull()
            ?: Kind.MOVIE
        val targets = (savedKinds + preferred).distinct()
        var updated = 0
        for (kind in targets) {
            try {
                val source = Sources.of(kind)
                val found = source.popularRows()
                val loaded = (if (found.isEmpty()) {
                    listOf(PopularRow("Beliebt", source.popular()))
                } else found).filter { it.cards.isNotEmpty() }
                if (loaded.isNotEmpty()) {
                    withContext(Dispatchers.IO) { snapshot.put(kind, loaded) }
                    updated++
                    Diagnose.log(
                        "Start",
                        "Offline-Modus aktualisiert Art=${kind.name}, Gruppen=${loaded.size}"
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Diagnose.record("Start", "Offline-Modus Aktualisierung Art=${kind.name}", t)
            }
        }
        refreshing = false
        if (updated > 0) {
            snapshotVersion++
            refreshDone = true
        } else {
            refreshFailed = true
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "offline-header", contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 4.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.buttonHint(
                        "Zurück",
                        "Schließt den Offline-Modus und kehrt zur vorherigen Ansicht zurück."
                    )
                ) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Offline-Modus",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = when {
                            refreshing -> "Verbindung ist da. Wird im Hintergrund aktualisiert …"
                            refreshDone -> "Wieder online. Der Stand wurde aktualisiert."
                            refreshFailed -> "Aktualisierung fehlgeschlagen. Bitte nochmal versuchen."
                            online -> "Verbindung ist da. Wird im Hintergrund aktualisiert."
                            else -> "Kein Netz. Du siehst deinen letzten Stand, Weiterschauen, " +
                                "Merkliste und Downloads."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (refreshFailed) {
                    TextButton(
                        onClick = { refreshAttempt++ },
                        modifier = Modifier
                            .focusRing(RoundedCornerShape(24.dp))
                            .buttonHint(
                                "Erneut versuchen",
                                "Lädt den gespeicherten Stand noch einmal im Hintergrund."
                            )
                    ) { Text("Erneut versuchen") }
                } else if (refreshDone) {
                    TextButton(
                        onClick = onBack,
                        modifier = Modifier
                            .focusRing(RoundedCornerShape(24.dp))
                            .buttonHint(
                                "Zur Startseite",
                                "Öffnet die Startseite mit den frisch geladenen Inhalten."
                            )
                    ) { Text("Zur Startseite") }
                }
            }
        }

        item(key = "offline-continue-title", contentType = "title") {
            SectionTitle("Weiterschauen")
        }
        if (continueList.isEmpty()) {
            item(key = "offline-continue-empty", contentType = "empty") {
                EmptyNote("Noch nichts angefangen.")
            }
        } else {
            items(
                items = continueList,
                key = { "offline-continue-${it.key}" },
                contentType = { "offline-continue" }
            ) { entry ->
                val local = OfflineStartLogic.offlineForContinue(
                    savedDownloads.values,
                    entry,
                    progress
                )
                OfflineStartRow(
                    poster = entry.poster,
                    title = entry.showTitle.ifBlank { entry.title },
                    subtitle = LibraryLogic.episodeLine(entry),
                    onClick = { if (local != null) onPlayOffline(local) else onPlayEpisode(entry) }
                )
            }
        }

        item(key = "offline-watch-title", contentType = "title") {
            SectionTitle(listLabel)
        }
        if (watchList.isEmpty()) {
            item(key = "offline-watch-empty", contentType = "empty") {
                EmptyNote("Noch nichts in der $listLabel.")
            }
        } else {
            items(
                items = watchList,
                key = { "offline-watch-${it.url}" },
                contentType = { "offline-watch" }
            ) { entry ->
                val kind = LibraryStore.kindOf(entry.kind)
                OfflineStartRow(
                    poster = entry.poster,
                    title = entry.title,
                    subtitle = kind.label,
                    onClick = { onOpenTitle(entry.url, kind, LibraryStore.sourceOf(entry.source)) }
                )
            }
        }

        item(key = "offline-downloads-title", contentType = "title") {
            SectionTitle("Downloads")
        }
        offlineItems(
            downloads = downloads,
            entries = savedDownloads,
            tasks = downloadTasks,
            restoreKey = null,
            onRestoreRequest = {},
            onRestored = {},
            onPlay = onPlayOffline,
            header = false
        )

        item(key = "offline-snapshot-title", contentType = "title") {
            SectionTitle(
                if (snapshotKind != null) "Letzter Stand · ${snapshotKind.label}"
                else "Letzter Stand"
            )
        }
        if (snapshotCards.isEmpty()) {
            item(key = "offline-snapshot-empty", contentType = "empty") {
                EmptyNote("Noch kein gespeicherter Stand.")
            }
        } else {
            item(key = "offline-snapshot-row", contentType = "snapshot") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = snapshotCards,
                        key = { it.url },
                        contentType = { "snapshot-card" }
                    ) { card ->
                        PosterCard(
                            card = card,
                            onClick = { onOpenCard(card) },
                            modifier = Modifier.width(112.dp)
                        )
                    }
                }
            }
        }
        item(key = "offline-bottom", contentType = "bottom") {
            Spacer(Modifier.height(24.dp))
        }
    }
}

private data class SnapshotView(
    val kind: Kind? = null,
    val cards: List<Card> = emptyList()
)

@Composable
private fun OfflineStartRow(
    poster: String?,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Poster(poster)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
