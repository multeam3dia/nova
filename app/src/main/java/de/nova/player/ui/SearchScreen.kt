package de.nova.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.core.PersonHit
import de.nova.player.core.SearchHits
import de.nova.player.data.ButtonHelpArea
import de.nova.player.data.QuickInfoArea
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
    results: Load<SearchHits>,
    history: List<String>,
    suggestions: List<Card>,
    onSuggestion: (String) -> Unit,
    onSearch: (String) -> Unit,
    onVoice: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpen: (Card) -> Unit,
    onOpenPerson: (PersonHit) -> Unit,
    /** True when the search looks in all three catalogs together. */
    allCategories: Boolean,
    onToggleAll: () -> Unit
) {
    val isTv = LocalIsTv.current
    // Voice input into the search field. It stays hidden when the device has
    // no speech service; on a TV it is reachable with the remote.
    val voice = rememberVoiceSearch(
        onText = onQueryChange,
        onSearch = onVoice
    )
    // The history shows while the search field or a chip of the history has
    // the focus. After the focus leaves, it stays a few seconds, so the user
    // has time to move to a chip and pick a term. A tap on the field opens it
    // again, also when the field kept the focus (see SearchHistoryLogic).
    var historyUi by remember { mutableStateOf(SearchHistoryUi()) }
    val fieldInteraction = remember { MutableInteractionSource() }
    LaunchedEffect(historyUi.fieldFocused || historyUi.historyFocused, history) {
        if (history.isEmpty()) {
            historyUi = SearchHistoryLogic.afterWait(historyUi, false)
        } else if (historyUi.fieldFocused || historyUi.historyFocused) {
            historyUi = SearchHistoryLogic.afterWait(historyUi, true)
        } else {
            delay(SearchHistoryLogic.HIDE_MS)
            historyUi = SearchHistoryLogic.afterWait(historyUi, history.isNotEmpty())
        }
    }
    LaunchedEffect(fieldInteraction, history) {
        fieldInteraction.interactions.collect { interaction ->
            if (interaction is PressInteraction.Release) {
                historyUi = SearchHistoryLogic.onFieldTap(historyUi, history.isNotEmpty())
            }
        }
    }
    // Going down to the covers closes the history right away, also on a phone
    // where the focus stays on the search field while scrolling.
    fun closeHistory() {
        historyUi = SearchHistoryLogic.close(historyUi)
    }

    CompositionLocalProvider(LocalButtonHelpArea provides ButtonHelpArea.SEARCH) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // On a TV this is a plain row until the user presses OK on it.
            TvTextField(
                value = query,
                onValueChange = { text ->
                    voice.cancel()
                    onQueryChange(text)
                },
                label = if (voice.listening) "Sprich jetzt …" else "Titel oder Person suchen",
                onDone = {
                    voice.cancel()
                    onSearch(query)
                },
                interactionSource = fieldInteraction,
                modifier = Modifier
                    .weight(1f)
                    // No fixed height: the field takes the height it needs for
                    // the label and the text. A fixed height cut the text off
                    // at the bottom.
                    .onFocusChanged {
                        historyUi = SearchHistoryLogic.onFieldFocus(
                            historyUi,
                            it.isFocused || it.hasFocus,
                            history.isNotEmpty()
                        )
                    }
                    .padding(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 8.dp)
            )
            if (voice.available) {
                IconButton(
                    onClick = voice.toggle,
                    modifier = (if (isTv) Modifier.focusRing(CircleShape) else Modifier)
                        .buttonHint(
                            if (voice.listening) "Sprachsuche beenden" else "Sprachsuche",
                            "Spricht den Suchbegriff ein, statt ihn zu tippen."
                        )
                ) {
                    Icon(
                        if (voice.listening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = if (voice.listening) {
                            "Sprachsuche beenden"
                        } else {
                            "Sprachsuche"
                        },
                        tint = if (voice.listening) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            LocalContentColor.current
                        }
                    )
                }
            }
            if (!isTv) {
                IconButton(
                    onClick = {
                        voice.cancel()
                        onSearch(query)
                    },
                    modifier = Modifier.buttonHint(
                        "Suchen",
                        "Startet die Suche und blendet passende Titel und Personen ein."
                    )
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Suchen")
                }
            }
        }
        // Title suggestions while the user types. A press fills the field and
        // starts the search at once.
        if (suggestions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                suggestions.forEach { card ->
                    val shape = RoundedCornerShape(8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRing(shape)
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                voice.cancel()
                                closeHistory()
                                onSuggestion(card.title)
                            }
                            .buttonHint(
                                "Vorschlag: ${card.title}",
                                "Trägt den Titel ins Suchfeld ein und sucht danach."
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = card.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp)
                        )
                        if (allCategories) {
                            Text(
                                text = card.kind.single,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(18.dp)
                        )
                    }
                }
            }
        }
        // One switch under the search field: on looks in all three catalogs
        // together, off looks only in the category chosen above. The chip
        // is highlighted while the global search is on.
        ChipRow(
            labels = listOf("Alle Kategorien"),
            selected = if (allCategories) 0 else -1,
            onSelect = {
                voice.cancel()
                onToggleAll()
            },
            hint = { _, _ ->
                if (allCategories) {
                    "Schaltet die gemeinsame Suche aus. Es wird wieder nur in der " +
                        "gewählten Kategorie gesucht."
                } else {
                    "Sucht gleichzeitig in Filmen, Serien und Anime."
                }
            },
            markSelected = true
        )
        // The history stays visible after a search too, so the user always
        // sees the last terms and can pick one with the remote.
        if (history.isNotEmpty() && historyUi.visible && suggestions.isEmpty()) {
            // hasFocus also reports the focus of the chips inside, so the
            // history stays while the user picks a term.
            Box(
                Modifier.onFocusChanged {
                    historyUi = SearchHistoryLogic.onHistoryFocus(
                        historyUi,
                        it.hasFocus,
                        history.isNotEmpty()
                    )
                }
            ) {
                HistoryRow(
                    history,
                    onSelect = { text ->
                        // The chosen term also goes into the field.
                        voice.cancel()
                        onQueryChange(text)
                        onSearch(text)
                    },
                    onClear = onClearHistory
                )
            }
        }
        Box(Modifier.weight(1f)) {
            when (results) {
                Load.Idle -> EmptyBox("Tippe einen Titel oder eine Person ein.")
                is Load.Loading -> LoadingBox()
                is Load.Fail -> ErrorBox(results.message) { onSearch(query) }
                is Load.Ok -> {
                    val hits = results.value
                    if (hits.cards.isEmpty() && hits.people.isEmpty()) {
                        EmptyBox(
                            if (allCategories) "Kein Treffer für „$query“."
                            else "Kein Treffer für „$query“ in ${kind.label}."
                        )
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            if (hits.people.isNotEmpty()) {
                                PersonChipRow(
                                    people = hits.people,
                                    showKind = allCategories,
                                    showFocus = SearchSessionLogic.showsPersonFocus(
                                        isTv, hits.cards.size, hits.people.size
                                    ),
                                    isTv = isTv,
                                    onOpen = { person ->
                                        closeHistory()
                                        onOpenPerson(person)
                                    }
                                )
                            }
                            if (hits.cards.isNotEmpty()) {
                                Box(Modifier.weight(1f)) {
                                    // On a TV the first hit takes the focus. The
                                    // history or person chip that started the
                                    // search would leave the remote without a
                                    // target otherwise. The kind label is only
                                    // needed when all catalogs are in the list.
                                    PosterGrid(
                                        hits.cards,
                                        onOpen = { card ->
                                            closeHistory()
                                            onOpen(card)
                                        },
                                        focusFirst = isTv,
                                        showKind = allCategories,
                                        onItemFocus = { closeHistory() },
                                        quickInfoArea = QuickInfoArea.SEARCH
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PersonChipRow(
    people: List<PersonHit>,
    showKind: Boolean,
    showFocus: Boolean,
    isTv: Boolean,
    onOpen: (PersonHit) -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(showFocus, people.firstOrNull()?.url, people.firstOrNull()?.role) {
        if (showFocus && people.isNotEmpty()) {
            // One frame, so the first chip exists before it takes the focus.
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        itemsIndexed(
            items = people,
            key = { _, person ->
                "p_${person.source.name}_${person.url}_${person.role.orEmpty()}"
            },
            contentType = { _, _ -> "person" }
        ) { index, person ->
            PersonResultChip(
                person = person,
                showKind = showKind,
                onClick = { onOpen(person) },
                modifier = if (isTv && showFocus && index == 0) {
                    Modifier.focusRequester(firstFocus)
                } else Modifier
            )
        }
    }
}

/**
 * A person is a destination, not a filter. This card looks like a small
 * continue card: round avatar, name in bold and role or kind below it.
 */
@Composable
private fun PersonResultChip(
    person: PersonHit,
    showKind: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    val subtitle = SearchSessionLogic.personSubtitle(person, showKind)
    Row(
        modifier = modifier
            .widthIn(max = 280.dp)
            .focusRing(shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            // Black icon on orange, like the other orange buttons.
            Icon(
                Icons.Default.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(
            Modifier
                .weight(1f, fill = false)
                .padding(start = 10.dp)
        ) {
            Text(
                text = person.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = 4.dp)
                .size(18.dp)
        )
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
        items(history, key = { "h_$it" }, contentType = { "history" }) { text ->
            FilterChip(
                selected = false,
                onClick = { onSelect(text) },
                label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .focusRing(CircleShape)
                    .buttonHint(
                        "Frühere Suche: $text",
                        "Trägt diesen Suchbegriff wieder ins Suchfeld ein und sucht danach."
                    )
            )
        }
        item(key = "clear", contentType = "clear") {
            IconButton(
                onClick = onClear,
                modifier = Modifier
                    .focusRing(CircleShape)
                    .buttonHint("Verlauf löschen", "Entfernt alle früheren Suchbegriffe.")
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Verlauf löschen",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}
