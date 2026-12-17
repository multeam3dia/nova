package de.nova.player.ui

/**
 * Row planning for the collapsible chip flows. Pure, so the visible chip set
 * and the row breaks stay easy to test.
 */
internal object ChipFlowLogic {

    /** Breaks [order] into rows that fit [maxWidth], with [gapX] between chips. */
    fun rows(
        widths: List<Int>,
        order: List<Int>,
        gapX: Int,
        maxWidth: Int
    ): List<List<Int>> {
        if (order.isEmpty()) return emptyList()
        val rows = mutableListOf<MutableList<Int>>()
        var row = mutableListOf<Int>()
        var x = 0
        order.forEach { index ->
            val width = widths[index]
            if (row.isNotEmpty() && x + width > maxWidth) {
                rows.add(row)
                row = mutableListOf()
                x = 0
            }
            row.add(index)
            x += width + gapX
        }
        if (row.isNotEmpty()) rows.add(row)
        return rows
    }

    /**
     * Which chips to show in the flow. [toggleIndex] is the index of the
     * "Mehr"/"Weniger" chip in [widths].
     *
     * When all chips fit into [maxRows], the toggle is not shown. When
     * expanded, all chips and the toggle are shown. When collapsed, the list
     * is cut to [maxRows] with the toggle at the end. The selected chip is
     * always kept visible.
     */
    fun visibleOrder(
        widths: List<Int>,
        gapX: Int,
        maxWidth: Int,
        selected: Int,
        toggleIndex: Int,
        expanded: Boolean,
        maxRows: Int = 2,
        /**
         * Fill the visible rows with every chip that fits, also when a chip
         * in between is too wide. The selected chip always stays visible.
         */
        skipTooWide: Boolean = false
    ): List<Int> {
        val all = (0 until toggleIndex).toList()
        if (rows(widths, all, gapX, maxWidth).size <= maxRows) return all
        if (expanded) return all + toggleIndex
        if (skipTooWide) {
            val shown = mutableListOf<Int>()
            if (selected in all) shown.add(selected)
            for (index in all) {
                if (index in shown) continue
                if (rows(widths, shown + index + toggleIndex, gapX, maxWidth).size <= maxRows) {
                    shown.add(index)
                }
            }
            shown.sort()
            return shown + toggleIndex
        }
        val shown = mutableListOf<Int>()
        for (index in all) {
            if (rows(widths, shown + index, gapX, maxWidth).size <= maxRows) {
                shown.add(index)
            } else {
                break
            }
        }
        if (selected in all && selected !in shown) {
            if (shown.isNotEmpty()) shown.removeAt(shown.lastIndex)
            shown.add(selected)
        }
        while (rows(widths, shown + toggleIndex, gapX, maxWidth).size > maxRows) {
            val removeAt = shown.indexOfLast { it != selected }
            if (removeAt < 0) break
            shown.removeAt(removeAt)
        }
        return shown + toggleIndex
    }
}
