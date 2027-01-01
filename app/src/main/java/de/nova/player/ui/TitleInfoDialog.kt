package de.nova.player.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.data.TitleInfoLogic
import de.nova.player.metadata.AgeRatings
import de.nova.player.metadata.RatingsLogic
import kotlinx.coroutines.launch

/**
 * The quick info of one title: full name, description and cast. It uses the
 * same details as the title page. Back, OK or the menu key closes it again.
 */
@Composable
fun TitleInfoDialog(
    card: Card,
    state: Load<Details>,
    onDismiss: () -> Unit
) {
    val details = (state as? Load.Ok)?.value
    val scroll = rememberScrollState()
    val panelFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val scrollStep = with(LocalDensity.current) { 120.dp.toPx() }
    val title = TitleInfoLogic.title(card, details)
    val settings = LocalAppSettings.current
    val storedRating = rememberTitleRating(card.url)
    val ratingsEntry = if (details != null) {
        RatingsLogic.withSource(storedRating, card.url, details.rating, details.ageRating)
    } else storedRating
    val ratingLine = listOf(
        RatingsLogic.detailLine(
            ratingsEntry,
            settings.externalMetadataEnabled,
            card.kind
        ),
        AgeRatings.detailLine(ratingsEntry, settings.externalMetadataEnabled)
    ).filter { it.isNotBlank() }.joinToString(" · ")
    val meta = TitleInfoLogic.meta(details, hasRatingLine = ratingLine.isNotBlank())
    val genres = TitleInfoLogic.genres(details)
    val cast = TitleInfoLogic.cast(details)
    val directors = TitleInfoLogic.directors(details)
    val poster = TitleInfoLogic.poster(card, details)

    // A remote needs a focus target, so the panel takes the focus at once.
    LaunchedEffect(card.url) {
        withFrameNanos { }
        runCatching { panelFocus.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.Center
        ) {
            val maxDialogWidth = minOf(720.dp, maxWidth * 0.92f)
            val maxDialogHeight = (maxHeight * 0.86f).coerceAtLeast(220.dp)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = maxDialogWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxDialogHeight)
                    .focusRequester(panelFocus)
                    .onPreviewKeyEvent { event ->
                        val native = event.nativeKeyEvent
                        val code = native.keyCode
                        val select = code == KeyEvent.KEYCODE_DPAD_CENTER ||
                            code == KeyEvent.KEYCODE_ENTER ||
                            code == KeyEvent.KEYCODE_NUMPAD_ENTER
                        when {
                            event.type == KeyEventType.KeyDown && select -> {
                                if (native.repeatCount == 0) onDismiss()
                                true
                            }
                            event.type == KeyEventType.KeyDown &&
                                code == KeyEvent.KEYCODE_MENU -> {
                                if (native.repeatCount == 0) onDismiss()
                                true
                            }
                            event.type == KeyEventType.KeyDown &&
                                code == KeyEvent.KEYCODE_BACK -> {
                                onDismiss()
                                true
                            }
                            event.type == KeyEventType.KeyDown &&
                                code == KeyEvent.KEYCODE_DPAD_DOWN -> {
                                scope.launch { scroll.animateScrollBy(scrollStep) }
                                true
                            }
                            event.type == KeyEventType.KeyDown &&
                                code == KeyEvent.KEYCODE_DPAD_UP -> {
                                scope.launch { scroll.animateScrollBy(-scrollStep) }
                                true
                            }
                            else -> false
                        }
                    }
                    .focusable()
                    // Taps on the panel must not reach the dimmed area behind it.
                    .pointerInput(Unit) { detectTapGestures { } }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .width(92.dp)
                                .height(138.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            if (poster != null) {
                                AsyncImage(
                                    model = poster,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 14.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            if (ratingLine.isNotBlank()) {
                                Text(
                                    text = ratingLine,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            if (genres.isNotBlank()) {
                                Text(
                                    text = genres,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .verticalScroll(scroll)
                    ) {
                        when (state) {
                            Load.Idle, Load.Loading -> InlineSpinner()
                            is Load.Fail -> Text(
                                text = "Beschreibung und Besetzung konnten nicht geladen werden.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            is Load.Ok -> {
                                val description = details?.description?.takeIf { it.isNotBlank() }
                                if (description != null) {
                                    Text(
                                        text = description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (cast.isNotBlank()) {
                                    Text(
                                        text = "Besetzung",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(top = 12.dp)
                                    )
                                    Text(
                                        text = cast,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                if (directors.isNotBlank()) {
                                    Text(
                                        text = "Regie",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(top = 12.dp)
                                    )
                                    Text(
                                        text = directors,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        FilledTonalButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .focusRing(RoundedCornerShape(24.dp))
                                .buttonHint("Schließen", "Kehrt zur Liste zurück, ohne den Titel zu öffnen.")
                        ) {
                            Text("Schließen")
                        }
                    }
                }
            }
        }
    }
}
