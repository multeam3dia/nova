package de.nova.player.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.source.Sources
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(onOpen: (Card) -> Unit) {
    val isTv = LocalIsTv.current
    var kindName by rememberSaveable { mutableStateOf(Kind.MOVIE.name) }
    val kind = Kind.valueOf(kindName)
    var query by rememberSaveable { mutableStateOf("") }
    var state by remember { mutableStateOf<Load<List<Card>>>(Load.Idle) }
    var editing by rememberSaveable { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    fun start(text: String) {
        if (text.isBlank()) return
        state = Load.Loading
        scope.launch {
            state = try {
                Load.Ok(Sources.of(kind).search(text))
            } catch (t: Throwable) {
                Load.Fail(t.message ?: "Unbekannter Fehler")
            }
            // On a TV the field would sit in the way of the results, so it goes away.
            if (isTv) editing = false
        }
    }

    LaunchedEffect(kind) {
        if (query.isNotBlank()) start(query)
    }

    Column(Modifier.fillMaxSize()) {
        ChipRow(
            labels = Kind.entries.map { it.label },
            selected = Kind.entries.indexOf(kind),
            onSelect = {
                kindName = Kind.entries[it].name
                if (query.isNotBlank()) {
                    state = Load.Idle
                    start(query)
                }
            }
        )
        if (!isTv || editing) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text("Titel suchen") },
                trailingIcon = {
                    IconButton(onClick = { start(query) }) {
                        Icon(Icons.Default.Search, contentDescription = "Suchen")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { start(query) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .focusRing(RoundedCornerShape(6.dp))
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Suche: „$query“",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { editing = true },
                    modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
                ) {
                    Text("Neu suchen")
                }
            }
        }
        Box(Modifier.weight(1f)) {
            when (val s = state) {
                Load.Idle -> EmptyBox("Suche in ${kind.label}.")
                is Load.Loading -> LoadingBox()
                is Load.Fail -> ErrorBox(s.message) { start(query) }
                is Load.Ok -> if (s.value.isEmpty()) {
                    EmptyBox("Kein Treffer für „$query“.")
                } else {
                    PosterGrid(s.value, onOpen)
                }
            }
        }
    }
}
