package de.nova.player

import de.nova.player.data.CoverPlaceholderLogic
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPlaceholderLogicTest {

    private fun graySample(columns: Int, rows: Int, value: (Int, Int) -> Int): IntArray {
        val out = IntArray(columns * rows)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val gray = value(column, row).coerceIn(0, 255)
                out[row * columns + column] =
                    (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
        }
        return out
    }

    @Test
    fun smoothGradientIsPlaceholder() {
        val samples = graySample(16, 16) { column, row -> 60 + column + row / 2 }
        assertTrue(CoverPlaceholderLogic.isFlat(samples, 16, 16))
    }

    @Test
    fun uniformImageIsPlaceholder() {
        val samples = graySample(16, 16) { _, _ -> 120 }
        assertTrue(CoverPlaceholderLogic.isFlat(samples, 16, 16))
    }

    @Test
    fun pictureWithEdgesIsNoPlaceholder() {
        val samples = graySample(16, 16) { column, row ->
            if ((column + row) % 2 == 0) 20 else 220
        }
        assertFalse(CoverPlaceholderLogic.isFlat(samples, 16, 16))
    }

    @Test
    fun wrongSizeIsNoPlaceholder() {
        assertFalse(CoverPlaceholderLogic.isFlat(IntArray(4), 4, 4))
        assertFalse(CoverPlaceholderLogic.isFlat(IntArray(0), 0, 0))
    }
}
