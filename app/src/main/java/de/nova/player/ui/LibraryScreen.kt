package de.nova.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.nova.player.core.Kind
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodeInfo
import de.nova.player.data.NewEpisodesLogic
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WatchEntry

@Composable
fun LibraryScreen(
    library: LibraryStore,
    newEntries: Map<String, NewEpisodeInfo> = emptyMap(),
    onOpenTitle: (String, Kind) -> Unit,
    onPlayEpisode: (ProgressEntry) -> Unit
) {
    val progress by library.progress.collectAsState()
    val watchlist by library.watchlist.collectAsState()

    // 0 means all categories, 1..3 are the three kinds.
    var filter by rememberSaveable { mutableStateOf(0) }
    var showAllContinue by rememberSaveable { mutableStateOf(false) }
    // Search and sort of the watchlist. The default is newest first.
    var query by rememberSaveable { mutableStateOf("") }
    var byTitle by rememberSaveable { mutableStateOf(false) }
    // 0 is the watchlist tab, 1 is the "Neue Folgen" tab.
    var tab by rememberSaveable { mutableStateOf(0) }
    val kind = Kind.entries.getOrNull(filter - 1)

    val allContinue = LibraryLogic.started(progress)
    val continueList = LibraryLogic.visible(progress, showAllContinue)
    val list = LibraryLogic.watchlist(watchlist, kind, query, byTitle)
    val counts = LibraryLogic.watchCounts(watchlist, query)
    val newRows = watchlist.values
        .filter { newEntries.containsKey(it.url) }
        .sortedByDescending { newEntries[it.url]?.updatedAt ?: 0L }

    // A deleted row takes the focus with it. This key says which row takes
    // the focus instead, so the remote never ends up on nothing.
    var restoreKey by remember { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "continue-title") { SectionTitle("Weiterschauen") }
        if (allContinue.isEmpty()) {
            item(key = "continue-empty") {
                Text(
                    text = "Noch nichts angefangen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        } else {
            itemsIndexed(continueList, key = { _, entry -> entry.key }) { index, entry ->
                ContinueRow(
                    entry = entry,
                    restoreFocus = restoreKey == entry.key,
                    onRestored = { restoreKey = null },
                    onClick = { onPlayEpisode(entry) },
                    onRemove = {
                        restoreKey = continueList.getOrNull(index + 1)?.key
                            ?: continueList.getOrNull(index - 1)?.key
                        library.removeProgress(entry.key)
                    }
                )
            }
            if (allContinue.size > LibraryLogic.CONTINUE_LIMIT) {
                item(key = "continue-more") {
                    LoadMoreButton(
                        if (showAllContinue) "Weniger anzeigen"
                        else "Alle anzeigen (${allContinue.size})"
                    ) { showAllContinue = !showAllContinue }
                }
            }
        }

        item(key = "watch-title") {
            ChipRow(
                labels = listOf(
                    "Favoritenliste",
                    if (newRows.isNotEmpty()) "Neue Folgen (${newRows.size})"
                    else "Neue Folgen"
                ),
                selected = tab,
                onSelect = { tab = it },
                markSelected = true
            )
        }
        if (tab == 1) {
            if (newRows.isEmpty()) {
                item(key = "new-empty") {
                    Text(
                        text = "Keine neuen Folgen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            } else {
                itemsIndexed(newRows, key = { _, entry -> "new-${entry.url}" }) { _, entry ->
                    NewEpisodeRow(
                        entry = entry,
                        info = newEntries[entry.url],
                        onClick = {
                            onOpenTitle(entry.url, LibraryStore.kindOf(entry.kind))
                        }
                    )
                }
            }
        } else {
        if (watchlist.isNotEmpty()) {
            item(key = "watch-search") {
                // On a TV the field stays read only until OK opens the keyboard.
                TvTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "In der Favoritenliste suchen",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                )
            }
        }
        item(key = "watch-filter") {
            ChipRow(
                labels = listOf("Alle") +
                    Kind.entries.map { entry -> "${entry.label} (${counts[entry] ?: 0})" },
                selected = filter,
                onSelect = { filter = it },
                focusSelected = LocalIsTv.current
            )
        }
        if (watchlist.isNotEmpty()) {
            item(key = "watch-sort") {
                Column {
                    Text(
                        text = "Sortierung",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 2.dp)
                    )
                    ChipRow(
                        labels = listOf("Zuletzt hinzugefügt", "Titel A–Z"),
                        selected = if (byTitle) 1 else 0,
                        onSelect = { byTitle = it == 1 },
                        markSelected = true
                    )
                }
            }
        }
        if (list.isEmpty()) {
            item(key = "watch-empty") {
                Text(
                    text = when {
                        watchlist.isEmpty() ->
                            "Noch nichts in der Favoritenliste. Nutze den Favoriten-Knopf auf einer Detailseite."
                        query.isNotBlank() -> "Kein Treffer für „${query.trim()}“."
                        else -> "In dieser Kategorie ist nichts in der Favoritenliste."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        } else {
            itemsIndexed(list, key = { _, entry -> entry.url }) { index, entry ->
                WatchRow(
                    entry = entry,
                    restoreFocus = restoreKey == entry.url,
                    onRestored = { restoreKey = null },
                    onClick = {
                        val entryKind = LibraryStore.kindOf(entry.kind)
                        onOpenTitle(entry.url, entryKind)
                    },
                    onRemove = {
                        restoreKey = list.getOrNull(index + 1)?.url
                            ?: list.getOrNull(index - 1)?.url
                        library.removeWatch(entry.url)
                    }
                )
            }
        }
        }
    }
}

@Composable
private fun NewEpisodeRow(
    entry: WatchEntry,
    info: NewEpisodeInfo?,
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
        Poster(entry.poster)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (info != null) NewEpisodesLogic.label(info.count, info.season)
                else "Neue Folgen",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun ContinueRow(
    entry: ProgressEntry,
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    // The row and the bin are two separate focus targets. On a TV the remote
    // can move right onto the bin, so the bin is reachable.
    val rowFocus = remember { FocusRequester() }
    val binFocus = remember { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            runCatching { rowFocus.requestFocus() }
            onRestored()
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .focusRing(RoundedCornerShape(8.dp))
                .focusRequester(rowFocus)
                .focusProperties { right = binFocus }
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Poster(entry.poster)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = entry.showTitle.ifBlank { entry.title },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (entry.number > 0) "S${entry.season} · E${entry.number} · ${entry.title}"
                    else entry.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { entry.percent },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .focusRing(CircleShape)
                .focusRequester(binFocus)
                .focusProperties { left = rowFocus }
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Aus Weiterschauen entfernen",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
private fun WatchRow(
    entry: WatchEntry,
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val rowFocus = remember { FocusRequester() }
    val binFocus = remember { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            runCatching { rowFocus.requestFocus() }
            onRestored()
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .focusRing(RoundedCornerShape(8.dp))
                .focusRequester(rowFocus)
                .focusProperties { right = binFocus }
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Poster(entry.poster)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = LibraryStore.kindOf(entry.kind).label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .focusRing(CircleShape)
                .focusRequester(binFocus)
                .focusProperties { left = rowFocus }
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Aus der Favoritenliste entfernen",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
fun Poster(url: String?) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .width(52.dp)
            .height(78.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
