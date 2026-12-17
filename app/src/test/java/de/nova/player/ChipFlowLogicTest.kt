package de.nova.player

import de.nova.player.ui.ChipFlowLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChipFlowLogicTest {

    private val gap = 10
    private val width = 100

    @Test
    fun noToggleWhenAllChipsFitIntoTwoRows() {
        // Two chips of width 30 fit per row, so 4 chips fit into two rows.
        val widths = listOf(30, 30, 30, 30, 40)
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 0,
            toggleIndex = 4,
            expanded = false
        )
        assertEquals(listOf(0, 1, 2, 3), order)
    }

    @Test
    fun collapsedKeepsTwoRowsAndAddsToggle() {
        // Two chips of width 45 fit per row, so 8 chips need 4 rows.
        val widths = List(8) { 45 } + 40
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 0,
            toggleIndex = 8,
            expanded = false
        )
        val rows = ChipFlowLogic.rows(widths, order, gap, width)
        assertTrue(rows.size <= 2)
        assertEquals(8, order.last())
        assertTrue(0 in order)
    }

    @Test
    fun collapsedKeepsSelectedChipVisible() {
        val widths = List(8) { 45 } + 40
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 6,
            toggleIndex = 8,
            expanded = false
        )
        val rows = ChipFlowLogic.rows(widths, order, gap, width)
        assertTrue(rows.size <= 2)
        assertTrue(6 in order)
        assertEquals(8, order.last())
    }

    @Test
    fun expandedShowsAllChipsAndToggle() {
        val widths = List(8) { 45 } + 40
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 6,
            toggleIndex = 8,
            expanded = true
        )
        assertEquals((0..8).toList(), order)
    }
}
