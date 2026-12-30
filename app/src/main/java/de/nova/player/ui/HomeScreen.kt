package de.nova.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Errors
import de.nova.player.core.Genre
import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.PopularRow
import de.nova.player.core.SearchHits
import de.nova.player.data.Diagnose
import de.nova.player.data.GenreUsage
import de.nova.player.data.HomeOrder
import de.nova.player.data.HomeSnapshot
import de.nova.player.data.LibraryLogic
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.QuickInfoArea
import de.nova.player.data.SearchLogic
import de.nova.player.data.SearchSuggestLogic
import de.nova.player.data.Settings
import de.nova.player.data.SettingsStore
import de.nova.player.data.TitleDiagnose
import de.nova.player.source.Cards
import de.nova.player.source.ContentSource
import de.nova.player.source.Letters
import de.nova.player.source.SeriesAnimeFilter
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val POPULAR = 0
private const val ALPHABET = 1
private const val GENRE = 2
private const val SEARCH = 3

// Pages one press on "Mehr laden" fetches at most.
private const val POPULAR_MORE_PAGES = 6
private const val MORE_PAGES = 3

private fun sectionKey(section: Int): String = when (section) {
    POPULAR -> "POPULAR"
    ALPHABET -> "ALPHABET"
    GENRE -> "GENRE"
    else -> "SEARCH"
}

private fun sectionFromKey(key: String): Int? = when (key) {
    "POPULAR" -> POPULAR
    "ALPHABET" -> ALPHABET
    "GENRE" -> GENRE
    "SEARCH" -> SEARCH
    else -> null
}

