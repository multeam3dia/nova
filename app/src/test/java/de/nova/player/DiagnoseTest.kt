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
        val lines = 230
        for (i in 1..lines) Diagnose.log("Test", "Zeile $i")
        val dump = Diagnose.dump()
        val kept = dump.lines().filter { it.contains("Zeile ") }
        assertEquals(200, kept.size)
        assertTrue(dump.contains("Zeile 230"))
        assertFalse(dump.contains("Zeile 30"))
        Diagnose.clear()
        assertEquals("", Diagnose.dump())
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
