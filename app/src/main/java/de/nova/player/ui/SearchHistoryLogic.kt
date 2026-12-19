package de.nova.player.ui

/**
 * State of the search history row. Pure, so the focus and tap rules stay easy
 * to test without Compose.
 */
internal data class SearchHistoryUi(
    val fieldFocused: Boolean = false,
    val historyFocused: Boolean = false,
    val visible: Boolean = false
)

internal object SearchHistoryLogic {

    /** How long the history stays after the focus leaves. */
    const val HIDE_MS = 3_300L

    fun hasFocus(ui: SearchHistoryUi): Boolean = ui.fieldFocused || ui.historyFocused

    fun onFieldFocus(
        ui: SearchHistoryUi,
        focused: Boolean,
        hasHistory: Boolean
    ): SearchHistoryUi = when {
        !hasHistory -> ui.copy(fieldFocused = focused, visible = false)
        focused -> ui.copy(fieldFocused = true, visible = true)
        else -> ui.copy(fieldFocused = false)
    }

    fun onHistoryFocus(
        ui: SearchHistoryUi,
        focused: Boolean,
        hasHistory: Boolean
    ): SearchHistoryUi = when {
        !hasHistory -> ui.copy(historyFocused = focused, visible = false)
        focused -> ui.copy(historyFocused = true, visible = true)
        else -> ui.copy(historyFocused = false)
    }

    /**
     * A tap on the field opens the history again, also when the field kept the
     * focus (for example on a phone while the keyboard opens).
     */
    fun onFieldTap(ui: SearchHistoryUi, hasHistory: Boolean): SearchHistoryUi =
        if (!hasHistory) ui else ui.copy(fieldFocused = true, visible = true)

    /** After a focus change or the short wait: show only while something is active. */
    fun afterWait(ui: SearchHistoryUi, hasHistory: Boolean): SearchHistoryUi =
        ui.copy(visible = hasHistory && hasFocus(ui))

    /** Going down to the covers closes the history right away. */
    fun close(ui: SearchHistoryUi): SearchHistoryUi =
        ui.copy(fieldFocused = false, historyFocused = false, visible = false)
}
