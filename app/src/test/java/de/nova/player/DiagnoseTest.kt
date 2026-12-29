package de.nova.player

import de.nova.player.data.Diagnose
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
    fun scrubKeepsLongPageSlugsButHidesTokens() {
        val slug = "shangri-la-frontier-kusogee-hunter-kamige-ni-idoman-to-su"
        val clean = Diagnose.scrub("Titel-Slug=$slug")
        assertTrue(clean.contains(slug))
        assertFalse(Diagnose.scrub("a".repeat(40)).contains("a".repeat(40)))
        assertFalse(
            Diagnose.scrub("550e8400-e29b-41d4-a716-446655440000").contains("550e8400")
        )
    }

    @Test
    fun scrubKeepsNormalText() {
        assertEquals("Kein Netz", Diagnose.scrub("Kein Netz"))
        assertEquals("Seite antwortet mit Fehler 503.", Diagnose.scrub("Seite antwortet mit Fehler 503."))
    }

    @Test
    fun scrubReplacesSourceNamesHostsAndIdsWithNeutralLabels() {
        val text = "Quelle=HD_FILME, GET aniworld.to/anime/titel, " +
            "Serienstream-Index, FilmoSource, SERIENSTREAM, 45.10.243.23"
        val clean = Diagnose.scrub(text)
        assertTrue(clean.contains("Quelle=Filmquelle 2"))
        assertTrue(clean.contains("GET Animequelle/anime/titel"))
        assertTrue(clean.contains("Serienquelle-Index"))
        assertTrue(clean.contains("Filmquelle 1Source"))
        assertTrue(clean.contains("Serienquelle"))
        assertTrue(clean.contains("Filmquelle 1"))
        for (name in listOf("hdfilme", "hd_filme", "aniworld", "serienstream", "filmo")) {
            assertFalse(clean.lowercase().contains(name))
        }
        assertFalse(clean.contains("45.10.243.23"))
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
        assertTrue(dump.contains("Player: Titel=\"Test\", Art=ANIME, Quelle=Serienquelle:"))
        assertTrue(dump.contains("IllegalStateException:"))
        assertFalse(dump.contains("geheim.example"))
    }

    @Test
    fun linesCarryARunningNumberForTheOrder() {
        Diagnose.log("Test", "Eins")
        Diagnose.log("Test", "Zwei")
        val lines = Diagnose.dump().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains(" Test: Eins"))
        assertTrue(lines[1].contains(" Test: Zwei"))
        val first = lines[0].substringAfterLast('#').substringBefore(' ').toLong()
        val second = lines[1].substringAfterLast('#').substringBefore(' ').toLong()
        assertEquals(first + 1, second)
    }

    @Test
    fun savedCrashIsTakenOnceAndFileDeleted() {
        val file = File.createTempFile("nova-crash", ".txt")
        file.writeText("26.12. 06:14:16 #3 Absturz in main\nIllegalStateException: Test")
        Diagnose.loadCrash(file)
        assertTrue(Diagnose.hasCrash())
        assertTrue(Diagnose.dump().contains("Absturz in main"))
        assertTrue(Diagnose.dump().contains("Absturz in main"))
        assertFalse(file.exists())
        Diagnose.loadCrash(file)
        assertFalse(Diagnose.hasCrash())
        Diagnose.clear()
        assertFalse(Diagnose.dump().contains("Absturz in main"))
        assertNull(Diagnose.takeCrashFile(file))
        file.delete()
    }

    @Test
    fun crashFromBeforeUpdateIsRemovedWithoutShowing() {
        val file = File.createTempFile("nova-crash", ".txt")
        file.writeText("26.12. 06:14:16 #3 Absturz in main\nIllegalStateException: Alt")
        Diagnose.loadCrash(file, file.lastModified() + 1_000L)
        assertFalse(Diagnose.hasCrash())
        assertFalse(Diagnose.dump().contains("Absturz in main"))
        assertFalse(file.exists())
        assertNull(Diagnose.takeCrashFile(file, file.lastModified() + 1_000L))
    }

    @Test
    fun crashAfterUpdateIsShownOnceOnNextStart() {
        val file = File.createTempFile("nova-crash", ".txt")
        file.writeText("29.12. 08:00:00 #4 Absturz in main\nIllegalStateException: Neu")
        val updatedAt = file.lastModified() - 1_000L
        Diagnose.loadCrash(file, updatedAt)
        assertTrue(Diagnose.hasCrash())
        assertTrue(Diagnose.dump().contains("Absturz in main"))
        assertFalse(file.exists())
        Diagnose.clear()
        Diagnose.loadCrash(file, updatedAt)
        assertFalse(Diagnose.hasCrash())
        file.delete()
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
