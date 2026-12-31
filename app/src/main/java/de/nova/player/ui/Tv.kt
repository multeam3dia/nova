package de.nova.player.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.nova.player.NovaApp
import de.nova.player.data.LayoutMode
import de.nova.player.data.Settings
import de.nova.player.data.isTelevision
import de.nova.player.metadata.TitleRatings

/** True on Android TV and Fire TV. */
val LocalIsTv = staticCompositionLocalOf { false }

/** The current settings, already collected once at the app root. */
val LocalAppSettings = staticCompositionLocalOf { Settings() }

/** Stored ratings per title URL, for cover badges. Read one title with [rememberTitleRating]. */
val LocalRatings = compositionLocalOf<State<Map<String, TitleRatings>>> {
    mutableStateOf(emptyMap())
}

/**
 * The stored rating of one title. A change of another title's rating does not
 * recompose the caller.
 */
@Composable
fun rememberTitleRating(url: String): TitleRatings? {
    val ratings = LocalRatings.current
    return remember(url, ratings) { derivedStateOf { ratings.value[url] } }.value
}

@Composable
fun ProvideTvFlag(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    val settings by app.settings.flow.collectAsState(initial = Settings())
    val ratings = app.ratings.collectAsState(initial = emptyMap())
    val detected = remember(context) { context.isTelevision() }
    val tv = LayoutMode.usesTv(settings.layout, detected)
    // Button descriptions use the same trigger time as the quick info.
    val buttonHelp = remember { ButtonHelpState() }
    CompositionLocalProvider(
        LocalIsTv provides tv,
        LocalAppSettings provides settings,
        LocalRatings provides ratings,
        LocalButtonHelp provides buttonHelp,
        content = content
    )
    buttonHelp.hint?.let { hint ->
        ButtonHintDialog(hint = hint, onDismiss = { buttonHelp.dismiss() })
    }
}

/**
 * A remote has no pointer, so the focused element needs a clear frame.
 * On a phone the ring never appears because nothing gets focus.
 */
@Composable
fun Modifier.focusRing(
    shape: Shape = RoundedCornerShape(12.dp),
    width: Dp = 3.dp
): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .then(
            if (focused) Modifier.border(width, MaterialTheme.colorScheme.primary, shape)
            else Modifier
        )
}

/**
 * A text field that a remote can use. It looks like a normal field, but on a
 * TV it stays read only until the user presses OK on it. A read only field
 * never opens the keyboard, so the remote can move past the field.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    onDone: () -> Unit = {},
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() }
) {
    val isTv = LocalIsTv.current
    var editing by rememberSaveable { mutableStateOf(!isTv) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val active = !isTv || editing

    LaunchedEffect(active) {
        if (isTv && active) {
            focus.requestFocus()
            keyboard?.show()
        }
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        readOnly = !active,
        interactionSource = interactionSource,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        label = { Text(label) },
        trailingIcon = if (!active) {
            { Icon(Icons.Default.Edit, contentDescription = null) }
        } else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                keyboard?.hide()
                // The field stays active for now, so the text of the keyboard
                // is kept. Leaving the field closes it again.
                onDone()
            }
        ),
        modifier = modifier
            .focusRequester(focus)
            .focusRing(RoundedCornerShape(8.dp))
            // OK on the remote starts the typing. The key is caught before the
            // field handles it, so no keyboard pops up on plain focus.
            .onPreviewKeyEvent { event ->
                if (!isTv || event.type != KeyEventType.KeyDown) {
                    false
                } else when {
                    // OK starts the typing. While typing the field handles the key.
                    event.key == Key.DirectionCenter ||
                        event.key == Key.Enter ||
                        event.key == Key.NumPadEnter -> {
                        if (!active) {
                            editing = true
                            true
                        } else false
                    }
                    // Up and down always leave the field.
                    event.key == Key.DirectionUp || event.key == Key.DirectionDown -> {
                        if (active) {
                            editing = false
                            keyboard?.hide()
                        }
                        false
                    }
                    // Left and right leave the field. While typing, the field
                    // handles them itself to move the cursor.
                    event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> false
                    else -> false
                }
            }
            .pointerInput(isTv, active) {
                if (isTv && !active) detectTapGestures { editing = true }
            }
            // Moving away closes the field, so the keyboard stays hidden the
            // next time focus lands here.
            .onFocusChanged { if (!it.isFocused) editing = false }
    )
}
