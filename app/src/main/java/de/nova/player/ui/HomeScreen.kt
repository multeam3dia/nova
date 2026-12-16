package de.nova.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Errors
import de.nova.player.core.Genre
import de.nova.player.core.Kind
import de.nova.player.core.PopularRow
import de.nova.player.data.Diagnose
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.SearchLogic
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.source.Cards
import de.nova.player.source.Letters
import de.nova.player.source.Sources
import de.nova.player.update.UpdateRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val POPULAR = 0
private const val ALPHABET = 1
private const val GENRE = 2
private const val SEARCH = 3

@Composable
fun HomeScreen(
    settings: SettingsStore,
    library: LibraryStore,
    pendingUpdate: UpdateRelease?,
    onOpenSettings: () -> Unit,
    onDismissUpdate: (Boolean) -> Unit,
    onOpen: (Card) -> Unit,
    onPlayEpisode: (ProgressEntry) -> Unit
) {
    var kindName by rememberSaveable { mutableStateOf(Kind.MOVIE.name) }
    val kind = Kind.valueOf(kindName)
    var section by rememberSaveable { mutableStateOf(POPULAR) }
    val scope = rememberCoroutineScope()
    val prefs by settings.flow.collectAsState(initial = Settings())
    val progress by library.progress.collectAsState()

    // The search state lives here, so the results stay when the user looks at
    // another section and comes back.
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<Load<List<Card>>>(Load.Idle) }
    // Global search is off by default: the search uses the category chosen
    // above. The switch "Alle Kategorien" turns it on and off.
    var searchAll by rememberSaveable { mutableStateOf(false) }
    // 0 = all catalogs (global search), 1 and up = the categories.
    val scopeIndex = if (searchAll) 0 else 1 + Kind.entries.indexOf(kind)
    var searchedKey by remember { mutableStateOf<Int?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    // Every new search gets a number. A late answer of an older search is dropped.
    var searchSeq by remember { mutableStateOf(0) }

    // On a phone the keyboard covers the lower part of the results. It closes
    // when a search starts, so the whole grid is visible. The focus stays
    // where it is: the results take it on a TV (see SearchSection).
    val keyboard = LocalSoftwareKeyboardController.current

    fun runSearch(text: String) {
        // The field keeps exactly what the user typed. Only the request uses
        // the trimmed text.
        val clean = text.trim()
        if (clean.isEmpty()) return
        val all = searchAll
        val chosen = kind
        searchedKey = scopeIndex
        results = Load.Loading
        keyboard?.hide()
        // A new search cancels the old one, so a late answer cannot replace the
        // results of the new request.
        searchJob?.cancel()
        val seq = ++searchSeq
        searchJob = scope.launch {
            try {
                val found = if (all) SearchLogic.all(clean) else Sources.of(chosen).search(clean)
                if (seq != searchSeq) return@launch
                val ranked = SearchLogic.relevance(found, clean)
                results = Load.Ok(ranked)
                settings.addSearch(clean)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (seq != searchSeq) return@launch
                Diagnose.record("Suche", t)
                results = Load.Fail(Errors.message(t))
            }
        }
    }

    // A new search scope needs a new search, otherwise the old results stay.
    LaunchedEffect(scopeIndex, section) {
        if (section == SEARCH && query.isNotBlank() && searchedKey != scopeIndex) {
            runSearch(query)
        }
    }

    // The category row stays visible in every section, also in the search.
    // Picking a category turns the global search off.
    val categoryLabels = Kind.entries.map { it.label }
    val categoryIndex = Kind.entries.indexOf(kind)
    fun pickKind(index: Int) {
        val next = Kind.entries.getOrNull(index) ?: return
        kindName = next.name
        searchAll = false
    }

    Column(Modifier.fillMaxSize()) {
        if (pendingUpdate != null) {
            UpdateBanner(
                tag = pendingUpdate.tag,
                onOpen = onOpenSettings,
                onLater = { onDismissUpdate(false) },
                onSkip = { onDismissUpdate(true) }
            )
        }
        if (LocalIsTv.current) {
            // Tabs are hard to reach with a remote, so the TV gets chips.
            ChipRow(
                labels = categoryLabels,
                selected = categoryIndex,
                onSelect = { index -> pickKind(index) }
            )
        } else {
            TabRow(
                selectedTabIndex = categoryIndex,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                categoryLabels.forEachIndexed { index, label ->
                    Tab(
                        selected = index == categoryIndex,
                        onClick = { pickKind(index) },
                        text = { Text(label) }
                    )
                }
            }
        }
        ChipRow(
            labels = listOf("Beliebt", "A–Z", "Genre", "Suche"),
            selected = section,
            onSelect = { section = it }
        )
        // The short "Weiterschauen" row sits on the landing view. So the user
        // does not need to open "Meine Liste" to continue.
        if (section == POPULAR) ContinueSection(progress, kind, onPlayEpisode)
        when (section) {
            POPULAR -> PopularSection(kind, onOpen)
            ALPHABET -> AlphabetSection(kind, onOpen)
            GENRE -> GenreSection(kind, onOpen)
            else -> SearchSection(
                kind = kind,
                query = query,
                onQueryChange = { query = it },
                results = results,
                history = prefs.searches,
                onSearch = { runSearch(it) },
                onClearHistory = { scope.launch { settings.clearSearches() } },
                onOpen = onOpen,
                allCategories = searchAll,
                onToggleAll = { searchAll = !searchAll }
            )
        }
    }
}

