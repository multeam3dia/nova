package de.nova.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
    onOpen: (Card) -> Unit
) {
    val isTv = LocalIsTv.current
    // The history shows only for a few seconds while the search field has the
    // focus. When a cover takes the focus it goes away at once and the
    // results get the room.
    var fieldFocused by remember { mutableStateOf(false) }
    var historyVisible by remember { mutableStateOf(false) }
    LaunchedEffect(fieldFocused, history.size) {
        historyVisible = fieldFocused && history.isNotEmpty()
        if (historyVisible) {
            delay(4000)
            historyVisible = false
        }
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
                    // A flat field leaves more height for the covers. The
                    // title under a cover then stays clear of the field.
                    .onFocusChanged { fieldFocused = it.isFocused || it.hasFocus }
                    .height(if (isTv) 52.dp else 56.dp)
                    .padding(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 12.dp)
            )
            if (!isTv) {
                IconButton(onClick = { onSearch(query) }) {
                    Icon(Icons.Default.Search, contentDescription = "Suchen")
                }
            }
        }
        // The history stays visible after a search too, so the user always
        // sees the last terms and can pick one with the remote.
        if (history.isNotEmpty() && historyVisible) {
            HistoryRow(history, onSearch, onClearHistory)
        }
        Box(Modifier.weight(1f)) {
            when (results) {
                Load.Idle -> EmptyBox("Tippe einen Titel ein.")
                is Load.Loading -> LoadingBox()
                is Load.Fail -> ErrorBox(results.message) { onSearch(query) }
                is Load.Ok -> if (results.value.isEmpty()) {
                    EmptyBox("Kein Treffer für „$query“ in ${kind.label}.")
                } else {
                    // On a TV the first hit takes the focus. The history chip
                    // that started the search would leave the remote without
                    // a target otherwise.
                    PosterGrid(results.value, onOpen, focusFirst = isTv)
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
