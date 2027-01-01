package de.nova.player.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.nova.player.NovaApp
import de.nova.player.core.Card
import de.nova.player.core.SourceId
import de.nova.player.data.CoverPlaceholderLogic
import de.nova.player.data.QuickInfoArea
import de.nova.player.metadata.AgeRatings
import de.nova.player.metadata.RatingsLogic
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Result of one network call, shown by every screen. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Fail(val message: String) : Load<Nothing>
}

// At most two cover fallback requests run at once, so a list with many
// placeholder covers does not flood the source.
private val coverFallbackGate = Semaphore(2)

// Shared by PosterCard and PosterGrid, so the measured title height matches
// the real card and the reserve never drifts.
private val GRID_TOP_PADDING = 12.dp
private val CARD_PADDING_TV = 4.dp
private val CARD_PADDING_PHONE = 2.dp
private val TITLE_TOP_PADDING = 4.dp

@Composable
private fun posterTitleStyle(): TextStyle =
    if (LocalIsTv.current) MaterialTheme.typography.bodyMedium
    else MaterialTheme.typography.bodySmall

/**
 * Shows the cover of a card. If the list sends only a smooth gradient as a
 * missing cover, or the image fails, the title page is asked once for its real
 * cover, like the title page itself shows it.
 */
@Composable
private fun TileCover(card: Card, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as? NovaApp
    val initial = card.poster?.takeIf { it.isNotBlank() }
    var fallback by remember(card.url) { mutableStateOf<String?>(null) }
    // A result of the second film source can arrive without a cover. It gets
    // the cover of its title page too.
    var needsFallback by remember(card.url) {
        mutableStateOf(initial == null && card.source == SourceId.HD_FILME)
    }
    val model = fallback ?: initial
    if (model != null) {
        // Only the poster files of the film source can be a missing-cover
        // gradient. They load as a software bitmap, so the pixels can be read.
        val checkFlat = fallback == null &&
            card.source == SourceId.FILMO && model.contains("/img/poster/")
        val request = remember(model, checkFlat) {
            ImageRequest.Builder(context)
                .data(model)
                .apply { if (checkFlat) allowHardware(false) }
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { result ->
                if (checkFlat) {
                    val bitmap = (result.result.drawable as? BitmapDrawable)?.bitmap
                    if (bitmap != null && isFlatCover(bitmap)) needsFallback = true
                }
            },
            onError = { if (fallback == null) needsFallback = true },
            modifier = modifier
        )
    }
    LaunchedEffect(needsFallback, card.url) {
        if (!needsFallback || app == null) return@LaunchedEffect
        val real = loadRealCover(app, card, initial)
        if (!real.isNullOrBlank() && real != model) fallback = real
    }
}

/** Reads a small grid of pixels and checks whether the picture is only a flat gradient. */
private fun isFlatCover(bitmap: Bitmap): Boolean {
    val columns = CoverPlaceholderLogic.SAMPLE_COLUMNS
    val rows = CoverPlaceholderLogic.SAMPLE_ROWS
    if (bitmap.width < columns || bitmap.height < rows) return false
    val samples = IntArray(columns * rows)
    for (row in 0 until rows) {
        val y = (((row * 2 + 1) * bitmap.height) / (rows * 2)).coerceIn(0, bitmap.height - 1)
        for (column in 0 until columns) {
            val x = (((column * 2 + 1) * bitmap.width) / (columns * 2))
                .coerceIn(0, bitmap.width - 1)
            samples[row * columns + column] = bitmap.getPixel(x, y)
        }
    }
    return CoverPlaceholderLogic.isFlat(samples, columns, rows)
}

