package de.nova.player.ui

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.nova.player.data.ButtonHelpArea
import de.nova.player.data.ButtonHelpLogic
import de.nova.player.data.QuickInfoLogic
import de.nova.player.data.TitleInfoLogic
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Short description of the focused button. */
internal data class ButtonHint(
    val title: String,
    val description: String,
    val area: ButtonHelpArea
)

/** Shared state for the button descriptions, so one dialog serves all buttons. */
@Stable
internal class ButtonHelpState {
    var hint by mutableStateOf<ButtonHint?>(null)
        private set

    fun show(title: String, description: String, area: ButtonHelpArea) {
        if (title.isBlank() && description.isBlank()) return
        hint = ButtonHint(title.ifBlank { "Knopf" }, description.ifBlank { title }, area)
    }

    fun dismiss() {
        hint = null
    }
}

internal val LocalButtonHelp = compositionLocalOf<ButtonHelpState?> { null }

/** The screen or section that owns the current buttons. */
internal val LocalButtonHelpArea = compositionLocalOf { ButtonHelpArea.HOME }

/**
 * Shows a short description for this button. It opens with the same triggers
 * as the quick info of a title: a focus wait, a long press and the menu key.
 * The area setting only controls the focus wait. A long press, the menu key
 * and the held select key always open the description.
 */
@Composable
fun Modifier.buttonHint(title: String, description: String): Modifier {
    val help = LocalButtonHelp.current ?: return this
    // Reading the settings makes the button follow the areas and the wait.
    val settings = LocalAppSettings.current
    val area = LocalButtonHelpArea.current
    val currentTitle = rememberUpdatedState(title)
    val currentDescription = rememberUpdatedState(description)
    val currentArea = rememberUpdatedState(area)
    val currentWaitMs = rememberUpdatedState(
        QuickInfoLogic.delayMs(settings.quickInfoDelaySeconds)
    )
    val currentTimeEnabled = rememberUpdatedState(
        ButtonHelpLogic.timeEnabled(settings.buttonHelpAreas, area)
    )
    return composed {
        val title = currentTitle.value
        val description = currentDescription.value
        val area = currentArea.value
        val waitMs = currentWaitMs.value
        val scope = rememberCoroutineScope()
        val focusJob = remember { mutableStateOf<Job?>(null) }
        val holdJob = remember { mutableStateOf<Job?>(null) }
        val shown = remember { mutableStateOf(false) }

        fun cancelTimers() {
            focusJob.value?.cancel()
            focusJob.value = null
            holdJob.value?.cancel()
            holdJob.value = null
        }

        fun showHint() {
            shown.value = true
            help.show(title, description, area)
        }

        this
            .onFocusChanged { state ->
                if (state.isFocused) {
                    if (currentTimeEnabled.value && !shown.value && help.hint == null) {
                        cancelTimers()
                        focusJob.value = scope.launch {
                            delay(waitMs)
                            showHint()
                        }
                    }
                } else {
                    cancelTimers()
                    if (help.hint == null) shown.value = false
                }
            }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val code = native.keyCode
                val select = code == KeyEvent.KEYCODE_DPAD_CENTER ||
                    code == KeyEvent.KEYCODE_ENTER ||
                    code == KeyEvent.KEYCODE_NUMPAD_ENTER
                when {
                    code == KeyEvent.KEYCODE_MENU -> {
                        if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                            showHint()
                        }
                        true
                    }
                    select && event.type == KeyEventType.KeyDown -> {
                        if (native.repeatCount == 0) {
                            holdJob.value?.cancel()
                            holdJob.value = scope.launch {
                                delay(TitleInfoLogic.TV_HOLD_MS)
                                showHint()
                            }
                        }
                        false
                    }
                    select -> {
                        holdJob.value?.cancel()
                        holdJob.value = null
                        false
                    }
                    else -> false
                }
            }
            .pointerInput(title, description) {
                // A finger that stays on the button shows the description.
                // Once the hint fires, the rest of the gesture is consumed,
                // so the button does not run its action on release.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var fired = false
                    val tip = scope.launch {
                        delay(viewConfiguration.longPressTimeoutMillis)
                        fired = true
                        showHint()
                    }
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (fired) event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        tip.cancel()
                    }
                }
            }
    }
}

/** Shows the description of the focused button. OK, Back, Menu or a tap closes it. */
@Composable
internal fun ButtonHintDialog(hint: ButtonHint, onDismiss: () -> Unit) {
    val panelFocus = remember { FocusRequester() }
    LaunchedEffect(hint) {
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
            val maxDialogWidth = minOf(480.dp, maxWidth * 0.92f)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = maxDialogWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.8f)
                    .focusRequester(panelFocus)
                    .onPreviewKeyEvent { event ->
                        val native = event.nativeKeyEvent
                        val code = native.keyCode
                        val select = code == KeyEvent.KEYCODE_DPAD_CENTER ||
                            code == KeyEvent.KEYCODE_ENTER ||
                            code == KeyEvent.KEYCODE_NUMPAD_ENTER
                        val close = select || code == KeyEvent.KEYCODE_BACK ||
                            code == KeyEvent.KEYCODE_MENU
                        if (event.type == KeyEventType.KeyDown && close) {
                            if (native.repeatCount == 0) onDismiss()
                            true
                        } else false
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
                    Text(
                        text = hint.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = hint.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        FilledTonalButton(
                            onClick = onDismiss,
                            modifier = Modifier.focusRing(RoundedCornerShape(24.dp))
                        ) {
                            Text("Schließen")
                        }
                    }
                }
            }
        }
    }
}

