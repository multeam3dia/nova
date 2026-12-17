package de.nova.player

import androidx.media3.ui.AspectRatioFrameLayout
import de.nova.player.player.PlayerResize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerResizeTest {

    @Test
    fun nextCyclesThroughAllModesAndWrapsAround() {
        val seen = mutableListOf<PlayerResize>()
        var mode = PlayerResize.FIT
        repeat(PlayerResize.entries.size) {
            seen += mode
            mode = mode.next()
        }
        assertEquals(PlayerResize.entries.toList(), seen)
        assertEquals(PlayerResize.FIT, mode)
    }

    @Test
    fun stretchModesCombineResizeModeAndScale() {
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FIT, PlayerResize.FIT.resizeMode)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL, PlayerResize.FILL.resizeMode)
        assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, PlayerResize.ZOOM.resizeMode)
        assertEquals(1.33f, PlayerResize.ZOOM_43.scaleX)
        assertEquals(1f, PlayerResize.ZOOM_43.scaleY)
        assertEquals(1f, PlayerResize.STRETCH_VERTICAL.scaleX)
        assertEquals(1.25f, PlayerResize.STRETCH_VERTICAL.scaleY)
        assertEquals(1.5f, PlayerResize.SUPER_ZOOM.scaleX)
        assertEquals(1.5f, PlayerResize.SUPER_ZOOM.scaleY)
    }

    @Test
    fun tvCyclesOnlyTheThreeResizeModes() {
        assertEquals(PlayerResize.FILL, PlayerResize.FIT.next(PlayerResize.tvModes))
        assertEquals(PlayerResize.ZOOM, PlayerResize.FILL.next(PlayerResize.tvModes))
        assertEquals(PlayerResize.FIT, PlayerResize.ZOOM.next(PlayerResize.tvModes))
        // A stretch mode stored on the phone starts at Fit on the TV.
        assertEquals(PlayerResize.FIT, PlayerResize.SUPER_ZOOM.next(PlayerResize.tvModes))
    }

    @Test
    fun parseFallsBackToFit() {
        assertEquals(PlayerResize.ZOOM, PlayerResize.parse("ZOOM"))
        assertEquals(PlayerResize.FIT, PlayerResize.parse("unbekannt"))
        assertEquals(PlayerResize.FIT, PlayerResize.parse(null))
    }

    @Test
    fun everyModeHasALabel() {
        assertTrue(PlayerResize.entries.all { it.label.isNotBlank() })
        assertNotEquals(PlayerResize.FIT.label, PlayerResize.ZOOM.label)
    }
}
