package de.nova.player

import de.nova.player.player.FastHosterMemory
import org.junit.Assert.assertEquals
import org.junit.Test

class FastHosterMemoryTest {

    @Test
    fun remembersAFastHosterPerTitle() {
        val stored = FastHosterMemory.remember(emptyMap(), "https://aniworld.to/anime/a", "VOE")
        assertEquals("VOE", FastHosterMemory.hoster(stored, "https://aniworld.to/anime/a"))
        assertEquals("", FastHosterMemory.hoster(stored, "https://aniworld.to/anime/b"))
        assertEquals(stored, FastHosterMemory.remember(stored, "https://aniworld.to/anime/a", "VOE"))
    }

    @Test
    fun newestTitleComesFirstAndLimitDropsOldest() {
        var stored = emptyMap<String, String>()
        stored = FastHosterMemory.remember(stored, "a", "VOE", max = 2)
        stored = FastHosterMemory.remember(stored, "b", "Filemoon", max = 2)
        stored = FastHosterMemory.remember(stored, "a", "Filemoon", max = 2)
        assertEquals(listOf("a", "b"), stored.keys.toList())
        assertEquals("Filemoon", stored["a"])
        stored = FastHosterMemory.remember(stored, "c", "VOE", max = 2)
        assertEquals(listOf("c", "a"), stored.keys.toList())
    }

    @Test
    fun encodeDecodeRoundTripAndBrokenLines() {
        val stored = mapOf(
            "https://aniworld.to/anime/a" to "Filemoon",
            "https://serienstream.to/serie/b" to "VOE"
        )
        assertEquals(stored, FastHosterMemory.decode(FastHosterMemory.encode(stored)))
        assertEquals(emptyMap<String, String>(), FastHosterMemory.decode(null))
        assertEquals(mapOf("a" to "VOE"), FastHosterMemory.decode("kaputt\na\tVOE\n\tVOE\nb\t"))
    }
}