/** Poster of the title page, kept in the details cache like the title page does. */
private suspend fun loadRealCover(app: NovaApp, card: Card, initial: String?): String? = try {
    val cached = withContext(Dispatchers.IO) { app.cache.details(card.url) }
    val cachedPoster = cached?.poster?.takeIf { it.isNotBlank() && it != initial }
    if (cachedPoster != null) {
        cachedPoster
    } else {
        val fetched = coverFallbackGate.withPermit {
            Sources.byId(card.source).details(card.url)
        }
        val normalized = if (fetched.kind == card.kind) fetched else fetched.copy(kind = card.kind)
        withContext(Dispatchers.IO) { app.cache.putDetails(card.url, normalized) }
        normalized.poster?.takeIf { it.isNotBlank() && it != initial }
    }
} catch (c: CancellationException) {
    throw c
} catch (_: Throwable) {
    null
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    card: Card,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    /** A small label on the cover tells a film from a series and an anime. */
    showKind: Boolean = false,
    /** Called when the cover takes the focus, e.g. to collapse the genre bar. */
    onFocus: (() -> Unit)? = null,
    /** Called when the cover takes or loses the focus. */
    onFocusState: ((Boolean) -> Unit)? = null,
    /** A long press opens the quick info instead of the title page. */
    onLongPress: (() -> Unit)? = null
) {
    val isTv = LocalIsTv.current
    val settings = LocalAppSettings.current
    val ratingEntry = rememberTitleRating(card.url)
    val ratingBadge = if (settings.ratingsInTilesEnabled && settings.externalMetadataEnabled) {
        RatingsLogic.coverBadge(ratingEntry, true, card.kind)
    } else null
    val ageBadge = if (settings.ageRatingsInTilesEnabled && settings.externalMetadataEnabled) {
        AgeRatings.coverBadge(ratingEntry, true)
    } else null
    var wasFocused by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(
                if (onFocus != null || onFocusState != null) {
                    Modifier.onFocusChanged { state ->
                        val focused = state.isFocused
                        if (focused != wasFocused) {
                            wasFocused = focused
                            if (focused) onFocus?.invoke()
                            onFocusState?.invoke(focused)
                        }
                    }
                } else Modifier
            )
            .focusRing(RoundedCornerShape(12.dp))
            .then(
                if (onLongPress != null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress)
                } else Modifier.clickable(onClick = onClick)
            )
            .padding(if (isTv) CARD_PADDING_TV else CARD_PADDING_PHONE)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 7:10 is a little flatter than the 2:3 of most covers. The
                // picture is cropped, never stretched, so it stays in shape.
                .aspectRatio(7f / 10f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            TileCover(card, Modifier.fillMaxSize())
            if (showKind) {
                // On the cover, so the card does not get taller.
                Text(
                    text = card.kind.single,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (ratingBadge != null) {
                Text(
                    text = ratingBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (ageBadge != null) {
                Text(
                    text = ageBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        // The title sits under the cover. PosterGrid narrows the card when the
        // window is short, so the title stays complete at the lower edge.
        Text(
            text = card.title,
            style = posterTitleStyle(),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = TITLE_TOP_PADDING, bottom = 0.dp)
        )
    }
}

@Composable
fun PosterGrid(
    cards: List<Card>,
    onOpen: (Card) -> Unit,
    footer: (@Composable () -> Unit)? = null,
    /** New results take the focus, so a remote never loses it. */
    focusFirst: Boolean = false,
    /** Shows the kind (Film, Serie, Anime) on every cover. */
    showKind: Boolean = false,
    /** Called when a cover takes the focus. */
    onItemFocus: (() -> Unit)? = null,
    /** Area this grid belongs to, for the quick info trigger setting. */
    quickInfoArea: QuickInfoArea = QuickInfoArea.HOME
) {
    val isTv = LocalIsTv.current
    val textDensity = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val titleStyle = posterTitleStyle().copy(fontWeight = FontWeight.SemiBold)
    // The title line grows with the Fire TV font size, so measure it instead of
    // assuming a fixed height. TextMeasurer uses the current font scale.
    val titleHeight = remember(titleStyle, textDensity) {
        with(textDensity) {
            textMeasurer.measure(
                text = AnnotatedString("Ag"),
                style = titleStyle,
                maxLines = 1,
                softWrap = false,
                density = textDensity
            ).size.height.toDp()
        }
    }
    val firstFocus = remember { FocusRequester() }
    // A title twice in one list would break the keys of the items.
    val items = remember(cards) { cards.distinctBy { it.url } }
    val gridState = rememberLazyGridState()
    // Optional: load ratings already while the tile covers are visible.
    val settings = LocalAppSettings.current
    val app = LocalContext.current.applicationContext as NovaApp
    val ratingsInTiles = settings.externalMetadataEnabled &&
        (settings.ratingsInTilesEnabled || settings.ageRatingsInTilesEnabled)
    LaunchedEffect(ratingsInTiles, gridState, items) {
        if (!ratingsInTiles) return@LaunchedEffect
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collect { indices ->
                for (index in indices) {
                    val card = items.getOrNull(index) ?: continue
                    app.ensureTileRating(card)
                }
            }
    }
    val itemFocusCallback = rememberUpdatedState(onItemFocus)
    // A touch user scrolls down to the covers instead of moving the focus.
    LaunchedEffect(gridState, onItemFocus != null) {
        if (onItemFocus == null) return@LaunchedEffect
        snapshotFlow {
            gridState.isScrollInProgress &&
                (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)
        }
            .filter { it }
            .collect { itemFocusCallback.value?.invoke() }
    }

    LaunchedEffect(focusFirst, items.isEmpty()) {
        if (focusFirst && items.isNotEmpty()) {
            // One frame, so the first cover exists before it takes the focus.
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }

    // The quick info over a title uses the same details and cache as the title
    // page. It opens after a wait on focus, on a long press and on the menu key.
    val quickInfo = rememberQuickInfo(quickInfoArea)

    // The grid does the focus scroll itself. An own scroll loop ran against it
    // for 18 frames and made the covers wobble while moving the focus.
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event -> quickInfo.onKeyEvent(event) }
    ) {
        // A card must fit the window together with its title. On a TV the grid
        // gets shorter when the "Weiterschauen" row is above it. The columns
        // stay 5 and the poster keeps its 7:10 shape, but a card may get a
        // little narrower when the height is small. The reserve is the room
        // above and below the poster: grid top padding, card padding, title
        // gap and the measured title line. 1 dp covers pixel rounding.
        val cardPadding = if (isTv) CARD_PADDING_TV else CARD_PADDING_PHONE
        val reserve = GRID_TOP_PADDING + cardPadding * 2 + TITLE_TOP_PADDING + titleHeight + 1.dp
        val fitWidth = if (isTv && constraints.hasBoundedHeight) {
            ((maxHeight - reserve) * 0.7f).coerceAtLeast(96.dp)
        } else null
        LazyVerticalGrid(
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            // On a TV 5 columns per row: the card is about 267 dp tall with
            // the title at font scale 1.0. 4 columns would be too tall and cut
            // the title again.
            columns = GridCells.Adaptive(if (isTv) 150.dp else 108.dp),
            // Room at the bottom, so the last row stays clear of the screen edge
            // and of the bottom bar on a phone.
            contentPadding = PaddingValues(
                start = if (isTv) 8.dp else 10.dp,
                top = GRID_TOP_PADDING,
                end = if (isTv) 8.dp else 10.dp,
                bottom = if (isTv) 40.dp else 72.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // A cover keeps its key when the list around it changes, so a filter
            // or a new page never throws the focus away.
            gridItemsIndexed(
                items,
                key = { _, card -> card.url },
                contentType = { _, _ -> "card" }
            ) { index, card ->
                val cardRequester = remember(card.url) { FocusRequester() }
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    PosterCard(
                        card = card,
                        onClick = { onOpen(card) },
                        showKind = showKind,
                        focusRequester = if (focusFirst && index == 0) firstFocus
                        else cardRequester,
                        onFocus = onItemFocus,
                        onFocusState = { focused -> quickInfo.cardFocus(card, focused) },
                        onLongPress = { quickInfo.longPress(card) },
                        modifier = if (fitWidth != null) Modifier.widthIn(max = fitWidth) else Modifier
                    )
                }
            }
            if (footer != null) {
                // A fixed key keeps the button alive while covers arrive above it.
                // Without it the remote loses the focus on "Mehr laden".
                item(
                    key = "footer",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "footer"
                ) { footer() }
            }
        }
    }

    QuickInfoHost(quickInfo)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = if (LocalIsTv.current) MaterialTheme.typography.headlineSmall
        else MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)
    )
}

@Composable
fun LoadingBox(text: String = "Wird geladen …") {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
    }
}

