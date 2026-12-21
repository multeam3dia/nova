package de.nova.player

import de.nova.player.core.Errors
import de.nova.player.core.HttpError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ErrorsTest {

    @Test
    fun httpErrorsGiveShortTextsWithoutLink() {
        val notFound = Errors.message(HttpError(404, "https://example.org/secret/path"))
        assertEquals("Die Seite wurde nicht gefunden.", notFound)
        assertEquals("Die Seite ist gerade gesperrt.", Errors.message(HttpError(403, "https://a.b/c")))
        assertEquals("Die Seite hat gerade ein Problem.", Errors.message(HttpError(503, "https://a.b")))
        assertEquals("Die Seite antwortet mit Fehler 418.", Errors.message(HttpError(418, "https://a.b")))
        assertFalse(notFound.contains("example"))
        assertFalse(notFound.contains("http"))
    }

    @Test
    fun networkErrorsArePlain() {
        assertEquals(
            "Kein Netz. Bitte die Verbindung prüfen.",
            Errors.message(UnknownHostException("filmo.to"))
        )
        assertEquals(
            "Die Antwort dauert zu lange.",
            Errors.message(SocketTimeoutException("timeout"))
        )
    }

    @Test
    fun messagesWithLinksOrSourceNamesAreHidden() {
        val raw = Errors.message(IllegalStateException("Kein Stream gefunden (VOE) auf https://voe.sx/x"))
        assertFalse(raw.contains("VOE"))
        assertFalse(raw.contains("http"))
        assertFalse(raw.contains("voe"))
    }

    @Test
    fun technicalAndEnglishMessagesBecomeGeneric() {
        val generic = "Etwas hat nicht geklappt. Bitte nochmal versuchen."
        assertEquals(generic, Errors.message(IllegalStateException("Canceled")))
        assertEquals(generic, Errors.message(IllegalStateException("timeout while reading")))
        assertEquals(generic, Errors.message(IllegalStateException("No stream found")))
        assertEquals(generic, Errors.message(IllegalStateException("Kein Stream gefunden")))
        assertEquals(generic, Errors.message(RuntimeException("java.io.IOException")))
    }

    @Test
    fun dnsProblemIsRecognizedInCauseChain() {
        assertTrue(Errors.isDnsProblem(UnknownHostException("blocked")))
        assertTrue(Errors.isDnsProblem(IllegalStateException("wrap", UnknownHostException("blocked"))))
        assertFalse(Errors.isDnsProblem(SocketTimeoutException("timeout")))
        assertFalse(Errors.isDnsProblem(IllegalStateException("other")))
    }

    @Test
    fun safeMessagesStay() {
        assertEquals(
            "Kein Stream gefunden.",
            Errors.message(IllegalStateException("Kein Stream gefunden."))
        )
        assertEquals(
            "Etwas hat nicht geklappt. Bitte nochmal versuchen.",
            Errors.message(IllegalStateException("  "))
        )
    }
}
