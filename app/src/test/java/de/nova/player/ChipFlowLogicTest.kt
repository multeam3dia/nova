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
        val collapsed = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 0,
            toggleIndex = 8,
            expanded = false
        )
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
        assertEquals(8, order.last())
        // The last chip before the toggle makes room and moves into the hidden list.
        val lastVisible = collapsed[collapsed.lastIndex - 1]
        assertEquals(lastVisible, 2)
        assertEquals(listOf(0, 1, 6, 8), order)
        assertTrue(lastVisible !in order)
    }

    @Test
    fun oneRowShowsToggleWhenMoreThanOneRowNeeded() {
        // Two chips of width 45 fit into one row, so 5 chips need 3 rows.
        val widths = List(5) { 45 } + 40
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 0,
            toggleIndex = 5,
            expanded = false,
            maxRows = 1
        )
        val rows = ChipFlowLogic.rows(widths, order, gap, width)
        assertTrue(rows.size <= 1)
        assertEquals(5, order.last())
    }

    @Test
    fun skipTooWideFillsTheRowWithChipsThatFit() {
        // Row width 100, gap 10, toggle 30. Chip 1 is too wide, chip 2 fits.
        val widths = listOf(25, 70, 25, 30)
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 2,
            toggleIndex = 3,
            expanded = false,
            maxRows = 1,
            skipTooWide = true
        )
        val rows = ChipFlowLogic.rows(widths, order, gap, width)
        assertTrue(rows.size <= 1)
        assertEquals(listOf(0, 2, 3), order)
    }

    @Test
    fun skipTooWideKeepsSelectedAndAddsTheFirstChip() {
        val widths = listOf(25, 70, 25, 30)
        val order = ChipFlowLogic.visibleOrder(
            widths = widths,
            gapX = gap,
            maxWidth = width,
            selected = 0,
            toggleIndex = 3,
            expanded = false,
            maxRows = 1,
            skipTooWide = true
        )
        assertEquals(listOf(0, 2, 3), order)
        assertTrue(ChipFlowLogic.rows(widths, order, gap, width).size <= 1)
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
