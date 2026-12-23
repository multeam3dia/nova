package de.nova.player.ui

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spoken text cleanup and error texts of the voice search. */
class VoiceSearchLogicTest {

    @Test
    fun cleanDropsSpacesAndSentencePunctuation() {
        assertEquals("Dark", VoiceSearchLogic.clean("  Dark.  "))
        assertEquals("Harry Potter und der Stein", VoiceSearchLogic.clean("Harry  Potter und der Stein,"))
        assertEquals("One Piece", VoiceSearchLogic.clean("One Piece!"))
        assertEquals("", VoiceSearchLogic.clean(" ... "))
    }

    @Test
    fun errorTextsAreShortAndDifferent() {
        assertEquals("Nichts erkannt.", VoiceSearchLogic.errorText(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(
            "Nichts erkannt.",
            VoiceSearchLogic.errorText(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        )
        assertEquals(
            "Sprachsuche braucht eine Verbindung.",
            VoiceSearchLogic.errorText(SpeechRecognizer.ERROR_NETWORK)
        )
        assertEquals(
            "Mikrofon-Berechtigung fehlt.",
            VoiceSearchLogic.errorText(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        )
        assertEquals(
            "Sprachsuche nicht verfügbar.",
            VoiceSearchLogic.errorText(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        )
        assertEquals(
            "Sprachsuche fehlgeschlagen.",
            VoiceSearchLogic.errorText(SpeechRecognizer.ERROR_CLIENT)
        )
    }
}
