package de.nova.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Kind
import de.nova.player.data.DownloadEntry
import de.nova.player.data.DownloadLogic
import de.nova.player.data.DownloadState
import de.nova.player.data.DownloadTask
import de.nova.player.data.OfflineDownloads
import de.nova.player.data.OfflineRow
import de.nova.player.data.StorageInfo

/** The "Offline" tab in "Meine Liste": running downloads and saved files. */
fun LazyListScope.offlineItems(
    downloads: OfflineDownloads,
    entries: Map<String, DownloadEntry>,
    tasks: List<DownloadTask>,
    restoreKey: String?,
    onRestoreRequest: (String?) -> Unit,
    onRestored: () -> Unit,
    onPlay: (DownloadEntry) -> Unit,
    /** False when the caller shows its own "Downloads" title above. */
    header: Boolean = true
) {
    val rows = DownloadLogic.offlineRows(entries.values)
    val visibleKeys = buildList {
        tasks.forEach { add("task-${it.request.key}") }
        rows.forEach { add(it.id) }
    }
    fun isFocusable(id: String): Boolean =
        id.startsWith("task-") || id.startsWith("item:") || id.startsWith("title:")

    // The next row that is still there after a delete takes the focus.
    fun nextKeyAfter(key: String, removed: Set<String> = setOf(key)): String? {
        val index = visibleKeys.indexOf(key)
        if (index < 0) return null
        val after = visibleKeys.drop(index + 1)
            .firstOrNull { it !in removed && isFocusable(it) }
        if (after != null) return after
        return visibleKeys.take(index).reversed()
            .firstOrNull { it !in removed && isFocusable(it) }
    }

    if (header && tasks.isNotEmpty()) {
        item(key = "offline-tasks-title", contentType = "title") {
            Text(
                text = "Downloads",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 4.dp)
            )
        }
        items(tasks, key = { "task-${it.request.key}" }, contentType = { "task" }) { task ->
            val id = "task-${task.request.key}"
            DownloadTaskRow(
                task = task,
                restoreFocus = restoreKey == id,
                onRestored = onRestored,
                onCancel = {
                    onRestoreRequest(nextKeyAfter(id))
                    downloads.cancel(task.request.key)
                },
                onPause = { downloads.pause(task.request.key) },
                onResume = { downloads.resume(task.request.key) }
            )
        }
    }

    if (rows.isEmpty() && tasks.isEmpty()) {
        item(key = "offline-empty", contentType = "empty") {
            EmptyNote(
                "Noch keine Downloads. Öffne einen Film oder eine Folge und tippe auf Herunterladen."
            )
        }
        return
    }
    items(
        items = rows,
        key = { it.id },
        contentType = { row ->
            when (row) {
                is OfflineRow.TitleHeader -> "offline-title"
                is OfflineRow.SeasonHeader -> "offline-season"
                is OfflineRow.Item -> "offline-item"
            }
        }
    ) { row ->
        when (row) {
            is OfflineRow.TitleHeader -> OfflineTitleHeader(
                row = row,
                restoreFocus = restoreKey == row.id,
                onRestored = onRestored,
                onDeleteAll = {
                    val groupKey = row.id.removePrefix("title:")
                    val removed = buildSet {
                        add(row.id)
                        row.keys.forEach { add("item:$it") }
                        visibleKeys.forEach {
                            if (it.startsWith("season:$groupKey:")) add(it)
                        }
                    }
                    onRestoreRequest(nextKeyAfter(row.id, removed))
                    downloads.remove(row.keys)
                }
            )
            is OfflineRow.SeasonHeader -> Text(
                text = row.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
            )
            is OfflineRow.Item -> {
                val id = "item:${row.entry.key}"
                OfflineItemRow(
                    entry = row.entry,
                    restoreFocus = restoreKey == id,
                    onRestored = onRestored,
                    onPlay = { onPlay(row.entry) },
                    onDelete = {
                        onRestoreRequest(nextKeyAfter(id))
                        downloads.remove(listOf(row.entry.key))
                    }
                )
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTask,
    restoreFocus: Boolean,
    onRestored: () -> Unit,
    onCancel: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit
) {
    val cancelFocus = remember { FocusRequester() }
    val toggleFocus = remember { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            runCatching { cancelFocus.requestFocus() }
            onRestored()
        }
    }
    val request = task.request
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Poster(request.poster, width = 44.dp, height = 66.dp)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = request.showTitle.ifBlank { request.title },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (request.kind == Kind.MOVIE) request.title
                    else DownloadLogic.episodeLine(request.season, request.number, request.title),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val state = task.state
                val failed = state is DownloadState.Failed
                Text(
                    text = DownloadLogic.progressText(state),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                val sizeLine = DownloadLogic.sizeText(state)
                if (sizeLine != null) {
                    Text(
                        text = sizeLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
                val percent = when (state) {
                    is DownloadState.Running -> state.percent
                    is DownloadState.Paused -> state.percent
                    else -> null
                }
                val showBar = state is DownloadState.Running || state is DownloadState.Paused
                if (showBar && (percent != null || state is DownloadState.Running)) {
                    if (percent != null) {
                        LinearProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
        val canToggle = task.state is DownloadState.Queued ||
            task.state is DownloadState.Running ||
            task.state is DownloadState.Paused
        if (canToggle) {
            IconButton(
                onClick = {
                    if (task.state is DownloadState.Paused) onResume() else onPause()
                },
                modifier = Modifier
                    .focusRing(CircleShape)
                    .focusRequester(toggleFocus)
                    .focusProperties { right = cancelFocus }
                    .buttonHint(
                        if (task.state is DownloadState.Paused) "Download fortsetzen"
                        else "Download pausieren",
                        if (task.state is DownloadState.Paused) {
                            "Setzt den Download an der gespeicherten Stelle fort."
                        } else {
                            "Hält den Download an. Die bisherigen Daten bleiben gespeichert."
                        }
                    )
            ) {
                Icon(
                    if (task.state is DownloadState.Paused) Icons.Default.PlayArrow
                    else Icons.Default.Pause,
                    contentDescription = if (task.state is DownloadState.Paused) {
                        "Download fortsetzen"
                    } else {
                        "Download pausieren"
                    },
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        IconButton(
            onClick = onCancel,
            modifier = Modifier
                .focusRing(CircleShape)
                .focusRequester(cancelFocus)
                .then(
                    if (canToggle) {
                        Modifier.focusProperties { left = toggleFocus }
                    } else {
                        Modifier
                    }
                )
                .buttonHint(
                    if (task.state is DownloadState.Failed) "Fehler entfernen" else "Download abbrechen",
                    if (task.state is DownloadState.Failed) "Entfernt den fehlgeschlagenen Download aus der Liste."
                    else "Bricht den Download ab und entfernt unfertige Daten."
                )
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = if (task.state is DownloadState.Failed) "Fehler entfernen"
                else "Download abbrechen",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
private fun OfflineTitleHeader(
    row: OfflineRow.TitleHeader,
    restoreFocus: Boolean,
    onRestored: () -> Unit,
    onDeleteAll: () -> Unit
) {
    val deleteFocus = remember { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            runCatching { deleteFocus.requestFocus() }
            onRestored()
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = row.showTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val countText = if (row.kind == Kind.MOVIE) "Film"
            else if (row.count == 1) "1 Folge" else "${row.count} Folgen"
            Text(
                text = "$countText · ${StorageInfo.formatBytes(row.sizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(
            onClick = onDeleteAll,
            modifier = Modifier
                .focusRing(CircleShape)
                .focusRequester(deleteFocus)
                .buttonHint(
                    "Alle Offline-Dateien löschen",
                    "Löscht alle gespeicherten Folgen dieses Titels und leere Ordner."
                )
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Alle Offline-Dateien löschen",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
private fun OfflineItemRow(
    entry: DownloadEntry,
    restoreFocus: Boolean,
    onRestored: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit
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
                .clickable(onClick = onPlay)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Poster(entry.poster, width = 44.dp, height = 66.dp)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = if (entry.kind == Kind.MOVIE) entry.title.ifBlank { entry.showTitle }
                    else DownloadLogic.episodeLine(entry.season, entry.number, entry.title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Offline abspielen · ${StorageInfo.formatBytes(entry.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier
                .focusRing(CircleShape)
                .focusRequester(binFocus)
                .focusProperties { left = rowFocus }
                .buttonHint(
                    "Offline-Datei löschen",
                    "Löscht die gespeicherte Datei und leere Ordner."
                )
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Offline-Datei löschen",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}
