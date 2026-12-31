package de.nova.player.data

/**
 * Height of the bottom bar with "Start", "Meine Liste" and "Einstellungen" on
 * a phone. The value follows the screen height, so short screens get a lower
 * bar and tall screens get a little more room. The system navigation bar is
 * not part of this height.
 */
object BottomBarLayout {
    const val MIN_HEIGHT_DP = 48
    const val MAX_HEIGHT_DP = 60

    fun heightDp(screenHeightDp: Int): Int =
        (screenHeightDp * 0.07f).toInt().coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
}
