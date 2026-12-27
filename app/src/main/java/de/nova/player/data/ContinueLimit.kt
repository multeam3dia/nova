package de.nova.player.data

/**
 * Limits for the "Weiterschauen" lists. "Meine Liste" keeps at most
 * [DEFAULT_LIST] titles, the row on "Beliebt" at most [DEFAULT_POPULAR].
 * Titles that fall out of "Meine Liste" move to the saved list.
 */
object ContinueLimit {
    const val DEFAULT_LIST = 50
    const val DEFAULT_POPULAR = 25

    /** Values the settings screen offers. */
    val choices = listOf(10, 15, 20, 25, 30, 40, 50, 75, 100)

    fun parse(value: Int?, default: Int): Int =
        value?.takeIf { it in choices } ?: default
}
