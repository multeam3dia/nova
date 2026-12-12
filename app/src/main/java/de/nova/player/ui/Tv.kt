package de.nova.player.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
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