/**
 * A short banner for a new release. "Später" hides it for 24 hours,
 * "Überspringen" hides this version until a newer one comes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateBanner(
    tag: String,
    onOpen: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    // The text takes the full width above the buttons. So a narrow screen
    // never cuts off the buttons and never squeezes the text to nothing.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 4.dp)
    ) {
        Text(
            text = "Neue Version $tag ist da.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 4.dp)
        ) {
            androidx.compose.material3.FilledTonalButton(
                onClick = onOpen,
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Zum Update", maxLines = 1, softWrap = false) }
            androidx.compose.material3.FilledTonalButton(
                onClick = onLater,
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Später", maxLines = 1, softWrap = false) }
            androidx.compose.material3.FilledTonalButton(
                onClick = onSkip,
                modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
            ) { Text("Überspringen", maxLines = 1, softWrap = false) }
        }
    }
}

/**
 * A short horizontal row of started titles. A press on a card starts the
 * episode or film right away. Without started titles the row takes no room.
 */
@Composable
private fun ContinueSection(
    progress: Map<String, ProgressEntry>,
    kind: Kind,
    onPlay: (ProgressEntry) -> Unit
) {
    val entries = remember(progress, kind) { LibraryLogic.homeRow(progress, kind) }
    if (entries.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = "Weiterschauen",
            style = if (LocalIsTv.current) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 2.dp)
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // A key keeps a card in place when a new entry comes on top, so
            // the remote does not lose the focus on it.
            items(entries, key = { it.key }) { entry ->
                ContinueCard(entry = entry, onClick = { onPlay(entry) })
            }
        }
    }
}

@Composable
private fun ContinueCard(entry: ProgressEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .width(220.dp)
            .focusRing(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Poster(entry.poster)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 10.dp)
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
}

/**
 * Popular. The page itself puts its covers under several headings. Each
 * heading gets a chip, like the letter bar of A–Z, so one group is shown at a
 * time instead of the whole page.
 */
