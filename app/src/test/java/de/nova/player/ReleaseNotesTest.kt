package de.nova.player

import de.nova.player.update.ReleaseNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseNotesTest {

    @Test
    fun emptyBodyGivesNoSummary() {
        assertTrue(ReleaseNotes.summary("").isEmpty())
        assertTrue(ReleaseNotes.summary("   \n\n  ").isEmpty())
        assertEquals("", ReleaseNotes.summaryText(""))
    }

    @Test
    fun joinsSoftWrappedLinesIntoOneParagraph() {
        val lines = ReleaseNotes.summary("Erste Zeile\nzweite Zeile.\n\nNeuer Absatz.")
        assertEquals(2, lines.size)
        assertEquals("Erste Zeile zweite Zeile.", lines[0].text)
        assertFalse(lines[0].bullet)
        assertEquals("Neuer Absatz.", lines[1].text)
    }

    @Test
    fun readsMarkdownBulletsAndRemovesMarkers() {
        val lines = ReleaseNotes.summary(
            "## Neuerungen\n- **Suche:** Text bleibt im Feld.\n* Update-Dialog zeigt `Hinweise`.\n1. [Mehr](https://example.com) im Release."
        )
        assertEquals(3, lines.size)
        assertTrue(lines.all { it.bullet })
        assertEquals("Suche: Text bleibt im Feld.", lines[0].text)
        assertEquals("Update-Dialog zeigt Hinweise.", lines[1].text)
        assertEquals("Mehr im Release.", lines[2].text)
    }

    @Test
    fun skipsCodeBlocksCommentsImagesAndRules() {
        val lines = ReleaseNotes.summary(
            """
            <!-- sichtbar? -->
            ![Bild](https://example.com/a.png)
            ---
            ```
            val x = 1
            ```
            Bleibt stehen.
            """.trimIndent()
        )
        assertEquals(listOf("Bleibt stehen."), lines.map { it.text })
    }

    @Test
    fun cutsLongTextAtWordBoundaryWithEllipsis() {
        val long = "Wort ".repeat(200)
        val lines = ReleaseNotes.summary(long)
        assertEquals(1, lines.size)
        assertTrue(lines[0].text.endsWith("…"))
        assertTrue(lines[0].text.length <= ReleaseNotes.MAX_LINE_CHARS)
        assertFalse(lines[0].text.contains("  "))
    }

    @Test
    fun stopsAfterMaxLines() {
        val body = (1..10).joinToString("\n") { "- Punkt $it" }
        val lines = ReleaseNotes.summary(body)
        assertEquals(ReleaseNotes.MAX_LINES, lines.size)
        assertEquals("Punkt 1", lines.first().text)
    }

    @Test
    fun keepsTotalShort() {
        val body = (1..4).joinToString("\n") { "- " + "a".repeat(150) }
        val lines = ReleaseNotes.summary(body)
        assertTrue(lines.sumOf { it.text.length } <= ReleaseNotes.MAX_TOTAL_CHARS)
    }

    @Test
    fun summaryTextMarksBullets() {
        val text = ReleaseNotes.summaryText("- Eins\n- Zwei")
        assertEquals("• Eins\n• Zwei", text)
    }
}
