package de.nova.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import de.nova.player.core.Card
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Result of one network call, shown by every screen. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Fail(val message: String) : Load<Nothing>
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    card: Card,
    onClick: () -> Unit,
    progress: Float? = null,
    focusRequester: FocusRequester? = null
) {
    val isTv = LocalIsTv.current
    // A remote scrolls the grid only while the focus moves. A cover that is
    // only half visible at the top edge gets scrolled fully into view when it
    // takes the focus, so the top row can never stay cut off.
    val bring = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    Column(
        modifier = Modifier
            .bringIntoViewRequester(bring)
            .onFocusChanged { state ->
                if (!isTv) return@onFocusChanged
                if (state.hasFocus) {
                    scrollJob?.cancel()
                    scrollJob = scope.launch {
                        // Ask more than once. A fast press moves the focus on
                        // while the grid still scrolls, and that one scroll
                        // stops halfway. Once the cover is fully visible the
                        // extra requests do nothing.
                        repeat(3) {
                            withFrameNanos { }
                            bring.bringIntoView()
                            delay(100)
                        }
                    }
                } else {
                    scrollJob?.cancel()
                    scrollJob = null
                }
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusRing(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(if (isTv) 4.dp else 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (!card.poster.isNullOrBlank()) {
                AsyncImage(
                    model = card.poster,
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            // The title sits inside the cover, at the top. Nothing hangs below
            // the picture, so no row can cut it off. The keyboard of a search
            // and the lower screen edge cover the bottom of a cover, so the
            // top stays free.
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.55f)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.92f), Color.Transparent)
                        )
                    )
            )
            if (progress != null && progress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(progress)
                        .height(4.dp)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Text(
                text = card.title,
                style = if (isTv) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 2,
                minLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp)
            )
        }
    }
}

@Composable
fun PosterGrid(
    cards: List<Card>,
    onOpen: (Card) -> Unit,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    progressOf: (Card) -> Float? = { null },
    /** New results take the focus, so a remote never loses it. */
    focusFirst: Boolean = false
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(focusFirst, cards.firstOrNull()?.url) {
        if (focusFirst && cards.isNotEmpty()) {
            // One frame, so the first cover exists before it takes the focus.
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (LocalIsTv.current) 190.dp else 112.dp),
        // Extra room at the bottom, so the title of the last row stays clear of
        // the screen edge and of the bottom bar on a phone.
        contentPadding = if (LocalIsTv.current)
            PaddingValues(start = 8.dp, top = 20.dp, end = 8.dp, bottom = 48.dp)
        else PaddingValues(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (header != null) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
        }
        // The position is part of the key: a card that shows up in two groups
        // must not make two items with the same key.
        gridItemsIndexed(cards, key = { index, card -> "$index|${card.url}" }) { index, card ->
            PosterCard(
                card = card,
                onClick = { onOpen(card) },
                progress = progressOf(card),
                focusRequester = if (focusFirst && index == 0) firstFocus else null
            )
        }
        if (footer != null) {
            // A fixed key keeps the button alive while covers arrive above it.
            // Without it the remote loses the focus on "Mehr laden".
            item(key = "footer", span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    }
}

fun LazyGridScope.fullWidth(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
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
                TextButton(onClick = onRetry) { Text("Nochmal versuchen") }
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
    focusSelected: Boolean = false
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
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(labels) { index, label ->
            FilterChip(
                selected = index == selected,
                onClick = { onSelect(index) },
                label = { Text(label) },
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

val Transparent = Color.Transparent