@Composable
private fun PopularSection(kind: Kind, onOpen: (Card) -> Unit) {
    val source = Sources.of(kind)
    var rows by remember(kind) { mutableStateOf<Load<List<PopularRow>>>(Load.Loading) }
    var attempt by remember(kind) { mutableStateOf(0) }
    var selected by rememberSaveable(kind) { mutableStateOf(0) }
    // The pages behind the first one, group by group.
    var extra by remember(kind, selected) { mutableStateOf<List<Card>>(emptyList()) }
    // 0 means: no page of the full list is shown yet. The first press of
    // "Mehr laden" loads page 1, not page 2, so no titles are skipped.
    var page by remember(kind, selected) { mutableStateOf(0) }
    var loadingMore by remember(kind, selected) { mutableStateOf(false) }
    var moreDone by remember(kind, selected) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(kind, attempt) {
        rows = Load.Loading
        selected = 0
        rows = try {
            val found = source.popularRows()
            // Without groups the whole page is one list.
            val loaded = if (found.isEmpty()) {
                listOf(PopularRow("Beliebt", source.popular()))
            } else found
            // Series and anime open on the current most watched group. Only
            // the covers of one group load at once, so the focus lands there.
            if (kind != Kind.MOVIE) {
                val nonEmpty = loaded.filter { it.cards.isNotEmpty() }
                val preferred = nonEmpty.indexOfFirst {
                    it.name.contains("Meistgesehen", ignoreCase = true)
                }
                if (preferred >= 0) selected = preferred
            }
            Load.Ok(loaded)
        } catch (t: Throwable) {
            Diagnose.record("Beliebt", t)
            Load.Fail(Errors.message(t))
        }
    }

    when (val s = rows) {
        is Load.Loading, Load.Idle -> LoadingBox()
        is Load.Fail -> ErrorBox(s.message) { attempt++ }
        is Load.Ok -> {
            val groups = s.value.filter { it.cards.isNotEmpty() }
            if (groups.isEmpty()) {
                EmptyBox("Keine Inhalte gefunden.")
            } else {
                val index = selected.coerceIn(0, groups.lastIndex)
                val group = groups[index]
                val startOnMostWatched = LocalIsTv.current && kind != Kind.MOVIE &&
                    groups.any { it.name.contains("Meistgesehen", ignoreCase = true) }
                Column(Modifier.fillMaxSize()) {
                    if (groups.size > 1) {
                        ChipRow(
                            labels = groups.map { it.name },
                            selected = index,
                            onSelect = { selected = it },
                            focusSelected = startOnMostWatched
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        PosterGrid(
                            cards = group.cards + extra,
                            onOpen = onOpen,
                            footer = {
                                if (group.moreUrl != null && !moreDone) {
                                    // The button stays in place while it loads.
                                    // A replaced button throws the focus away,
                                    // and a remote cannot click again.
                                    LoadMoreButton(
                                        if (loadingMore) "Wird geladen …" else "Mehr laden"
                                    ) {
                                        if (loadingMore) return@LoadMoreButton
                                        loadingMore = true
                                        scope.launch {
                                            // The block shows only the first few covers of
                                            // the full list. Page 1 holds the rest of that
                                            // first batch, so it comes first. When page 1
                                            // is known already, the next page follows in
                                            // the same press.
                                            var next = page
                                            var added = emptyList<Card>()
                                            while (added.isEmpty() && next < page + 3) {
                                                next += 1
                                                val fetched = runCatching {
                                                    source.popularPage(group, next)
                                                }.getOrDefault(emptyList())
                                                if (fetched.isEmpty()) break
                                                added = Cards.newOnly(
                                                    group.cards + extra,
                                                    fetched
                                                )
                                            }
                                            if (added.isEmpty()) {
                                                moreDone = true
                                            } else {
                                                page = next
                                                extra = (extra + added)
                                                    .distinctBy { it.url }
                                            }
                                            loadingMore = false
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * A–Z browsing. One letter loads one page at a time, so the list starts fast
 * and shows covers. The letter bar stays above the grid and is always one
 * press away, also on a TV.
 */
@Composable
private fun AlphabetSection(kind: Kind, onOpen: (Card) -> Unit) {
    val source = Sources.of(kind)
    var letter by rememberSaveable(kind) { mutableStateOf("A") }
    var items by remember(kind, letter) { mutableStateOf<List<Card>>(emptyList()) }
    var page by remember(kind, letter) { mutableStateOf(1) }
    var state by remember(kind, letter) { mutableStateOf<Load<Unit>>(Load.Loading) }
    var more by remember(kind, letter) { mutableStateOf(false) }
    var allLoaded by remember(kind, letter) { mutableStateOf(false) }
    var loadingAll by remember(kind, letter) { mutableStateOf(false) }
    var filter by rememberSaveable(kind, letter) { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    suspend fun load(target: Int) {
        if (target == 1) state = Load.Loading else more = true
        try {
            val next = source.byLetter(letter, target)
            if (target == 1) {
                items = next
                allLoaded = next.isEmpty()
            } else if (next.isEmpty()) {
                allLoaded = true
            } else {
                items = (items + next).distinctBy { it.url }
            }
            page = target
            state = Load.Ok(Unit)
        } catch (t: Throwable) {
            // A title that cannot load further keeps its covers on screen. The
            // "Mehr laden" button stays, so the remote keeps its focus and can
            // simply press again.
            if (target == 1) {
                Diagnose.record("A-Z", t)
                state = Load.Fail(Errors.message(t))
            }
        } finally {
            more = false
        }
    }

    LaunchedEffect(kind, letter) {
        filter = ""
        load(1)
    }

    // A typed filter looks at the whole letter, not only at the pages loaded
    // so far. So the rest of the letter loads page by page while the user types.
    LaunchedEffect(kind, letter, filter.isNotBlank(), state is Load.Ok) {
        if (filter.isBlank() || state !is Load.Ok || allLoaded || loadingAll) {
            return@LaunchedEffect
        }
        loadingAll = true
        try {
            val last = page + 200
            var next = page + 1
            while (!allLoaded && next <= last) {
                val got = try {
                    source.byLetter(letter, next)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Diagnose.record("A-Z", t)
                    break
                }
                if (got.isEmpty()) {
                    allLoaded = true
                    break
                }
                items = (items + got).distinctBy { it.url }
                page = next
                next += 1
            }
        } finally {
            loadingAll = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        ChipRow(
            labels = Letters.all.map { Letters.label(it) },
            selected = Letters.all.indexOf(letter),
            onSelect = { index ->
                val next = Letters.all[index]
                if (next != letter) letter = next
            }
        )
        // The keyboard opens only after OK on the field, also on a TV.
        TvTextField(
            value = filter,
            onValueChange = { filter = it },
            label = "Im Verzeichnis filtern",
            modifier = Modifier
                .fillMaxWidth()
                // No fixed height: the field takes the height it needs for
                // the label and the text. A fixed height cut the text off at
                // the bottom.
                .padding(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 8.dp)
        )
        val needle = filter.trim()
        val shown = if (needle.isEmpty()) items
        else items.filter { it.title.contains(needle, ignoreCase = true) }
        Box(Modifier.weight(1f)) {
            when (val s = state) {
                is Load.Loading, Load.Idle -> LoadingBox()
                is Load.Fail -> ErrorBox(s.message) { scope.launch { load(1) } }
                is Load.Ok -> when {
                    shown.isEmpty() && (loadingAll || more) -> LoadingBox()
                    shown.isEmpty() -> EmptyBox("Unter „${Letters.label(letter)}“ steht nichts.")
                    else -> PosterGrid(
                        cards = shown,
                        onOpen = onOpen,
                        footer = {
                            if (!allLoaded) {
                                LoadMoreButton(
                                    if (more || loadingAll) "Wird geladen …"
                                    else "Mehr laden (${shown.size})"
                                ) {
                                    if (more || loadingAll) return@LoadMoreButton
                                    scope.launch { load(page + 1) }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun GenreSection(kind: Kind, onOpen: (Card) -> Unit) {
    val source = Sources.of(kind)
    var genres by remember(kind) { mutableStateOf<Load<List<Genre>>>(Load.Loading) }
    var genreAttempt by remember(kind) { mutableStateOf(0) }
    var selected by remember(kind) { mutableStateOf<Genre?>(null) }
    var cards by remember(kind) { mutableStateOf<Load<List<Card>>>(Load.Idle) }
    var cardAttempt by remember(kind) { mutableStateOf(0) }
    var page by remember(kind) { mutableStateOf(1) }
    var more by remember(kind) { mutableStateOf<List<Card>>(emptyList()) }
    var loadingMore by remember(kind) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(kind, genreAttempt) {
        genres = Load.Loading
        genres = try {
            Load.Ok(source.genres())
        } catch (t: Throwable) {
            Diagnose.record("Genre", t)
            Load.Fail(Errors.message(t))
        }
    }

    LaunchedEffect(selected, cardAttempt) {
        val genre = selected ?: return@LaunchedEffect
        cards = Load.Loading
        page = 1
        more = emptyList()
        cards = try {
            Load.Ok(source.byGenre(genre.slug, 1))
        } catch (t: Throwable) {
            Diagnose.record("Genre", t)
            Load.Fail(Errors.message(t))
        }
    }

    Column(Modifier.fillMaxSize()) {
        when (val g = genres) {
            is Load.Loading, Load.Idle -> LoadingBox()
            is Load.Fail -> ErrorBox(g.message) { genreAttempt++ }
            is Load.Ok -> ChipRow(
                labels = listOf("Alle Genres") + g.value.map { it.name },
                selected = g.value.indexOfFirst { it.slug == selected?.slug } + 1,
                onSelect = { index ->
                    val next = if (index == 0) null else g.value[index - 1]
                    if (next?.slug == selected?.slug) cardAttempt++ else selected = next
                }
            )
        }
        when (val c = cards) {
            Load.Idle -> EmptyBox("Wähle ein Genre.")
            is Load.Loading -> LoadingBox()
            is Load.Fail -> ErrorBox(c.message) { cardAttempt++ }
            is Load.Ok -> PosterGrid(
                cards = c.value + more,
                onOpen = onOpen,
                footer = {
                    LoadMoreButton(if (loadingMore) "Wird geladen …" else "Mehr laden") {
                        val genre = selected ?: return@LoadMoreButton
                        if (loadingMore) return@LoadMoreButton
                        loadingMore = true
                        scope.launch {
                            val next = runCatching { source.byGenre(genre.slug, page + 1) }
                                .getOrDefault(emptyList())
                            if (next.isNotEmpty()) {
                                page += 1
                                more = more + next
                            }
                            loadingMore = false
                        }
                    }
                }
            )
        }
    }
}
