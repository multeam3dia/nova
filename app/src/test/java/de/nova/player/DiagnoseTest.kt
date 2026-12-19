package de.nova.player

import de.nova.player.data.Diagnose
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnoseTest {

    @After
    fun cleanUp() {
        Diagnose.clear()
    }

    @Test
    fun scrubHidesLinksTokensAndLongSecrets() {
        val text = "Fehler bei https://example.org/path?x=1 und www.seite.de/a " +
            "token=supergeheim " + "a".repeat(40)
        val clean = Diagnose.scrub(text)
        assertFalse(clean.contains("example.org"))
        assertFalse(clean.contains("www.seite.de"))
        assertFalse(clean.contains("supergeheim"))
        assertFalse(clean.contains("a".repeat(40)))
        assertTrue(clean.contains("[Link]"))
        assertTrue(clean.contains("[verborgen]"))
    }

    @Test
    fun scrubKeepsNormalText() {
        assertEquals("Kein Netz", Diagnose.scrub("Kein Netz"))
        assertEquals("Seite antwortet mit Fehler 503.", Diagnose.scrub("Seite antwortet mit Fehler 503."))
    }

    @Test
    fun logKeepsOnlyTheLastLines() {
        val lines = 1030
        for (i in 1..lines) Diagnose.log("Test", "Zeile $i")
        val dump = Diagnose.dump()
        val kept = dump.lines().filter { it.contains("Zeile ") }
        assertEquals(1000, kept.size)
        assertTrue(dump.contains("Zeile 1030"))
        assertFalse(dump.lines().any { it.endsWith("Zeile 30") })
        Diagnose.clear()
        assertEquals("", Diagnose.dump())
    }

    @Test
    fun recordWithContextKeepsTitleAndScrubsLinks() {
        Diagnose.record(
            "Player",
            "Titel=\"Test\", Art=ANIME, Quelle=SERIENSTREAM",
            IllegalStateException("Abruf https://geheim.example/x fehlgeschlagen")
        )
        val dump = Diagnose.dump()
        assertTrue(dump.contains("Player: Titel=\"Test\", Art=ANIME, Quelle=SERIENSTREAM:"))
        assertTrue(dump.contains("IllegalStateException:"))
        assertFalse(dump.contains("geheim.example"))
    }

    @Test
    fun recordUsesScubbedMessage() {
        Diagnose.record("Test", IllegalStateException("Abruf https://geheim.example/x fehlgeschlagen"))
        val dump = Diagnose.dump()
        assertTrue(dump.contains("Test:"))
        assertFalse(dump.contains("geheim.example"))
        assertTrue(dump.contains("[Link]"))
    }
}