@Composable
fun ErrorBox(message: String, onRetry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(28.dp)
        ) {
            Text(
                text = "Das hat nicht geklappt.",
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
            if (onRetry != null) {
                // The button is gone while the retry runs. When the error comes
                // back it takes the focus again, so the remote is not lost.
                val retryFocus = remember { FocusRequester() }
                val tv = LocalIsTv.current
                LaunchedEffect(Unit) {
                    if (tv) {
                        withFrameNanos { }
                        runCatching { retryFocus.requestFocus() }
                    }
                }
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier
                        .focusRequester(retryFocus)
                        .buttonHint(
                            "Nochmal versuchen",
                            "Fragt die Inhalte erneut ab. Die Fehlermeldung wird ersetzt, " +
                                "sobald Daten ankommen."
                        )
                ) { Text("Nochmal versuchen") }
            }
        }
    }
}

@Composable
fun EmptyBox(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(28.dp)
        )
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    chosen: Boolean,
    onClick: () -> Unit,
    markSelected: Boolean,
    hint: String,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = chosen,
        onClick = onClick,
        label = {
            Text(
                text = label,
                fontWeight = if (markSelected && chosen) FontWeight.Bold
                else FontWeight.Normal
            )
        },
        modifier = Modifier
            .focusRing(CircleShape)
            .buttonHint(label, hint)
            .then(modifier)
    )
}

