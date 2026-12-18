package de.nova.player

import de.nova.player.player.PlaybackStartGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStartGateTest {

    @Test
    fun gateOpensOnlyOnFirstPlayingTrue() {
        val gate = PlaybackStartGate()
        assertFalse(gate.onPlayingChanged(false))
        assertTrue(gate.onPlayingChanged(true))
        assertFalse(gate.onPlayingChanged(true))
        assertFalse(gate.onPlayingChanged(false))
        assertFalse(gate.onPlayingChanged(true))
    }
}
