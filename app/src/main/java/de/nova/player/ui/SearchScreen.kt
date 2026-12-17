package de.nova.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Kind
import kotlinx.coroutines.delay

// About one third shorter than before (5 s).
private const val HISTORY_HIDE_MS = 3_300L

/**
 * The search part of the start screen. The state lives in [HomeScreen], so the
 * results stay when the user looks at another section and comes back.
 */
@Composable
fun SearchSection(
    kind: Kind,
    query: String,
    onQueryChange: (String) -> Unit,
    results: Load<List<Card>>,
    history: List<String>,
    onSearch: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpen: (Card) -> Unit,
    /** True when the search looks in all three catalogs together. */
    allCategories: Boolean,
    onToggleAll: () -> Unit
) {
    val isTv = LocalIsTv.current
    // The history shows while the search field or a chip of the history has
    // the focus. After the focus leaves, it stays a few seconds, so the user
    // has time to move to a chip and pick a term.
    var fieldFocused by remember { mutableStateOf(false) }
    var historyFocused by remember { mutableStateOf(false) }
    var historyVisible by remember { mutableStateOf(false) }
    LaunchedEffect(fieldFocused || historyFocused, history) {
        if (history.isEmpty()) {
            historyVisible = false
        } else if (fieldFocused || historyFocused) {
            historyVisible = true
        } else {
            delay(HISTORY_HIDE_MS)
            historyVisible = false
        }
    }
    // Going down to the covers closes the history right away, also on a phone
    // where the focus stays on the search field while scrolling.
    fun closeHistory() {
        historyVisible = false
        // The covers hold the focus now, so the field is no longer active.
        fieldFocused = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // On a TV this is a plain row until the user presses OK on it.
            TvTextField(
                value = query,
                onValueChange = onQueryChange,
                label = "Titel suchen",
                onDone = { onSearch(query) },
                modifier = Modifier
                    .weight(1f)
                    // No fixed height: the field takes the height it needs for
                    // the label and the text. A fixed height cut the text off
                    // at the bottom.
                    .onFocusChanged { fieldFocused = it.isFocused || it.hasFocus }
                    .padding(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 8.dp)
            )
            if (!isTv) {
                IconButton(onClick = { onSearch(query) }) {
                    Icon(Icons.Default.Search, contentDescription = "Suchen")
                }
            }
        }
        // One switch under the search field: on looks in all three catalogs
        // together, off looks only in the category chosen above. The chip
        // is highlighted while the global search is on.
        ChipRow(
            labels = listOf("Alle Kategorien"),
            selected = if (allCategories) 0 else -1,
            onSelect = { onToggleAll() },
            markSelected = true
        )
        // The history stays visible after a search too, so the user always
        // sees the last terms and can pick one with the remote.
        if (history.isNotEmpty() && historyVisible) {
            // hasFocus also reports the focus of the chips inside, so the
            // history stays while the user picks a term.
            Box(Modifier.onFocusChanged { historyFocused = it.hasFocus }) {
                HistoryRow(
                    history,
                    onSelect = { text ->
                        // The chosen term also goes into the field.
                        onQueryChange(text)
                        onSearch(text)
                    },
                    onClear = onClearHistory
                )
            }
        }
        Box(Modifier.weight(1f)) {
            when (results) {
                Load.Idle -> EmptyBox("Tippe einen Titel ein.")
                is Load.Loading -> LoadingBox()
                is Load.Fail -> ErrorBox(results.message) { onSearch(query) }
                is Load.Ok -> if (results.value.isEmpty()) {
                    EmptyBox(
                        if (allCategories) "Kein Treffer für „$query“."
                        else "Kein Treffer für „$query“ in ${kind.label}."
                    )
                } else {
                    // On a TV the first hit takes the focus. The history chip
                    // that started the search would leave the remote without
                    // a target otherwise.
                    // The kind label is only needed when all catalogs are in
                    // the list. In one category every cover has the same kind.
                    PosterGrid(
                        results.value,
                        onOpen = { card ->
                            closeHistory()
                            onOpen(card)
                        },
                        focusFirst = isTv,
                        showKind = allCategories,
                        onItemFocus = { closeHistory() }
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    history: List<String>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // A key keeps a history chip in place when a new term comes on top,
        // so the remote does not lose the focus on it.
        items(history, key = { "h_$it" }) { text ->
            FilterChip(
                selected = false,
                onClick = { onSelect(text) },
                label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.focusRing(CircleShape)
            )
        }
        item(key = "clear") {
            TextButton(
                onClick = onClear,
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) {
                Text("Verlauf löschen")
            }
        }
    }
}
