package de.nova.player

import de.nova.player.data.Profiles
import de.nova.player.data.SubtitleOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {

    @Test
    fun defaultProfileIsAlwaysPresent() {
        assertEquals(listOf("standard"), Profiles.decode(null))
        assertEquals("Standard", Profiles.label("standard"))
        assertEquals("Kinder", Profiles.label("Kinder"))
        assertEquals(listOf("standard", "Kinder"), Profiles.decode(Profiles.encode(listOf("standard", "Kinder"))))
    }

    @Test
    fun decodeKeepsDefaultFirstAndDropsDuplicates() {
        val raw = Profiles.encode(listOf("Kinder", "standard", "Kinder", " "))
        assertEquals(listOf("standard", "Kinder"), Profiles.decode(raw))
        assertEquals(listOf("standard"), Profiles.decode("kein json"))
    }

    @Test
    fun newNameIsCleanAndUnique() {
        val list = listOf("standard", "Kinder")
        assertEquals("Anna", Profiles.newName(list, "  Anna  "))
        assertEquals("Grosse Familie", Profiles.newName(list, "Grosse   Familie"))
        assertNull(Profiles.newName(list, "   "))
        assertNull(Profiles.newName(list, "kinder"))
        assertNull(Profiles.newName(list, "Standard"))
        assertNull(Profiles.newName(list, "x".repeat(Profiles.MAX_NAME + 1)))
    }

    @Test
    fun listIsLimited() {
        var list = listOf("standard")
        for (n in 2..Profiles.MAX) {
            val name = Profiles.newName(list, "Profil $n")
            assertEquals("Profil $n", name)
            list = list + name!!
        }
        assertNull(Profiles.newName(list, "Noch eins"))
    }

    @Test
    fun subtitleSizesAreReadyForThePlayer() {
        assertEquals("Normal", SubtitleOptions.DEFAULT)
        assertTrue(SubtitleOptions.DEFAULT in SubtitleOptions.sizes)
        assertTrue(SubtitleOptions.sizeSp("Klein") < SubtitleOptions.sizeSp("Normal"))
        assertTrue(SubtitleOptions.sizeSp("Normal") < SubtitleOptions.sizeSp("Groß"))
    }
}
