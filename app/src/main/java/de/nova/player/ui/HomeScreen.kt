package de.nova.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Genre
import de.nova.player.core.Kind
import de.nova.player.source.Sources
import kotlinx.coroutines.launch

private const val POPULAR = 0
private const val ALPHABET = 1
private const val GENRE = 2

@Composable
fun HomeScreen(onOpen: (Card) -> Unit) {
    var kindName by rememberSaveable { mutableStateOf(Kind.MOVIE.name) }
    val kind = Kind.valueOf(kindName)
    var section by rememberSaveable { mutableStateOf(POPULAR) }

    Column(Modifier.fillMaxSize()) {
        if (LocalIsTv.current) {
            // Tabs are hard to reach with a remote, so the TV gets chips.
            ChipRow(
                labels = Kind.entries.map { it.label },
                selected = Kind.entries.indexOf(kind),
                onSelect = { kindName = Kind.entries[it].name }
            )
        } else {
            TabRow(
                selectedTabIndex = Kind.entries.indexOf(kind),
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Kind.entries.forEach { entry ->
                    Tab(
                        selected = entry == kind,
                        onClick = { kindName = entry.name },
                        text = { Text(entry.label) }
                    )
                }
            }
        }
        ChipRow(
            labels = listOf("Beliebt", "A–Z", "Genre"),
            selected = section,
            onSelect = { section = it }
        )
        when (section) {
            POPULAR -> PopularSection(kind, onOpen)
            ALPHABET -> CatalogSection(kind, onOpen)
            else -> GenreSection(kind, onOpen)
        }
    }
}

@Composable
private fun PopularSection(kind: Kind, onOpen: (Card) -> Unit) {
    var state by remember(kind) { mutableStateOf<Load<List<Card>>>(Load.Loading) }
    var attempt by remember(kind) { mutableStateOf(0) }
    LaunchedEffect(kind, attempt) {
        state = Load.Loading
        state = try {
            Load.Ok(Sources.of(kind).popular())
        } catch (t: Throwable) {
            Load.Fail(t.message ?: "Unbekannter Fehler")
        }
    }
    when (val s = state) {
        is Load.Loading, Load.Idle -> LoadingBox()
        is Load.Fail -> ErrorBox(s.message) { attempt++ }
        is Load.Ok -> if (s.value.isEmpty()) {
            EmptyBox("Keine Inhalte gefunden.")
        } else {
            PosterGrid(s.value, onOpen)
        }
    }
}

@Composable
private fun CatalogSection(kind: Kind, onOpen: (Card) -> Unit) {
    val source = Sources.of(kind)
    var page by remember(kind) { mutableStateOf(1) }
    var items by remember(kind) { mutableStateOf<List<Card>>(emptyList()) }
    var state by remember(kind) { mutableStateOf<Load<Unit>>(Load.Loading) }
    var filter by rememberSaveable(kind) { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    suspend fun load(target: Int) {
        if (target == 1) state = Load.Loading
        try {
            val next = source.catalog(target)
            items = if (target == 1) next else items + next
            page = target
            state = Load.Ok(Unit)
        } catch (t: Throwable) {
            state = Load.Fail(t.message ?: "Unbekannter Fehler")
        }
    }

    LaunchedEffect(kind) {
        items = emptyList()
        load(1)
    }

    when (val s = state) {
        is Load.Loading -> LoadingBox()
        is Load.Fail -> ErrorBox(s.message) { scope.launch { load(1) } }
        else -> {
            val shown = if (filter.isBlank()) items
            else items.filter { it.title.contains(filter, ignoreCase = true) }
            Column(Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    singleLine = true,
                    label = { Text("Im Verzeichnis filtern") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
                PosterGrid(
                    cards = shown,
                    onOpen = onOpen,
                    footer = {
                        if (filter.isBlank()) {
                            TextButton(
                                onClick = { scope.launch { load(page + 1) } },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp)
                            ) {
                                Text("Mehr laden (${items.size} geladen)")
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun GenreSection(kind: Kind, onOpen: (Card) -> Unit) {
    val source = Sources.of(kind)
    var genres by remember(kind) { mutableStateOf<Load<List<Genre>>>(Load.Loading) }
    var selected by remember(kind) { mutableStateOf<Genre?>(null) }
    var cards by remember(kind) { mutableStateOf<Load<List<Card>>>(Load.Idle) }
    var page by remember(kind) { mutableStateOf(1) }
    var more by remember(kind) { mutableStateOf<List<Card>>(emptyList()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(kind) {
        genres = try {
            Load.Ok(source.genres())
        } catch (t: Throwable) {
            Load.Fail(t.message ?: "Unbekannter Fehler")
        }
    }

    LaunchedEffect(selected) {
        val genre = selected ?: return@LaunchedEffect
        cards = Load.Loading
        page = 1
        more = emptyList()
        cards = try {
            Load.Ok(source.byGenre(genre.slug, 1))
        } catch (t: Throwable) {
            Load.Fail(t.message ?: "Unbekannter Fehler")
        }
    }

    Column(Modifier.fillMaxSize()) {
        when (val g = genres) {
            is Load.Loading, Load.Idle -> LoadingBox()
            is Load.Fail -> ErrorBox(g.message) { }
            is Load.Ok -> ChipRow(
                labels = listOf("Alle Genres") + g.value.map { it.name },
                selected = g.value.indexOfFirst { it.slug == selected?.slug } + 1,
                onSelect = { index ->
                    selected = if (index == 0) null else g.value[index - 1]
                }
            )
        }
        when (val c = cards) {
            Load.Idle -> EmptyBox("Wähle ein Genre.")
            is Load.Loading -> LoadingBox()
            is Load.Fail -> ErrorBox(c.message)
            is Load.Ok -> PosterGrid(
                cards = c.value + more,
                onOpen = onOpen,
                footer = {
                    TextButton(
                        onClick = {
                            val genre = selected ?: return@TextButton
                            scope.launch {
                                val next = runCatching { source.byGenre(genre.slug, page + 1) }
                                    .getOrDefault(emptyList())
                                if (next.isEmpty()) {
                                    more = more
                                } else {
                                    page += 1
                                    more = more + next
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                    ) {
                        Text("Mehr laden")
                    }
                }
            )
        }
    }
}

@Composable
fun SimpleGrid(cards: List<Card>, onOpen: (Card) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(112.dp),
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(cards, key = { it.url + it.title }) { card ->
            PosterCard(card, { onOpen(card) }, null)
        }
        item(span = { GridItemSpan(maxLineSpan) }) { }
    }
}
