package de.nova.player

import de.nova.player.ui.SearchHistoryLogic
import de.nova.player.ui.SearchHistoryUi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryLogicTest {

    @Test
    fun focusShowsTheHistory() {
        val field = SearchHistoryLogic.onFieldFocus(SearchHistoryUi(), true, hasHistory = true)
        assertTrue(field.fieldFocused)
        assertTrue(field.visible)
        val chip = SearchHistoryLogic.onHistoryFocus(field, true, hasHistory = true)
        assertTrue(chip.historyFocused)
        assertTrue(SearchHistoryLogic.hasFocus(chip))
        assertTrue(chip.visible)
    }

    @Test
    fun tapReopensTheHistoryAfterItWasClosed() {
        // The user went down to the covers on a phone. The field kept the real
        // focus, but the row is hidden now.
        var ui = SearchHistoryLogic.onFieldFocus(SearchHistoryUi(), true, hasHistory = true)
        ui = SearchHistoryLogic.close(ui)
        assertFalse(ui.fieldFocused)
        assertFalse(ui.visible)
        ui = SearchHistoryLogic.onFieldTap(ui, hasHistory = true)
        assertTrue(ui.fieldFocused)
        assertTrue(ui.visible)
    }

    @Test
    fun tapReopensTheHistoryAfterTheWaitHidIt() {
        var ui = SearchHistoryLogic.onFieldFocus(SearchHistoryUi(), true, hasHistory = true)
        ui = SearchHistoryLogic.onFieldFocus(ui, false, hasHistory = true)
        // The wait is over and the focus did not come back.
        ui = SearchHistoryLogic.afterWait(ui, hasHistory = true)
        assertFalse(ui.visible)
        ui = SearchHistoryLogic.onFieldTap(ui, hasHistory = true)
        assertTrue(ui.visible)
    }

    @Test
    fun historyStaysWhileTheWaitRunsAndHidesAtTheEnd() {
        var ui = SearchHistoryLogic.onFieldFocus(SearchHistoryUi(), true, hasHistory = true)
        ui = SearchHistoryLogic.onFieldFocus(ui, false, hasHistory = true)
        assertTrue(ui.visible)
        // A history chip holds the focus now.
        val onChip = SearchHistoryLogic.onHistoryFocus(ui, true, hasHistory = true)
        val kept = SearchHistoryLogic.afterWait(onChip, hasHistory = true)
        assertTrue(kept.visible)
        // Both lost the focus: after the wait the row is hidden.
        val left = SearchHistoryLogic.onHistoryFocus(kept, false, hasHistory = true)
        val hidden = SearchHistoryLogic.afterWait(left, hasHistory = true)
        assertFalse(hidden.visible)
    }

    @Test
    fun emptyHistoryStaysHidden() {
        var ui = SearchHistoryLogic.onFieldFocus(SearchHistoryUi(), true, hasHistory = false)
        assertFalse(ui.visible)
        ui = SearchHistoryLogic.onHistoryFocus(ui, true, hasHistory = false)
        assertFalse(ui.visible)
        ui = SearchHistoryLogic.onFieldTap(ui, hasHistory = false)
        assertFalse(ui.visible)
        ui = SearchHistoryLogic.afterWait(ui, hasHistory = false)
        assertFalse(ui.visible)
    }
}