@Composable
internal fun HomeScreen(
    settings: SettingsStore,
    library: LibraryStore,
    feed: HomeFeedState,
    online: Boolean,
    snapshot: HomeSnapshot,
    startStatus: StartStatus,
    onOpenOffline: () -> Unit,
    onOpen: (Card) -> Unit,
    onOpenPerson: (PersonHit) -> Unit,
    onPlayEpisode: (ProgressEntry) -> Unit
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { startStatus.markOpened() }
    // Null until the stored settings are read, so a saved choice on this
    // screen is not replaced by the default order for one frame.
    val loadedPrefs by produceState<Settings?>(initialValue = null, settings) {
        settings.flow.collect { value = it }
    }
    val prefs = loadedPrefs ?: Settings()
    val prefsLoaded = loadedPrefs != null
    val progress by library.progress.collectAsState()

    // The user can set the order of the categories and the sections.
    val categoryKinds = HomeOrder.orderedKinds(prefs.kindOrder)
    val sectionOrder = prefs.sectionOrder
        .mapNotNull { key -> sectionFromKey(key) }
        .ifEmpty { listOf(POPULAR, ALPHABET, GENRE, SEARCH) }
    // The entry in first place is opened first. A new first entry replaces it.
    val firstKindName = categoryKinds.first().name
    val firstSection = sectionOrder.first()
    var kindName by rememberSaveable { mutableStateOf(firstKindName) }
    val kind = Kind.valueOf(kindName)
    var section by rememberSaveable { mutableStateOf(firstSection) }
    var openedKind by rememberSaveable { mutableStateOf(firstKindName) }
    var openedSection by rememberSaveable { mutableStateOf(firstSection) }

    // The search state lives here while the user stays in the main category.
    // A section change keeps text and results; a category change clears them.
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<Load<SearchHits>>(Load.Idle) }
    // Suggestions for the text the user is typing. They come from the same
    // search as the results, after a short wait.
    var suggestions by remember { mutableStateOf<List<Card>>(emptyList()) }
    var suggestSeq by remember { mutableStateOf(0) }
    // Global search is off by default: the search uses the category chosen
    // above. The switch "Alle Kategorien" turns it on and off.
    var searchAll by rememberSaveable { mutableStateOf(false) }
    // 0 = all catalogs (global search), 1 and up = the categories.
    val scopeIndex = if (searchAll) 0 else 1 + Kind.entries.indexOf(kind)
    var searchedKey by remember { mutableStateOf<Int?>(null) }
    // The trimmed text the shown results were searched with.
    var searchedText by remember { mutableStateOf<String?>(null) }
    // The extra film source setting the shown results were searched with.
    var searchedExtraMovieSource by remember { mutableStateOf<Boolean?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    // Every new search gets a number. A late answer of an older search is dropped.
    var searchSeq by remember { mutableStateOf(0) }
    var searchStartedAt by remember { mutableStateOf(0L) }

    // On a phone the keyboard covers the lower part of the results. It closes
    // when a search starts, so the whole grid is visible. The focus stays
    // where it is: the results take it on a TV (see SearchSection).
    val keyboard = LocalSoftwareKeyboardController.current

    /** Drops the shown results and a running search, but keeps the field text. */
    fun dropResults() {
        // Bump the number first, so the cancelled job sees that it is old and
        // does not log a second abort.
        searchSeq += 1
        searchJob?.cancel()
        searchJob = null
        searchStartedAt = 0L
        results = Load.Idle
        searchedKey = null
        searchedText = null
        searchedExtraMovieSource = null
    }

    // A new main category starts with an empty search field. Within a
    // category the text and results stay, also across its sections.
    fun clearSearch(reason: String) {
        val job = searchJob
        if (job?.isActive == true) {
            val elapsed = if (searchStartedAt > 0L) {
                System.currentTimeMillis() - searchStartedAt
            } else 0L
            val area = if (searchAll) "ALLE" else kind.name
            Diagnose.log(
                "Suche",
                "Abbruch Suchbegriff=${TitleDiagnose.quoted(query.trim())}, Bereich=$area, " +
                    "Grund=$reason, Dauer=$elapsed ms"
            )
        }
        dropResults()
        query = ""
        keyboard?.hide()
    }

    // When the settings are loaded or the order changes, the entry in first
    // place becomes the opened category and section.
    LaunchedEffect(firstKindName, prefsLoaded) {
        if (!prefsLoaded) return@LaunchedEffect
        if (openedKind != firstKindName) {
            openedKind = firstKindName
            if (kindName != firstKindName) {
                clearSearch("Reihenfolge")
                kindName = firstKindName
                feed.clear()
            }
        }
    }
    LaunchedEffect(firstSection, prefsLoaded) {
        if (!prefsLoaded) return@LaunchedEffect
        if (openedSection != firstSection) {
            openedSection = firstSection
            if (section != firstSection) {
                feed.clear()
                section = firstSection
            }
        }
    }
    // Search starts without a network request, so the start is ready at once.
    LaunchedEffect(section, prefsLoaded) {
        if (prefsLoaded && section == SEARCH) startStatus.markLoaded()
    }

    fun runSearch(text: String, reason: String = "Eingabe") {
        // The field keeps exactly what the user typed. Only the request uses
        // the trimmed text.
        val clean = text.trim()
        if (clean.isEmpty()) return
        val all = searchAll
        val chosen = kind
        val historyScope = scopeIndex
        val area = if (all) "ALLE" else chosen.name
        val variants = SearchLogic.queries(clean)
        val extraMovieSource = prefs.extraMovieSource
        searchedKey = scopeIndex
        searchedText = clean
        searchedExtraMovieSource = extraMovieSource
        // A new search cancels the old one, so a late answer cannot replace the
        // results of the new request.
        val seq = ++searchSeq
        val oldJob = searchJob
        if (oldJob?.isActive == true) {
            val elapsed = if (searchStartedAt > 0L) {
                System.currentTimeMillis() - searchStartedAt
            } else 0L
            Diagnose.log(
                "Suche",
                "Abbruch vorherige Suche Suchbegriff=${TitleDiagnose.quoted(query.trim())}, " +
                    "Bereich=$area, Grund=neue Suche, Dauer=$elapsed ms"
            )
        }
        oldJob?.cancel()
        searchJob = null
        searchStartedAt = 0L
        // The same text in the same scope shows the kept result at once.
        val cached = SearchLogic.cached(historyScope, clean, extraMovieSource)
        if (cached != null) {
            results = Load.Ok(cached)
            keyboard?.hide()
            Diagnose.log(
                "Suche",
                "Cache Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area, " +
                    "Grund=$reason, Treffer=${cached.cards.size}, Personen=${cached.people.size}"
            )
            scope.launch { settings.addSearch(historyScope, clean) }
            return
        }
        results = Load.Loading
        keyboard?.hide()
        Diagnose.log(
            "Suche",
            "Start Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area, " +
                "Varianten=[${variants.joinToString(" | ") { TitleDiagnose.quoted(it) }}], Grund=$reason"
        )
        val started = System.currentTimeMillis()
        searchStartedAt = started
        searchJob = scope.launch {
            val trace: (String) -> Unit = { message ->
                Diagnose.log(
                    "Suche",
                    "Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area: $message"
                )
            }
            try {
                val found = if (all) {
                    SearchLogic.all(clean, trace, extraMovieSource)
                } else {
                    SearchLogic.one(chosen, clean, trace, extraMovieSource)
                }
                if (seq != searchSeq) {
                    Diagnose.log(
                        "Suche",
                        "Abgebrochen Suchbegriff=${TitleDiagnose.quoted(clean)}, " +
                            "Bereich=$area (neuere Suche)"
                    )
                    return@launch
                }
                val ranked = SearchLogic.rank(found, clean)
                if (ranked.cards.size != found.cards.size) {
                    Diagnose.log(
                        "Suche",
                        "Relevanz Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area: " +
                            "${found.cards.size - ranked.cards.size} von ${found.cards.size} ohne Titelbezug verworfen"
                    )
                }
                Diagnose.log(
                    "Suche",
                    "Ergebnis Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area, " +
                        "Titel=${ranked.cards.size}, Personen=${ranked.people.size}, " +
                        "Dauer=${System.currentTimeMillis() - started} ms, " +
                        "Liste=[${TitleDiagnose.cardList(ranked.cards)}]"
                )
                SearchLogic.remember(historyScope, clean, ranked, extraMovieSource)
                results = Load.Ok(ranked)
                settings.addSearch(historyScope, clean)
            } catch (c: CancellationException) {
                if (seq == searchSeq) {
                    Diagnose.log(
                        "Suche",
                        "Abbruch Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area, " +
                            "Grund=Ansicht verlassen, Dauer=${System.currentTimeMillis() - started} ms"
                    )
                }
                throw c
            } catch (t: Throwable) {
                if (seq != searchSeq) return@launch
                Diagnose.record(
                    "Suche",
                    "Suchbegriff=${TitleDiagnose.quoted(clean)}, Bereich=$area, " +
                        "Varianten=[${variants.joinToString(" | ") { TitleDiagnose.quoted(it) }}], " +
                        "Dauer=${System.currentTimeMillis() - started} ms",
                    t
                )
                results = Load.Fail(Errors.message(t))
            }
        }
    }

    // A new search scope ("Alle Kategorien") needs a new search, otherwise the
    // old results stay. Coming back from the details screen also starts the
    // search again; the memory cache answers at once for a known text.
    LaunchedEffect(scopeIndex, section, prefsLoaded, prefs.extraMovieSource) {
        if (!prefsLoaded) return@LaunchedEffect
        if (section != SEARCH) return@LaunchedEffect
        if (query.isBlank()) {
            if (results !is Load.Idle || searchedKey != null || searchedText != null) {
                dropResults()
            }
        } else if (searchedText != null && searchedExtraMovieSource != prefs.extraMovieSource) {
            // The setting changed: old results may contain the extra source. Search again.
            dropResults()
            runSearch(query, "Filmquelle geändert")
        } else if (SearchSessionLogic.needsSearch(searchedKey, searchedText, scopeIndex, query)) {
            val reason = if (results is Load.Idle) "Wiederherstellung nach Rückkehr" else "Bereichswechsel"
            runSearch(query, reason)
        }
    }

    // An empty field shows no old covers.
    LaunchedEffect(query) {
        if (query.isBlank() && results !is Load.Idle) {
            dropResults()
        }
    }

    // Autocomplete: while the user types, a short wait, then the matching
    // titles appear under the field. A new keystroke cancels the old request.
    LaunchedEffect(
        query, section, searchAll, kind, prefsLoaded, prefs.extraMovieSource, searchedText
    ) {
        val clean = query.trim()
        if (!prefsLoaded || section != SEARCH || !SearchSuggestLogic.enabled(query) ||
            searchedText == clean
        ) {
            suggestSeq += 1
            suggestions = emptyList()
            return@LaunchedEffect
        }
        val all = searchAll
        val chosen = kind
        val extraMovieSource = prefs.extraMovieSource
        val seq = ++suggestSeq
        delay(SearchSuggestLogic.DELAY_MS)
        val found = try {
            val hits = if (all) {
                SearchLogic.all(clean, extraMovieSource = extraMovieSource)
            } else {
                SearchLogic.one(chosen, clean, extraMovieSource = extraMovieSource)
            }
            SearchSuggestLogic.titles(SearchLogic.rank(hits, clean).cards, clean)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            emptyList()
        }
        if (seq == suggestSeq) suggestions = found
    }

    // The category row stays visible in every section, also in the search.
    // Picking a category turns the global search off.
    val categoryLabels = categoryKinds.map { it.label }
    val categoryIndex = categoryKinds.indexOf(kind).coerceAtLeast(0)
    fun pickKind(index: Int) {
        val next = categoryKinds.getOrNull(index) ?: return
        val categoryChange = SearchSessionLogic.changesCategory(kind, next)
        if (categoryChange) {
            // A category switch is a view change: drop the old search.
            clearSearch("Kategoriewechsel")
            kindName = next.name
        }
        // A new main category or a jump back to the first section closes the
        // loaded extra entries. The same category in the same section keeps them.
        if (categoryChange || section != firstSection) feed.clear()
        searchAll = false
        // A category opens the first section in the chosen order. Only the
        // section is selected; the focus stays on the category chip that was
        // pressed.
        section = firstSection
    }

    // Old covers never show under other text or in another scope.
    val shownResults = if (
        SearchSessionLogic.showsResults(searchedKey, searchedText, scopeIndex, query)
    ) {
        results
    } else {
        Load.Idle
    }

    Column(Modifier.fillMaxSize()) {
        if (LocalIsTv.current) {
            // Tabs are hard to reach with a remote, so the TV gets chips.
            ChipRow(
                labels = categoryLabels,
                selected = categoryIndex,
                onSelect = { index -> pickKind(index) },
                hint = { _, label ->
                    "Wechselt zu $label und öffnet den Bereich " +
                        "„${HomeOrder.sectionLabel(sectionKey(firstSection))}“."
                }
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
            labels = sectionOrder.map { HomeOrder.sectionLabel(sectionKey(it)) },
            selected = sectionOrder.indexOf(section).coerceAtLeast(0),
            onSelect = { index ->
                val next = sectionOrder.getOrNull(index) ?: return@ChipRow
                // Only the section changes; text and results stay in the
                // main category. The extra entries of "Mehr laden" close.
                if (next != section) {
                    feed.clear()
                    section = next
                }
            },
            hint = { index, _ ->
                when (sectionOrder.getOrNull(index)) {
                    POPULAR -> "Zeigt die beliebtesten Titel und oben die Weiterschauen-Reihe."
                    ALPHABET -> "Zeigt alle Titel alphabetisch nach Anfangsbuchstaben."
                    GENRE -> "Zeigt die Titel nach Genres sortiert."
                    else -> "Öffnet die Suche für diese Kategorie."
                }
            }
        )
        // The short "Weiterschauen" row sits on the landing view. So the user
        // does not need to open "Meine Liste" to continue.
        if (section == POPULAR) {
            ContinueSection(progress, kind, prefs.continueLimitPopular, onPlayEpisode)
        }
        when (section) {
            POPULAR -> PopularSection(
                kind = kind,
                onOpen = onOpen,
                feed = feed,
                online = online,
                snapshot = snapshot,
                startStatus = startStatus,
                onOpenOffline = onOpenOffline
            )
            ALPHABET -> AlphabetSection(
                kind = kind,
                onOpen = onOpen,
                feed = feed,
                onLoaded = { startStatus.markLoaded() },
                onFailed = { startStatus.markFailed() }
            )
            GENRE -> key(prefs.profile) {
                GenreSection(
                    kind = kind,
                    profile = prefs.profile,
                    store = settings,
                    onOpen = onOpen,
                    feed = feed,
                    onLoaded = { startStatus.markLoaded() },
                    onFailed = { startStatus.markFailed() }
                )
            }
            else -> SearchSection(
                kind = kind,
                query = query,
                onQueryChange = { query = it },
                results = shownResults,
                history = prefs.searches[scopeIndex].orEmpty(),
                suggestions = if (SearchSuggestLogic.show(query, searchedText)) suggestions
                else emptyList(),
                onSuggestion = { title ->
                    query = title
                    runSearch(title, "Vorschlag")
                },
                onSearch = { runSearch(it, "Eingabe") },
                onVoice = { runSearch(it, "Sprachsuche") },
                onClearHistory = { scope.launch { settings.clearSearches(scopeIndex) } },
                onOpen = onOpen,
                onOpenPerson = onOpenPerson,
                allCategories = searchAll,
                onToggleAll = { searchAll = !searchAll }
            )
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
    limit: Int,
    onPlay: (ProgressEntry) -> Unit
) {
    val quickInfo = rememberQuickInfo(QuickInfoArea.CONTINUE)
    // Series hide anime titles everywhere, also in the local continue row.
    // The row waits for the filter, so no anime entry flashes up first.
    var entries by remember(kind, limit) {
        mutableStateOf<List<ProgressEntry>?>(
            if (kind == Kind.SERIES) null else LibraryLogic.homeRow(progress, kind, limit)
        )
    }
    LaunchedEffect(kind, progress, limit) {
        val all = LibraryLogic.homeRow(progress, kind, limit)
        entries = if (kind == Kind.SERIES) {
            try {
                SeriesAnimeFilter.filterProgress(all)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                all
            }
        } else all
    }
    val shown = entries ?: return
    if (shown.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event -> quickInfo.onKeyEvent(event) }
    ) {
        // A flat header and compact cards keep the row short. The poster grid
        // below needs the room, so the titles under the covers stay complete.
        Text(
            text = "Weiterschauen",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 0.dp)
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // A key keeps a card in place when a new entry comes on top, so
            // the remote does not lose the focus on it.
            items(shown, key = { it.key }, contentType = { "continue" }) { entry ->
                val card = entry.toQuickInfoCard()
                ContinueCard(
                    entry = entry,
                    onClick = { onPlay(entry) },
                    onFocusState = { focused -> quickInfo.cardFocus(card, focused) },
                    onLongPress = { quickInfo.longPress(card) }
                )
            }
        }
    }
    QuickInfoHost(quickInfo)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueCard(
    entry: ProgressEntry,
    onClick: () -> Unit,
    onFocusState: (Boolean) -> Unit,
    onLongPress: () -> Unit
) {
    Row(
        modifier = Modifier
            .width(210.dp)
            .focusRing(RoundedCornerShape(8.dp))
            .onFocusChanged { onFocusState(it.isFocused) }
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Poster(entry.poster, width = 44.dp, height = 66.dp)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 8.dp)
        ) {
            Text(
                text = entry.showTitle.ifBlank { entry.title },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = LibraryLogic.episodeLine(entry),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            LinearProgressIndicator(
                progress = { entry.percent },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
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
private fun PopularSection(
    kind: Kind,
    onOpen: (Card) -> Unit,
    feed: HomeFeedState,
    online: Boolean,
    snapshot: HomeSnapshot,
    startStatus: StartStatus,
    onOpenOffline: () -> Unit
) {
    val source = Sources.of(kind)
    var rows by remember(kind) { mutableStateOf<Load<List<PopularRow>>>(Load.Loading) }
    var attempt by remember(kind) { mutableStateOf(0) }
    // True while the rows come from the saved state, not from a live request.
    var cached by remember(kind) { mutableStateOf(false) }
    var selected by rememberSaveable(kind) { mutableStateOf(0) }
    // The group bar shows one row and expands on demand, so no group is lost.
    var groupsExpanded by remember(kind) { mutableStateOf(false) }
    // The extra pages of "Mehr laden" live in [feed], one entry per group.
    // They stay open across a title page and a group switch; a section or
    // category change closes them.
    var loadingMore by remember(kind, selected) { mutableStateOf(false) }
    // Not keyed by kind: a job of the old category must still be found and
    // cancelled when the category changes.
    var moreJob by remember { mutableStateOf<Job?>(null) }
    // Also not keyed by kind: each run and each group or category change gets
    // a new number. A run with an old number must not write state.
    var runId by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val onlineState = rememberUpdatedState(online)
    // One automatic retry after a failure while a connection is there.
    var autoRetried by remember(kind) { mutableStateOf(false) }
    var retryAfterFailure by remember(kind) { mutableStateOf(false) }

    LaunchedEffect(kind, attempt) {
        rows = Load.Loading
        cached = false
        Diagnose.log(
            "Beliebt",
            "Start Art=${kind.name}, Quelle=${source.id.name}, Versuch=${attempt + 1}"
        )
        rows = try {
            val found = source.popularRows()
            // Without groups the whole page is one list.
            val loaded = if (found.isEmpty()) {
                listOf(PopularRow("Beliebt", source.popular()))
            } else found
            Diagnose.log(
                "Beliebt",
                "Ergebnis Art=${kind.name}, Gruppen=${loaded.size}: " + loaded.joinToString(" | ") {
                    "${TitleDiagnose.quoted(it.name)} (${it.cards.size}, mehr=${if (it.moreUrl != null) "ja" else "nein"})"
                }
            )
            val usable = loaded.filter { it.cards.isNotEmpty() }
            if (usable.isNotEmpty()) {
                withContext(Dispatchers.IO) { snapshot.put(kind, usable) }
            }
            autoRetried = false
            startStatus.markLoaded()
            // Only the covers of one group load at once. The group is active,
            // but the focus stays where it is (on the category chip). Back
            // from a title page the group with the open extra entries stays
            // chosen. Series and anime open on the current most watched group.
            val nonEmpty = loaded.filter { it.cards.isNotEmpty() }
            val kept = nonEmpty.indexOfFirst { it.name == feed.popularGroup }
            val preferred = nonEmpty.indexOfFirst {
                it.name.contains("Meistgesehen", ignoreCase = true)
            }
            selected = when {
                kept >= 0 -> kept
                kind != Kind.MOVIE && preferred >= 0 -> preferred
                else -> 0
            }
            val active = nonEmpty.getOrNull(selected)
            if (active != null) {
                Diagnose.log(
                    "Beliebt",
                    "Titel Art=${kind.name}, Gruppe=${TitleDiagnose.quoted(active.name)}, " +
                        "Anzahl=${active.cards.size}, Liste=[${TitleDiagnose.cardList(active.cards)}]"
                )
            }
            Load.Ok(loaded)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ensureActive()
            Diagnose.record("Beliebt", "Art=${kind.name}, Bereich=Beliebt", t)
            startStatus.markFailed()
            // An offline or slow start shows the last saved state, never an
            // empty error page while saved rows exist.
            val saved = withContext(Dispatchers.IO) { snapshot.rows(kind) }
            if (saved != null) {
                cached = true
                Diagnose.log(
                    "Beliebt",
                    "Offline-Stand Art=${kind.name}, Gruppen=${saved.size}"
                )
                // A connection may have come back while the old request hung.
                if (onlineState.value && !autoRetried) {
                    autoRetried = true
                    retryAfterFailure = true
                }
                Load.Ok(saved)
            } else {
                Load.Fail(Errors.message(t))
            }
        }
    }

    // Retries once after a failure while a connection is there.
    LaunchedEffect(retryAfterFailure, online) {
        if (retryAfterFailure && online) {
            retryAfterFailure = false
            attempt++
        }
    }

    // As soon as a connection is back, a cached or failed start page loads
    // again in the background.
    LaunchedEffect(online) {
        if (online && (cached || rows is Load.Fail)) {
            autoRetried = true
            attempt++
        }
    }

    // A running "Mehr laden" belongs to the old group or category. It stops
    // here, so it fetches no more pages in the background.
    LaunchedEffect(kind, selected) {
        moreJob?.cancel()
        moreJob = null
        runId++
    }

    // Remember the shown group, so returning from a title page restores it.
    // Each group keeps its own extra pages.
    LaunchedEffect(kind, selected, rows) {
        val loaded = (rows as? Load.Ok)?.value ?: return@LaunchedEffect
        val active = loaded.filter { it.cards.isNotEmpty() }.getOrNull(selected)
            ?: return@LaunchedEffect
        feed.popularGroup = active.name
    }

    when (val s = rows) {
        is Load.Loading, Load.Idle -> LoadingBox()
        is Load.Fail -> StartFallbackBox(
            message = s.message,
            onRetry = { attempt++ },
            onOffline = onOpenOffline
        )
        is Load.Ok -> {
            val groups = s.value.filter { it.cards.isNotEmpty() }
            if (groups.isEmpty()) {
                EmptyBox("Keine Inhalte gefunden.")
            } else {
                val index = selected.coerceIn(0, groups.lastIndex)
                val group = groups[index]
                val saved = feed.popular(group.name)
                val extra = saved.extra
                val moreDone = saved.done
                Column(Modifier.fillMaxSize()) {
                    if (cached) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 8.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (online) "Letzter Stand" else "Kein Netz · Letzter Stand",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { attempt++ },
                                modifier = Modifier
                                    .focusRing(RoundedCornerShape(24.dp))
                                    .buttonHint(
                                        "Aktualisieren",
                                        "Lädt die Startseite neu, sobald eine Verbindung da ist."
                                    )
                            ) { Text("Aktualisieren") }
                        }
                    }
                    if (groups.size > 1) {
                        CollapsibleChipFlow(
                            labels = groups.map { it.name },
                            selected = index,
                            onSelect = { next ->
                                if (next != selected) {
                                    // Stop a running "Mehr laden" right away. The
                                    // effect below stays as a backup.
                                    moreJob?.cancel()
                                    moreJob = null
                                    runId++
                                    selected = next
                                    val picked = groups.getOrNull(next)
                                    if (picked != null) {
                                        Diagnose.log(
                                            "Beliebt",
                                            "Gruppe gewählt Art=${kind.name}, " +
                                                "Gruppe=${TitleDiagnose.quoted(picked.name)}, " +
                                                "Anzahl=${picked.cards.size}, " +
                                                "Liste=[${TitleDiagnose.cardList(picked.cards)}]"
                                        )
                                    }
                                }
                            },
                            expanded = groupsExpanded,
                            onToggle = { groupsExpanded = !groupsExpanded },
                            hint = { _, label ->
                                "Wechselt zur Gruppe „$label“ und zeigt deren Titel."
                            },
                            maxRows = 1,
                            skipTooWide = true
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        PosterGrid(
                            cards = group.cards + extra,
                            onOpen = { card ->
                                if (groupsExpanded) groupsExpanded = false
                                onOpen(card)
                            },
                            onItemFocus = { if (groupsExpanded) groupsExpanded = false },
                            footer = {
                                if (group.moreUrl != null && !moreDone) {
                                    // The button stays in place while it loads.
                                    // A replaced button throws the focus away,
                                    // and a remote cannot click again.
                                    LoadMoreButton(
                                        if (loadingMore) "Wird geladen …" else "Mehr laden"
                                    ) {
                                        if (loadingMore) return@LoadMoreButton
                                        moreJob?.cancel()
                                        moreJob = null
                                        val run = ++runId
                                        loadingMore = true
                                        moreJob = scope.launch {
                                            try {
                                                // The block shows only the first few covers of
                                                // the full list. Page 1 holds the rest of that
                                                // first batch, so it comes first. When page 1
                                                // is known already, the next pages follow in
                                                // the same press, up to six pages.
                                                var next = saved.page
                                                val limit = saved.page + POPULAR_MORE_PAGES
                                                var added = emptyList<Card>()
                                                var emptyPage = false
                                                while (added.isEmpty() && next < limit) {
                                                    if (run != runId) return@launch
                                                    next += 1
                                                    val fetched = try {
                                                        source.popularPage(group, next)
                                                    } catch (c: CancellationException) {
                                                        throw c
                                                    } catch (t: Throwable) {
                                                        if (run == runId) {
                                                            Diagnose.record(
                                                                "Beliebt",
                                                                "Art=${kind.name}, Gruppe=${TitleDiagnose.quoted(group.name)}, Seite=$next",
                                                                t
                                                            )
                                                        }
                                                        break
                                                    }
                                                    if (run != runId) return@launch
                                                    if (fetched.isEmpty()) {
                                                        Diagnose.log(
                                                            "Beliebt",
                                                            "Art=${kind.name}, Gruppe=${TitleDiagnose.quoted(group.name)}, " +
                                                                "Seite=$next: leer"
                                                        )
                                                        emptyPage = true
                                                        break
                                                    }
                                                    added = Cards.newOnly(
                                                        group.cards + feed.popular(group.name).extra,
                                                        fetched
                                                    )
                                                    Diagnose.log(
                                                        "Beliebt",
                                                        "Art=${kind.name}, Gruppe=${TitleDiagnose.quoted(group.name)}, " +
                                                            "Seite=$next, Geladen=${fetched.size}, Neu=${added.size}, " +
                                                            "Liste=[${TitleDiagnose.cardList(added)}]"
                                                    )
                                                }
                                                if (run != runId) return@launch
                                                val current = feed.popular(group.name)
                                                if (added.isNotEmpty()) {
                                                    feed.putPopular(
                                                        group.name,
                                                        current.copy(
                                                            extra = current.extra + added,
                                                            page = next
                                                        )
                                                    )
                                                } else if (emptyPage) {
                                                    // Only a truly empty page ends the list.
                                                    // Pages with only known titles do not.
                                                    feed.putPopular(
                                                        group.name,
                                                        current.copy(done = true)
                                                    )
                                                }
                                            } finally {
                                                if (run == runId) {
                                                    loadingMore = false
                                                    moreJob = null
                                                }
                                            }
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
private fun AlphabetSection(
    kind: Kind,
    onOpen: (Card) -> Unit,
    feed: HomeFeedState,
    onLoaded: () -> Unit = {},
    onFailed: () -> Unit = {}
) {
    val source = Sources.of(kind)
    var letter by rememberSaveable(kind) { mutableStateOf("A") }
    // Back from a title page or from another letter the loaded pages of this
    // letter stay. Each letter keeps its own pages in [feed]; a section or
    // category change closes them.
    val saved = feed.alphabet(letter)
    val restored = saved.items.isNotEmpty()
    var items by remember(kind, letter) {
        mutableStateOf(if (restored) saved.items else emptyList())
    }
    var page by remember(kind, letter) {
        mutableStateOf(if (restored) saved.page else 1)
    }
    var state by remember(kind, letter) {
        mutableStateOf<Load<Unit>>(if (restored) Load.Ok(Unit) else Load.Loading)
    }
    var more by remember(kind, letter) { mutableStateOf(false) }
    var allLoaded by remember(kind, letter) {
        mutableStateOf(if (restored) saved.allLoaded else false)
    }
    var loadingAll by remember(kind, letter) { mutableStateOf(false) }
    // The filter starts collapsed and empty on every view. Plain remember: a
    // category, section or letter change (and leaving the section) starts
    // fresh, with no restored open field for a frame.
    var filter by remember(kind, letter) { mutableStateOf("") }
    var filterOpen by remember(kind, letter) { mutableStateOf(false) }
    // The letter bar shows two rows and expands on demand, so no letter is lost.
    var lettersExpanded by remember(kind) { mutableStateOf(false) }
    // Not keyed by kind: a job of the old category must still be found and
    // cancelled when the category changes.
    var moreJob by remember { mutableStateOf<Job?>(null) }
    // Also not keyed by kind: each run and each letter or category change gets
    // a new number. A run with an old number must not write state.
    var runId by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun loadFirst(run: Int) {
        if (run != runId) return
        val current = letter
        state = Load.Loading
        Diagnose.log("A-Z", "Start Art=${kind.name}, Buchstabe=$current, Seite=1")
        try {
            val next = source.byLetter(current, 1)
            if (run != runId) return
            Diagnose.log(
                "A-Z",
                "Ergebnis Art=${kind.name}, Buchstabe=$current, Seite=1, " +
                    "Titel=${next.size}, Liste=[${TitleDiagnose.cardList(next)}]"
            )
            items = next
            allLoaded = next.isEmpty()
            page = 1
            state = Load.Ok(Unit)
            feed.putAlphabet(current, AlphabetFeed(next, 1, next.isEmpty()))
            onLoaded()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (run == runId) {
                Diagnose.record("A-Z", "Art=${kind.name}, Buchstabe=$current, Seite=1", t)
                state = Load.Fail(Errors.message(t))
                onFailed()
            }
        }
    }

    // One press on "Mehr laden" fetches up to MORE_PAGES pages in a row. The
    // button shows "Wird geladen …" for the whole run.
    suspend fun loadMorePages(from: Int, run: Int) {
        val current = letter
        try {
            var next = from
            var loaded = 0
            while (loaded < MORE_PAGES && !allLoaded) {
                if (run != runId) return
                val got = try {
                    source.byLetter(current, next)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    if (run == runId) Diagnose.record("A-Z", "Art=${kind.name}, Buchstabe=$current, Seite=$next", t)
                    break
                }
                if (run != runId) return
                if (got.isEmpty()) {
                    Diagnose.log(
                        "A-Z",
                        "Art=${kind.name}, Buchstabe=$current, Seite=$next: leer"
                    )
                    allLoaded = true
                    feed.putAlphabet(current, AlphabetFeed(items, page, true))
                    break
                }
                Diagnose.log(
                    "A-Z",
                    "Art=${kind.name}, Buchstabe=$current, Seite=$next, " +
                        "Titel=${got.size}, Liste=[${TitleDiagnose.cardList(got)}]"
                )
                items = (items + got).distinctBy { it.url }
                page = next
                feed.putAlphabet(current, AlphabetFeed(items, page, false))
                next += 1
                loaded += 1
            }
        } finally {
            if (run == runId) {
                more = false
                moreJob = null
            }
        }
    }

    LaunchedEffect(kind, letter) {
        // A running "Mehr laden" belongs to the old letter or category. It
        // stops here, so it fetches no more pages in the background.
        moreJob?.cancel()
        moreJob = null
        val run = ++runId
        val current = letter
        // Back from a title page or from another letter: keep the pages
        // already loaded for this letter.
        val kept = feed.alphabet(current)
        if (kept.items.isNotEmpty()) {
            items = kept.items
            page = kept.page
            allLoaded = kept.allLoaded
            state = Load.Ok(Unit)
            return@LaunchedEffect
        }
        loadFirst(run)
    }

    // A typed filter looks at the whole letter, not only at the pages loaded
    // so far. So the rest of the letter loads page by page while the user types.
    // A running "Mehr laden" finishes first; then this effect starts again.
    LaunchedEffect(kind, letter, filter.isNotBlank(), state is Load.Ok, more) {
        if (filter.isBlank() || state !is Load.Ok || allLoaded || more) {
            return@LaunchedEffect
        }
        val run = ++runId
        val current = letter
        loadingAll = true
        try {
            val last = page + 200
            var next = page + 1
            while (!allLoaded && next <= last) {
                if (run != runId) return@LaunchedEffect
                val got = try {
                    source.byLetter(current, next)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    if (run == runId) Diagnose.record("A-Z", "Art=${kind.name}, Buchstabe=$current, Seite=$next", t)
                    break
                }
                if (run != runId) return@LaunchedEffect
                if (got.isEmpty()) {
                    Diagnose.log(
                        "A-Z",
                        "Art=${kind.name}, Buchstabe=$current, Seite=$next (Filter lädt Rest): leer"
                    )
                    allLoaded = true
                    feed.putAlphabet(current, AlphabetFeed(items, page, true))
                    break
                }
                Diagnose.log(
                    "A-Z",
                    "Art=${kind.name}, Buchstabe=$current, Seite=$next (Filter lädt Rest), " +
                        "Titel=${got.size}, Liste=[${TitleDiagnose.cardList(got)}]"
                )
                items = (items + got).distinctBy { it.url }
                page = next
                feed.putAlphabet(current, AlphabetFeed(items, page, false))
                next += 1
            }
        } finally {
            if (run == runId) loadingAll = false
        }
    }

    fun closeBars() {
        if (lettersExpanded) lettersExpanded = false
        if (filterOpen) {
            // Closing the field also drops its text, so no hidden filter
            // stays active.
            filterOpen = false
            filter = ""
        }
    }

    Column(Modifier.fillMaxSize()) {
        CollapsibleChipFlow(
            labels = Letters.bar.map { Letters.label(it) },
            selected = Letters.bar.indexOf(letter),
            onSelect = { index ->
                val next = Letters.bar[index]
                if (next != letter) {
                    // Stop a running "Mehr laden" right away. The effect below
                    // stays as a backup.
                    moreJob?.cancel()
                    moreJob = null
                    runId++
                    letter = next
                }
            },
            expanded = lettersExpanded,
            onToggle = { lettersExpanded = !lettersExpanded },
            hint = { _, label ->
                if (label == "#") "Filtert die Liste auf Titel, die mit einer Zahl oder einem Symbol beginnen."
                else "Filtert die Liste auf Titel, die mit „$label“ beginnen."
            },
            trailing = {
                FilterToggleChip(active = filterOpen) {
                    if (filterOpen) {
                        filterOpen = false
                        filter = ""
                    } else {
                        filterOpen = true
                    }
                }
            }
        )
        if (filterOpen) {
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
        }
        // Only an open filter field filters the list. The same spelling rules
        // as the search apply, so "und" and "&" find each other.
        val needle = if (filterOpen) filter.trim() else ""
        val shown = remember(items, needle) {
            if (needle.isEmpty()) items
            else items.filter { SearchLogic.matches(it.title, needle) }
        }
        LaunchedEffect(needle, shown.size, items.size) {
            if (needle.isNotEmpty()) {
                Diagnose.log(
                    "A-Z",
                    "Filter Art=${kind.name}, Buchstabe=$letter, Filter=${TitleDiagnose.quoted(needle)}, " +
                        "Treffer=${shown.size} von ${items.size}, Liste=[${TitleDiagnose.cardList(shown)}]"
                )
            }
        }
        Box(Modifier.weight(1f)) {
            when (val s = state) {
                is Load.Loading, Load.Idle -> LoadingBox()
                is Load.Fail -> ErrorBox(s.message) {
                    moreJob?.cancel()
                    moreJob = null
                    val run = ++runId
                    moreJob = scope.launch {
                        try {
                            loadFirst(run)
                        } finally {
                            if (run == runId) moreJob = null
                        }
                    }
                }
                is Load.Ok -> when {
                    shown.isEmpty() && (loadingAll || more) -> LoadingBox()
                    shown.isEmpty() -> EmptyBox("Unter „${Letters.label(letter)}“ steht nichts.")
                    else -> PosterGrid(
                        cards = shown,
                        onOpen = { card ->
                            closeBars()
                            onOpen(card)
                        },
                        onItemFocus = { closeBars() },
                        footer = {
                            if (!allLoaded) {
                                LoadMoreButton(
                                    if (more || loadingAll) "Wird geladen …"
                                    else "Mehr laden (${shown.size})"
                                ) {
                                    if (more || loadingAll) return@LoadMoreButton
                                    moreJob?.cancel()
                                    moreJob = null
                                    val run = ++runId
                                    more = true
                                    moreJob = scope.launch { loadMorePages(page + 1, run) }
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
private fun GenreSection(
    kind: Kind,
    profile: String,
    store: SettingsStore,
    onOpen: (Card) -> Unit,
    feed: HomeFeedState,
    onLoaded: () -> Unit = {},
    onFailed: () -> Unit = {}
) {
    val source = Sources.of(kind)
    var genres by remember(kind) { mutableStateOf<Load<List<Genre>>>(Load.Loading) }
    var genreAttempt by remember(kind) { mutableStateOf(0) }
    var selected by remember(kind) { mutableStateOf<Genre?>(null) }
    // Small genres are shown as one "Sonstige" entry. Their cards are kept
    // here, so the bucket opens without another round of requests.
    var genreData by remember(kind) { mutableStateOf<GenreUiData?>(null) }
    // The genre bar shows two rows and expands on demand, so no genre is lost.
    var expanded by remember(kind) { mutableStateOf(false) }
    // A chosen genre counts only once the user goes down to the covers.
    var pendingUse by remember(kind) { mutableStateOf<String?>(null) }
    var cards by remember(kind) { mutableStateOf<Load<List<Card>>>(Load.Idle) }
    var cardAttempt by remember(kind) { mutableStateOf(0) }
    // The extra pages of "Mehr laden" live in [feed], one entry per genre.
    // They stay open across a title page and a genre switch; a section or
    // category change closes them.
    var loadingMore by remember(kind) { mutableStateOf(false) }
    // Not keyed by kind: a job of the old category must still be found and
    // cancelled when the category changes.
    var moreJob by remember { mutableStateOf<Job?>(null) }
    // Also not keyed by kind: each "Mehr laden" run and each genre change gets
    // a new number. A run with an old number must not write state.
    var moreRun by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(kind, genreAttempt) {
        genres = Load.Loading
        genreData = null
        genres = try {
            val counts = runCatching { store.genreCounts(profile, kind.name) }
                .getOrDefault(emptyMap())
            val fromCache = GenreUiCache.get(kind)
            val data = fromCache ?: run {
                val loaded = source.genres()
                Diagnose.log(
                    "Genre",
                    "Art=${kind.name}, Genre-Liste=${loaded.size}: " + loaded.joinToString(", ") { it.name }
                )
                // Count the titles on the first page of each genre. A failed
                // page keeps its genre in the bar and is loaded when selected.
                val pages = loadGenreFirstPages(source, loaded)
                val titleCounts = loaded.associate { it.slug to pages[it.slug]?.size }
                val grouped = GenreGrouping.uiGenres(loaded, titleCounts)
                val small = GenreGrouping.otherSlugs(loaded, titleCounts)
                GenreUiData(
                    genres = grouped,
                    pages = pages,
                    otherSlugs = small,
                    otherCards = GenreGrouping.combinedCards(small, pages)
                ).also { GenreUiCache.put(kind, it) }
            }
            genreData = data
            // Frequent genres come first. The order stays fixed for this view,
            // so the bar does not reshuffle while the user browses.
            val ordered = GenreUsage.ordered(data.genres, counts)
            Diagnose.log(
                "Genre",
                "Art=${kind.name}, Genres=${ordered.size}, Quelle=${if (fromCache != null) "Cache" else "geladen"}, " +
                    "Seite-1-Titel: " + ordered.joinToString(", ") {
                        "${it.slug}=${data.pages[it.slug]?.size ?: "?"}"
                    }
            )
            // There is no "Alle Genres" entry: the first genre is active at
            // once, so the grid has content as soon as the bar is there. Back
            // from a title page the genre with the open extra entries stays.
            if (selected == null || ordered.none { it.slug == selected?.slug }) {
                selected = ordered.firstOrNull { it.slug == feed.genreSlug }
                    ?: ordered.firstOrNull()
            }
            onLoaded()
            Load.Ok(ordered)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ensureActive()
            Diagnose.record("Genre", "Art=${kind.name}, Bereich=Genres", t)
            onFailed()
            Load.Fail(Errors.message(t))
        }
    }

    LaunchedEffect(kind, selected, cardAttempt) {
        // A running "Mehr laden" belongs to the old genre or category. It
        // stops here and must not change the state of the new genre.
        moreJob?.cancel()
        moreJob = null
        val run = ++moreRun
        loadingMore = false
        val genre = selected
        if (genre == null) {
            cards = Load.Idle
            return@LaunchedEffect
        }
        // Remember the chosen genre, so returning from a title page restores
        // it. Each genre keeps its own extra entries.
        feed.genreSlug = genre.slug
        val data = genreData
        if (genre.slug == GenreGrouping.OTHER_SLUG && data != null && data.otherSlugs.isNotEmpty()) {
            cards = Load.Ok(data.otherCards)
            Diagnose.log(
                "Genre",
                "Art=${kind.name}, Genre=${genre.slug} (Sonstige), Seite=1, " +
                    "Titel=${data.otherCards.size}, Liste=[${TitleDiagnose.cardList(data.otherCards)}]"
            )
            val saved = feed.genre(genre.slug)
            if (!saved.done) feed.putGenre(genre.slug, saved.copy(done = true))
            return@LaunchedEffect
        }
        cards = Load.Loading
        val result = try {
            Load.Ok(data?.pages?.get(genre.slug) ?: source.byGenre(genre.slug, 1))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (run == moreRun) Diagnose.record("Genre", "Art=${kind.name}, Genre=${genre.slug}, Seite=1", t)
            Load.Fail(Errors.message(t))
        }
        // An old run must not write into the shared cards state of a new genre.
        if (run != moreRun) return@LaunchedEffect
        if (result is Load.Ok) {
            Diagnose.log(
                "Genre",
                "Art=${kind.name}, Genre=${genre.slug}, Seite=1, " +
                    "Quelle=${if (data?.pages?.get(genre.slug) != null) "Seite-1-Cache" else "geladen"}, " +
                    "Titel=${result.value.size}, Liste=[${TitleDiagnose.cardList(result.value)}]"
            )
        }
        cards = result
    }

    fun confirmUse() {
        val slug = pendingUse ?: return
        pendingUse = null
        if (selected?.slug != slug) return
        store.recordGenreUse(profile, kind.name, slug)
    }

    Column(Modifier.fillMaxSize()) {
        when (val g = genres) {
            is Load.Loading, Load.Idle -> LoadingBox()
            is Load.Fail -> ErrorBox(g.message) { genreAttempt++ }
            is Load.Ok -> {
                val list = g.value
                if (list.isEmpty()) {
                    EmptyBox("Keine Genres gefunden.")
                } else {
                    CollapsibleChipFlow(
                        labels = list.map { it.name },
                        selected = list.indexOfFirst { it.slug == selected?.slug }.coerceAtLeast(0),
                        onSelect = { index ->
                            val next = list[index]
                            // Stop a running "Mehr laden" right away. The effect
                            // below stays as a backup.
                            moreJob?.cancel()
                            moreJob = null
                            moreRun++
                            if (next.slug == selected?.slug) cardAttempt++ else {
                                selected = next
                                pendingUse = next.slug
                            }
                        },
                        expanded = expanded,
                        onToggle = { expanded = !expanded },
                        hint = { _, label ->
                            "Filtert die Liste auf das Genre „$label“."
                        }
                    )
                    when (val c = cards) {
                        Load.Idle -> EmptyBox("Wähle ein Genre.")
                        is Load.Loading -> LoadingBox()
                        is Load.Fail -> ErrorBox(c.message) {
                            moreJob?.cancel()
                            moreJob = null
                            moreRun++
                            cardAttempt++
                        }
                        is Load.Ok -> {
                            val current = selected
                            val saved = feed.genre(current?.slug.orEmpty())
                            val extra = saved.extra
                            val moreDone = saved.done
                            PosterGrid(
                                cards = c.value + extra,
                                onOpen = { card ->
                                    if (expanded) expanded = false
                                    confirmUse()
                                    onOpen(card)
                                },
                                // Going down to the covers closes the expanded bar.
                                // A chosen genre from the hidden part moves up.
                                onItemFocus = {
                                    if (expanded) expanded = false
                                    confirmUse()
                                },
                                footer = {
                                    if (!moreDone) {
                                        LoadMoreButton(if (loadingMore) "Wird geladen …" else "Mehr laden") {
                                            val genre = selected ?: return@LoadMoreButton
                                            if (loadingMore) return@LoadMoreButton
                                            moreJob?.cancel()
                                            moreJob = null
                                            val run = ++moreRun
                                            loadingMore = true
                                            val slug = genre.slug
                                            val first = (cards as? Load.Ok)?.value.orEmpty()
                                            moreJob = scope.launch {
                                                try {
                                                    var next = feed.genre(slug).page
                                                    var loaded = 0
                                                    while (loaded < MORE_PAGES) {
                                                        if (run != moreRun) return@launch
                                                        val got = try {
                                                            source.byGenre(slug, next + 1)
                                                        } catch (c: CancellationException) {
                                                            throw c
                                                        } catch (t: Throwable) {
                                                            if (run == moreRun) {
                                                                Diagnose.record(
                                                                    "Genre",
                                                                    "Art=${kind.name}, Genre=$slug, Seite=${next + 1}",
                                                                    t
                                                                )
                                                            }
                                                            break
                                                        }
                                                        // The genre or the category can change
                                                        // while a page loads. Then this run ends
                                                        // without a write.
                                                        if (run != moreRun) return@launch
                                                        val state = feed.genre(slug)
                                                        if (got.isEmpty()) {
                                                            Diagnose.log(
                                                                "Genre",
                                                                "Art=${kind.name}, Genre=$slug, Seite=${next + 1}: leer"
                                                            )
                                                            feed.putGenre(slug, state.copy(done = true))
                                                            break
                                                        }
                                                        val added = Cards.newOnly(first + state.extra, got)
                                                        Diagnose.log(
                                                            "Genre",
                                                            "Art=${kind.name}, Genre=$slug, Seite=${next + 1}, " +
                                                                "Geladen=${got.size}, Neu=${added.size}, " +
                                                                "Liste=[${TitleDiagnose.cardList(added)}]"
                                                        )
                                                        next += 1
                                                        feed.putGenre(
                                                            slug,
                                                            state.copy(
                                                                extra = state.extra + added,
                                                                page = next
                                                            )
                                                        )
                                                        loaded += 1
                                                    }
                                                } finally {
                                                    if (run == moreRun) {
                                                        loadingMore = false
                                                        moreJob = null
                                                    }
                                                }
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
}

/** Loads the first page of every genre in small parallel groups. */
private suspend fun loadGenreFirstPages(
    source: ContentSource,
    genres: List<Genre>
): Map<String, List<Card>> {
    val out = LinkedHashMap<String, List<Card>>()
    for (chunk in genres.chunked(6)) {
        val results = coroutineScope {
            chunk.map { genre ->
                async {
                    genre.slug to try {
                        source.byGenre(genre.slug, 1)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Diagnose.record("Genre", "Art=${source.id.name}, Genre=${genre.slug}, Seite=1", t)
                        null
                    }
                }
            }.awaitAll()
        }
        for ((slug, cards) in results) {
            if (cards != null) out[slug] = cards
        }
    }
    return out
}

/** Start page without connection and without a saved state. Offers offline mode at once. */
@Composable
private fun StartFallbackBox(message: String, onRetry: () -> Unit, onOffline: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(28.dp)
        ) {
            Text(
                text = "Keine Verbindung",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(
                text = "Weiterschauen, Merkliste und Downloads findest du im Offline-Modus.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp)
            )
            Row(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onOffline,
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint(
                            "Offline-Modus",
                            "Öffnet den Offline-Modus mit Weiterschauen, Merkliste, Downloads und dem letzten Stand."
                        )
                ) { Text("Offline-Modus") }
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier
                        .focusRing(RoundedCornerShape(24.dp))
                        .buttonHint("Nochmal versuchen", "Lädt die Startseite erneut.")
                ) { Text("Nochmal versuchen") }
            }
        }
    }
}
