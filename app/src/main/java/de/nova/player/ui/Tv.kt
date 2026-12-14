package de.nova.player.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** True on Android TV and Fire TV. */
val LocalIsTv = staticCompositionLocalOf { false }

fun Context.isTelevision(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)

@Composable
fun ProvideTvFlag(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val tv = remember(context) { context.isTelevision() }
    CompositionLocalProvider(LocalIsTv provides tv, content = content)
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

@Composable
fun RowScope.TvSpacer() {
    androidx.compose.foundation.layout.Spacer(Modifier.weight(0f))
}

/**
 * A text field that a remote can use. On a TV a normal text field opens the
 * keyboard the moment it gets focus, which is annoying. This one shows a plain
 * row first. The keyboard comes only after OK.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    onDone: () -> Unit = {}
) {
    if (!LocalIsTv.current) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            label = { Text(label) },
            modifier = modifier
        )
        return
    }

    var typing by rememberSaveable { mutableStateOf(false) }
    if (typing) {
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) {
            focus.requestFocus()
            keyboard?.show()
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            label = { Text(label) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                keyboard?.hide()
                typing = false
                onDone()
            }),
            modifier = modifier
                .focusRequester(focus)
                // Moving away closes the field again, so the keyboard does not
                // pop up the next time focus lands here.
                .onFocusChanged { if (!it.isFocused) typing = false }
                .focusRing(RoundedCornerShape(8.dp))
        )
    } else {
        Row(
            modifier = modifier
                .focusRing(RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .clickable { typing = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 10.dp)
            )
            Text(
                text = value.ifBlank { "—" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .weight(1f)
            )
        }
    }
}