@Composable
fun ChipRow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    /** Description of each chip, with its index and label. */
    hint: (Int, String) -> String,
    modifier: Modifier = Modifier,
    /** With a remote the chosen chip takes the focus right away. */
    focusSelected: Boolean = false,
    /** A new value takes the focus again, also when focusSelected stays true. */
    focusTrigger: Int = 0,
    /** The chosen chip gets bold text, so the choice is clear. */
    markSelected: Boolean = false
) {
    val listState = rememberLazyListState()
    val requester = remember { FocusRequester() }
    LaunchedEffect(focusSelected, focusTrigger, selected, labels.size) {
        if (focusSelected && labels.isNotEmpty()) {
            listState.scrollToItem(selected.coerceIn(0, labels.lastIndex))
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        // A flat row leaves more height for the covers.
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(labels, contentType = { _, _ -> "chip" }) { index, label ->
            ChoiceChip(
                label = label,
                chosen = index == selected,
                onClick = { onSelect(index) },
                markSelected = markSelected,
                hint = hint(index, label),
                modifier = if (focusSelected && index == selected) {
                    Modifier.focusRequester(requester)
                } else Modifier
            )
        }
    }
}

/** Many choices wrap into several rows, so chips need no sideways scroll. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipFlow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    /** Description of each chip, with its index and label. */
    hint: (Int, String) -> String,
    modifier: Modifier = Modifier,
    /** With a remote the chosen chip takes the focus right away. */
    focusSelected: Boolean = false,
    /** A new value takes the focus again, also when focusSelected stays true. */
    focusTrigger: Int = 0,
    /** The chosen chip gets bold text, so the choice is clear. */
    markSelected: Boolean = false
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(focusSelected, focusTrigger, selected, labels.size) {
        if (focusSelected && labels.isNotEmpty()) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { index, label ->
            ChoiceChip(
                label = label,
                chosen = index == selected,
                onClick = { onSelect(index) },
                markSelected = markSelected,
                hint = hint(index, label),
                modifier = if (focusSelected && index == selected) {
                    Modifier.focusRequester(requester)
                } else Modifier
            )
        }
    }
}

/** The colors of the filled orange buttons, with black text. */
@Composable
private fun orangeChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.primary,
    labelColor = MaterialTheme.colorScheme.onPrimary,
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
)

/**
 * The "Mehr"/"Weniger" chip. A filled orange chip with an arrow stands out
 * from the plain genre chips, so it is not taken for a genre. The text and
 * arrow are black, like the other orange buttons.
 */
