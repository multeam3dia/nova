package de.nova.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.DownloadEntry
import de.nova.player.data.HomeOrder
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodeInfo
import de.nova.player.data.NewEpisodesLogic
import de.nova.player.data.OfflineDownloads
import de.nova.player.data.ProgressEntry
import de.nova.player.data.QuickInfoArea
import de.nova.player.data.WatchEntry
import de.nova.player.source.Letters

@Composable
fun LibraryScreen(
    library: LibraryStore,
    downloads: OfflineDownloads,
    newEntries: Map<String, NewEpisodeInfo> = emptyMap(),
    onOpenTitle: (String, Kind, SourceId) -> Unit,
    onPlayEpisode: (ProgressEntry) -> Unit,
    onPlayOffline: (DownloadEntry) -> Unit
) {
    val progress by library.progress.collectAsState()
    val watchlist by library.watchlist.collectAsState()
    val savedDownloads by downloads.entries.collectAsState()
    val downloadTasks by downloads.tasks.collectAsState()
    val appSettings = LocalAppSettings.current
    val savedList = appSettings.savedList
    val listLabel = savedList.label
    // The categories of the home page also order the filters here.
    val orderedKinds = HomeOrder.orderedKinds(appSettings.kindOrder)
    // The rows of Weiterschauen, Favoritenliste and Neue Folgen show the same
    // quick info as the poster grid.
    val quickInfo = rememberQuickInfo(QuickInfoArea.LIBRARY)

    // 0 "Weiterschauen", 1 "Favoritenliste", 2 "Neue Folgen", 3 "Offline".
    var tab by rememberSaveable { mutableStateOf(0) }

    // "Weiterschauen": null = all categories, otherwise the chosen kind name.
    // The name keeps the pick when the order of the categories changes.
    var continueFilterKind by rememberSaveable { mutableStateOf<String?>(null) }
    var continueLetter by rememberSaveable { mutableStateOf<String?>(null) }
    var continueByTitle by rememberSaveable { mutableStateOf(false) }

    // Filter, letter and sort of the watchlist.
    var watchFilterKind by rememberSaveable { mutableStateOf<String?>(null) }
    var letter by rememberSaveable { mutableStateOf<String?>(null) }
    var byTitle by rememberSaveable { mutableStateOf(false) }

    val pickedContinueKind = continueFilterKind?.let { name ->
        orderedKinds.firstOrNull { it.name == name }
    }
    val pickedContinueLetter = continueLetter
    val kind = watchFilterKind?.let { name ->
        orderedKinds.firstOrNull { it.name == name }
    }
    val pickedLetter = letter

    val allContinue = LibraryLogic.started(progress)
    val continueCounts = LibraryLogic.continueCounts(progress)
    val continueList = LibraryLogic.visible(
        progress,
        kind = pickedContinueKind,
        letter = pickedContinueLetter,
        byTitle = continueByTitle
    )
    val list = LibraryLogic.watchlist(watchlist, kind, byTitle = byTitle, letter = pickedLetter)
    val counts = LibraryLogic.watchCounts(watchlist)
    val newRows = watchlist.values
        .filter { newEntries.containsKey(it.url) }
        .sortedByDescending { newEntries[it.url]?.updatedAt ?: 0L }

    // A deleted row takes the focus with it. This key says which row takes
    // the focus instead, so the remote never ends up on nothing.
    var restoreKey by remember { mutableStateOf<String?>(null) }
    var restoreOfflineKey by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event -> quickInfo.onKeyEvent(event) }
    ) {
        item(key = "tabs", contentType = "tabs") {
            ChipRow(
                labels = listOf(
                    if (allContinue.isEmpty()) "Weiterschauen"
                    else "Weiterschauen (${allContinue.size})",
                    listLabel,
                    if (newRows.isNotEmpty()) "Neue Folgen (${newRows.size})"
                    else "Neue Folgen",
                    if (savedDownloads.isNotEmpty() || downloadTasks.isNotEmpty())
                        "Offline (${savedDownloads.size + downloadTasks.size})"
                    else "Offline"
                ),
                selected = tab,
                onSelect = { tab = it },
                hint = { index, _ ->
                    when (index) {
                        0 -> "Öffnet Weiterschauen: angefangene Titel, die du fortsetzen kannst."
                        1 -> "Öffnet deine $listLabel mit allen gemerkten Titeln."
                        2 -> "Zeigt Titel deiner $listLabel, bei denen neue Folgen erschienen sind."
                        else -> "Öffnet heruntergeladene Filme und Folgen für die Offline-Wiedergabe."
                    }
                },
                markSelected = true
            )
        }
        when (tab) {
            3 -> {
                offlineItems(
                    downloads = downloads,
                    entries = savedDownloads,
                    tasks = downloadTasks,
                    restoreKey = restoreOfflineKey,
                    onRestoreRequest = { restoreOfflineKey = it },
                    onRestored = { restoreOfflineKey = null },
                    onPlay = onPlayOffline
                )
            }
            2 -> {
                if (newRows.isEmpty()) {
                    item(key = "new-empty", contentType = "new-empty") {
                        EmptyNote("Keine neuen Folgen.")
                    }
                } else {
                    itemsIndexed(
                        newRows,
                        key = { _, entry -> "new-${entry.url}" },
                        contentType = { _, _ -> "new" }
                    ) { _, entry ->
                        val card = entry.toQuickInfoCard()
                        NewEpisodeRow(
                            entry = entry,
                            info = newEntries[entry.url],
                            onFocusState = { focused -> quickInfo.cardFocus(card, focused) },
                            onLongPress = { quickInfo.longPress(card) },
                            onClick = {
                                onOpenTitle(
                                    entry.url,
                                    LibraryStore.kindOf(entry.kind),
                                    LibraryStore.sourceOf(entry.source)
                                )
                            }
                        )
                    }
                }
            }
            1 -> {
                item(key = "watch-filter", contentType = "watch-filter") {
                    ChipRow(
                        labels = listOf("Alle") +
                            orderedKinds.map { entry -> "${entry.label} (${counts[entry] ?: 0})" },
                        selected = if (kind == null) 0 else 1 + orderedKinds.indexOf(kind),
                        onSelect = { index ->
                            watchFilterKind = orderedKinds.getOrNull(index - 1)?.name
                        },
                        hint = { index, _ ->
                            if (index == 0) "Hebt den Filter auf und zeigt alle Titel der $listLabel."
                            else "Zeigt nur ${orderedKinds.getOrNull(index - 1)?.label.orEmpty()} " +
                                "aus deiner $listLabel."
                        }
                    )
                }
                item(key = "watch-letters", contentType = "watch-letters") {
                    LetterRow(selected = pickedLetter, onSelect = { letter = it })
                }
                if (watchlist.isNotEmpty()) {
                    item(key = "watch-sort", contentType = "watch-sort") {
                        Column {
                            SortTitle()
                            ChipRow(
                                labels = listOf("Zuletzt hinzugefügt", "Titel A–Z"),
                                selected = if (byTitle) 1 else 0,
                                onSelect = { byTitle = it == 1 },
                                hint = { index, _ ->
                                    if (index == 0) "Sortiert nach dem Zeitpunkt, an dem du den Titel gemerkt hast."
                                    else "Sortiert die Titel alphabetisch von A bis Z."
                                },
                                markSelected = true
                            )
                        }
                    }
                }
                if (list.isEmpty()) {
                    item(key = "watch-empty", contentType = "watch-empty") {
                        EmptyNote(
                            when {
                                watchlist.isEmpty() ->
                                    "Noch nichts in der $listLabel. Nutze den ${savedList.button}-Knopf auf einer Detailseite."
                                pickedLetter != null ->
                                    "Unter „${Letters.label(pickedLetter)}“ ist nichts in der $listLabel."
                                else -> "In dieser Kategorie ist nichts in der $listLabel."
                            }
                        )
                    }
                } else {
                    itemsIndexed(
                        list,
                        key = { _, entry -> entry.url },
                        contentType = { _, _ -> "watch" }
                    ) { index, entry ->
                        val card = entry.toQuickInfoCard()
                        WatchRow(
                            entry = entry,
                            restoreFocus = restoreKey == entry.url,
                            onFocusState = { focused -> quickInfo.cardFocus(card, focused) },
                            onLongPress = { quickInfo.longPress(card) },
                            onRestored = { restoreKey = null },
                            onClick = {
                                val entryKind = LibraryStore.kindOf(entry.kind)
                                onOpenTitle(
                                    entry.url,
                                    entryKind,
                                    LibraryStore.sourceOf(entry.source)
                                )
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
            else -> {
                item(key = "continue-filter", contentType = "continue-filter") {
                    ChipRow(
                        labels = listOf("Alle") +
                            orderedKinds.map { entry ->
                                "${entry.label} (${continueCounts[entry] ?: 0})"
                            },
                        selected = if (pickedContinueKind == null) 0
                            else 1 + orderedKinds.indexOf(pickedContinueKind),
                        onSelect = { index ->
                            continueFilterKind = orderedKinds.getOrNull(index - 1)?.name
                        },
                        hint = { index, _ ->
                            if (index == 0) "Hebt den Filter auf und zeigt alle angefangenen Titel."
                            else "Zeigt nur ${orderedKinds.getOrNull(index - 1)?.label.orEmpty()} " +
                                "in Weiterschauen."
                        }
                    )
                }
                item(key = "continue-letters", contentType = "continue-letters") {
                    LetterRow(selected = pickedContinueLetter, onSelect = { continueLetter = it })
                }
                if (allContinue.isNotEmpty()) {
                    item(key = "continue-sort", contentType = "continue-sort") {
                        Column {
                            SortTitle()
                            ChipRow(
                                labels = listOf("Zuletzt gesehen", "Titel A–Z"),
                                selected = if (continueByTitle) 1 else 0,
                                onSelect = { continueByTitle = it == 1 },
                                hint = { index, _ ->
                                    if (index == 0) "Sortiert nach dem letzten Ansehen."
                                    else "Sortiert die Titel alphabetisch von A bis Z."
                                },
                                markSelected = true
                            )
                        }
                    }
                }
                if (continueList.isEmpty()) {
                    item(key = "continue-empty", contentType = "continue-empty") {
                        EmptyNote(
                            when {
                                allContinue.isEmpty() -> "Noch nichts angefangen."
                                pickedContinueLetter != null ->
                                    "Unter „${Letters.label(pickedContinueLetter)}“ ist nichts in Weiterschauen."
                                pickedContinueKind != null ->
                                    "In ${pickedContinueKind.label} ist nichts in Weiterschauen."
                                else -> "Kein Treffer in Weiterschauen."
                            }
                        )
                    }
                } else {
                    itemsIndexed(
                        continueList,
                        key = { _, entry -> entry.key },
                        contentType = { _, _ -> "continue" }
                    ) { index, entry ->
                        val card = entry.toQuickInfoCard()
                        ContinueRow(
                            entry = entry,
                            restoreFocus = restoreKey == entry.key,
                            onFocusState = { focused -> quickInfo.cardFocus(card, focused) },
                            onLongPress = { quickInfo.longPress(card) },
                            onRestored = { restoreKey = null },
                            onClick = { onPlayEpisode(entry) },
                            onRemove = {
                                restoreKey = continueList.getOrNull(index + 1)?.key
                                    ?: continueList.getOrNull(index - 1)?.key
                                // Remove every episode of the title, so an older
                                // episode does not come back as a new entry.
                                // Finished episodes stay as watched history.
                                library.hideProgress(
                                    LibraryLogic.sameShowFinishedKeys(progress, entry)
                                )
                                library.removeProgress(LibraryLogic.sameShowKeys(progress, entry))
                            }
                        )
                    }
                }
            }
        }
    }
    QuickInfoHost(quickInfo)
}

/** The A–Z bar: "Alle" first, then "#" for digits and symbols, then A to Z. */
@Composable
private fun LetterRow(selected: String?, onSelect: (String?) -> Unit) {
    ChipFlow(
        labels = listOf("Alle") + Letters.all.map { Letters.label(it) },
        selected = if (selected == null) 0 else 1 + Letters.all.indexOf(selected),
        onSelect = { index -> onSelect(if (index == 0) null else Letters.all[index - 1]) },
        hint = { index, label ->
            when {
                index == 0 -> "Hebt den Buchstabenfilter auf und zeigt alle Titel."
                label == "#" -> "Filtert die Liste auf Titel, die mit einer Zahl oder einem Symbol beginnen."
                else -> "Filtert die Liste auf Titel, die mit „$label“ beginnen."
            }
        },
        markSelected = true
    )
}

@Composable
private fun SortTitle() {
    Text(
        text = "Sortierung",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 2.dp)
    )
}

@Composable
internal fun EmptyNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NewEpisodeRow(
    entry: WatchEntry,
    info: NewEpisodeInfo?,
    onFocusState: (Boolean) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(8.dp))
            .onFocusChanged { onFocusState(it.isFocused) }
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueRow(
    entry: ProgressEntry,
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    onFocusState: (Boolean) -> Unit = {},
    onLongPress: () -> Unit = {},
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
                .onFocusChanged { onFocusState(it.isFocused) }
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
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
                    text = LibraryLogic.episodeLine(entry),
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
                .buttonHint(
                    "Aus Weiterschauen entfernen",
                    "Nimmt den Titel aus Weiterschauen. Gesehene Folgen bleiben als Verlauf erhalten."
                )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WatchRow(
    entry: WatchEntry,
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    onFocusState: (Boolean) -> Unit = {},
    onLongPress: () -> Unit = {},
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val listLabel = LocalAppSettings.current.savedList.label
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
                .onFocusChanged { onFocusState(it.isFocused) }
                .combinedClickable(onClick = onClick, onLongClick = onLongPress)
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
                .buttonHint(
                    "Aus der $listLabel entfernen",
                    "Nimmt den Titel aus deiner $listLabel. Der Fortschritt bleibt erhalten."
                )
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Aus der $listLabel entfernen",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
fun Poster(url: String?, width: Dp = 52.dp, height: Dp = 78.dp) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .width(width)
            .height(height)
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
