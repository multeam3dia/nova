package de.nova.player.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Accent = Color(0xFFFF6B3D)
private val AccentDark = Color(0xFFCF4A1F)

private val NovaColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color.Black,
    primaryContainer = AccentDark,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF9FB4FF),
    background = Color(0xFF0B0B0F),
    onBackground = Color(0xFFEDEDF2),
    surface = Color(0xFF14141B),
    onSurface = Color(0xFFEDEDF2),
    surfaceVariant = Color(0xFF1E1E28),
    onSurfaceVariant = Color(0xFFB9B9C6),
    outline = Color(0xFF3A3A48)
)

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    // The app is dark by design, like a cinema.
    val dark = isSystemInDarkTheme() || true
    MaterialTheme(
        colorScheme = if (dark) NovaColors else NovaColors,
        typography = Typography(),
        content = content
    )
}
