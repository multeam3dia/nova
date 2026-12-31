package de.nova.player

import de.nova.player.data.BottomBarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomBarLayoutTest {

    @Test
    fun heightFollowsTheScreenHeight() {
        val small = BottomBarLayout.heightDp(640)
        val medium = BottomBarLayout.heightDp(800)
        val large = BottomBarLayout.heightDp(1080)
        assertEquals(48, small)
        assertEquals(56, medium)
        assertEquals(60, large)
        assertTrue(small <= medium && medium <= large)
    }

    @Test
    fun heightStaysInASensibleRange() {
        assertEquals(BottomBarLayout.MIN_HEIGHT_DP, BottomBarLayout.heightDp(0))
        assertEquals(BottomBarLayout.MIN_HEIGHT_DP, BottomBarLayout.heightDp(360))
        assertEquals(BottomBarLayout.MAX_HEIGHT_DP, BottomBarLayout.heightDp(2000))
    }
}
