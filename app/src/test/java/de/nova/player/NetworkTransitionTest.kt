package de.nova.player

import de.nova.player.core.NetworkTransition
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkTransitionTest {

    @Test fun onlyOfflineToOnlineCountsAsReconnect() {
        val transition = NetworkTransition(initialOnline = true)
        assertEquals(0L, transition.update(true))
        assertEquals(0L, transition.update(false))
        assertEquals(1L, transition.update(true))
        assertEquals(1L, transition.update(true))
        assertEquals(1L, transition.update(false))
        assertEquals(2L, transition.update(true))
    }

    @Test fun reconnectBeforeTheCollectorStartsIsKept() {
        val transition = NetworkTransition(initialOnline = false)
        assertEquals(1L, transition.update(true))
        assertEquals(1L, transition.update(true))
    }
}
