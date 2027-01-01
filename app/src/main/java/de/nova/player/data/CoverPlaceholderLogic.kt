package de.nova.player.data

/**
 * Tells a real cover from the smooth gradient that some sources send when
 * they have no cover. A missing cover is a flat colour gradient, while a real
 * cover has edges, faces and text.
 */
object CoverPlaceholderLogic {
    const val SAMPLE_COLUMNS = 16
    const val SAMPLE_ROWS = 16

    /**
     * True when neighboring samples differ by only a few brightness steps.
     * The values are ARGB pixels in row order, [columns] samples per row.
     */
    fun isFlat(
        samples: IntArray,
        columns: Int = SAMPLE_COLUMNS,
        rows: Int = SAMPLE_ROWS
    ): Boolean {
        if (columns < 2 || rows < 2 || samples.size < columns * rows) return false
        var sum = 0
        var max = 0
        var count = 0
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val value = brightness(samples[row * columns + column])
                if (column + 1 < columns) {
                    val diff = kotlin.math.abs(
                        value - brightness(samples[row * columns + column + 1])
                    )
                    sum += diff
                    if (diff > max) max = diff
                    count++
                }
                if (row + 1 < rows) {
                    val diff = kotlin.math.abs(
                        value - brightness(samples[(row + 1) * columns + column])
                    )
                    sum += diff
                    if (diff > max) max = diff
                    count++
                }
            }
        }
        if (count == 0) return false
        return sum.toDouble() / count <= MAX_AVERAGE && max <= MAX_STEP
    }

    private const val MAX_AVERAGE = 1.5
    private const val MAX_STEP = 6

    private fun brightness(argb: Int): Int {
        val red = (argb shr 16) and 0xFF
        val green = (argb shr 8) and 0xFF
        val blue = argb and 0xFF
        return (red * 299 + green * 587 + blue * 114) / 1000
    }
}
