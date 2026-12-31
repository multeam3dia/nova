package de.nova.player.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import de.nova.player.NovaApp
import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Errors
import de.nova.player.data.LibraryStore
import de.nova.player.data.ProgressEntry
import de.nova.player.data.QuickInfoArea
import de.nova.player.data.QuickInfoLogic
import de.nova.player.data.TitleInfoLogic
import de.nova.player.data.WatchEntry
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The quick info state shared by the poster grid, the rows of "Meine Liste"
 * and the "Weiterschauen" tiles. It opens on a focus wait, a long press or the
 * menu key, and uses the same details and cache as the title page.
 */
@Stable
internal class QuickInfoState(
    private val app: NovaApp?,
    private val scope: CoroutineScope,
    private val delayMs: Long,
    private val timeEnabled: Boolean
) {
    var focusedCard by mutableStateOf<Card?>(null)
        private set
    var infoCard by mutableStateOf<Card?>(null)
        private set
    var infoState by mutableStateOf<Load<Details>>(Load.Idle)
        private set

    private var infoShownForFocus = false
    private var infoJob: Job? = null
    private var focusJob: Job? = null
    private var holdJob: Job? = null
    private var infoSeq = 0

    private fun cancelFocus() {
        focusJob?.cancel()
        focusJob = null
    }

    fun closeInfo() {
        infoSeq += 1
        infoJob?.cancel()
        infoJob = null
        infoCard = null
        infoState = Load.Idle
    }

    private fun scheduleFocus(card: Card) {
        cancelFocus()
        if (!timeEnabled || infoCard != null || infoShownForFocus) return
        focusJob = scope.launch {
            delay(delayMs)
            if (infoCard == null && focusedCard?.url == card.url && !infoShownForFocus) {
                openInfo(card)
            }
        }
    }

    fun openInfo(card: Card) {
        holdJob?.cancel()
        holdJob = null
        cancelFocus()
        if (focusedCard?.url == card.url) infoShownForFocus = true
        val seq = ++infoSeq
        infoJob?.cancel()
        infoJob = null
        infoCard = card
        if (app == null) {
            infoState = Load.Fail("Details sind nicht verfügbar.")
            return
        }
        infoState = Load.Loading
        infoJob = scope.launch {
            try {
                val cached = withContext(Dispatchers.IO) { app.cache.details(card.url) }
                if (seq != infoSeq) return@launch
                if (cached != null) {
                    infoState = Load.Ok(cached)
                    app.ensureRatings(card.kind, cached, card.source)
                    return@launch
                }
                val fetched = Sources.byId(card.source).details(card.url)
                val normalized = if (fetched.kind == card.kind) fetched
                else fetched.copy(kind = card.kind)
                withContext(Dispatchers.IO) { app.cache.putDetails(card.url, normalized) }
                if (seq == infoSeq) {
                    infoState = Load.Ok(normalized)
                    app.ensureRatings(card.kind, normalized, card.source)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (seq == infoSeq) infoState = Load.Fail(Errors.message(t))
            }
        }
    }

    /** Called when a title takes or loses the focus. */
    fun cardFocus(card: Card, focused: Boolean) {
        if (focused) {
            if (focusedCard?.url != card.url) {
                holdJob?.cancel()
                holdJob = null
                focusedCard = card
                infoShownForFocus = false
                scheduleFocus(card)
            }
        } else if (infoCard == null && focusedCard?.url == card.url) {
            // A dialog can take the window focus. That is no focus move.
            holdJob?.cancel()
            holdJob = null
            cancelFocus()
            focusedCard = null
            infoShownForFocus = false
        }
    }

    /** A long press on a title opens the info right away. */
    fun longPress(card: Card) {
        openInfo(card)
    }

    /**
     * Key events for the list root: the menu key opens the info right away,
     * and a held select key opens it after [TitleInfoLogic.TV_HOLD_MS].
     * Plain clicks still reach the item.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val select = code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
            code == AndroidKeyEvent.KEYCODE_ENTER ||
            code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
        if (code == AndroidKeyEvent.KEYCODE_MENU) {
            val card = focusedCard
            if (card != null) {
                if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                    openInfo(card)
                }
                return true
            }
            return false
        }
        if (!select) {
            // After a long hold the UP arrives as KEYCODE_UNKNOWN. Stop the
            // timer on every release, so no info opens after it.
            if (event.type == KeyEventType.KeyUp && holdJob != null) {
                holdJob?.cancel()
                holdJob = null
            }
            return false
        }
        if (event.type == KeyEventType.KeyDown) {
            if (native.repeatCount == 0) {
                val card = focusedCard
                if (card != null) {
                    holdJob?.cancel()
                    holdJob = scope.launch {
                        delay(TitleInfoLogic.TV_HOLD_MS)
                        val current = focusedCard
                        if (current != null && current.url == card.url && infoCard == null) {
                            openInfo(current)
                        }
                    }
                }
            }
            return false
        }
        holdJob?.cancel()
        holdJob = null
        return false
    }
}

@Composable
internal fun rememberQuickInfo(area: QuickInfoArea): QuickInfoState {
    val prefs = LocalAppSettings.current
    val context = LocalContext.current
    val app = context.applicationContext as? NovaApp
    val scope = rememberCoroutineScope()
    val delayMs = QuickInfoLogic.delayMs(prefs.quickInfoDelaySeconds)
    val timeEnabled = QuickInfoLogic.timeEnabled(prefs.quickInfoAreas, area)
    return remember(area, delayMs, timeEnabled, app) {
        QuickInfoState(app, scope, delayMs, timeEnabled)
    }
}

@Composable
internal fun QuickInfoHost(state: QuickInfoState) {
    val card = state.infoCard ?: return
    TitleInfoDialog(
        card = card,
        state = state.infoState,
        onDismiss = { state.closeInfo() }
    )
}

internal fun ProgressEntry.toQuickInfoCard(): Card {
    // [url] is the episode page. The quick info needs the title page, like
    // the title screen and the poster grid.
    val sourceId = LibraryStore.sourceOf(source)
    val titleUrl = runCatching { Sources.byId(sourceId).titleUrl(url) }.getOrDefault(url)
    return Card(
        title = showTitle.ifBlank { title },
        url = titleUrl,
        poster = poster,
        source = sourceId,
        kind = LibraryStore.kindOf(kind)
    )
}

internal fun WatchEntry.toQuickInfoCard(): Card = Card(
    title = title,
    url = url,
    poster = poster,
    source = LibraryStore.sourceOf(source),
    kind = LibraryStore.kindOf(kind)
)