@Composable
private fun ToggleChip(label: String, expanded: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = false,
        onClick = onClick,
        label = { Text(text = label, fontWeight = FontWeight.SemiBold) },
        leadingIcon = {
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp)
            )
        },
        colors = orangeChipColors(),
        modifier = Modifier
            .focusRing(CircleShape)
            .buttonHint(
                label,
                if (expanded) "Blendet die übrigen Einträge wieder aus, so bleibt die Liste kurz."
                else "Zeigt alle Einträge der Liste, auch die ausgeblendeten."
            )
    )
}

/**
 * The A–Z filter chip in the same orange look as "Mehr". It opens and closes
 * the "Im Verzeichnis filtern" field.
 */
@Composable
fun FilterToggleChip(active: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = active,
        onClick = onClick,
        label = { Text(text = "Filter", fontWeight = FontWeight.SemiBold) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.FilterAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp)
            )
        },
        colors = orangeChipColors(),
        modifier = Modifier
            .focusRing(CircleShape)
            .buttonHint("Filter", "Mit dem Suchfeld filterst du nur die Titel dieser Liste. Ein Druck öffnet oder schließt es.")
    )
}

/**
 * Wrapping chips limited to [maxRows] rows. When more chips do not fit into
 * that many rows, a toggle chip at the end expands the full list and collapses
 * it again. The chosen chip stays visible in both states, so no genre is lost.
 * Unplaced chips are not focusable with a remote. [trailing] adds one more
 * chip after the labels, before the toggle.
 */
@Composable
fun CollapsibleChipFlow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    /** Description of each chip, with its index and label. */
    hint: (Int, String) -> String,
    modifier: Modifier = Modifier,
    maxRows: Int = 2,
    trailing: (@Composable () -> Unit)? = null,
    skipTooWide: Boolean = false
) {
    val toggleLabel = if (expanded) "Weniger" else "Mehr"
    val toggleIndex = labels.size + if (trailing != null) 1 else 0
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        content = {
            labels.forEachIndexed { index, label ->
                ChoiceChip(
                    label = label,
                    chosen = index == selected,
                    onClick = { onSelect(index) },
                    markSelected = false,
                    hint = hint(index, label)
                )
            }
            trailing?.invoke()
            ToggleChip(
                label = toggleLabel,
                expanded = expanded,
                onClick = onToggle
            )
        }
    ) { measurables, constraints ->
        val gapX = 8.dp.roundToPx()
        val gapY = 4.dp.roundToPx()
        val bounded = constraints.hasBoundedWidth
        val maxWidth = if (bounded) constraints.maxWidth else Constraints.Infinity
        val measured = measurables.map { it.measure(Constraints(maxWidth = maxWidth)) }
        val widths = measured.map { it.width }
        val heights = measured.map { it.height }
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gapX,
            maxWidth = maxWidth,
            selected = selected,
            toggleIndex = toggleIndex,
            expanded = expanded,
            maxRows = maxRows,
            skipTooWide = skipTooWide
        )
        val rows = ChipFlowLogic.rows(widths, order, gapX, maxWidth)
        val rowHeights = rows.map { row -> row.maxOf { heights[it] } }
        val usedWidth = rows.maxOfOrNull { row ->
            row.sumOf { widths[it] } + gapX * (row.size - 1)
        } ?: 0
        val width = if (bounded) constraints.maxWidth else usedWidth
        val height = if (rows.isEmpty()) 0 else rowHeights.sum() + gapY * (rows.size - 1)
        layout(width, height) {
            var y = 0
            rows.forEachIndexed { rowIndex, row ->
                var x = 0
                row.forEach { index ->
                    measured[index].placeRelative(x, y)
                    x += widths[index] + gapX
                }
                y += rowHeights[rowIndex] + gapY
            }
        }
    }
}

/** "Mehr laden" and other plain buttons a remote must be able to reach. */
@Composable
fun LoadMoreButton(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp)
            .focusRing(RoundedCornerShape(24.dp))
            .buttonHint("Mehr laden", "Hängt die nächsten Titel an das Ende dieser Liste an.")
    ) {
        Text(text)
    }
}

@Composable
fun InlineSpinner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
