package de.nova.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.nova.player.core.Card

/** Result of one network call, shown by every screen. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Fail(val message: String) : Load<Nothing>
}

@Composable
fun PosterCard(
    card: Card,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    /** Tells the grid that this cover has the focus. */
    onFocused: (() -> Unit)? = null,
    /** A small label on the cover tells a film from a series and an anime. */
    showKind: Boolean = false
) {
    val isTv = LocalIsTv.current
    Column(
        modifier = Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .focusRing(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(if (isTv) 4.dp else 2.dp)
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
            if (!card.poster.isNullOrBlank()) {
                AsyncImage(
                    model = card.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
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
        }
        // The title sits under the cover again. With the smaller covers and
        // the own focus scroll the whole card fits the window, so nothing is
        // cut off at the lower edge.
        Text(
            text = card.title,
            style = if (isTv) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 0.dp)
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
    showKind: Boolean = false
) {
    val isTv = LocalIsTv.current
    val firstFocus = remember { FocusRequester() }
    // A title twice in one list would break the keys of the items.
    val items = remember(cards) { cards.distinctBy { it.url } }
    val gridState = rememberLazyGridState()
    // The gap the focused cover keeps to the upper and the lower edge of the
    // grid. The upper content padding is the same size, so the first row does
    // not trigger a scroll.
    val margin = with(LocalDensity.current) { 12.dp.roundToPx() }
    // The key of the focused cover and a counter for every new focus.
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var focusEvent by remember { mutableStateOf(0) }

    LaunchedEffect(focusFirst, items.isEmpty()) {
        if (focusFirst && items.isNotEmpty()) {
            // One frame, so the first cover exists before it takes the focus.
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }

    // Own focus scroll. A focused cover must be fully visible, title included,
    // with a gap above and below. Compose alone may line up only the upper
    // edge. So this runs after the focus change and corrects the position. It
    // checks for a few frames, because the scroll of Compose may still move.
    LaunchedEffect(focusEvent, items) {
        val key = focusedKey ?: return@LaunchedEffect
        if (!isTv) return@LaunchedEffect
        repeat(18) {
            withFrameNanos { }
            val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
                ?: return@repeat
            val window = gridState.layoutInfo.viewportEndOffset -
                gridState.layoutInfo.viewportStartOffset
            val top = info.offset.y
            val bottom = top + info.size.height
            val delta = when {
                top < margin -> top - margin
                bottom > window - margin -> bottom - (window - margin)
                else -> 0
            }
            if (delta != 0) gridState.scrollBy(delta.toFloat())
        }
    }

    LazyVerticalGrid(
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        // On a TV 5 columns per row: the card is about 257 dp tall with the
        // title. The smallest window (search with the history row) has about
        // 296 dp, so the card fits whole with the gap above and below. 4
        // columns would be too tall and cut the title again.
        columns = GridCells.Adaptive(if (isTv) 150.dp else 108.dp),
        // Room at the bottom, so the last row stays clear of the screen edge
        // and of the bottom bar on a phone.
        contentPadding = PaddingValues(
            start = if (isTv) 8.dp else 10.dp,
            top = 12.dp,
            end = if (isTv) 8.dp else 10.dp,
            bottom = if (isTv) 40.dp else 72.dp
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // A cover keeps its key when the list around it changes, so a filter
        // or a new page never throws the focus away.
        gridItemsIndexed(items, key = { _, card -> card.url }) { index, card ->
            PosterCard(
                card = card,
                onClick = { onOpen(card) },
                showKind = showKind,
                focusRequester = if (focusFirst && index == 0) firstFocus else null,
                onFocused = if (isTv) {
                    {
                        focusedKey = card.url
                        focusEvent += 1
                    }
                } else null
            )
        }
        if (footer != null) {
            // A fixed key keeps the button alive while covers arrive above it.
            // Without it the remote loses the focus on "Mehr laden".
            item(key = "footer", span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    }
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
                    modifier = Modifier.focusRequester(retryFocus)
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
fun ChipRow(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** With a remote the chosen chip takes the focus right away. */
    focusSelected: Boolean = false,
    /** The chosen chip gets a check mark and bold text, so the choice is clear. */
    markSelected: Boolean = false
) {
    val listState = rememberLazyListState()
    val requester = remember { FocusRequester() }
    LaunchedEffect(focusSelected, selected, labels.size) {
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
        itemsIndexed(labels) { index, label ->
            val chosen = index == selected
            FilterChip(
                selected = chosen,
                onClick = { onSelect(index) },
                label = {
                    Text(
                        text = label,
                        fontWeight = if (markSelected && chosen) FontWeight.Bold
                        else FontWeight.Normal
                    )
                },
                leadingIcon = if (markSelected && chosen) {
                    {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else null,
                modifier = Modifier
                    .focusRing(CircleShape)
                    .then(
                        if (focusSelected && index == selected) Modifier.focusRequester(requester)
                        else Modifier
                    )
            )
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
