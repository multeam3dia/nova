package de.nova.player.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // On a TV this is a plain row until the user presses OK on it.
            TvTextField(
                value = query,
                onValueChange = { query = it },
                label = "Titel suchen",
                onDone = { start(query) },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
            if (!isTv) {
                IconButton(onClick = { start(query) }) {
                    Icon(Icons.Default.Search, contentDescription = "Suchen")
                }
            }
        }
        if (isTv) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { start(query) },
                    modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Suchen")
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
